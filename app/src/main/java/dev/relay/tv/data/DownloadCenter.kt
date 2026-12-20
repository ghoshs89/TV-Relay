package dev.relay.tv.data

import android.content.Context
import android.net.ConnectivityManager
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import dev.relay.tv.RelayApp
import dev.relay.tv.data.smb.SmbDownloadSink
import kotlinx.serialization.builtins.ListSerializer
import java.io.File

/** When downloading should hold still: someone is watching, or the connection is a metered one. */
object DownloadGate {
    private val players = java.util.concurrent.atomic.AtomicInteger(0)

    /** True while any player is on screen (set by PlayerActivity). */
    val watching: Boolean get() = players.get() > 0

    fun enterPlayer() {
        players.incrementAndGet()
    }

    fun leavePlayer(ctx: Context) {
        if (players.updateAndGet { (it - 1).coerceAtLeast(0) } == 0) {
            val app = RelayApp.instance
            if (app.store.settings.downloadPauseWhileWatching && DownloadCenter.next() != null &&
                !closed(app.store.settings, DownloadCenter.metered(ctx))
            ) {
                dev.relay.tv.DownloadService.start(ctx)
            }
        }
    }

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
    private val probes = java.util.concurrent.ThreadPoolExecutor(
        2, 2, 0L, java.util.concurrent.TimeUnit.MILLISECONDS,
        java.util.concurrent.LinkedBlockingQueue(),
        { task -> Thread(task, "relay-storage-probe").apply { isDaemon = true } },
    ).asCoroutineDispatcher()
    private val pendingProbes = mutableMapOf<String, Deferred<Boolean>>()
    private var active: Transfer? = null
    private val removed = mutableListOf<Download>()

    class Transfer(val download: Download) {
        @Volatile var stop: Downloader.Stop? = null
            private set
        private var call: Call? = null

        @Synchronized fun attach(value: Call?) {
            call = value
            if (stop != null) value?.cancel()
        }

        @Synchronized fun cancel(why: Downloader.Stop) {
            if (stop != Downloader.Stop.CANCEL) stop = why
            call?.cancel()
        }
    }
    private var appCtx: Context? = null

