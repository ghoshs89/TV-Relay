package dev.relay.tv.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * TorBox's REST API (https://api-docs.torbox.app, read 30 Nov 2026): the household's key in an
 * `Authorization: Bearer` header, except `requestdl`, which takes it as the `token` query parameter. That URL
 * therefore contains the key: it is used once to get a CDN link and never stored, synced or logged, and Relay never
 * uses TorBox's `redirect=true` permalinks. CDN links are kept in memory for one playback attempt only.
 *
 * Rate limits (per key): 300 requests a minute; adding uncached torrents 60 an hour. A `429` carries `Retry-After`;
 * Relay backs off and tells the viewer, and never retries in a loop.
 */
class TorBoxClient(client: OkHttpClient, private val base: HttpUrl = DEFAULT_BASE) {
    private val http = client.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    // ---------- Results ----------

    sealed interface Failure {
        /** Missing or wrong key (`401 NO_AUTH` / `BAD_TOKEN`). */
        data object BadKey : Failure
        /** The key works but the plan doesn't allow this (`403`). */
        data class NotAllowed(val detail: String) : Failure
        data class RateLimited(val retryAfterSec: Int) : Failure
        /** `404 DOWNLOAD_NOT_CACHED` for a cached-only add. */
        data object NotCached : Failure
        /**
         * `ACTIVE_LIMIT`, `MONTHLY_LIMIT`, `COOLDOWN_LIMIT`, `DAILY_BANDWIDTH_LIMIT_EXCEEDED` (all 429, but not "wait N
         * seconds"), `DOWNLOAD_TOO_LARGE` and other refusals, with TorBox's own words.
         */
        data class Refused(
            val code: String?,
            val detail: String,
            /** The HTTP status TorBox answered with, when it answered; decides whether it may pass by itself. */
            val httpStatus: Int? = null,
        ) : Failure
        data object Unreachable : Failure
    }

    sealed interface Result<out T> {
        data class Ok<T>(val value: T) : Result<T>
        data class Err(val failure: Failure) : Result<Nothing>
    }

    data class Account(val plan: Int) {
        val planName: String get() = when (plan) {
            0 -> "Free"
            1 -> "Essential"
            2 -> "Pro"
            3 -> "Standard"
            else -> "Plan $plan"
        }
        /** TorBox's transcoding stream (`/stream/createstream`) is a Pro feature. */
        val canTranscode: Boolean get() = plan == 2
    }

    data class TbFile(val id: Long, val name: String, val size: Long, val mimetype: String?)
    data class CachedTorrent(val hash: String, val name: String, val size: Long, val files: List<TbFile>)
    data class MyDownload(
        val id: Long,
        val name: String,
        val cached: Boolean,
        val files: List<TbFile>,
        val type: Source.DownloadType = Source.DownloadType.TORRENT,
    )
    data class DeviceStart(val deviceCode: String, val code: String, val verificationUrl: String, val friendlyUrl: String?, val intervalSec: Int, val expiresInSec: Int)

    // ---------- Calls ----------

    suspend fun account(key: String): Result<Account> = call(key, get("user/me")) { d -> Account(d.at("plan").int() ?: 0) }

    /**
     * Which of [hashes] TorBox has cached, with the files inside each (`POST /torrents/checkcached`,
     * `list_files=true`), keyed by the hash asked about (lower case); a hash missing from the result isn't cached.
     *
     * TorBox matches a torrent through its alternative hashes too, but answers under its own canonical hash, so an
     * answer can carry a hash nobody asked about (NuvioDesktop #1145). A one-hash question maps its answer back onto
     * that hash; after a batch, hashes left without an answer are asked about one at a time (up to [RECHECK_MAX])
     * before they count as not cached.
     */
    suspend fun checkCached(key: String, hashes: List<String>): Result<Map<String, CachedTorrent>> {
        val asked = hashes.map { it.lowercase() }.distinct()
        if (asked.isEmpty()) return Result.Ok(emptyMap())
        val out = HashMap<String, CachedTorrent>()
        for (chunk in asked.chunked(200)) {
            val r = checkBatch(key, chunk)
            if (r is Result.Err) return r
            val got = (r as Result.Ok).value
            if (chunk.size == 1) {
                got.values.firstOrNull()?.let { out[chunk[0]] = it }
                continue
            }
            chunk.forEach { h -> got[h]?.let { out[h] = it } }
            val strays = got.keys.any { it !in chunk }
            if (strays) {
                for (h in chunk.filter { it !in out }.take(RECHECK_MAX)) {
                    val one = checkBatch(key, listOf(h))
                    if (one is Result.Ok) one.value.values.firstOrNull()?.let { out[h] = it } else break
                }
            }
        }
        return Result.Ok(out)
    }

