package dev.relay.tv.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * One-shot import of stream-capable Stremio add-ons from a user's Stremio account (ideal when the user configured
 * Duck Streams / AIOStreams with Duck-Tools QuickStart).
 *
 * Credentials (email, password, or authKey) are held strictly in memory for the single request, never logged, never
 * saved to settings or backups, and temporary login sessions are logged out immediately after fetching the list.
 */
class StremioImport(client: OkHttpClient, private val base: HttpUrl = DEFAULT_BASE) {
    private val http = client.newBuilder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    data class ImportedAddon(val name: String, val baseUrl: String, val host: String)

    sealed interface ImportResult {
        data class Ok(val addons: List<ImportedAddon>, val skippedCount: Int) : ImportResult
        data class Failed(val message: String) : ImportResult
    }

    /** Logs in once to Stremio, reads stream-capable add-ons, and immediately logs out the temporary session. */
    suspend fun importWithLogin(email: String, password: String): ImportResult {
        val guard = listOf(email.trim(), password).filter { it.length >= 4 }
        inFlight.addAll(guard)
        try {
            return loginAndImport(email, password)
        } finally {
            inFlight.removeAll(guard.toSet())
        }
    }

    private suspend fun loginAndImport(email: String, password: String): ImportResult {
        val cleanEmail = email.trim()
        if (cleanEmail.isEmpty() || password.isEmpty()) {
            return ImportResult.Failed("Enter both your Stremio email and password (or paste an authKey instead).")
        }
        val payload = JsonObject(
            mapOf(
                "type" to JsonPrimitive("Login"),
                "email" to JsonPrimitive(cleanEmail),
                "password" to JsonPrimitive(password),
            ),
        )
        val loginResp = kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { post("api/login", payload) }
            ?: return ImportResult.Failed("Couldn't reach Stremio. Check your connection and try again.")
        val err = loginResp.at("error").at("message").str()
        if (err != null) {
            return ImportResult.Failed("Stremio sign-in failed: $err")
        }
        val authKey = loginResp.at("result").at("authKey").str()?.trim().orEmpty()
        if (authKey.length >= 4) inFlight += authKey
        if (authKey.isEmpty()) {
            return ImportResult.Failed("Stremio didn't accept that email or password. If you sign in with Google or Apple, paste your authKey instead.")
        }
        return try {
            readCollection(authKey)
        } finally {
            logoutQuietly(authKey)
            inFlight -= authKey
        }
    }

    /** Reads stream-capable add-ons using an existing Stremio authKey (does not log out the user's browser session). */
    suspend fun importWithAuthKey(authKey: String): ImportResult {
        val cleanKey = authKey.trim().trim('"', '\'')
        if (cleanKey.length >= 4) inFlight += cleanKey
        try {
            return readCollection(cleanKey)
        } finally {
            inFlight -= cleanKey
        }
    }

    private suspend fun readCollection(cleanKey: String): ImportResult {
        if (cleanKey.isEmpty()) return ImportResult.Failed("Paste a Stremio authKey first.")
        val payload = JsonObject(
            mapOf(
                "type" to JsonPrimitive("AddonCollectionGet"),
                "authKey" to JsonPrimitive(cleanKey),
                "update" to JsonPrimitive(true),
            ),
        )
        val resp = post("api/addonCollectionGet", payload)
            ?: return ImportResult.Failed("Couldn't reach Stremio. Check your connection and try again.")
        val err = resp.at("error").at("message").str()
        if (err != null) return ImportResult.Failed("Stremio rejected the session: $err")
        val addons = resp.at("result").at("addons").arr()
            ?: return ImportResult.Failed("Stremio didn't return an add-on list. Check your authKey and try again.")
        return parseCollection(addons)
    }

    private suspend fun logoutQuietly(authKey: String) {
        runCatching {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                post(
                    "api/logout",
                    JsonObject(mapOf("type" to JsonPrimitive("Logout"), "authKey" to JsonPrimitive(authKey))),
                )
            }
        }
    }

    private suspend fun post(path: String, bodyObj: JsonObject): JsonObject? = withContext(Dispatchers.IO) {
        val url = base.newBuilder().addPathSegments(path).build()
        val body = Jsons.json.encodeToString(JsonObject.serializer(), bodyObj).toRequestBody(JSON)
        val req = Request.Builder().url(url).post(body).header("Accept", "application/json").build()
        try {
            http.newCall(req).execute().use { r ->
                val text = r.body?.string().orEmpty()
                Jsons.json.parseToJsonElement(text) as? JsonObject
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        /**
         * Stremio email, password and authKey while an import runs, so AppLog masks them even if an error message or
         * a crash report were to carry one. Emptied as soon as the import ends; nothing is saved.
         */
        val inFlight: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

        val DEFAULT_BASE: HttpUrl = "https://api.strem.io/".toHttpUrl()
        private val JSON = "application/json".toMediaType()

        /** Built-in Stremio metadata/external-link add-ons that don't provide streams or subtitles here. */
        private val SKIP_IDS = setOf(
            "com.linvo.cinemeta",
            "org.stremio.watchhub",
            "org.stremio.local",
            "com.stremio.youtube",
            "org.stremio.publicdomainmovies",
        )

        fun parseCollection(entries: List<kotlinx.serialization.json.JsonElement>): ImportResult.Ok {
            val out = ArrayList<ImportedAddon>()
            val seen = HashSet<String>()
            var skipped = 0
            for (e in entries) {
                val obj = e as? JsonObject ?: continue
                val transportUrl = obj["transportUrl"].str().orEmpty()
                val manifestEl = obj["manifest"]
                val manifest = manifestEl?.let { AddonClient.parseManifest(it) }
                val supported = manifest != null && (manifest.streams || manifest.subtitles || manifest.catalogs.isNotEmpty())
                if (!supported || manifest.id.lowercase() in SKIP_IDS) {
                    skipped++
                    continue
                }
                if (AddonClient.configurePageHint(transportUrl) != null) {
                    skipped++
                    continue
                }
                val baseUrl = AddonClient.normalise(transportUrl)
                if (baseUrl == null) {
                    skipped++
                    continue
                }
                if (seen.add(baseUrl)) {
                    val host = baseUrl.toHttpUrlOrNull()?.host ?: "add-on"
                    out += ImportedAddon(name = manifest.name, baseUrl = baseUrl, host = host)
                }
            }
            return ImportResult.Ok(out.take(AddonClient.MAX_ADDONS), skipped)
        }
    }
}
