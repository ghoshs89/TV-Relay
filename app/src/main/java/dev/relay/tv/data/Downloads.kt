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
    val localId: String = "",
    val accountId: String = "",
    val partialUri: String? = null,
    val finalizingBytes: Long = 0,
    val representation: String? = null,
    val validator: String? = null,
    /** A copy chosen in Sources: fetched from it (its link found again each start) instead of the provider. */
    val source: SavedSource? = null,
    /** A season download: this episode's copy is the one matching the first episode's pick (same add-on and release). */
    val match: SavedSource? = null,
    /** Where the file comes from, for the Downloads list ("Torrentio RD · 4K DV"); null for the provider's copy. */
    val sourceLabel: String? = null,
    /** Original IPTV provider container extension (e.g. "mp4"), kept when an external source overrides [ext]. */
    val providerExt: String = "",
) {
    fun effectiveProviderExt(): String = providerExt.ifBlank { ext }

    /**
     * The provider's container to ask for when falling back from a chosen copy: [providerExt], else what the
     * library says ([fromLibrary]), and only as a last resort [ext] (a copy saved before [providerExt] existed
     * carries the chosen file's extension there, which a strict server answers with 404).
     */
    fun providerExtOr(fromLibrary: String?): String =
        providerExt.ifBlank { fromLibrary?.trim()?.trimStart('.')?.takeIf { it.isNotEmpty() } ?: ext }

    /** Only after exhausting metadata retries. A chosen copy may have a completely different container. */
    fun afterMetadataRetries(lookup: ProviderExtLookup): ProviderExtLookup =
        if (lookup is ProviderExtLookup.Temporary && providerExt.isBlank() && source == null && match == null && ext.isNotBlank())
            ProviderExtLookup.Unknown else lookup

    /**
     * Falling back from a chosen copy to the provider's: the container to ask the provider for, and the one to save
     * as [providerExt]. Null while the lookup failed in a way that may pass (try again later). Only a container the
     * library or the provider confirmed is ever saved; when the provider simply doesn't say, the request uses [ext]
     * but nothing is saved, so a later lookup can still correct it.
     */
    fun providerCopyPlan(lookup: ProviderExtLookup): ProviderCopyPlan {
        val (askExt, save) = providerFallback(lookup) ?: return ProviderCopyPlan.TryLater
        return ProviderCopyPlan.Use(askExt, save, keepPartial = askExt.equals(ext, ignoreCase = true))
    }

    fun providerFallback(lookup: ProviderExtLookup): Pair<String, String>? {
        if (providerExt.isNotBlank()) return providerExt to providerExt
        return when (lookup) {
            is ProviderExtLookup.Known -> lookup.ext.trim().trimStart('.').takeIf { it.isNotEmpty() }?.let { it to it } ?: (ext to "")
            ProviderExtLookup.Unknown -> ext to ""
            is ProviderExtLookup.Temporary -> null
        }
    }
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
    private val bad = Regex("""[\\/:*?"<>|\p{Cc}]""")

    private val whitespace = Regex("""[\s\p{Z}]+""")

    /** A name safe on every file system Android might put the folder on. */
    fun clean(s: String): String = s.replace(bad, " ").replace(whitespace, " ")
        .take(80).trim { it <= ' ' || it == '.' }.ifBlank { "Untitled" }

    fun extension(ext: String): String = ext.lowercase().filter { it in 'a'..'z' || it in '0'..'9' }
        .take(12).takeUnless { it.isBlank() || it == "part" } ?: "mp4"

    /** A chosen copy's container, from its file name ("….2160p.DV.mkv" → "mkv"); [fallback] when it doesn't say. */
    fun extensionOf(fileName: String?, fallback: String): String {
        val e = fileName?.substringAfterLast('.', "")?.lowercase()?.takeIf { it.length in 2..4 }
        return if (e != null && e in VIDEO_EXTENSIONS) e else fallback
    }

    private val VIDEO_EXTENSIONS = setOf("mkv", "mp4", "m4v", "avi", "ts", "webm", "mov")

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
    val isSmb get() = DownloadDestination.smb(path) != null
    val isFolderPick: Boolean get() = path.startsWith("content:")
}

/** Which places a TV or a phone may save downloads to. Pure, so it can be tested. */
object DownloadPlaces {
    /** A TV saves only to external storage (a USB drive, an SD card, or a network folder); a phone may also use its own. */
    fun allowed(isTv: Boolean, places: List<DownloadPlace>): List<DownloadPlace> =
        if (isTv) places.filter { it.removable || it.isFolderPick || it.isSmb } else places

