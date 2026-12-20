package dev.relay.tv

import dev.relay.tv.data.toSavedSource
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.relay.tv.data.AppLog
import dev.relay.tv.data.Download
import dev.relay.tv.data.DownloadCenter
import dev.relay.tv.data.DownloadGate
import dev.relay.tv.data.DownloadNames
import dev.relay.tv.data.DownloadPlaces
import dev.relay.tv.data.DownloadSink
import dev.relay.tv.data.DownloadDestination
import dev.relay.tv.data.TransferSink
import dev.relay.tv.data.smb.SmbDownloadSink
import dev.relay.tv.data.smb.SmbError
import dev.relay.tv.data.smb.SmbFailure
import dev.relay.tv.data.DownloadRetry
import dev.relay.tv.data.ProviderExtLookup
import dev.relay.tv.data.Downloader

/**
 * Carries the download queue out one title at a time (providers limit how many connections an account may
 * hold). Runs as a foreground service so Android lets it go on when Relay is not on screen.
 */
class DownloadService : Service() {
    // The worker and the start commands meet here. The worker only gives up once it has looked at the queue again
    // while holding the lock, and a start command either sees the worker still running (which will then see the new
    // item) or sees none and starts one: an item queued at the wrong moment can't be left waiting.
    private class WorkerHandle(val stop: java.util.concurrent.atomic.AtomicBoolean, val thread: Thread)

