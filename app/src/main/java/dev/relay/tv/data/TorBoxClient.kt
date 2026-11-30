package dev.relay.tv.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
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
        /** `ACTIVE_LIMIT`, `DOWNLOAD_TOO_LARGE` and other refusals, with TorBox's own words. */
        data class Refused(val code: String?, val detail: String) : Failure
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
    data class MyDownload(val id: Long, val name: String, val cached: Boolean, val files: List<TbFile>)
    data class DeviceStart(val deviceCode: String, val code: String, val verificationUrl: String, val friendlyUrl: String?, val intervalSec: Int, val expiresInSec: Int)

    // ---------- Calls ----------

    suspend fun account(key: String): Result<Account> = call(key, get("user/me")) { d -> Account(d.at("plan").int() ?: 0) }

    /**
     * Which of [hashes] TorBox has cached, with the files inside each (`POST /torrents/checkcached`,
     * `list_files=true`). Hashes are lower case; a hash missing from the answer isn't cached.
     */
    suspend fun checkCached(key: String, hashes: List<String>): Result<Map<String, CachedTorrent>> {
        if (hashes.isEmpty()) return Result.Ok(emptyMap())
        val out = HashMap<String, CachedTorrent>()
        for (chunk in hashes.distinct().chunked(200)) {
            val body = Jsons.json.encodeToString(JsonObject.serializer(), JsonObject(mapOf("hashes" to JsonArray(chunk.map { JsonPrimitive(it) }))))
            val url = url("torrents/checkcached").newBuilder().addQueryParameter("format", "object").addQueryParameter("list_files", "true").build()
            val req = Request.Builder().url(url).post(body.toRequestBody(JSON)).build()
            when (val r = call(key, req) { d -> parseCached(d) }) {
                is Result.Ok -> out.putAll(r.value)
                is Result.Err -> return r
            }
        }
        return Result.Ok(out)
    }

    /** Adds a torrent: cached only unless [allowUncached] (which uses the account's hourly quota and a slot). */
    suspend fun add(key: String, infoHash: String, allowUncached: Boolean): Result<Long> {
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("magnet", "magnet:?xt=urn:btih:$infoHash")
            .addFormDataPart("add_only_if_cached", (!allowUncached).toString())
            .build()
        return call(key, Request.Builder().url(url("torrents/createtorrent")).post(form).build()) { d ->
            d.at("torrent_id").long() ?: d.at("queued_id").long() ?: 0L
        }
    }

    suspend fun files(key: String, torrentId: Long): Result<List<TbFile>> {
        val u = url("torrents/mylist").newBuilder().addQueryParameter("id", torrentId.toString()).addQueryParameter("bypass_cache", "true").build()
        return call(key, Request.Builder().url(u).get().build()) { d -> filesOf(d.at("files")) }
    }

    /** A one-time CDN link for a file (valid to start for 3 hours). The request URL holds the key: never logged. */
    suspend fun link(key: String, torrentId: Long, fileId: Long): Result<String> {
        val u = url("torrents/requestdl").newBuilder()
            .addQueryParameter("token", key)
            .addQueryParameter("torrent_id", torrentId.toString())
            .addQueryParameter("file_id", fileId.toString())
            .addQueryParameter("redirect", "false")
            .build()
        return call(null, Request.Builder().url(u).get().build()) { d -> (d as? JsonPrimitive)?.content ?: "" }
    }

    /** The user's own downloads whose name or file names contain every word of [query] (`GET /downloads/search`). */
    suspend fun searchMine(key: String, query: String): Result<List<MyDownload>> {
        val q = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(10).joinToString(" ").take(200)
        if (q.isEmpty()) return Result.Ok(emptyList())
        val u = url("downloads/search").newBuilder()
            .addQueryParameter("query", q).addQueryParameter("type", "torrent").addQueryParameter("files", "true").addQueryParameter("limit", "50")
            .build()
        return call(key, Request.Builder().url(u).get().build()) { d ->
            d.arr().orEmpty().mapNotNull { e ->
                val id = e.at("id").long() ?: return@mapNotNull null
                MyDownload(id, e.at("name").str().orEmpty(), e.at("cached").str() == "true" || e.at("download_state").str() in DONE, filesOf(e.at("files")))
            }
        }
    }

    /** Starts the device sign-in: a 6-digit code to enter at TorBox, valid for about 10 minutes. */
    suspend fun deviceStart(app: String = "Relay"): Result<DeviceStart> {
        val u = url("user/auth/device/start").newBuilder().addQueryParameter("app", app.filter { it.isLetterOrDigit() }).build()
        return call(null, Request.Builder().url(u).get().build()) { d ->
            DeviceStart(
                deviceCode = d.at("device_code").str().orEmpty(), code = d.at("code").str().orEmpty(),
                verificationUrl = d.at("verification_url_complete").str() ?: d.at("verification_url").str().orEmpty(),
                friendlyUrl = d.at("friendly_verification_url").str(),
                intervalSec = (d.at("interval").int() ?: 5).coerceIn(2, 30),
                expiresInSec = (d.at("expires_in").int() ?: 600).coerceIn(60, 900),
            )
        }
    }

    /** Polled until it returns the key (the user approved), or the code expires. Null while still waiting. */
    suspend fun deviceToken(deviceCode: String): Result<String?> {
        val body = Jsons.json.encodeToString(JsonObject.serializer(), JsonObject(mapOf("device_code" to JsonPrimitive(deviceCode))))
        val req = Request.Builder().url(url("user/auth/device/token")).post(body.toRequestBody(JSON)).build()
        return when (val r = call(null, req) { d -> d.at("access_token").str() }) {
            // Not approved yet: TorBox answers with an error until then.
            is Result.Err -> if (r.failure is Failure.Refused || r.failure is Failure.NotCached) Result.Ok(null) else r
            is Result.Ok -> r
        }
    }

    // ---------- Plumbing ----------

    private fun url(path: String): HttpUrl = base.newBuilder().addPathSegments("v1/api/$path").build()

    private fun get(path: String) = Request.Builder().url(url(path)).get().build()

    private suspend fun <T> call(key: String?, req: Request, read: (JsonElement) -> T): Result<T> = withContext(Dispatchers.IO) {
        val r = if (key != null) req.newBuilder().header("Authorization", "Bearer $key").build() else req
        try {
            http.newCall(r).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                val json = runCatching { Jsons.json.parseToJsonElement(text) }.getOrNull()
                val error = json.at("error").str()
                val detail = json.at("detail").str() ?: resp.message
                when {
                    resp.code == 429 -> Result.Err(Failure.RateLimited(resp.header("Retry-After")?.toIntOrNull()?.coerceIn(1, 3600) ?: 60))
                    resp.code == 401 -> Result.Err(Failure.BadKey)
                    error == "DOWNLOAD_NOT_CACHED" -> Result.Err(Failure.NotCached)
                    resp.code == 403 -> Result.Err(Failure.NotAllowed(detail))
                    !resp.isSuccessful || json.at("success").str() == "false" -> Result.Err(Failure.Refused(error, detail.take(200)))
                    else -> Result.Ok(read(json.at("data") ?: JsonObject(emptyMap())))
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
         * The file to play: the add-on's file name when it is there; for an episode, the file whose name says that
         * season and episode; for a film, the largest video. Samples and extras are skipped.
         */
        fun pickFile(files: List<TbFile>, fileName: String?, season: Int?, episode: Int?): TbFile? {
            val videos = files.filter { isVideo(it) && !it.name.contains("sample", ignoreCase = true) }
            if (fileName != null) {
                val base = fileName.substringAfterLast('/')
                videos.firstOrNull { it.name.substringAfterLast('/').equals(base, ignoreCase = true) }?.let { return it }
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
