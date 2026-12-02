package dev.relay.tv.data

import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** One film or episode saved on this device for watching later. Per device: never synced, never backed up. */
@Serializable
data class Download(
    /** The history key: "movie:12" or "ep:345". Also this download's identity. */
    val key: String,
    /** "movie" or "episode". */
    val kind: String,
    val title: String,
    val subtitle: String? = null,
    val image: String? = null,
    val streamId: String,
    val ext: String,
    val seriesId: Int? = null,
    val season: Int? = null,
    val episode: Int? = null,
    /** The title's year, for the file name. */
    val year: String? = null,
    /** QUEUED, RUNNING, PAUSED, DONE or FAILED. */
    val state: String = QUEUED,
    val bytes: Long = 0L,
    val total: Long = 0L,
    /** Folder the file is in, fixed when the download starts so changing the setting later moves nothing. */
    val dir: String = "",
    /** File name inside [dir]; the unfinished file is the same name plus ".part". */
    val file: String = "",
    val error: String? = null,
    val addedAt: Long = 0L,
    /** For a download kept in a folder chosen with Android's folder picker: the finished file's document address. */
    val uri: String? = null,
) {
    val done: Boolean get() = state == DONE
    val active: Boolean get() = state == QUEUED || state == RUNNING
    val fraction: Float get() = if (total > 0) (bytes.toFloat() / total).coerceIn(0f, 1f) else 0f

    companion object {
        const val QUEUED = "QUEUED"
        const val RUNNING = "RUNNING"
        const val PAUSED = "PAUSED"
        const val DONE = "DONE"
        const val FAILED = "FAILED"
    }
}

/** Where downloads are written and what the files are called. Pure, so it can be tested. */
object DownloadNames {
    private val bad = Regex("""[\\/:*?"<>|\u0000-\u001F]""")

    /** A name safe on every file system Android might put the folder on. */
    fun clean(s: String): String = s.replace(bad, " ").replace(Regex("\\s+"), " ").trim().trim('.').take(80).ifBlank { "Untitled" }

    fun extension(ext: String): String = ext.trim().trimStart('.').lowercase().filter { it.isLetterOrDigit() }.ifBlank { "mp4" }

    /** `Relay/Movies/Title (Year).ext` */
    fun movie(title: String, year: String?, ext: String): String {
        val y = year?.take(4)?.takeIf { it.length == 4 && it.all(Char::isDigit) }
        return "Relay/Movies/" + clean(title) + (if (y != null) " ($y)" else "") + "." + extension(ext)
    }

    /** `Relay/Series/Show/Season 01/S01E02 Title.ext` */
    fun episode(show: String, season: Int, episode: Int, title: String, ext: String): String =
        "Relay/Series/" + clean(show) + String.format(java.util.Locale.US, "/Season %02d/S%02dE%02d ", season, season, episode) + clean(title) + "." + extension(ext)

    /**
     * [name] as it is, unless another download already has it: then the library's own number goes before the
     * extension, so two copies of the same film (same title and year, different entries) keep a file each.
     */
    fun unique(name: String, streamId: String, taken: Set<String>): String {
        if (name !in taken) return name
        val dot = name.lastIndexOf('.')
        val suffix = " [" + streamId.filter { it.isLetterOrDigit() }.ifBlank { "copy" } + "]"
        val candidate = if (dot > name.lastIndexOf('/')) name.substring(0, dot) + suffix + name.substring(dot) else name + suffix
        if (candidate !in taken) return candidate
        var n = 2
        while (true) {
            val next = if (dot > name.lastIndexOf('/')) name.substring(0, dot) + suffix + " $n" + name.substring(dot) else "$name$suffix $n"
            if (next !in taken) return next
            n++
        }
    }

    fun forDownload(d: Download): String = when {
        d.kind == "episode" && d.season != null && d.episode != null ->
            episode(d.title, d.season, d.episode, d.subtitle?.substringAfterLast("· ")?.ifBlank { null } ?: "Episode ${d.episode}", d.ext)
        else -> movie(d.title, d.year, d.ext)
    }
}