    private suspend fun checkBatch(key: String, hashes: List<String>): Result<Map<String, CachedTorrent>> {
        val body = Jsons.json.encodeToString(JsonObject.serializer(), JsonObject(mapOf("hashes" to JsonArray(hashes.map { JsonPrimitive(it) }))))
        val url = url("torrents/checkcached").newBuilder().addQueryParameter("format", "object").addQueryParameter("list_files", "true").build()
        return call(key, Request.Builder().url(url).post(body.toRequestBody(JSON)).build()) { d ->
            if (d is JsonNull) return@call emptyMap()
            require(d is JsonObject || d is JsonArray)
            parseCached(d)
        }
    }

    /** Adds a torrent: cached only unless [allowUncached] (which uses the account's hourly quota and a slot). */
    suspend fun add(key: String, infoHash: String, allowUncached: Boolean): Result<Long> {
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("magnet", "magnet:?xt=urn:btih:$infoHash")
            .addFormDataPart("add_only_if_cached", (!allowUncached).toString())
            .build()
        return call(key, Request.Builder().url(url("torrents/createtorrent")).post(form).build()) { d ->
            val id = d.at("torrent_id").str() ?: d.at("queued_id").str()
            requireNotNull(id?.toLongOrNull()?.takeIf { it > 0 })
        }
    }

    suspend fun files(key: String, torrentId: Long): Result<List<TbFile>> {
        val u = url("torrents/mylist").newBuilder().addQueryParameter("id", torrentId.toString()).addQueryParameter("bypass_cache", "true").build()
        return call(key, Request.Builder().url(u).get().build()) { d ->
            // TorBox reports null until the download is complete.
            require(d is JsonObject || d is JsonNull || (d is JsonArray && d.isEmpty()))
            val files = d.at("files")
            require(files == null || files is JsonNull || files is JsonArray)
            filesOf(files)
        }
    }

    /**
     * A one-time CDN link for a file (to be started within TorBox's window). The request URL holds the key: never
     * logged. Torrents, Usenet and web downloads each have their own `requestdl` (`torrent_id`, `usenet_id`, `web_id`).
     */
    suspend fun link(key: String, id: Long, fileId: Long, type: Source.DownloadType = Source.DownloadType.TORRENT): Result<String> {
        val u = url("${type.api}/requestdl").newBuilder()
            .addQueryParameter("token", key)
            .addQueryParameter(type.idParam, id.toString())
            .addQueryParameter("file_id", fileId.toString())
            .addQueryParameter("redirect", "false")
            .build()
        return call(null, Request.Builder().url(u).get().build()) { d ->
            requireNotNull(d.str()).also { require(it.toHttpUrlOrNull() != null) } }
    }

    /** The user's own downloads whose name or file names contain every word of [query] (`GET /downloads/search`). */
    suspend fun searchMine(key: String, query: String): Result<List<MyDownload>> {
        val q = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(10).joinToString(" ").take(200)
        if (q.isEmpty()) return Result.Ok(emptyList())
        val u = url("downloads/search").newBuilder()
            .addQueryParameter("query", q).addQueryParameter("files", "true").addQueryParameter("limit", "50")
            .build()
        return call(key, Request.Builder().url(u).get().build()) { d ->
            if (d is JsonNull) return@call emptyList()
            requireNotNull(d.arr()).mapNotNull { e ->
                val id = e.at("id").long() ?: return@mapNotNull null
                MyDownload(
                    id, e.at("name").str().orEmpty(),
                    e.at("cached").str() == "true" || e.at("download_state").str() in DONE,
                    filesOf(e.at("files")), Source.DownloadType.of(e.at("download_type").str()),
                )
            }
        }
    }

