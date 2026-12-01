package dev.relay.tv.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/**
 * A client for Stremio-style add-ons, written from the public add-on protocol (a `manifest.json`, then
 * `/stream/{movie|series}/{id}.json`). No code from Stremio or NuvioTV. Relay ships no add-on addresses: the
 * household adds its own (for example the TorBox add-on from their TorBox settings).
 *
 * Add-on addresses often carry an account key in their path, so they are secrets: never logged (AppLog.secrets),
 * never shown in full (only name and host), stripped from backups.
 */
class AddonClient(client: OkHttpClient) {
    private val http = client.newBuilder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS)
        .build()

    data class Manifest(val id: String, val name: String, val types: List<String>, val streams: Boolean)

    sealed interface ManifestCheck {
        data class Ok(val manifest: Manifest) : ManifestCheck
        data class Rejected(val reason: String) : ManifestCheck
    }

    suspend fun manifest(base: String): ManifestCheck = withContext(Dispatchers.IO) {
        val url = "$base/manifest.json".toHttpUrlOrNull() ?: return@withContext ManifestCheck.Rejected("Not a web address")
        try {
            val body = get(url.toString()) ?: return@withContext ManifestCheck.Rejected("The add-on didn't answer")
            val m = parseManifest(Jsons.json.parseToJsonElement(body))
                ?: return@withContext ManifestCheck.Rejected("Not a Stremio add-on manifest")
            if (!m.streams) ManifestCheck.Rejected("${m.name} doesn't offer streams") else ManifestCheck.Ok(m)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ManifestCheck.Rejected("The add-on didn't answer")
        }
    }

    /**
     * Streams for a film (`tt…`) or an episode (`tt…:season:episode`). Never throws: a slow or broken add-on gives
     * an empty list, so it can't hold up the others.
     */
    suspend fun streams(base: String, addonName: String, series: Boolean, imdbId: String, season: Int? = null, episode: Int? = null): List<Source> =
        withContext(Dispatchers.IO) {
            if (!IMDB.matches(imdbId)) return@withContext emptyList()
            val id = if (series && season != null && episode != null) "$imdbId:$season:$episode" else imdbId
            val type = if (series) "series" else "movie"
            try {
                val body = get("$base/stream/$type/$id.json") ?: return@withContext emptyList()
                parseStreams(Jsons.json.parseToJsonElement(body), addonName)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        }

    private fun get(url: String): String? {
        val req = Request.Builder().url(url).header("Accept", "application/json").build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) return null
            val body = r.body ?: return null
            if (body.contentLength() > MAX_BYTES) return null
            val src = body.source()
            src.request(MAX_BYTES + 1)
            if (src.buffer.size > MAX_BYTES) return null
            return src.buffer.readUtf8()
        }
    }

    companion object {
        private const val MAX_BYTES = 2L * 1024 * 1024
        val IMDB = Regex("^tt\\d{5,10}$")
        const val MAX_ADDONS = 10

        /**
         * The add-on's base address from what a user pasted: `stremio://` becomes `https://`, a trailing
         * `/manifest.json` or `/` is dropped. Plain `http` is accepted only for addresses on the home network.
         * Null when it can't be an add-on address.
         */
        fun normalise(raw: String, isPrivateHost: (String) -> Boolean = ::privateHost): String? {
            var s = raw.trim()
            if (s.startsWith("stremio://", ignoreCase = true)) s = "https://" + s.substring("stremio://".length)
            s = s.removeSuffix("/manifest.json").trimEnd('/')
            val url = s.toHttpUrlOrNull() ?: return null
            if (url.scheme == "http" && !isPrivateHost(url.host)) return null
            return s
        }

        /** "Torrentio · torrentio.strem.fun": what Relay shows for an add-on; never the full address. */
        fun displayName(name: String, base: String): String = "$name · " + (base.toHttpUrlOrNull()?.host ?: "add-on")

        /** A literal private (home network) address or `.local` name; no DNS lookup. */
        fun privateHost(host: String): Boolean {
            if (host.endsWith(".local", ignoreCase = true) || host.equals("localhost", ignoreCase = true)) return true
            if (!host.matches(Regex("^[0-9.]+$|^\\[?[0-9a-fA-F:]+]?$"))) return false
            return try {
                val a = InetAddress.getByName(host.trim('[', ']'))
                a.isSiteLocalAddress || a.isLoopbackAddress || a.isLinkLocalAddress
            } catch (_: Exception) {
                false
            }
        }

        fun parseManifest(e: JsonElement): Manifest? {
            val o = e as? JsonObject ?: return null
            val id = o["id"].str() ?: return null
            val name = o["name"].str() ?: id
            val types = o["types"].arr()?.mapNotNull { it.str() }.orEmpty()
            val resources = o["resources"].arr().orEmpty()
            val streams = resources.any { r -> r.str() == "stream" || (r as? JsonObject)?.get("name").str() == "stream" }
            return Manifest(id, name.take(60), types, streams)
        }

        fun parseStreams(e: JsonElement, addonName: String): List<Source> {
            val list = e.at("streams").arr() ?: return emptyList()
            return list.mapIndexedNotNull { i, s ->
                val o = s as? JsonObject ?: return@mapIndexedNotNull null
                val hints = o["behaviorHints"] as? JsonObject
                val name = o["name"].str().orEmpty()
                val title = (o["title"].str() ?: o["description"].str()).orEmpty()
                val fileName = hints?.get("filename").str()
                val size = hints?.get("videoSize").long()
                val text = listOfNotNull(name, title, fileName).joinToString(" ")
                val traits = SourceParser.traits(text, size)
                val label = (fileName ?: title.lineSequence().firstOrNull()?.trim()).orEmpty().ifEmpty { name }.take(200)
                val binge = hints?.get("bingeGroup").str()
                val url = o["url"].str()
                val hash = o["infoHash"].str()?.lowercase()?.takeIf { HASH.matches(it) }
                when {
                    url != null && (url.startsWith("https://") || url.startsWith("http://")) -> Source(
                        id = "addon:$addonName:$i", origin = Source.Origin.ADDON, originName = addonName,
                        kind = Source.Kind.DirectUrl(url, headersOf(hints)), traits = traits,
                        readiness = Source.Readiness.READY, label = label, bingeGroup = binge,
                    )
                    hash != null -> Source(
                        id = "hash:$hash:${o["fileIdx"].int() ?: -1}", origin = Source.Origin.ADDON, originName = addonName,
                        kind = Source.Kind.TorBoxHash(hash, o["fileIdx"].int(), fileName, size), traits = traits,
                        // Until TorBox says it is cached.
                        readiness = Source.Readiness.NEEDS_FETCH, label = label, bingeGroup = binge,
                    )
                    // externalUrl (opens a browser) and ytId (YouTube) can't play here.
                    else -> null
                }
            }
        }

        private val HASH = Regex("^[0-9a-f]{40}$")

        private fun headersOf(hints: JsonObject?): Map<String, String> {
            val req = hints?.get("proxyHeaders").at("request") as? JsonObject ?: return emptyMap()
            return req.entries.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.let { k to it } }
                .filter { (k, _) -> k.isNotBlank() && k.length < 64 && !k.equals("host", ignoreCase = true) }
                .take(8).toMap()
        }
    }
}
