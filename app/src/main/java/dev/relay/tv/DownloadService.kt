package dev.relay.tv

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
import dev.relay.tv.data.DownloadSinks
import dev.relay.tv.data.DownloadRetry
import dev.relay.tv.data.Downloader
import java.io.File

/**
 * Carries the download queue out one title at a time (providers limit how many connections an account may
 * hold). Runs as a foreground service so Android lets it go on when Relay is not on screen.
 */
class DownloadService : Service() {
    // The worker and the start commands meet here. The worker only gives up once it has looked at the queue again
    // while holding the lock, and a start command either sees the worker still running (which will then see the new
    // item) or sees none and starts one: an item queued at the wrong moment can't be left waiting.
    private val lock = Any()
    private var worker: Thread? = null
    private var lastStartId = 0
    @Volatile private var timedOut = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundNow("Getting ready", 0)
        synchronized(lock) {
            lastStartId = startId
            if (worker?.isAlive != true) {
                timedOut = false
                val t = Thread({ run() }, "relay-downloads").apply { isDaemon = true }
                worker = t
                t.start()
            }
        }
        return START_NOT_STICKY
    }

    /** Android 15 limits how long this kind of service may run in a day: wait in line again and stop. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        AppLog.w("Downloads", "Android's time limit for background downloads was reached; stopping until Relay is opened again")
        timedOut = true
        worker?.interrupt()
        stopSelf()
    }

    override fun onDestroy() {
        timedOut = true
        worker?.interrupt()
        super.onDestroy()
    }

    private fun run() {
        val app = RelayApp.instance
        val me = Thread.currentThread()
        try {
            while (!timedOut) {
                val d = DownloadCenter.next()
                if (d == null) {
                    val done = synchronized(lock) {
                        if (DownloadCenter.next() == null) {
                            if (worker === me) worker = null
                            true
                        } else {
                            false
                        }
                    }
                    if (done) break else continue
                }
                process(app, d)
            }
        } catch (e: InterruptedException) {
            AppLog.d("Downloads", "The download worker was stopped")
        } catch (e: Exception) {
            AppLog.w("Downloads", "The download service stopped on an error", e)
        } finally {
            synchronized(lock) { if (worker === me) worker = null }
            // Only if no newer start command arrived: otherwise a worker started since keeps the service (and its notification).
            val id = synchronized(lock) { lastStartId }
            if (stopSelfResult(id)) stopForeground(STOP_FOREGROUND_REMOVE)
        }
    }

    private fun process(app: RelayApp, first: Download) {
        val ctx = applicationContext
        // Where it goes: the place it already has, else the chosen one. On a TV that is a drive or a network folder only.
        val place = first.dir.ifEmpty { DownloadCenter.target(ctx, app.store.settings.downloadDir) }
        if (place == null) {
            DownloadCenter.update(first.key) { it.copy(state = Download.PAUSED, error = DownloadPlaces.NO_DRIVE) }
            return
        }
        var d = DownloadCenter.update(first.key) {
            val name = it.file.ifEmpty { DownloadNames.unique(DownloadNames.forDownload(it), it.streamId, DownloadCenter.namesTaken(place, it.key)) }
            it.copy(state = Download.RUNNING, dir = place, file = name, error = null)
        } ?: return
        val sink = DownloadSinks.of(ctx, place, d.file)
        if (!sink.present()) {
            // The drive is out; it carries on by itself once it is back (see DownloadCenter.resumeWaiting).
            DownloadCenter.update(d.key) { it.copy(state = Download.PAUSED, error = DownloadPlaces.NOT_CONNECTED) }
            return
        }
        sink.completeSize()?.let { size ->
            DownloadCenter.update(d.key) { it.copy(state = Download.DONE, bytes = size, total = size) }
            return
        }
        val urls = app.api.streamUrls(if (d.kind == "movie") "movie" else "episode", d.streamId, d.ext)
        if (urls.isEmpty()) {
            DownloadCenter.update(d.key) { it.copy(state = Download.FAILED, error = "Not signed in to a provider") }
            return
        }
        val downloader = Downloader(app.http)
        // The same agent the player and the provider API use: some providers turn others away.
        val headers = mapOf("User-Agent" to app.store.settings.userAgent.ifBlank { "RelayTV/1.0" })
        var attempt = 0
        var urlIndex = 0
        var refused = 0
        while (true) {
            // Wait here while someone is watching or the connection is metered; nothing is lost, the part file stays.
            while (gateClosed(app) && still(d.key)) {
                updateNotification(d, "Waiting")
                Thread.sleep(2_000)
            }
            if (!still(d.key) || timedOut) {
                if (timedOut) DownloadCenter.update(d.key) { if (it.state == Download.RUNNING) it.copy(state = Download.QUEUED) else it }
                return
            }
            val url = urls[urlIndex.coerceAtMost(urls.lastIndex)]
            val outcome = downloader.fetch(
                url, headers, sink.part,
                free = { sink.freeBytes().let { f -> if (f < 0) Long.MAX_VALUE else f } },
                stopNow = {
                    when {
                        !still(d.key) -> if (DownloadCenter.get(d.key) == null) Downloader.Stop.CANCEL else Downloader.Stop.PAUSE
                        gateClosed(app) || timedOut -> Downloader.Stop.PAUSE
                        else -> null
                    }
                },
                progress = { have, total ->
                    d = DownloadCenter.update(d.key, force = false) { it.copy(bytes = have, total = if (total > 0) total else it.total) } ?: d
                    updateNotification(d, null)
                },
            )
            when (outcome) {
                is Downloader.Outcome.Done -> {
                    val size = sink.complete()
                    if (size == null) {
                        DownloadCenter.update(d.key) { it.copy(state = Download.FAILED, error = "Could not save the file") }
                        return
                    }
                    val where = sink.uri()
                    DownloadCenter.update(d.key) { it.copy(state = Download.DONE, bytes = size, total = size, error = null, uri = where) }
                    AppLog.i("Downloads", "Finished ${d.key} (${size / 1_000_000} MB)")
                    return
                }
                is Downloader.Outcome.Stopped -> {
                    if (outcome.why == Downloader.Stop.CANCEL) {
                        sink.part.delete()
                        return
                    }
                    // Paused by the viewer: leave it. Held by the gate or the time limit: loop, which waits.
                    if (DownloadCenter.get(d.key)?.state == Download.PAUSED) return
                    if (timedOut) {
                        DownloadCenter.update(d.key) { it.copy(state = Download.QUEUED) }
                        return
                    }
                }
                Downloader.Outcome.Empty -> {
                    if (urlIndex < urls.lastIndex) {
                        urlIndex++
                        attempt = 0
                    } else {
                        DownloadCenter.update(d.key) { it.copy(state = Download.FAILED, error = "The provider sent an empty file") }
                        return
                    }
                }
                is Downloader.Outcome.NoSpace -> {
                    val need = outcome.needed / 1_000_000
                    val have = outcome.free / 1_000_000
                    DownloadCenter.update(d.key) { it.copy(state = Download.FAILED, error = "Not enough space: needs $need MB, has $have MB") }
                    return
                }
                is Downloader.Outcome.Refused -> {
                    refused = outcome.code
                    if (urlIndex < urls.lastIndex) {
                        urlIndex++
                        attempt = 0
                    } else {
                        DownloadCenter.update(d.key) { it.copy(state = Download.FAILED, error = "The provider refused it (HTTP $refused)") }
                        return
                    }
                }
                is Downloader.Outcome.Interrupted -> {
                    // A drive pulled out mid-way looks like a broken write: say so, and wait for it.
                    if (!sink.present()) {
                        DownloadCenter.update(d.key) { it.copy(state = Download.PAUSED, error = DownloadPlaces.NOT_CONNECTED) }
                        return
                    }
                    attempt++
                    if (attempt >= DownloadRetry.MAX_TRIES) {
                        if (urlIndex < urls.lastIndex) {
                            urlIndex++
                            attempt = 0
                        } else {
                            DownloadCenter.update(d.key) { it.copy(state = Download.FAILED, error = "The connection kept breaking (${outcome.reason})") }
                            return
                        }
                    } else {
                        AppLog.d("Downloads", "${d.key}: ${outcome.reason}; trying again in ${DownloadRetry.delayMs(attempt - 1) / 1000} s")
                        Thread.sleep(DownloadRetry.delayMs(attempt - 1))
                    }
                }
            }
        }
    }

    /** True while the download should go on: it is still in the list and the viewer has not paused it. */
    private fun still(key: String): Boolean = DownloadCenter.get(key)?.state == Download.RUNNING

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