    private val lock = Any()
    private var worker: WorkerHandle? = null
    private var lastStartId = 0
    @Volatile private var currentTransfer: DownloadCenter.Transfer? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForegroundNow("Getting ready", 0)
        } catch (e: Exception) {
            AppLog.w("Downloads", "Could not enter foreground: ${e.javaClass.simpleName}")
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        synchronized(lock) {
            lastStartId = startId
            if (worker?.thread?.isAlive != true) {
                val stopFlag = java.util.concurrent.atomic.AtomicBoolean(false)
                val t = Thread({ run(stopFlag) }, "relay-downloads").apply { isDaemon = true }
                worker = WorkerHandle(stopFlag, t)
                t.start()
            }
        }
        return START_NOT_STICKY
    }

    /** Android 15 limits how long this kind of service may run in a day: wait in line again and stop. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        AppLog.w("Downloads", "Android's time limit for background downloads was reached; stopping until Relay is opened again")
        val prev = synchronized(lock) { worker.also { worker = null } }
        prev?.stop?.set(true)
        currentTransfer?.cancel(Downloader.Stop.PAUSE)
        prev?.thread?.interrupt()
        stopSelf()
    }

    override fun onDestroy() {
        val prev = synchronized(lock) { worker.also { worker = null } }
        prev?.stop?.set(true)
        currentTransfer?.cancel(Downloader.Stop.PAUSE)
        prev?.thread?.interrupt()
        super.onDestroy()
    }

    private fun run(stopFlag: java.util.concurrent.atomic.AtomicBoolean) {
        val app = RelayApp.instance
        val me = Thread.currentThread()
        var stopId: Int? = null
        try {
            while (!stopFlag.get()) {
                if (app.api.account != app.store.account || gateClosed(app)) {
                    var waited = 0
                    while (!stopFlag.get() && waited < 15 && (app.api.account != app.store.account || gateClosed(app))) {
                        Thread.sleep(1_000)
                        waited++
                    }
                    if (stopFlag.get() || app.api.account != app.store.account || gateClosed(app)) {
                        synchronized(lock) {
                            if (worker?.thread === me) {
                                worker = null
                                stopId = lastStartId
                            }
                        }
                        break
                    }
                }
                val d = DownloadCenter.next()
                if (d == null) {
                    val done = synchronized(lock) {
                        if (DownloadCenter.next() == null) {
                            if (worker?.thread === me) {
                                worker = null
                                stopId = lastStartId
                            }
                            true
                        } else {
                            false
                        }
                    }
                    if (done) break else continue
                }
                val transfer = DownloadCenter.claim(d)
                if (transfer == null) {
                    Thread.sleep(100)
                    continue
                }
                currentTransfer = transfer
                try {
                    process(app, transfer, stopFlag)
                } catch (e: InterruptedException) {
                    throw e
                } catch (e: SmbFailure) {
                    AppLog.w("SMB", "Download stopped · category=${e.category}")
                    val message = when (e.category) {
                        SmbError.OFFLINE -> DownloadPlaces.SMB_OFFLINE
                        SmbError.UNSUPPORTED_CRYPTO -> "This device lacks a required SMB security algorithm. Check for an Android update."
                        SmbError.AUTH -> "Network sign-in failed. Check the account."
                        SmbError.DENIED -> "Network folder permission denied."
                        SmbError.SPACE -> "Network folder out of space or over quota."
                        SmbError.SECURITY -> "Check and validate the network folder before use."
                        SmbError.CONFLICT -> "Network file changed or in use. Check the folder and retry."
                        SmbError.IO -> "Network folder unavailable. Check the connection and retry."
                    }
                    changeRunning(d.localId) {
                        it.copy(state = if (e.category == SmbError.OFFLINE) Download.PAUSED else Download.FAILED, error = message)
                    }
                } catch (e: Exception) {
                    AppLog.w("Downloads", "Could not finish a download: ${e.javaClass.simpleName}")
                    changeRunning(d.localId) { it.copy(state = Download.FAILED, error = "Could not save the download") }
                } finally {
                    changeRunning(d.localId) { it.copy(state = Download.QUEUED) }
                    DownloadCenter.release(transfer)
                    currentTransfer = null
                }
            }
        } catch (e: InterruptedException) {
            AppLog.d("Downloads", "The download worker was stopped")
        } catch (e: Exception) {
            AppLog.w("Downloads", "The download service stopped on an error", e)
        } finally {
            synchronized(lock) {
                if (worker?.thread === me) {
                    worker = null
                    stopId = lastStartId
                }
            }
            stopId?.let(::stopSelfResult)
        }
    }

    private fun changeRunning(id: String, durable: Boolean = false, change: (Download) -> Download) =
        DownloadCenter.update(id, durable = durable) { if (it.state == Download.RUNNING) change(it) else it }

    private fun process(app: RelayApp, transfer: DownloadCenter.Transfer, stopFlag: java.util.concurrent.atomic.AtomicBoolean) {
        val first = transfer.download
        val id = first.localId
        val ctx = applicationContext
        fun allowed() = transfer.stop == null && !stopFlag.get() && DownloadCenter.accountId() == first.accountId
        if (!allowed()) return
        val place = DownloadCenter.target(ctx, first.dir.ifEmpty { app.store.settings.downloadDir })
        if (place == null) {
            DownloadCenter.update(id) {
                if (it.state == Download.QUEUED) it.copy(state = Download.PAUSED, error = if (first.dir.isEmpty()) DownloadPlaces.NO_DRIVE else DownloadPlaces.NOT_CONNECTED) else it
            }
            return
        }
        var d = DownloadCenter.update(id) {
            if (it.state != Download.QUEUED || transfer.stop != null) it
            else it.copy(state = Download.RUNNING, dir = place, error = null)
        } ?: return
        fun still() = allowed() && DownloadCenter.running(id)
        if (!still()) return
        val local = if (DownloadDestination.smb(place) == null) DownloadSink(ctx, place) else null
        if (local != null && !local.present()) {
            changeRunning(id) { it.copy(state = Download.PAUSED, error = DownloadPlaces.NOT_CONNECTED) }
            return
        }
        var urls: List<String> = emptyList()
        var headers: Map<String, String> = emptyMap()
        var identity: String? = null
        var extChecked = false
        if (d.finalizingBytes <= 0) {
            if (app.api.account != app.store.account || !still()) return
            // A copy chosen in Sources (or, for a season, the one matching the first episode's pick): its link is found
            // again on every start, since debrid links expire. The file keeps one identity across renewed links.
            val chosen = d.source ?: d.match
            if (chosen != null) {
                // A lookup that may pass (an add-on or TorBox down, a timeout) is tried again with the same backoff as a
                // broken transfer, so a short outage never gives up the chosen copy or swaps a season's match.
                var outcome = resolveChosen(app, d)
                var tries = 1
                while (outcome is dev.relay.tv.data.SourcesLookup.ResolveOutcome.TemporaryFailure && tries < DownloadRetry.MAX_TRIES) {
                    AppLog.w("Downloads", "${d.key}: source lookup failed (try $tries of ${DownloadRetry.MAX_TRIES}): ${outcome.reason}")
                    updateNotification(d, "Waiting for the source")
                    if (!pause(DownloadRetry.delayMs(tries - 1)) { still() }) return
                    outcome = resolveChosen(app, d)
                    tries++
                }
                when (outcome) {
                    is dev.relay.tv.data.SourcesLookup.ResolveOutcome.Found -> {
                        urls = listOf(outcome.play.url)
                        headers = outcome.play.headers
                        identity = dev.relay.tv.data.SourceQueries.identity(outcome.source.toSavedSource(chosen.imdbId))
                    }
                    is dev.relay.tv.data.SourcesLookup.ResolveOutcome.TemporaryFailure -> {
                        AppLog.w("Downloads", "${d.key}: source lookup still failing after ${DownloadRetry.MAX_TRIES} tries: ${outcome.reason}")
                        // The pick is kept: resuming tries the same copy again.
                        changeRunning(id) { it.copy(state = Download.FAILED, error = "${outcome.reason} Resume to try again.") }
                        return
                    }
                    is dev.relay.tv.data.SourcesLookup.ResolveOutcome.NotFound -> {
                        if (d.source != null) {
                            AppLog.w("Downloads", "${d.key}: the chosen source is no longer available")
                            changeRunning(id) {
                                it.copy(state = Download.FAILED, error = "This source is no longer available. Choose another source or the provider copy.")
                            }
                            return
                        } else {
                            AppLog.i("Downloads", "${d.key}: no copy matching the season's pick; using the provider's copy")
                            val previous = d
                            // The provider's own container: from the library, else asked of the provider (an older
                            // download kept none, and the library may not be loaded yet after Android closed Relay).
                            // A lookup that may pass is tried again; the chosen file's extension is never saved.
                            val lookup = providerExtWithRetry(app, d) { still() } ?: return
                            extChecked = true
                            val fallback = d.providerFallback(lookup)
                            if (fallback == null) {
                                changeRunning(id) {
                                    it.copy(state = Download.FAILED, error = "Couldn't reach the provider to check this title. Resume to try again.")
                                }
                                return
                            }
                            val (providerExt, savedProviderExt) = fallback
                            if (!still()) return
                            d = changeRunning(id, durable = true) {
                                it.copy(
                                    match = null,
                                    ext = providerExt,
                                    providerExt = savedProviderExt,
                                    file = "",
                                    partialUri = null,
                                    uri = null,
                                    representation = null,
                                    validator = null,
                                    finalizingBytes = 0,
                                    bytes = 0L,
                                    total = 0L,
                                    sourceLabel = "Provider copy (no matching copy)",
                                )
                            } ?: return
                            if (d.match != null || !still()) return
                            DownloadCenter.discardFiles(previous)
                        }
                    }
                }
            }
            // The provider's copy of a download that kept no provider container (an older download, or "Use provider
            // copy" while the library wasn't loaded): look it up before naming the file, creating the partial file or
            // asking for the address, so the request uses the provider's own container. Only a confirmed container
            // is saved. When it is the one the download already has, its file and partial bytes stay and it resumes.
            if (urls.isEmpty() && d.providerExt.isBlank() && !extChecked) {
                val lookup = providerExtWithRetry(app, d) { still() } ?: return
                when (val plan = d.providerCopyPlan(lookup)) {
                    dev.relay.tv.data.ProviderCopyPlan.TryLater -> {
                        changeRunning(id) {
                            it.copy(state = Download.FAILED, error = "Couldn't reach the provider to check this title. Resume to try again.")
                        }
                        return
                    }
                    is dev.relay.tv.data.ProviderCopyPlan.Use -> {
                        val previous = d
                        if (!still()) return
                        d = changeRunning(id, durable = true) {
                            if (plan.keepPartial) {
                                it.copy(providerExt = plan.saveProviderExt)
                            } else {
                                it.copy(
                                    ext = plan.ext, providerExt = plan.saveProviderExt,
                                    file = "", partialUri = null, uri = null, representation = null, validator = null,
                                    finalizingBytes = 0, bytes = 0L, total = 0L,
                                )
                            }
                        } ?: return
                        if (!plan.keepPartial) {
                            AppLog.i("Downloads", "${d.key}: the provider's copy is .${plan.ext}, not .${previous.ext}; starting it afresh")
                            if (previous.partialUri != null) DownloadCenter.discardFiles(previous)
                        }
                    }
                }
            }
            if (urls.isEmpty()) {
                urls = app.api.streamUrls(d.kind, d.streamId, d.ext)
                headers = mapOf("User-Agent" to app.store.settings.userAgent.ifBlank { "RelayTV/1.0" })
            }
            if (urls.isEmpty()) {
                changeRunning(id) { it.copy(state = Download.FAILED, error = "No provider address available") }
                return
            }
        }
        if (!still()) return
        d = changeRunning(id, durable = true) {
            if (it.file.isEmpty()) it.copy(file = DownloadNames.forDownload(it)) else it
        } ?: return
        fun save(sink: TransferSink) = writeDownload(app, transfer, stopFlag, d, urls, headers, identity, sink, ::still)
        if (local != null) save(local) else SmbDownloadSink.use(app.store.smbCredentials, d, create = d.partialUri == null, block = ::save)
    }

    private fun writeDownload(
        app: RelayApp, transfer: DownloadCenter.Transfer, stopFlag: java.util.concurrent.atomic.AtomicBoolean,
        initial: Download, urls: List<String>, headers: Map<String, String>, identity: String?,
        sink: TransferSink, still: () -> Boolean,
    ) {
        if (!still()) return
        var d = initial
        val id = d.localId
        fun disconnected() {
            changeRunning(id) { it.copy(state = Download.PAUSED, error = DownloadPlaces.NOT_CONNECTED) }
        }
        if (sink is SmbDownloadSink && d.finalizingBytes > 0 && d.partialUri == null) throw SmbFailure(SmbError.CONFLICT)
        val partial = d.partialUri ?: sink.createPart(d).also { handle ->
            try {
                val saved = changeRunning(id, durable = true) { it.copy(partialUri = handle) }
                if (saved?.partialUri != handle) {
                    sink.delete(handle)
                    return
                }
                d = saved
            } catch (e: java.util.concurrent.ExecutionException) {
                throw java.io.IOException("Could not record the partial download", e)
            }
        }
        fun complete(bytes: Long) {
            if (!still()) return
            val pending = changeRunning(id, durable = true) { it.copy(finalizingBytes = bytes) } ?: return
            if (pending.state != Download.RUNNING) return
            val moved = if (sink is SmbDownloadSink) {
                sink.finish(partial, bytes, pending.uri) { candidate ->
                    val saved = changeRunning(id, durable = true) { it.copy(uri = candidate) }
                    if (saved?.uri != candidate || !still()) throw SmbFailure(SmbError.CONFLICT)
                }
            } else {
                check(sink is DownloadSink)
                val partLen = sink.lengthOrNull(partial)
                if (partLen != null && partLen != bytes) {
                    changeRunning(id, durable = true) { it.copy(state = Download.FAILED, error = "The partial download changed", finalizingBytes = 0) }
                    return
                }
                if (pending.uri == null) sink.move(partial, pending.file) else null
            }
            if (moved != null) {
                val done = changeRunning(id, durable = true) {
                    it.copy(state = Download.DONE, uri = moved, partialUri = null, bytes = bytes, total = bytes, error = null, finalizingBytes = 0)
                }
                if (done?.done == true) {
                    AppLog.i("Downloads", "Finished ${d.key} (${bytes / 1_000_000} MB)")
                }
                return
            }
            check(sink is DownloadSink) // Only local storage providers may need a copy.
            val free = sink.freeBytes()
            if (free < bytes + Downloader.SPARE_BYTES) {
                changeRunning(id, durable = true) {
                    it.copy(state = Download.FAILED, error = "Not enough space: needs ${(bytes + Downloader.SPARE_BYTES) / 1_000_000} MB", finalizingBytes = 0)
                }
                return
            }
            val target = pending.uri ?: sink.create(pending.file, partial = false).also { handle ->
                val saved = changeRunning(id, durable = true) { it.copy(uri = handle) }
                if (saved?.uri != handle) {
                    sink.delete(handle)
                    return
                }
            }
            if (!still()) return
            try {
                val copied = sink.copy(partial, target, still)
                val targetLen = sink.lengthOrNull(target)
                if (copied != bytes || (targetLen != null && targetLen != bytes)) {
                    throw java.io.IOException("Downloaded file size changed during copy")
                }
            } catch (e: java.io.IOException) {
                if (!still()) return
                if (!sink.present()) disconnected()
                else {
                    val keepFinalizing = sink.lengthOrNull(partial) == bytes
                    changeRunning(id, durable = true) {
                        it.copy(state = Download.FAILED, error = "Could not save the file", finalizingBytes = if (keepFinalizing) bytes else 0)
                    }
                }
                return
            }
            if (!still()) return
            val done = changeRunning(id, durable = true) {
                it.copy(state = Download.DONE, bytes = bytes, total = bytes, error = null, finalizingBytes = 0)
            }
            if (done?.done == true) {
                runCatching { sink.delete(partial) }
                DownloadCenter.update(id) { it.copy(partialUri = null) }
                AppLog.i("Downloads", "Finished ${d.key} (${bytes / 1_000_000} MB)")
            }
        }
        if (d.finalizingBytes > 0) {
            complete(d.finalizingBytes)
            return
        }
        val downloader = Downloader(app.http)
        for (url in urls) {
            val urlId = identity ?: Downloader.urlIdentity(url)
            var attempt = 0
            while (attempt < DownloadRetry.MAX_TRIES) {
                if (gateClosed(app) && still()) {
                    var waited = 0
                    while (gateClosed(app) && still() && waited < 15) {
                        updateNotification(d, "Waiting")
                        Thread.sleep(1_000)
                        waited++
                    }
                    if (gateClosed(app)) {
                        stopFlag.set(true)
                        return
                    }
                }
                if (!still()) return
                val outcome = downloader.fetch(
                    url, headers, sink.part(partial), free = sink::freeBytes,
                    stopNow = {
                        transfer.stop ?: if (!still() || gateClosed(app)) Downloader.Stop.PAUSE else null
                    },
                    representation = d.representation, validator = d.validator, expectedTotal = d.total,
                    identity = urlId,
                    onCall = transfer::attach,
                    onResponse = { validator, total ->
                        d = changeRunning(id, durable = true) {
                            it.copy(representation = urlId, validator = validator, total = total)
                        } ?: d
                    },
                    checkpoint = if (sink is SmbDownloadSink) { have, total ->
                        d = changeRunning(id, durable = true) { it.copy(bytes = have, total = total) } ?: d
                    } else null,
                    progress = { have, total ->
                        d = DownloadCenter.update(id, force = false) { it.copy(bytes = have, total = total) } ?: d
                        updateNotification(d, null)
                    },
                )
                if (!still()) return
                when (outcome) {
                    is Downloader.Outcome.Done -> {
                        complete(outcome.bytes)
                        return
                    }
                    is Downloader.Outcome.Stopped -> continue
                    is Downloader.Outcome.Empty, is Downloader.Outcome.Refused -> break
                    is Downloader.Outcome.NoSpace -> {
                        changeRunning(id) {
                            it.copy(state = Download.FAILED, error = "Not enough space: needs ${outcome.needed / 1_000_000} MB")
                        }
                        return
                    }
                    is Downloader.Outcome.Interrupted -> {
                        if (!sink.present()) {
                            disconnected()
                            return
                        }
                        if (++attempt < DownloadRetry.MAX_TRIES) {
                            updateNotification(d, "Retrying download")
                            Thread.sleep(DownloadRetry.delayMs(attempt - 1))
                        }
                    }
                }
            }
        }
        val who = if (identity != null) "The source" else "The provider"
        changeRunning(id) { it.copy(state = Download.FAILED, error = "$who could not finish the download") }
    }

    /** Sleeps [ms] in short steps; false as soon as [going] says the download stopped. */
    private fun pause(ms: Long, going: () -> Boolean): Boolean {
        var left = ms
        while (left > 0) {
            if (!going()) return false
            Thread.sleep(minOf(left, 500L))
            left -= 500L
        }
        return going()
    }

    /** [ProviderExtLookups.forDownload] with this app's library and provider. Runs on the worker thread. */
    private fun providerExtLookup(app: RelayApp, d: Download): ProviderExtLookup = kotlinx.coroutines.runBlocking {
        dev.relay.tv.data.ProviderExtLookups.forDownload(
            d,
            libraryMovieExt = { id -> app.catalog.movieById[id]?.ext },
            cachedEpisodes = { sid -> app.suggestions.episodesOf(sid) },
            vodInfo = { id -> app.api.vodInfo(id) },
            seriesEpisodes = { sid -> app.api.seriesInfo(sid).seasons.values.flatten() },
        )
    }

    /**
     * [providerExtLookup], with a lookup that may pass tried again on [DownloadRetry]'s backoff. Null when the download
     * stopped meanwhile ([going] turned false); otherwise the last answer, which may still be temporary.
     */
    private fun providerExtWithRetry(app: RelayApp, d: Download, going: () -> Boolean): ProviderExtLookup? {
        var lookup = providerExtLookup(app, d)
        var tries = 1
        while (lookup is ProviderExtLookup.Temporary && tries < DownloadRetry.MAX_TRIES) {
            AppLog.w("Downloads", "${d.key}: couldn't check the provider's container (try $tries): ${lookup.reason}")
            if (!pause(DownloadRetry.delayMs(tries - 1), going)) return null
            lookup = providerExtLookup(app, d)
            tries++
        }
        return d.afterMetadataRetries(lookup)
    }

    /** The chosen copy's current link and headers, or why it failed. Runs on the worker thread. */
    private fun resolveChosen(app: RelayApp, d: Download): dev.relay.tv.data.SourcesLookup.ResolveOutcome = try {
        kotlinx.coroutines.runBlocking {
            kotlinx.coroutines.withTimeoutOrNull(45_000) {
                val tv = d.kind == "episode"
                val series = d.seriesId?.let { app.catalog.seriesById[it] }
                val movie = if (!tv) d.streamId.toIntOrNull()?.let { app.catalog.movieById[it] } else null
                val saved = d.source ?: d.match
                    ?: return@withTimeoutOrNull dev.relay.tv.data.SourcesLookup.ResolveOutcome.NotFound("No source saved.")
                val query = dev.relay.tv.data.SourceQueries.forTitle(
                    app, tv,
                    title = series?.name ?: movie?.name ?: d.title,
                    year = series?.year ?: movie?.year ?: d.year,
                    tmdbId = series?.tmdbId ?: movie?.tmdbId,
                    season = d.season, episode = d.episode,
                    knownImdbId = saved.imdbId,
                )
                val s = app.store.settings
                if (d.source != null) {
                    app.sourcesLookup.resolveSavedSourceOutcome(saved, query, s.torboxKey, s.addonUrls, s.disabledAddonIds)
                } else {
                    app.sourcesLookup.resolveBingeNextOutcome(saved, query, s.torboxKey, s.addonUrls, s.disabledAddonIds)
                }
            } ?: dev.relay.tv.data.SourcesLookup.ResolveOutcome.TemporaryFailure("Timed out looking up source.")
        }
    } catch (ce: kotlinx.coroutines.CancellationException) {
        throw ce
    } catch (e: Exception) {
        AppLog.w("Downloads", "${d.key}: looking up the chosen source failed", e)
        dev.relay.tv.data.SourcesLookup.ResolveOutcome.TemporaryFailure(e.message ?: "Could not reach source right now.")
    }

    private fun gateClosed(app: RelayApp) = DownloadGate.closed(app.store.settings, DownloadCenter.metered(applicationContext))

    private val throttle = dev.relay.tv.data.NotificationThrottle()

    private fun updateNotification(d: Download, note: String?) {
        val pct = (d.fraction * 100).toInt()
        if (!throttle.shouldShow(pct, note, android.os.SystemClock.elapsedRealtime())) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTE_ID, build(d.title + (d.subtitle?.let { " · $it" } ?: ""), pct, note))
    }

    private fun startForegroundNow(text: String, pct: Int) {
        val n = build("Downloads", pct, text)
        if (Build.VERSION.SDK_INT >= 29) ServiceCompat.startForeground(this, NOTE_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(NOTE_ID, n)
    }

    private fun build(title: String, pct: Int, note: String?): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW))
        }
        val open = android.app.PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(note ?: "$pct%")
            .setProgress(100, pct, pct == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .build()
    }

    companion object {
        private const val CHANNEL = "downloads"
        private const val NOTE_ID = 4101

        fun start(ctx: Context) {
            try {
                ContextCompat.startForegroundService(ctx, Intent(ctx, DownloadService::class.java))
            } catch (e: Exception) {
                // Android may refuse a background start; the queue keeps its place and starts next time Relay is opened.
                AppLog.w("Downloads", "Could not start the download service: ${e.javaClass.simpleName}")
            }
        }
    }
}