    /** Starts the device sign-in: a 6-digit code to enter at TorBox, valid for about 10 minutes. */
    suspend fun deviceStart(app: String = "Relay"): Result<DeviceStart> {
        val u = url("user/auth/device/start").newBuilder().addQueryParameter("app", app.filter { it.isLetterOrDigit() }).build()
        return when (val r = call(null, Request.Builder().url(u).get().build()) { d ->
            DeviceStart(
                deviceCode = d.at("device_code").str().orEmpty(), code = d.at("code").str().orEmpty(),
                verificationUrl = d.at("verification_url_complete").str() ?: d.at("verification_url").str().orEmpty(),
                friendlyUrl = d.at("friendly_verification_url").str(),
                intervalSec = (d.at("interval").int() ?: 5).coerceIn(2, 30),
                expiresInSec = (d.at("expires_in").int() ?: 600).coerceIn(60, 900),
            )
        }) {
            is Result.Ok -> if (r.value.deviceCode.isBlank() || r.value.verificationUrl.isBlank()) {
                Result.Err(Failure.Refused("BAD_RESPONSE", "TorBox did not return a sign-in code"))
            } else {
                r
            }
            is Result.Err -> r
        }
    }

    /** Polled until it returns the key (the user approved), or the code expires. Null while still waiting. */
    suspend fun deviceToken(deviceCode: String): Result<String?> {
        val body = Jsons.json.encodeToString(JsonObject.serializer(), JsonObject(mapOf("device_code" to JsonPrimitive(deviceCode))))
        val req = Request.Builder().url(url("user/auth/device/token")).post(body.toRequestBody(JSON)).build()
        return when (val r = call(null, req) { d -> d.at("access_token").str() }) {
            // Not approved yet: 400 DEVICE_CODE_NOT_USED. Expired (404 ITEM_NOT_FOUND) or already used
            // (400 DEVICE_CODE_USED) end the sign-in: polling on would only wait out the clock.
            is Result.Err -> {
                val f = r.failure
                if (f is Failure.Refused && f.code in DEVICE_ENDED) Result.Err(Failure.Refused(f.code, "The code expired. Start again to get a new one."))
                else if (f is Failure.Refused || f is Failure.NotCached) Result.Ok(null)
                else r
            }
            is Result.Ok -> r
        }
    }

    // ---------- Plumbing ----------

    private fun url(path: String): HttpUrl = base.newBuilder().addPathSegments("v1/api/$path").build()

    private fun get(path: String) = Request.Builder().url(url(path)).get().build()

    private suspend fun <T> call(key: String?, req: Request, read: (JsonElement) -> T): Result<T> {
        val first = callOnce(key, req, read)
        // 503 DOWNLOAD_SERVER_OFFLINE: a storage node is briefly away; one retry after a short pause.
        if (first is Result.Err && (first.failure as? Failure.Refused)?.code == "DOWNLOAD_SERVER_OFFLINE") {
            kotlinx.coroutines.delay(1_500)
            return callOnce(key, req, read)
        }
        return first
    }