    /** Display only. A missing explicit destination must never silently redirect to another drive. */
    fun pick(allowed: List<DownloadPlace>, setting: String): DownloadPlace? =
        if (setting.isEmpty()) allowed.firstOrNull { !it.isSmb } else allowed.firstOrNull { it.path == setting ||
            (!it.isFolderPick && !it.isSmb && setting.startsWith(it.path + "/")) }

    const val SMB_OFFLINE = "Network folder offline. Reconnect and resume."
    fun waiting(error: String?) = error == SMB_OFFLINE || error == NOT_CONNECTED || error == NO_DRIVE
    const val NO_DRIVE = "Connect a USB drive or select a validated network folder."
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
        fetch(url, headers, LocalPart(part), free, stopNow, progress = progress)

    fun fetch(
        url: String,
        headers: Map<String, String>,
        part: PartFile,
        free: () -> Long,
        stopNow: () -> Stop?,
        representation: String? = null,
        validator: String? = null,
        expectedTotal: Long = 0,
        /** What [representation] is compared with: the URL's hash, or a chosen copy's own name when its link renews. */
        identity: String = urlIdentity(url),
        onCall: (okhttp3.Call?) -> Unit = {},
        onResponse: (String?, Long) -> Unit = { _, _ -> },
        checkpoint: ((Long, Long) -> Unit)? = null,
        progress: (Long, Long) -> Unit,
    ): Outcome {
        var have = 0L
        val urlId = identity
        try {
            have = part.length()
            val canResume = have > 0 && representation == urlId && (validator != null || expectedTotal > 0)
            val req = Request.Builder().url(url).apply {
                headers.forEach { (k, v) -> header(k, v) }
                header("Accept-Encoding", "identity")
                if (canResume) {
                    header("Range", "bytes=$have-")
                    if (validator != null) header("If-Range", validator)
                }
            }.build()
            val call = http.newCall(req)
            onCall(call)
            call.execute().use { resp ->
                val tag = resp.header("ETag")?.takeIf { it.startsWith('"') && it.endsWith('"') && it.length <= 256 }
                    ?: resp.header("Last-Modified")?.trim()?.takeIf { it.isNotEmpty() && it.length <= 128 }
                val total = when (resp.code) {
                    206 -> {
                        val range = CONTENT_RANGE.matchEntire(resp.header("Content-Range").orEmpty())
                        val start = range?.groupValues?.get(1)?.toLongOrNull()
                        val end = range?.groupValues?.get(2)?.toLongOrNull()
                        val size = range?.groupValues?.get(3)?.toLongOrNull()
                        val responseLength = resp.body?.contentLength() ?: -1
                        if (!canResume || start != have || size == null || size <= have || end != size - 1 ||
                            (expectedTotal > 0 && size != expectedTotal) || (tag != null && validator != null && tag != validator) ||
                            (responseLength >= 0 && responseLength != size - have)
                        ) {
                            if (have > 0) part.delete()
                            return Outcome.Interrupted(0, 0, "Invalid resume range")
                        }
                        size
                    }
                    200 -> {
                        if (have > 0) {
                            part.delete()
                            have = 0
                        }
                        (resp.body?.contentLength() ?: -1L).coerceAtLeast(0L)
                    }
                    416 -> {
                        if (have > 0) part.delete()
                        return Outcome.Interrupted(0, 0, "The file changed on the server")
                    }
                    else -> return Outcome.Refused(resp.code)
                }
                onResponse(if (resp.code == 206) (validator ?: tag) else tag, total)
                val body = resp.body ?: return Outcome.Interrupted(have, total, "empty answer")
                if (total > 0) {
                    val needed = total - have
                    val available = free()
                    if (available < needed + SPARE_BYTES) return Outcome.NoSpace(needed + SPARE_BYTES, available)
                }
                var written = have
                var lastReport = 0L
                var lastFlush = System.nanoTime()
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
                                if (checkpoint != null && now - lastFlush >= 5_000_000_000L) {
                                    out.flush()
                                    checkpoint(written, total)
                                    lastFlush = now
                                }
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
                return if (total > 0 && written != total) Outcome.Interrupted(written, total, "Unexpected file size") else Outcome.Done(written)
            }
        } catch (e: dev.relay.tv.data.smb.SmbFailure) {
            // The HTTP connection may be healthy. Never retry a broken disk session as a provider failure.
            throw e
        } catch (e: IOException) {
            val bytes = runCatching { part.length() }.getOrDefault(have)
            return stopNow()?.let { Outcome.Stopped(it, bytes, 0) }
                ?: Outcome.Interrupted(bytes, 0, e.javaClass.simpleName)
        } finally {
            onCall(null)
        }
    }

