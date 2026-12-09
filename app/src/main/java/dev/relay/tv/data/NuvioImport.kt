package dev.relay.tv.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * One-shot import of stream-capable add-ons from an official Nuvio account (`https://api.nuvio.tv`)
 * using Nuvio's documented public Server API.
 *
 * Credentials and temporary access tokens stay in memory only for the duration of the import, are masked
 * in logs via [inFlight], and are revoked on exit via `POST /auth/v1/logout?scope=local` (so existing
 * Nuvio TV and mobile sessions stay signed in). PIN-locked profiles are skipped.
 */
class NuvioImport(
    client: OkHttpClient,
    private val base: HttpUrl = DEFAULT_BASE,
    private val publishableKey: String = PUBLIC_KEY,
) {
    private val http = client.newBuilder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    data class NuvioProfile(
        val index: Int,
        val name: String,
        val usesPrimaryAddons: Boolean,
        val locked: Boolean,
    ) {
        val effectiveProfileId: Int get() = if (usesPrimaryAddons) 1 else index
    }

    /** Temporary in-memory session held only while the user picks between multiple unlocked Nuvio profiles. */
    class PendingSession internal constructor(
        internal val accessToken: String,
        val profiles: List<NuvioProfile>,
        val skippedLockedCount: Int,
    ) {
        internal val claimed = AtomicBoolean(false)
    }

    sealed interface ImportResult {
        data class Ok(val addons: List<StremioImport.ImportedAddon>, val skippedCount: Int) : ImportResult
        data class PickProfile(val session: PendingSession) : ImportResult
        data class Failed(val message: String) : ImportResult
    }

    /** Signs in once, inspects profiles, and either imports immediately or returns [ImportResult.PickProfile]. */
    suspend fun startImport(email: String, password: String): ImportResult {
        val cleanEmail = email.trim()
        if (cleanEmail.isEmpty() || password.isEmpty()) {
            return ImportResult.Failed("Enter both your Nuvio email and password.")
        }
        val guard = listOf(cleanEmail, password).filter { it.length >= 4 }
        inFlight.addAll(guard)
        var accessToken: String? = null
        var handOffToSession = false
        try {
            val body = JsonObject(
                mapOf(
                    "email" to JsonPrimitive(cleanEmail),
                    "password" to JsonPrimitive(password),
                ),
            )
            val login = withContext(NonCancellable) { post("auth/v1/token?grant_type=password", body, token = null) }
            if (login.code !in 200..299) {
                return ImportResult.Failed(loginErrorMessage(login.code, login.json))
            }
            val token = login.json?.get("access_token").str()?.trim().orEmpty()
            if (token.isEmpty()) {
                return ImportResult.Failed("Nuvio didn't return an access token. Check your email and password.")
            }
            accessToken = token
            if (token.length >= 4) inFlight += token

            val profiles = fetchProfiles(token)
                ?: return ImportResult.Failed("Couldn't verify Nuvio profile access. Try signing in again.")
            val primary = profiles.singleOrNull { it.index == 1 }
            val unlocked = profiles.filter { p ->
                !p.locked && (!p.usesPrimaryAddons || primary?.locked == false)
            }
            val skippedLocked = profiles.size - unlocked.size
            if (unlocked.isEmpty()) {
                return ImportResult.Failed(
                    "No verified unlocked profile is available. Check PIN-locked profiles in Nuvio and try again.",
                )
            }
            val distinctAddonSources = unlocked.map { it.effectiveProfileId }.distinct()
            if (distinctAddonSources.size <= 1) {
                return fetchAddons(token, profileId = distinctAddonSources.first())
            }
            handOffToSession = true
            return ImportResult.PickProfile(
                PendingSession(
                    accessToken = token,
                    profiles = unlocked,
                    skippedLockedCount = skippedLocked,
                ),
            )
        } finally {
            inFlight.removeAll(guard.toSet())
            if (!handOffToSession && accessToken != null) {
                closeToken(accessToken)
            }
        }
    }

    /** Completes a multi-profile import and revokes the temporary session locally. */
    suspend fun importProfile(session: PendingSession, profile: NuvioProfile): ImportResult {
        if (!session.claimed.compareAndSet(false, true)) {
            return ImportResult.Failed("That Nuvio sign-in session has expired. Sign in again.")
        }
        return try {
            if (profile !in session.profiles) return ImportResult.Failed("Select a verified Nuvio profile.")
            fetchAddons(session.accessToken, profile.effectiveProfileId)
        } finally {
            closeToken(session.accessToken)
        }
    }

    /** Cancels a pending multi-profile session and revokes the temporary token locally. */
    suspend fun closeSession(session: PendingSession) {
        if (!session.claimed.compareAndSet(false, true)) return
        closeToken(session.accessToken)
    }

    private suspend fun closeToken(accessToken: String) {
        try {
            withContext(NonCancellable) { logoutLocal(accessToken) }
        } finally {
            inFlight -= accessToken
        }
    }

    private suspend fun fetchProfiles(accessToken: String): List<NuvioProfile>? {
        val resp = post("rest/v1/rpc/sync_pull_profiles", JsonObject(emptyMap()), token = accessToken)
        if (resp.code !in 200..299) return null
        val arr = resp.array ?: return null
        val out = ArrayList<NuvioProfile>(arr.size)
        for (el in arr) {
            val obj = el as? JsonObject ?: return null
            val idx = obj["profile_index"].str()?.toIntOrNull() ?: return null
            if (idx !in 1..6 || out.any { it.index == idx }) return null
            val name = obj["name"].str()?.trim().orEmpty().ifEmpty { "Profile $idx" }
            val usesPrimary = obj["uses_primary_addons"].str()?.toBooleanStrictOrNull()
            val pinEnabled = obj["pin_enabled"].str()?.toBooleanStrictOrNull()
            val pinLockedUntil = obj["pin_locked_until"].str()?.takeIf { it.isNotBlank() && it != "null" }
            out += NuvioProfile(
                index = idx,
                name = name,
                usesPrimaryAddons = usesPrimary == true,
                locked = pinEnabled != false || usesPrimary == null || pinLockedUntil != null,
            )
        }
        return out.sortedBy { it.index }
    }

    private suspend fun fetchAddons(accessToken: String, profileId: Int): ImportResult {
        val resp = get("rest/v1/addons?select=*&profile_id=eq.$profileId&order=sort_order", accessToken)
        if (resp.code == 401 || resp.code == 403) {
            return ImportResult.Failed("Nuvio rejected the session. Try signing in again.")
        }
        if (resp.code !in 200..299) {
            return ImportResult.Failed("Couldn't read add-ons from Nuvio (HTTP ${resp.code}).")
        }
        val entries = resp.array
            ?: return ImportResult.Failed("Nuvio didn't return an add-on list.")
        return parseAddons(entries)
    }

    private suspend fun logoutLocal(accessToken: String) {
        runCatching {
            post("auth/v1/logout?scope=local", bodyObj = null, token = accessToken)
        }
    }

    private data class Resp(val code: Int, val json: JsonObject?, val array: JsonArray?)

    private suspend fun post(pathAndQuery: String, bodyObj: JsonObject?, token: String?): Resp = withContext(Dispatchers.IO) {
        val url = buildUrl(pathAndQuery)
        val bodyStr = if (bodyObj != null) Jsons.json.encodeToString(JsonObject.serializer(), bodyObj) else ""
        val req = Request.Builder()
            .url(url)
            .post(bodyStr.toRequestBody(JSON))
            .header("apikey", publishableKey)
            .header("Accept", "application/json")
            .apply { if (token != null) header("Authorization", "Bearer $token") }
            .build()
        execute(req)
    }

    private suspend fun get(pathAndQuery: String, token: String): Resp = withContext(Dispatchers.IO) {
        val url = buildUrl(pathAndQuery)
        val req = Request.Builder()
            .url(url)
            .get()
            .header("apikey", publishableKey)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .build()
        execute(req)
    }

    private fun buildUrl(pathAndQuery: String): HttpUrl {
        val parts = pathAndQuery.split('?', limit = 2)
        val b = base.newBuilder().addPathSegments(parts[0])
        if (parts.size == 2) b.encodedQuery(parts[1])
        return b.build()
    }

    private fun execute(req: Request): Resp {
        return try {
            http.newCall(req).execute().use { r ->
                val body = r.body ?: return Resp(r.code, null, null)
                val source = body.source()
                source.request(2_000_000L + 1)
                if (source.buffer.size > 2_000_000L) return Resp(-1, null, null)
                val text = source.readUtf8()
                val parsed: JsonElement? = if (text.isBlank()) null else runCatching { Jsons.json.parseToJsonElement(text) }.getOrNull()
                Resp(r.code, parsed as? JsonObject, parsed as? JsonArray)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Resp(-1, null, null)
        }
    }

    private fun loginErrorMessage(code: Int, json: JsonObject?): String = when {
        code < 0 -> "Couldn't reach Nuvio. Check your connection and try again."
        code == 400 || code == 401 -> {
            val desc = json?.get("error_description").str() ?: json?.get("msg").str()
            if (desc != null && "confirm" in desc.lowercase()) "Nuvio says your email isn't confirmed yet."
            else "Nuvio didn't accept that email or password."
        }
        code == 429 -> "Too many Nuvio sign-in attempts. Wait a moment and try again."
        else -> "Nuvio sign-in failed (HTTP $code)."
    }

    companion object {
        /**
         * Nuvio email, password, and short-lived access token while an import runs, so AppLog masks them
         * even if an error were ever logged. Emptied as soon as the import or session ends.
         */
        val inFlight: MutableSet<String> = ConcurrentHashMap.newKeySet()

        val DEFAULT_BASE: HttpUrl = "https://api.nuvio.tv/".toHttpUrl()
        /** Public client key published in Nuvio's Server API documentation (https://nuvio.tv/docs/server-api). */
        const val PUBLIC_KEY: String = "sb_publishable_1Clq8rlTVACkdcZuqr6_AD__xUUC_EN"
        private val JSON = "application/json".toMediaType()

        private val SKIP_IDS = setOf(
            "com.linvo.cinemeta",
            "org.stremio.watchhub",
            "org.stremio.local",
            "com.stremio.opensubtitles",
            "org.stremio.opensubtitlesv3",
            "com.stremio.youtube",
            "org.stremio.publicdomainmovies",
        )
        private val SKIP_NAMES = setOf(
            "cinemeta",
            "watchhub",
            "local files",
            "opensubtitles",
            "opensubtitles v3",
            "youtube",
            "public domain movies",
        )

        /** Parses rows returned by `GET /rest/v1/addons` into normalized stream add-on entries. */
        fun parseAddons(entries: List<JsonElement>): ImportResult.Ok {
            val out = ArrayList<StremioImport.ImportedAddon>()
            val seen = HashSet<String>()
            var skipped = 0
            for (e in entries) {
                val obj = e as? JsonObject ?: continue
                if (obj["enabled"] != null && !obj["enabled"].flag()) {
                    skipped++
                    continue
                }
                val rawUrl = obj["url"].str().orEmpty()
                if (rawUrl.isBlank() || AddonClient.configurePageHint(rawUrl) != null) {
                    skipped++
                    continue
                }
                val baseUrl = AddonClient.normalise(rawUrl)
                if (baseUrl == null) {
                    skipped++
                    continue
                }
                val rawName = obj["name"].str()?.trim().orEmpty()
                val rawId = (obj["addon_id"].str() ?: obj["id"].str())?.trim().orEmpty()
                val host = baseUrl.toHttpUrlOrNull()?.host.orEmpty()
                if (rawId.lowercase() in SKIP_IDS || rawName.lowercase() in SKIP_IDS ||
                    rawName.lowercase() in SKIP_NAMES || host.equals("v3-cinemeta.strem.io", ignoreCase = true)
                ) {
                    skipped++
                    continue
                }
                if (seen.add(baseUrl)) {
                    out += StremioImport.ImportedAddon(
                        name = rawName.ifEmpty { host.ifEmpty { "add-on" } },
                        baseUrl = baseUrl,
                        host = host.ifEmpty { "add-on" },
                    )
                }
            }
            return ImportResult.Ok(out.take(50), skipped)
        }
    }
}