    private suspend fun <T> callOnce(key: String?, req: Request, read: (JsonElement) -> T): Result<T> = withContext(Dispatchers.IO) {
        val r = if (key != null) req.newBuilder().header("Authorization", "Bearer $key").build() else req
        try {
            http.newCall(r).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                val json = runCatching { Jsons.json.parseToJsonElement(text) }.getOrNull()
                val error = json.at("error").str()
                // A 422 is FastAPI's {"detail": [...]}, not a sentence.
                val detail = (json.at("detail") as? JsonPrimitive)?.content ?: resp.message
                when {
                    // Account limits also come as 429 but aren't "wait a few seconds"; the code says which.
                    resp.code == 429 && error in LIMITS -> Result.Err(Failure.Refused(error, detail.take(200), resp.code))
                    resp.code == 429 -> Result.Err(Failure.RateLimited(resp.header("Retry-After")?.toIntOrNull()?.coerceIn(1, 3600) ?: 60))
                    resp.code == 401 -> Result.Err(Failure.BadKey)
                    // "Not cached" is final only when TorBox answered normally; a timeout or server error that
                    // happens to carry the code stays temporary (it is refused below with its status).
                    error == "DOWNLOAD_NOT_CACHED" && resp.code != 408 && resp.code !in 500..599 -> Result.Err(Failure.NotCached)
                    resp.code == 403 -> Result.Err(Failure.NotAllowed(detail))
                    !resp.isSuccessful || json.at("success").str() == "false" -> Result.Err(Failure.Refused(error ?: "HTTP ${resp.code}", detail.take(200), resp.code))
                    json !is JsonObject -> Result.Err(Failure.Refused("BAD_RESPONSE", "Unexpected non-JSON response", resp.code))
                    else -> try {
                        Result.Ok(read(json.at("data") ?: JsonNull))
                    } catch (_: IllegalArgumentException) {
                        Result.Err(Failure.Refused("BAD_RESPONSE", "Incomplete TorBox response", resp.code))
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Result.Err(Failure.Unreachable)
        }
    }

    companion object {
        val DEFAULT_BASE = "https://api.torbox.app/".toHttpUrl()
        private val JSON = "application/json".toMediaType()
        private val DONE = setOf("completed", "cached", "uploading")
        private val LIMITS = setOf("ACTIVE_LIMIT", "MONTHLY_LIMIT", "COOLDOWN_LIMIT", "DAILY_BANDWIDTH_LIMIT_EXCEEDED")
        private val DEVICE_ENDED = setOf("ITEM_NOT_FOUND", "DEVICE_CODE_USED")
        const val RECHECK_MAX = 10
        private val VIDEO_EXT = Regex("(?i)\\.(mkv|mp4|m4v|avi|ts|m2ts|mov|webm)$")
        private val SXXEYY = Regex("(?i)s(\\d{1,2})[ ._-]?e(\\d{1,3})|(\\d{1,2})x(\\d{2,3})")

        fun filesOf(e: JsonElement?): List<TbFile> = e.arr().orEmpty().mapNotNull { f ->
            val id = f.at("id").long() ?: return@mapNotNull null
            TbFile(id, (f.at("short_name").str() ?: f.at("name").str()).orEmpty(), f.at("size").long() ?: 0L, f.at("mimetype").str())
        }

        fun parseCached(d: JsonElement): Map<String, CachedTorrent> {
            val entries: List<Pair<String?, JsonElement>> = when (d) {
                is JsonObject -> d.entries.map { it.key to it.value }
                is JsonArray -> d.map { null to it }
                else -> emptyList()
            }
            return entries.mapNotNull { (k, v) ->
                val hash = (v.at("hash").str() ?: k)?.lowercase() ?: return@mapNotNull null
                hash to CachedTorrent(hash, v.at("name").str().orEmpty(), v.at("size").long() ?: 0L, filesOf(v.at("files")))
            }.toMap()
        }

        fun isVideo(f: TbFile): Boolean = f.mimetype?.startsWith("video/") == true || VIDEO_EXT.containsMatchIn(f.name)

        /**
         * The file to play: the add-on's file name when it is there; then the file of exactly the add-on's
         * `videoSize`; for an episode, the file whose name says that season and episode (none rather than a guess);
         * for a film, the largest video. Samples and extras are skipped.
         *
         * The add-on's `fileIdx` is never used: it counts files in the torrent's own order, while TorBox lists them
         * alphabetically, so in season packs without SxxEyy names it points at the wrong episode (NuvioMobile #1734).
         */
        fun pickFile(files: List<TbFile>, fileName: String?, season: Int?, episode: Int?, videoSize: Long? = null): TbFile? {
            val videos = files.filter { isVideo(it) && !it.name.contains("sample", ignoreCase = true) }
            if (fileName != null) {
                val base = fileName.substringAfterLast('/')
                videos.firstOrNull { it.name.substringAfterLast('/').equals(base, ignoreCase = true) }?.let { return it }
            }
            if (videoSize != null && videoSize > 0) {
                videos.filter { it.size == videoSize }.singleOrNull()?.let { return it }
            }
            if (season != null && episode != null) {
                return videos.filter { f ->
                    SXXEYY.findAll(f.name).any { m ->
                        val s = (m.groupValues[1].ifEmpty { m.groupValues[3] }).toIntOrNull()
                        val e = (m.groupValues[2].ifEmpty { m.groupValues[4] }).toIntOrNull()
                        s == season && e == episode
                    }
                }.maxByOrNull { it.size }
            }
            return videos.maxByOrNull { it.size }
        }
    }
}
