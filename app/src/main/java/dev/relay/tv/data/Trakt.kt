package dev.relay.tv.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * Trakt.tv (and the apps that keep their data there, such as Watcht): sign-in with a code on the TV,
 * renewing the sign-in, scrobbling, watched history, the watchlist, your lists, recommendations and
 * trending. Network calls never log a token; the answers are parsed by the pure functions in the
 * companion so they can be tested without a device.
 */
class Trakt(http: OkHttpClient, private val base: String = API) {
    private val http = http.newBuilder().callTimeout(20, TimeUnit.SECONDS).build()
    private val jsonType = "application/json".toMediaType()

    /** The code shown on the TV while the viewer approves on trakt.tv/activate. */
    data class DeviceCode(val deviceCode: String, val userCode: String, val verificationUrl: String, val expiresIn: Int, val interval: Int)

    /** A sign-in: Trakt says when it was made and how long it lasts. */
    data class Tokens(val access: String, val refresh: String, val createdAt: Long, val expiresIn: Long)

    sealed interface Poll {
        data object Pending : Poll
        data object SlowDown : Poll
        data object Expired : Poll
        data object Denied : Poll
        data object Invalid : Poll
        data class Done(val tokens: Tokens) : Poll
        data class Failed(val code: Int) : Poll
    }

    sealed interface Renewal {
        data class Ok(val tokens: Tokens) : Renewal
        /** Trakt refused the refresh token (already used by another screen, or revoked). */
        data object Rejected : Renewal
        data object Failed : Renewal
    }

    /** A film or series as Trakt names it; [tmdbId] links it to the library. */
    @Serializable
    data class Item(
        val tv: Boolean,
        val title: String,
        val year: String? = null,
        val tmdbId: String? = null,
        val imdbId: String? = null,
        val traktId: String? = null,
        val certification: String? = null,
        val genres: List<String> = emptyList(),
        val language: String? = null,
    )

    @Serializable
    data class UserList(val id: String, val name: String, val count: Int)

    private fun req(path: String, clientId: String, token: String? = null): Request.Builder =
        Request.Builder().url(base + path)
            .header("trakt-api-version", "2")
            .header("trakt-api-key", clientId)
            .header("Content-Type", "application/json")
            .header("User-Agent", "Relay")
            .apply { if (token != null) header("Authorization", "Bearer $token") }

    private suspend fun call(r: Request): Pair<Int, JsonElement?> = withContext(Dispatchers.IO) {
        try {
            http.newCall(r).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                resp.code to (if (body.isBlank()) null else runCatching { Jsons.json.parseToJsonElement(body) }.getOrNull())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            0 to null
        }
    }

    private fun post(path: String, clientId: String, body: JsonElement, token: String? = null): Request =
        req(path, clientId, token).post(body.toString().toRequestBody(jsonType)).build()

    // ---------- Sign-in ----------

    suspend fun deviceCode(clientId: String): DeviceCode? {
        val (code, j) = call(post("/oauth/device/code", clientId, buildJsonObject { put("client_id", clientId) }))
        return if (code == 200) parseDeviceCode(j) else null
    }

    /** Asks Trakt for a device code to tell whether an app ID is right: ok, refused, or not reachable. */
    suspend fun checkClient(clientId: String): KeyCheck {
        val (code, j) = call(post("/oauth/device/code", clientId, buildJsonObject { put("client_id", clientId) }))
        return when {
            code == 200 && parseDeviceCode(j) != null -> KeyCheck.Ok
            code == 0 || code >= 500 -> KeyCheck.Unreachable
            else -> KeyCheck.Rejected
        }
    }

    suspend fun pollToken(clientId: String, secret: String, deviceCode: String): Poll {
        val body = buildJsonObject {
            put("code", deviceCode)
            put("client_id", clientId)
            // Apps made on developer.trakt.tv sign in with PKCE and have no secret: send one only when there is one.
            if (secret.isNotBlank()) put("client_secret", secret)
        }
        val (code, j) = call(post("/oauth/device/token", clientId, body))
        return parsePoll(code, j)
    }