/**
 * What a place for downloads is, as the Settings choices. [path] is what is saved as the setting: a drive's folder,
 * or (for a folder picked with Android's picker) its address, starting with `content:`. [freeBytes] is -1 when unknown.
 */
data class DownloadPlace(val path: String, val label: String, val freeBytes: Long, val removable: Boolean = false) {
    val isFolderPick: Boolean get() = path.startsWith("content:")
}

/** Which places a TV or a phone may save downloads to. Pure, so it can be tested. */
object DownloadPlaces {
    /** A TV saves only to external storage (a USB drive, an SD card, or a network folder); a phone may also use its own. */
    fun allowed(isTv: Boolean, places: List<DownloadPlace>): List<DownloadPlace> =
        if (isTv) places.filter { it.removable || it.isFolderPick } else places

    /** The place the setting names if it is allowed, else the first allowed one; null when there is none. */
    fun pick(allowed: List<DownloadPlace>, setting: String): DownloadPlace? =
        allowed.firstOrNull { it.path == setting } ?: allowed.firstOrNull { !it.isFolderPick } ?: allowed.firstOrNull()

    const val NO_DRIVE = "Connect a USB drive or choose a network folder in Settings → Library & guide → Downloads."
    const val NOT_CONNECTED = "Drive not connected"
}

/** A file being written in pieces: a local file, or a document in a folder chosen with Android's picker. */
interface PartFile {
    fun length(): Long
    fun delete()
    /** Adds to what is there already (nothing when it was just deleted). */
    fun append(): java.io.OutputStream
}

class LocalPart(private val file: File) : PartFile {
    override fun length(): Long = if (file.exists()) file.length() else 0L
    override fun delete() {
        file.delete()
    }

    override fun append(): java.io.OutputStream {
        file.parentFile?.mkdirs()
        return java.io.FileOutputStream(file, true)
    }
}

/**
 * Fetches one URL into a file, picking up where an earlier try stopped (HTTP Range). Knows nothing
 * about queues or Android; the caller decides when to retry and when to stop.
 */
class Downloader(client: OkHttpClient, private val spaceCheckEvery: Long = SPACE_CHECK_EVERY) {
    private val http = client.newBuilder().callTimeout(0, TimeUnit.MILLISECONDS).readTimeout(30, TimeUnit.SECONDS).build()

    sealed interface Outcome {
        data class Done(val bytes: Long) : Outcome
        /** The caller asked to stop ([Stop.PAUSE] or [Stop.CANCEL]); the part file is kept for a pause. */
        data class Stopped(val why: Stop, val bytes: Long, val total: Long) : Outcome
        data class NoSpace(val needed: Long, val free: Long) : Outcome
        /** A broken connection or a short answer: worth trying again. */
        data class Interrupted(val bytes: Long, val total: Long, val reason: String) : Outcome
        /** The server said no (404, 403 ...): another address may work, this one will not. */
        data class Refused(val code: Int) : Outcome
        /** The server answered with nothing at all: not a file worth keeping. */
        data object Empty : Outcome
    }

    enum class Stop { PAUSE, CANCEL }

    /**
     * Writes [url] to [part], resuming from its current length. [free] says how many bytes the drive has
     * (asked once the size is known); [stopNow] is asked often and returns null to carry on; [progress]
     * gets the bytes written and the total (0 when unknown) at most a few times a second.
     */
    fun fetch(url: String, headers: Map<String, String>, part: File, free: () -> Long, stopNow: () -> Stop?, progress: (Long, Long) -> Unit): Outcome =
        fetch(url, headers, LocalPart(part), free, stopNow, progress)

