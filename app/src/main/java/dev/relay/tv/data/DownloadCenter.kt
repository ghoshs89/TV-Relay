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
    private var appCtx: Context? = null

    /** One thread does every write and file delete, in order, so two saves can't meet and the screen thread never waits on a disk. */
    private val io = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "relay-downloads-io").apply { isDaemon = true } }

    /** Changes when a download is added, removed or changes state (not for every byte): pages and lists watch this. */
    val tick = mutableIntStateOf(0)

    /** Changes as bytes arrive, a couple of times a second: only a progress bar or percentage should read this. */
    val progress = mutableIntStateOf(0)

    /** What queueing downloads came to. */
    enum class Start { QUEUED, NO_DRIVE }

    /** A switch for tests: lets a TV (an emulator has no USB drive) save to its own storage. Never set by the app. */
    @Volatile var allowOwnStorageForTest = false

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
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

    /** The finished file's address for [key] (a `file:` or, for a picked folder, a `content:` one), when it is still there. */
    fun localUri(key: String): String? {
        val d = get(key)?.takeIf { it.done } ?: return null
        if (DownloadSinks.isTree(d.dir)) {
            val ctx = appCtx ?: return null
            val u = d.uri ?: return null
            val present = try {
                androidx.documentfile.provider.DocumentFile.fromSingleUri(ctx, android.net.Uri.parse(u))?.takeIf { it.exists() && it.length() > 0 } != null
            } catch (e: Exception) {
                false
            }
            return if (present) u else null
        }
        return File(d.dir, d.file).takeIf { it.isFile && it.length() > 0 }?.let { android.net.Uri.fromFile(it).toString() }
    }

    /** True when a finished download's file can be reached (its drive is plugged in). Cheap enough to ask per row. */
    fun isPresent(d: Download): Boolean = !d.done || localUri(d.key) != null

    fun update(key: String, force: Boolean = true, change: (Download) -> Download): Download? {
        val out: Download
        val structural: Boolean
        synchronized(lock) {
            val i = items.indexOfFirst { it.key == key }
            if (i < 0) return null
            val before = items[i]
            out = change(before)
            structural = before.state != out.state || before.error != out.error || before.file != out.file || before.dir != out.dir
            items = items.toMutableList().also { it[i] = out }
        }
        save(force || structural)
        if (structural) bump() else bumpProgress()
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

    /**
     * Adds downloads that are not already there (a failed or paused one is queued again). On a TV nothing is queued
     * unless there is external storage to put it on: a USB drive, an SD card or a chosen network folder.
     */
    fun enqueue(ctx: Context, wanted: List<Download>): Start {
        if (target(ctx, RelayApp.instance.store.settings.downloadDir) == null) {
            AppLog.i("Downloads", "Not queued: no external storage to save to")
            return Start.NO_DRIVE
        }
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
        return Start.QUEUED
    }

    /** Puts downloads that stopped for a missing drive back in line once it is there again. */
    fun resumeWaiting(ctx: Context) {
        var any = false
        for (d in list()) {
            if (d.state == Download.PAUSED && d.error == DownloadPlaces.NOT_CONNECTED && d.dir.isNotEmpty() &&
                runCatching { DownloadSinks.of(ctx, d.dir, d.file).present() }.getOrDefault(false)
            ) {
                update(d.key) { it.copy(state = Download.QUEUED, error = null) }
                any = true
            }
        }
        if (any) dev.relay.tv.DownloadService.start(ctx)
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
        val ctx = appCtx
        if (d != null && ctx != null && d.dir.isNotEmpty() && d.file.isNotEmpty()) {
            io.execute { runCatching { DownloadSinks.of(ctx, d.dir, d.file).deleteAll() } }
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

    /** Every place Android has given the app room on: its own storage, then each drive; plus the chosen network folder. */
    private fun allPlaces(ctx: Context, setting: String): List<DownloadPlace> {
        val sm = ctx.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
        val dirs = try {
            ctx.getExternalFilesDirs(null).filterNotNull()
        } catch (e: Exception) {
            emptyList()
        }.ifEmpty { listOf(ctx.filesDir) }
        val volumes = dirs.mapIndexed { i, d ->
            val vol = runCatching { sm?.getStorageVolume(d) }.getOrNull()
            val removable = vol?.isRemovable == true
            val name = runCatching { vol?.getDescription(ctx) }.getOrNull()
            val label = when {
                i == 0 && !removable -> "This device"
                else -> name?.takeIf { it.isNotBlank() } ?: "Drive ${i + 1}"
            }
            DownloadPlace(d.absolutePath, label, freeBytes(d), removable)
        }
        val picked = setting.takeIf { DownloadSinks.isTree(it) }?.let { DownloadPlace(it, DownloadSinks.treeLabel(ctx, it), -1L) }
        return volumes + listOfNotNull(picked)
    }

    /** The places this device may save to: on a TV only drives and folders, never its own storage. */
    fun places(ctx: Context, setting: String = RelayApp.instance.store.settings.downloadDir): List<DownloadPlace> {
        val all = allPlaces(ctx, setting)
        return if (allowOwnStorageForTest) all else DownloadPlaces.allowed(RelayApp.instance.isTv(), all)
    }

    /** Where a new download goes: the chosen place if it is allowed and there, else the first drive; null when there is none. */
    fun target(ctx: Context, setting: String): String? {
        val allowed = places(ctx, setting)
        val pick = DownloadPlaces.pick(allowed, setting) ?: return null
        return pick.path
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
        Snapshot.withMutableSnapshot { tick.intValue++; progress.intValue++ }
    }

    private var lastProgressBump = 0L

    /** Bytes arrived: screens that show a bar are told, at most twice a second. */
    private fun bumpProgress() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastProgressBump < 500) return
        lastProgressBump = now
        Snapshot.withMutableSnapshot { progress.intValue++ }
    }
}