    suspend fun renew(clientId: String, secret: String, refreshToken: String): Renewal {
        val body = buildJsonObject {
            put("refresh_token", refreshToken)
            put("client_id", clientId)
            // Apps made on developer.trakt.tv sign in with PKCE and have no secret: send one only when there is one.
            if (secret.isNotBlank()) put("client_secret", secret)
            put("redirect_uri", "urn:ietf:wg:oauth:2.0:oob")
            put("grant_type", "refresh_token")
        }
        val (code, j) = call(post("/oauth/token", clientId, body))
        return when {
            code == 200 -> parseTokens(j)?.let { Renewal.Ok(it) } ?: Renewal.Failed
            code == 400 || code == 401 || code == 403 -> Renewal.Rejected
            else -> Renewal.Failed
        }
    }

    suspend fun username(clientId: String, token: String): String? {
        val (code, j) = call(req("/users/settings", clientId, token).get().build())
        return if (code == 200) j.at("user").at("username").str() else null
    }

    suspend fun revoke(clientId: String, secret: String, token: String) {
        call(post("/oauth/revoke", clientId, buildJsonObject {
            put("token", token)
            put("client_id", clientId)
            // Apps made on developer.trakt.tv sign in with PKCE and have no secret: send one only when there is one.
            if (secret.isNotBlank()) put("client_secret", secret)
        }))
    }

    // ---------- Scrobbling and the watchlist ----------

    /** Sends start, pause or stop; [progress] is 0 to 100. Returns the HTTP status (0 when offline). */
    suspend fun scrobble(clientId: String, token: String, action: String, item: Item, season: Int?, episode: Int?, progress: Float): Int =
        call(post("/scrobble/$action", clientId, scrobbleBody(item, season, episode, progress), token)).first

    suspend fun watchlistChange(clientId: String, token: String, item: Item, add: Boolean): Int =
        call(post(if (add) "/sync/watchlist" else "/sync/watchlist/remove", clientId, itemsBody(item), token)).first

    // ---------- Reading ----------

    /** What the profile has watched on Trakt (films, or series with at least one episode watched). */
    suspend fun watched(clientId: String, token: String, tv: Boolean): List<Item>? {
        val (code, j) = call(req("/sync/watched/${if (tv) "shows" else "movies"}", clientId, token).get().build())
        return if (code == 200) parseItems(j, tv) else null
    }

    suspend fun watchlist(clientId: String, token: String, tv: Boolean): List<Item>? {
        val (code, j) = call(req("/sync/watchlist/${if (tv) "shows" else "movies"}?extended=full", clientId, token).get().build())
        return if (code == 200) parseItems(j, tv) else null
    }

    suspend fun lists(clientId: String, token: String): List<UserList>? {
        val (code, j) = call(req("/users/me/lists", clientId, token).get().build())
        return if (code == 200) parseLists(j) else null
    }

    suspend fun listItems(clientId: String, token: String, listId: String): List<Item>? {
        val (code, j) = call(req("/users/me/lists/$listId/items?extended=full", clientId, token).get().build())
        return if (code == 200) parseMixedItems(j) else null
    }

    suspend fun recommendations(clientId: String, token: String, tv: Boolean): List<Item>? {
        val (code, j) = call(req("/recommendations/${if (tv) "shows" else "movies"}?extended=full&limit=30&ignore_collected=true", clientId, token).get().build())
        return if (code == 200) parseItems(j, tv) else null
    }

    /** What the profile watched most recently (films, and the shows of episodes), newest first. */
    suspend fun history(clientId: String, token: String, limit: Int = 40): List<Item>? {
        val (code, j) = call(req("/sync/history?limit=$limit&extended=full", clientId, token).get().build())
        return if (code == 200) parseHistory(j) else null
    }

    /** Trending on Trakt; needs only the app ID. */
    suspend fun trending(clientId: String, tv: Boolean): List<Item>? {
        val (code, j) = call(req("/${if (tv) "shows" else "movies"}/trending?extended=full&limit=40", clientId).get().build())
        return if (code == 200) parseItems(j, tv) else null
    }