    fun fetch(
        url: String,
        headers: Map<String, String>,
        part: PartFile,
        free: () -> Long,
        stopNow: () -> Stop?,
        progress: (Long, Long) -> Unit,
    ): Outcome {
        var have = part.length()
        val req = Request.Builder().url(url).apply {
            headers.forEach { (k, v) -> header(k, v) }
            if (have > 0) header("Range", "bytes=$have-")
        }.build()
        try {
            http.newCall(req).execute().use { resp ->
                var total: Long
                when (resp.code) {
                    206 -> {
                        total = resp.header("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: 0L
                        if (total == 0L) total = (resp.body?.contentLength() ?: -1L).takeIf { it > 0 }?.plus(have) ?: 0L
                    }
                    200 -> {
                        // The server ignored the range: start again rather than glue the file to itself.
                        if (have > 0) {
                            part.delete()
                            have = 0
                        }
                        total = (resp.body?.contentLength() ?: -1L).coerceAtLeast(0L)
                    }
                    416 -> {
                        val size = resp.header("Content-Range")?.substringAfter('/')?.toLongOrNull()
                        if (size != null && size == have) return Outcome.Done(have)
                        part.delete()
                        return Outcome.Interrupted(0, 0, "the file changed on the server")
                    }
                    else -> return Outcome.Refused(resp.code)
                }
                val body = resp.body ?: return Outcome.Interrupted(have, total, "empty answer")
                if (total > 0) {
                    val needed = total - have
                    val available = free()
                    if (available < needed + SPARE_BYTES) return Outcome.NoSpace(needed + SPARE_BYTES, available)
                }
                var written = have
                var lastReport = 0L
                var lastSpaceCheck = have
                part.append().buffered(64 * 1024).use { out ->
                    val buf = ByteArray(64 * 1024)
                    body.byteStream().use { input ->
                        while (true) {
                            stopNow()?.let { return Outcome.Stopped(it, written, total) }
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            written += n
                            // No size from the server (a chunked answer): look at the drive every so often instead,
                            // so a long stream can't fill it.
                            if (total <= 0 && written - lastSpaceCheck >= spaceCheckEvery) {
                                lastSpaceCheck = written
                                val available = free()
                                if (available < SPARE_BYTES) return Outcome.NoSpace(SPARE_BYTES, available)
                            }
                            val now = System.nanoTime()
                            if (now - lastReport > 400_000_000L) {
                                lastReport = now
                                progress(written, total)
                            }
                        }
                    }
                }
                progress(written, total)
                if (written == 0L) {
                    part.delete()
                    return Outcome.Empty
                }
                return if (total > 0 && written < total) Outcome.Interrupted(written, total, "the connection ended early") else Outcome.Done(written)
            }
        } catch (e: IOException) {
            return Outcome.Interrupted(part.length(), 0, e.javaClass.simpleName)
        }
    }

    companion object {
        /** Kept free on the drive after a download so the TV doesn't run out of room for itself. */
        const val SPARE_BYTES = 100L * 1024 * 1024

        /** How much is written between looks at the drive when the server gave no size. */
        const val SPACE_CHECK_EVERY = 32L * 1024 * 1024
    }
}

/**
 * Decides when the download notification is rebuilt: when the percentage changed and a second has passed, or when its
 * words changed. Rebuilding it every 0.4 s made the TV do work nobody could see.
 */
class NotificationThrottle(private val minGapMs: Long = 1_000L) {
    private var lastPct = -1
    private var lastNote: String? = null
    private var lastAt = Long.MIN_VALUE / 2

    fun shouldShow(pct: Int, note: String?, nowMs: Long): Boolean {
        val changed = note != lastNote || (pct != lastPct && nowMs - lastAt >= minGapMs)
        if (!changed) return false
        lastPct = pct
        lastNote = note
        lastAt = nowMs
        return true
    }
}

/** The order and timing of tries after a broken connection: 2, 4, 8, 16, 30 seconds. */
object DownloadRetry {
    const val MAX_TRIES = 5
    fun delayMs(attempt: Int): Long = minOf(30_000L, 2_000L shl attempt.coerceIn(0, 4))
}