    companion object {
        /** Kept free on the drive after a download so the TV doesn't run out of room for itself. */
        private val CONTENT_RANGE = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)")

        fun urlIdentity(url: String): String =
            java.security.MessageDigest.getInstance("SHA-256").digest(url.encodeToByteArray())
                .joinToString("") { "%02x".format(java.util.Locale.ROOT, it) }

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
/** What the library or the provider says about a title's own container (see [Download.providerFallback]). */
sealed interface ProviderExtLookup {
    data class Known(val ext: String) : ProviderExtLookup
    /** The provider answered but names no container. */
    data object Unknown : ProviderExtLookup
    /** The provider couldn't be asked just now (no network, a timeout, a paused request). */
    data class Temporary(val reason: String) : ProviderExtLookup
}

/**
 * What to do about the provider's container before a provider-copy download starts (see [Download.providerCopyPlan]).
 */
sealed interface ProviderCopyPlan {
    /**
     * Ask the provider for [ext] and save [saveProviderExt] (blank when nothing was confirmed). [keepPartial]: the
     * container is the one the download already has, so its file and partial bytes stay and it resumes; otherwise it
     * starts again under the new name.
     */
    data class Use(val ext: String, val saveProviderExt: String, val keepPartial: Boolean) : ProviderCopyPlan

    /** The provider couldn't be asked just now: try again later rather than guess. */
    data object TryLater : ProviderCopyPlan
}

/** Looks up a title's own container on the provider, for a download that kept none ([Download.providerExt] blank). */
object ProviderExtLookups {
    /**
     * The library first ([libraryMovieExt] for a film, [cachedEpisodes] for an episode), then the provider itself
     * ([vodInfo] or [seriesEpisodes]). A request that fails or takes longer than [timeoutMs] is
     * [ProviderExtLookup.Temporary]; an answer that names no container is [ProviderExtLookup.Unknown].
     */
    suspend fun forDownload(
        d: Download,
        libraryMovieExt: (Int) -> String?,
        cachedEpisodes: (Int) -> List<Episode>?,
        vodInfo: suspend (Int) -> MovieInfo,
        seriesEpisodes: suspend (Int) -> List<Episode>,
        timeoutMs: Long = 10_000,
    ): ProviderExtLookup {
        if (d.providerExt.isNotBlank()) return ProviderExtLookup.Known(d.providerExt)
        suspend fun <T> ask(what: String, block: suspend () -> T): Result<T> = try {
            kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { Result.success(block()) }
                ?: Result.failure(java.io.IOException("$what timed out"))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        fun known(ext: String?) = ext?.trim()?.trimStart('.')?.takeIf { it.isNotEmpty() }
        if (d.kind != "episode") {
            val vodId = d.streamId.toIntOrNull() ?: return ProviderExtLookup.Unknown
            known(libraryMovieExt(vodId))?.let { return ProviderExtLookup.Known(it) }
            return ask("Film details") { vodInfo(vodId) }.fold(
                onSuccess = { info -> known(info.ext)?.let { ProviderExtLookup.Known(it) } ?: ProviderExtLookup.Unknown },
                onFailure = { ProviderExtLookup.Temporary(it.message ?: "Couldn't reach the provider") },
            )
        }
        val sid = d.seriesId ?: return ProviderExtLookup.Unknown
        known(cachedEpisodes(sid)?.firstOrNull { it.id == d.streamId }?.ext)?.let { return ProviderExtLookup.Known(it) }
        return ask("Episode list") { seriesEpisodes(sid) }.fold(
            onSuccess = { eps -> known(eps.firstOrNull { it.id == d.streamId }?.ext)?.let { ProviderExtLookup.Known(it) } ?: ProviderExtLookup.Unknown },
            onFailure = { ProviderExtLookup.Temporary(it.message ?: "Couldn't reach the provider") },
        )
    }
}

object DownloadRetry {
    const val MAX_TRIES = 5
    fun delayMs(attempt: Int): Long = minOf(30_000L, 2_000L shl attempt.coerceIn(0, 4))
}