    /** One thread does every write and file delete, in order, so two saves can't meet and the screen thread never waits on a disk. */
    private val io = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "relay-downloads-io").apply { isDaemon = true } }

    /** Changes when a download is added, removed or changes state (not for every byte): pages and lists watch this. */
    val tick = mutableIntStateOf(0)

    /** Changes as bytes arrive, a couple of times a second: only a progress bar or percentage should read this. */
    val progress = mutableIntStateOf(0)
    val driveVersion = mutableIntStateOf(0)

    fun driveChanged() {
        synchronized(lock) { pendingProbes.clear() }
        driveVersion.intValue++
    }

    /** What queueing downloads came to. */
    enum class Start { QUEUED, NO_DRIVE, NO_ACCOUNT }

    /** A switch for tests: lets a TV (an emulator has no USB drive) save to its own storage. Never set by the app. */
    @Volatile var allowOwnStorageForTest = false
    /** Emulator fixture for the mounted volumes only. The production TV policy still runs. */
    @Volatile internal var volumesForTest: List<DownloadPlace>? = null
    @Volatile var foreground = false

    fun init(ctx: Context) {
        if (appCtx == null) {
            runCatching {
                ctx.applicationContext.getSystemService(ConnectivityManager::class.java)
                    ?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                        override fun onAvailable(network: android.net.Network) {
                            if (synchronized(lock) { items.any { it.error == DownloadPlaces.SMB_OFFLINE } }) recover()
                        }
                    })
            }
        }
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
            items = items.map {
                val id = it.localId.ifEmpty { java.util.UUID.randomUUID().toString() }
                it.copy(localId = id, state = if (it.state == Download.RUNNING) Download.QUEUED else it.state)
            }
        }
        bump()
    }

    fun accountId(): String? = RelayApp.instance.store.downloadAccountId()

    fun list(): List<Download> {
        val id = accountId() ?: return emptyList()
        return synchronized(lock) { items.filter { it.accountId == id } }
    }

    internal fun usesTarget(path: String) = synchronized(lock) { items.any { it.dir == path } }

    fun previous(): List<Download> = synchronized(lock) { items.filter { it.accountId.isEmpty() } }

    fun get(key: String): Download? {
        val account = accountId() ?: return null
        return synchronized(lock) { items.firstOrNull { it.accountId == account && it.key == key } }
    }

    private fun byId(id: String): Download? = synchronized(lock) { items.firstOrNull { it.localId == id } }

    /** Returns the recorded file handle without querying its drive. */
    fun ready(key: String): Download? = get(key)?.takeIf { it.done && it.uri != null }

    suspend fun available(download: Download): Boolean {
        val ctx = appCtx ?: return false
        val uri = download.uri ?: return false
        if (download.accountId.isBlank() || download.accountId != accountId() || ready(download.key) != download) return false
        val task = synchronized(lock) {
            pendingProbes[download.localId] ?: RelayApp.instance.appScope.async(probes) {
                runCatching {
                    if (DownloadDestination.smb(download.dir) != null) {
                        SmbDownloadSink.openReader(RelayApp.instance.store.smbCredentials, download).use {
                            it.read(0L, ByteArray(1), 1) == 1
                        }
                    } else DownloadSink(ctx, download.dir).length(uri) > 0
                }.getOrDefault(false)
            }.also { task ->
                pendingProbes[download.localId] = task
                task.invokeOnCompletion {
                    synchronized(lock) { if (pendingProbes[download.localId] === task) pendingProbes.remove(download.localId) }
                }
            }
        }
        return withTimeoutOrNull(4_000) {
            try {
                task.await()
            } catch (e: kotlinx.coroutines.CancellationException) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                false
            }
        } == true
    }

    fun update(id: String, force: Boolean = true, durable: Boolean = false, change: (Download) -> Download): Download? {
        val out: Download
        val structural: Boolean
        val save: java.util.concurrent.Future<*>?
        synchronized(lock) {
            val i = items.indexOfFirst { it.localId == id }
            if (i < 0) return null
            val before = items[i]
            out = change(before)
            if (before == out) return before
            structural = before.state != out.state || before.error != out.error
            items = items.toMutableList().also { it[i] = out }
            save = saveLocked(force || structural || durable)
        }
        if (durable) save?.get()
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
    fun enqueue(ctx: Context, wanted: List<Download>, retryExisting: Boolean = true): Start {
        val account = accountId() ?: return Start.NO_ACCOUNT
        val destination = target(ctx, RelayApp.instance.store.settings.downloadDir)
        if (destination == null) {
            AppLog.i("Downloads", "Not queued: no external storage to save to")
            return Start.NO_DRIVE
        }
        var added = 0
        synchronized(lock) {
            val next = items.toMutableList()
            for (d in wanted) {
                val i = next.indexOfFirst { it.key == d.key && it.accountId == account }
                if (i >= 0) {
                    val cur = next[i]
                    if (retryExisting && (cur.state == Download.FAILED || cur.state == Download.PAUSED)) {
                        val sameDirect = cur.source == null && cur.match == null && d.source == null && d.match == null
                        val sourceChanged = cur.source != d.source || cur.match != d.match ||
                            (cur.ext != d.ext && !(sameDirect && d.providerExt.isBlank()))
                        if (sourceChanged) {
                            deleteOwned(cur)
                            next[i] = cur.copy(
                                state = Download.QUEUED,
                                error = null,
                                source = d.source,
                                match = d.match,
                                sourceLabel = d.sourceLabel,
                                ext = d.ext,
                                providerExt = d.providerExt.ifBlank { cur.providerExt },
                                file = "",
                                partialUri = null,
                                representation = null,
                                validator = null,
                                uri = null,
                                finalizingBytes = 0,
                                bytes = 0L,
                                total = 0L,
                            )
                        } else {
                            next[i] = cur.copy(state = Download.QUEUED, error = null)
                        }
                    }
                    continue
                }
                next += d.copy(state = Download.QUEUED, dir = destination, addedAt = System.currentTimeMillis(),
                    accountId = account, localId = java.util.UUID.randomUUID().toString())
                added++
            }
            items = next
            saveLocked(true)
        }
        bump()
        if (list().any { it.active }) dev.relay.tv.DownloadService.start(ctx)
        if (added > 0) askForNotificationsOnce(ctx)
        AppLog.i("Downloads", "Queued $added download(s)")
        return Start.QUEUED
    }

    fun clearPartial(localId: String) {
        synchronized(lock) {
            val cur = items.firstOrNull { it.localId == localId } ?: return
            deleteOwned(cur)
        }
    }

    fun resumeWaiting(ctx: Context) {
        for (d in list()) {
            if (d.state == Download.PAUSED && DownloadPlaces.waiting(d.error) &&
                target(ctx, d.dir.ifEmpty { RelayApp.instance.store.settings.downloadDir })
                    ?.let { DownloadDestination.smb(it) != null || DownloadSink(ctx, it).present() } == true
            ) {
                update(d.localId) { if (it.state == Download.PAUSED && it.error == d.error) it.copy(state = Download.QUEUED, error = null) else it }
            }
        }
    }

    fun pause(key: String) {
        val d = get(key) ?: return
        update(d.localId) { if (it.active) it.copy(state = Download.PAUSED) else it }
        synchronized(lock) { active?.takeIf { it.download.localId == d.localId }?.cancel(Downloader.Stop.PAUSE) }
    }

    fun resume(ctx: Context, key: String) {
        val d = get(key) ?: return
        update(d.localId) { if (it.state == Download.PAUSED || it.state == Download.FAILED) it.copy(state = Download.QUEUED, error = null) else it }
        dev.relay.tv.DownloadService.start(ctx)
    }

    fun remove(key: String) {
        get(key)?.let { removeId(it.localId) }
    }

    /** Only new-format entries have file handles that Relay may use for deletion. */
    fun removeId(id: String) {
        synchronized(lock) {
            val d = items.firstOrNull { it.localId == id } ?: return
            items = items.filterNot { it.localId == id }
            saveLocked(true)
            val transfer = active
            if (transfer?.download?.localId == id) {
                removed += d
                transfer.cancel(Downloader.Stop.CANCEL)
            } else {
                deleteOwned(d)
            }
        }
        bump()
    }

    internal fun discardFiles(d: Download) = deleteOwned(d)

    private fun deleteOwned(d: Download) {
        if (d.accountId.isEmpty() || d.dir.isEmpty()) return
        val ctx = appCtx ?: return
        if (DownloadDestination.smb(d.dir) != null) {
            if (d.uri == null && d.partialUri == null) return
            // A slow share must not block queue persistence. Each generation owns a new random leaf.
            RelayApp.instance.appScope.launch(Dispatchers.IO) {
                runCatching {
                    SmbDownloadSink.use(RelayApp.instance.store.smbCredentials, d) { sink ->
                        listOfNotNull(d.partialUri, d.uri).distinct().forEach(sink::delete)
                    }
                }.onFailure { AppLog.w("Downloads", "Network file cleanup could not be confirmed") }
            }
            return
        }
        io.execute {
            if (target(ctx, d.dir) != d.dir) return@execute
            val sink = DownloadSink(ctx, d.dir)
            listOfNotNull(d.partialUri, d.uri).distinct().forEach { handle ->
                if (!DownloadSinks.isTree(d.dir)) {
                    val path = android.net.Uri.parse(handle).path ?: return@forEach
                    if (!DownloadDestination.confined(File(d.dir, "Relay"), File(path))) return@forEach
                }
                runCatching { sink.delete(handle) }
            }
        }
    }

    fun next(): Download? = list().firstOrNull { it.state == Download.QUEUED }

    fun claim(d: Download): Transfer? = synchronized(lock) {
        if (active != null || byId(d.localId)?.state != Download.QUEUED) return null
        Transfer(d).also { active = it }
    }

    fun release(transfer: Transfer) {
        synchronized(lock) {
            if (active !== transfer) return
            active = null
            removed.forEach(::deleteOwned)
            removed.clear()
        }
    }

    fun running(id: String) = byId(id)?.state == Download.RUNNING

    fun accountChanged() {
        synchronized(lock) {
            active?.cancel(Downloader.Stop.PAUSE)
        }
        bump()
        recover()
    }

    fun recover() {
        if (!foreground) return
        val ctx = appCtx ?: return
        RelayApp.instance.appScope.launch {
            withContext(Dispatchers.IO) { resumeWaiting(ctx) }
            if (foreground && next() != null) dev.relay.tv.DownloadService.start(ctx)
        }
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
        val volumes = volumesForTest ?: dirs.mapIndexedNotNull { i, d ->
            val vol = runCatching { sm?.getStorageVolume(d) }.getOrNull()
            val removable = vol?.isRemovable ?: runCatching { Environment.isExternalStorageRemovable(d) }.getOrDefault(false)
            if (removable && runCatching { Environment.getExternalStorageState(d) }.getOrNull() != Environment.MEDIA_MOUNTED)
                return@mapIndexedNotNull null
            if (!d.isDirectory || !d.canWrite()) return@mapIndexedNotNull null
            val name = runCatching { vol?.getDescription(ctx) }.getOrNull()
            val label = when {
                i == 0 && !removable -> "This device"
                else -> name?.takeIf { it.isNotBlank() } ?: "Drive ${i + 1}"
            }
            DownloadPlace(d.absolutePath, label, freeBytes(d), removable)
        }
        val picked = setting.takeIf { DownloadSinks.isTree(it) }?.let { path ->
            val uri = android.net.Uri.parse(path)
            val id = runCatching { android.provider.DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
            val internal = uri.authority == "com.android.providers.downloads.documents" ||
                id?.substringBefore(':')?.lowercase() in setOf("primary", "home", "emulated")
            if (id == null || (RelayApp.instance.isTv() && internal) ||
                ctx.contentResolver.persistedUriPermissions.none { it.uri == uri && it.isReadPermission && it.isWritePermission }
            ) null else DownloadPlace(path, "Previously selected folder", -1L)
        }
        val networks = RelayApp.instance.store.smbCredentials.listSummaries()
            .filter { it.validated }.map { DownloadPlace("smb:${it.id}", it.label, -1L) }
        return volumes + listOfNotNull(picked) + networks
    }

    /** The places this device may save to: on a TV only drives and folders, never its own storage. */
    fun places(ctx: Context, setting: String = RelayApp.instance.store.settings.downloadDir): List<DownloadPlace> {
        val all = allPlaces(ctx, setting)
        return if (allowOwnStorageForTest) all else DownloadPlaces.allowed(RelayApp.instance.isTv(), all)
    }

    fun target(ctx: Context, setting: String): String? =
        DownloadDestination.resolve(places(ctx, setting), setting)?.path

    /** Waits until everything queued for the disk has been written (for tests). */
    fun flushForTest() {
        io.submit {}.get(5, java.util.concurrent.TimeUnit.SECONDS)
    }

    fun freeBytes(dir: File): Long = try {
        StatFs(dir.absolutePath).availableBytes
    } catch (e: Exception) {
        0L
    }

    fun metered(ctx: Context): Boolean =
        (ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager)?.isActiveNetworkMetered == true

    /** Space used by finished and partial downloads, for the Settings line. */
    fun usedBytes(): Long = list().sumOf { if (it.done) it.total.coerceAtLeast(it.bytes) else it.bytes }

    /** Called under lock so disk snapshots are submitted in the same order as the edits. */
    private fun saveLocked(force: Boolean): java.util.concurrent.Future<*>? {
        val now = android.os.SystemClock.elapsedRealtime()
        if (!force && now - lastSave < 5_000) return null
        lastSave = now
        val f = file ?: return null
        val snapshot = items
        return io.submit {
            val tmp = File(f.parentFile, f.name + ".tmp")
            try {
                val bytes = Jsons.json.encodeToString(ListSerializer(Download.serializer()), snapshot).encodeToByteArray()
                java.io.FileOutputStream(tmp).use { stream ->
                    stream.write(bytes)
                    stream.fd.sync()
                }
                if (!tmp.renameTo(f)) throw java.io.IOException("Could not replace the download list")
            } catch (e: Exception) {
                tmp.delete()
                AppLog.w("Downloads", "Could not save the download list", e)
                throw e
            }
        }
    }

    @Synchronized private fun bump() {
        Snapshot.withMutableSnapshot { tick.intValue++; progress.intValue++ }
    }

    private var lastProgressBump = 0L

    /** Bytes arrived: screens that show a bar are told, at most twice a second. */
    @Synchronized private fun bumpProgress() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastProgressBump < 500) return
        lastProgressBump = now
        Snapshot.withMutableSnapshot { progress.intValue++ }
    }
}
