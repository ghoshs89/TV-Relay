package dev.relay.tv.data

import android.content.Context
import android.net.ConnectivityManager
import android.os.StatFs
import android.os.storage.StorageManager
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshots.Snapshot
import dev.relay.tv.RelayApp
import kotlinx.serialization.builtins.ListSerializer
import java.io.File

/** When downloading should hold still: someone is watching, or the connection is a metered one. */
object DownloadGate {
    /** True while the player is on screen (set by PlayerActivity). */
    @Volatile var watching = false

    fun closed(s: Settings, metered: Boolean): Boolean = (s.downloadPauseWhileWatching && watching) || (s.downloadWifiOnly && metered)
}

/**
 * The list of downloads on this device and what can be done with it. The queue lives in `downloads.json`
 * in the app's private files; progress is saved at most every few seconds. Links to the provider are
 * built when a download starts and are never saved (they carry the login).
 */
object DownloadCenter {
    private val lock = Any()
    private var file: File? = null
    private var items: List<Download> = emptyList()
    private var lastSave = 0L

    /** One thread does every write and file delete, in order, so two saves can't meet and the screen thread never waits on a disk. */
    private val io = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "relay-downloads-io").apply { isDaemon = true } }

    /** Read by screens so they redraw when a download changes. */
    val tick = mutableIntStateOf(0)

    fun init(ctx: Context) {
        synchronized(lock) {
            file = File(ctx.filesDir, "downloads.json")
            items = try {
                file?.takeIf { it.exists() }?.readText()?.let { Jsons.json.decodeFromString(ListSerializer(Download.serializer()), it) }.orEmpty()
            } catch (e: Exception) {
                AppLog.w("Downloads", "Could not read the download list; starting empty", e)
                emptyList()
            }
            // The app was closed mid-download: those wait in line again and carry on from their part file.
            items = items.map { if (it.state == Download.RUNNING) it.copy(state = Download.QUEUED) else it }
        }
        bump()
    }

    fun list(): List<Download> = synchronized(lock) { items }

    fun get(key: String): Download? = synchronized(lock) { items.firstOrNull { it.key == key } }

    /** The finished file for [key], when it is still there. */
    fun localFile(key: String): File? {
        val d = get(key)?.takeIf { it.done } ?: return null
        return File(d.dir, d.file).takeIf { it.isFile && it.length() > 0 }
    }

    fun update(key: String, force: Boolean = true, change: (Download) -> Download): Download? {
        val out: Download?
        synchronized(lock) {
            val i = items.indexOfFirst { it.key == key }
            if (i < 0) return null
            out = change(items[i])
            items = items.toMutableList().also { it[i] = out }
        }
        save(force)
        bump()
        return out
    }

    /**
     * Android 13 and newer hide the progress notification until it is allowed. Asked once, the first time a
     * download is queued from a screen (never at start-up); the downloads run either way.
     */
    private fun askForNotificationsOnce(ctx: Context) {
        if (android.os.Build.VERSION.SDK_INT < 33) return
        val activity = generateSequence(ctx) { (it as? android.content.ContextWrapper)?.baseContext }.filterIsInstance<android.app.Activity>().firstOrNull() ?: return
        if (activity.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val marker = File(activity.filesDir, "downloads.notifications-asked")
        if (marker.exists()) return
        try {
            marker.writeText("1")
            activity.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 4102)
        } catch (e: Exception) {
            AppLog.d("Downloads", "Could not ask for notifications: ${e.javaClass.simpleName}")
        }
    }

    /** Adds downloads that are not already there (a failed or paused one is queued again). */
    fun enqueue(ctx: Context, wanted: List<Download>) {
        var added = 0
        synchronized(lock) {
            val next = items.toMutableList()
            for (d in wanted) {
                val i = next.indexOfFirst { it.key == d.key }
                if (i >= 0) {
                    val cur = next[i]
                    if (cur.state == Download.FAILED || cur.state == Download.PAUSED) next[i] = cur.copy(state = Download.QUEUED, error = null)
                    continue
                }
                next += d.copy(state = Download.QUEUED, addedAt = System.currentTimeMillis())
                added++
            }
            items = next
        }
        save(true)
        bump()
        if (list().any { it.active }) dev.relay.tv.DownloadService.start(ctx)
        if (added > 0) askForNotificationsOnce(ctx)
        AppLog.i("Downloads", "Queued $added download(s)")
    }

    fun pause(key: String) {
        update(key) { if (it.active) it.copy(state = Download.PAUSED) else it }
    }

    fun resume(ctx: Context, key: String) {
        update(key) { if (it.state == Download.PAUSED || it.state == Download.FAILED) it.copy(state = Download.QUEUED, error = null) else it }
        dev.relay.tv.DownloadService.start(ctx)
    }

    /** Stops it if running and removes it, with its file. */
    fun remove(key: String) {
        val d: Download?
        synchronized(lock) {
            d = items.firstOrNull { it.key == key }
            items = items.filterNot { it.key == key }
        }
        if (d != null && d.dir.isNotEmpty() && d.file.isNotEmpty()) {
            io.execute {
                File(d.dir, d.file).delete()
                File(d.dir, d.file + ".part").delete()
            }
        }
        save(true)
        bump()
    }

    /** Next in line that is allowed to run. */
    fun next(): Download? = synchronized(lock) { items.firstOrNull { it.state == Download.QUEUED } }

    /** Deletes finished downloads the profile has finished watching, when that is turned on. Returns how many went. */
    fun sweepWatched(pid: String, setting: Boolean) {
        if (!setting) return
        val store = RelayApp.instance.store
        list().filter { it.done && store.entry(pid, it.key)?.finished == true }.forEach { remove(it.key) }
    }

    // ---------- Where files go ----------

    /** This device's own storage first, then every drive Android has given the app a folder on. */
    fun places(ctx: Context): List<DownloadPlace> {
        val sm = ctx.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
        val dirs = try {
            ctx.getExternalFilesDirs(null).filterNotNull()
        } catch (e: Exception) {
            emptyList()
        }.ifEmpty { listOf(ctx.filesDir) }
        return dirs.mapIndexed { i, d ->
            val name = runCatching { sm?.getStorageVolume(d)?.getDescription(ctx) }.getOrNull()
            val label = if (i == 0) "This device" else name?.takeIf { it.isNotBlank() } ?: "Drive ${i + 1}"
            DownloadPlace(d.absolutePath, label, freeBytes(d))
        }
    }

    /** The folder downloads go to now: the chosen drive if it is still there, else this device. */
    fun chosen(ctx: Context, setting: String): File {
        val all = places(ctx)
        return File((all.firstOrNull { it.path == setting } ?: all.first()).path).also { it.mkdirs() }
    }

    /** Waits until everything queued for the disk has been written (for tests). */
    fun flushForTest() {
        io.submit {}.get(5, java.util.concurrent.TimeUnit.SECONDS)
    }

    /** Files already claimed by other downloads in [dir], for choosing a name that is free. */
    fun namesTaken(dir: String, except: String): Set<String> =
        synchronized(lock) { items.filter { it.key != except && it.dir == dir && it.file.isNotEmpty() }.map { it.file }.toSet() }

    fun freeBytes(dir: File): Long = try {
        StatFs(dir.absolutePath).availableBytes
    } catch (e: Exception) {
        0L
    }

    fun metered(ctx: Context): Boolean =
        (ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager)?.isActiveNetworkMetered == true

    /** Space used by finished and partial downloads, for the Settings line. */
    fun usedBytes(): Long = list().sumOf { if (it.done) it.total.coerceAtLeast(it.bytes) else it.bytes }

    private fun save(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastSave < 5_000) return
        lastSave = now
        val f = file ?: return
        val text = synchronized(lock) { Jsons.json.encodeToString(ListSerializer(Download.serializer()), items) }
        io.execute {
            try {
                val tmp = File(f.parentFile, f.name + ".tmp")
                tmp.writeText(text)
                tmp.renameTo(f)
            } catch (e: Exception) {
                AppLog.w("Downloads", "Could not save the download list", e)
            }
        }
    }

    private fun bump() {
        Snapshot.withMutableSnapshot { tick.intValue++ }
    }
}