    companion object {
        const val API = "https://api.trakt.tv"
        const val ACTIVATE = "https://trakt.tv/activate"

        fun parseDeviceCode(j: JsonElement?): DeviceCode? {
            val dc = j.at("device_code").str() ?: return null
            val uc = j.at("user_code").str() ?: return null
            return DeviceCode(
                dc, uc, j.at("verification_url").str() ?: ACTIVATE,
                j.at("expires_in").int() ?: 600, (j.at("interval").int() ?: 5).coerceIn(1, 60),
            )
        }

        fun parseTokens(j: JsonElement?): Tokens? {
            val access = j.at("access_token").str() ?: return null
            val refresh = j.at("refresh_token").str() ?: return null
            val created = j.at("created_at").long() ?: (System.currentTimeMillis() / 1000)
            val expires = j.at("expires_in").long() ?: 86_400L
            return Tokens(access, refresh, created, expires)
        }

        /** The device-token answer: 200 signed in, 400 waiting, 404 bad code, 409 used, 410 expired, 418 denied, 429 slow down. */
        fun parsePoll(code: Int, j: JsonElement?): Poll = when (code) {
            200 -> parseTokens(j)?.let { Poll.Done(it) } ?: Poll.Failed(code)
            400 -> Poll.Pending
            429 -> Poll.SlowDown
            404, 409 -> Poll.Invalid
            410 -> Poll.Expired
            418 -> Poll.Denied
            else -> Poll.Failed(code)
        }

        /** One film or show object (as Trakt sends it with `extended=full`). */
        fun parseMedia(o: JsonElement?, tv: Boolean): Item? {
            val title = o.at("title").str() ?: return null
            val ids = o.at("ids")
            return Item(
                tv = tv, title = title, year = o.at("year").str(),
                tmdbId = ids.at("tmdb").str(), imdbId = ids.at("imdb").str(), traktId = ids.at("trakt").str(),
                certification = o.at("certification").str(),
                genres = o.at("genres").arr()?.mapNotNull { it.str() }.orEmpty(),
                language = o.at("language").str(),
            )
        }

        /** Lists whose entries are either the object itself or wrap it under "movie" / "show". */
        fun parseItems(j: JsonElement?, tv: Boolean): List<Item> {
            val key = if (tv) "show" else "movie"
            return j.arr().orEmpty().mapNotNull { e -> parseMedia((e as? JsonObject)?.get(key) ?: e, tv) }
        }

        /** List items, which can hold films, shows, seasons, episodes and people: films and shows are kept. */
        fun parseMixedItems(j: JsonElement?): List<Item> = j.arr().orEmpty().mapNotNull { e ->
            when (e.at("type").str()) {
                "movie" -> parseMedia(e.at("movie"), false)
                "show" -> parseMedia(e.at("show"), true)
                else -> null
            }
        }

        /** History entries: a film, or an episode with its show; each film or show once, newest first. */
        fun parseHistory(j: JsonElement?): List<Item> = j.arr().orEmpty().mapNotNull { e ->
            when (e.at("type").str()) {
                "movie" -> parseMedia(e.at("movie"), false)
                "episode" -> parseMedia(e.at("show"), true)
                else -> null
            }
        }.distinctBy { Triple(it.tv, it.tmdbId ?: it.traktId, it.title) }

        fun parseLists(j: JsonElement?): List<UserList> = j.arr().orEmpty().mapNotNull { e ->
            val id = e.at("ids").at("trakt").str() ?: e.at("ids").at("slug").str() ?: return@mapNotNull null
            UserList(id, e.at("name").str() ?: return@mapNotNull null, e.at("item_count").int() ?: 0)
        }

        private fun idsOf(item: Item): JsonObject = buildJsonObject {
            item.tmdbId?.toIntOrNull()?.let { put("tmdb", it) }
            item.imdbId?.let { put("imdb", it) }
            item.traktId?.toIntOrNull()?.let { put("trakt", it) }
        }

        /** The scrobble body: the film, or the show with its season and episode. */
        fun scrobbleBody(item: Item, season: Int?, episode: Int?, progress: Float): JsonObject = buildJsonObject {
            val media = buildJsonObject {
                put("title", item.title)
                item.year?.toIntOrNull()?.let { put("year", it) }
                put("ids", idsOf(item))
            }
            if (item.tv) {
                put("show", media)
                putJsonObject("episode") {
                    season?.let { put("season", it) }
                    episode?.let { put("number", it) }
                }
            } else {
                put("movie", media)
            }
            put("progress", JsonPrimitive(progress.coerceIn(0f, 100f)))
        }

        fun itemsBody(item: Item): JsonObject = buildJsonObject {
            val media = buildJsonObject {
                put("title", item.title)
                item.year?.toIntOrNull()?.let { put("year", it) }
                put("ids", idsOf(item))
            }
            put(if (item.tv) "shows" else "movies", kotlinx.serialization.json.JsonArray(listOf(media)))
        }
    }
}
