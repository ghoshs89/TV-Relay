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
import java.io.InterruptedIOException
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/**
 * A client for Stremio-style add-ons, written from the public add-on protocol (a `manifest.json`, then
 * `/stream/{movie|series}/{id}.json`). No code from Stremio or NuvioTV. Relay ships no add-on addresses: the
 * household adds its own (for example AIOStreams or Duck-Tools configured with their TorBox key).
 *
 * Add-on addresses often carry an account key or encrypted configuration in their path, so they are secrets: never
 * logged (AppLog.secrets), never shown in full (only name and host), stripped from backups.
 */
class AddonClient(client: OkHttpClient) {
    private val manifestHttp = client.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .build()

    // Aggregators such as AIOStreams fan out to multiple scrapers plus TorBox cache checks before answering,
    // which routinely takes 7–14 seconds; cutting off at 6–8 s drops valid results.
    private val streamHttp = client.newBuilder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(18, TimeUnit.SECONDS)
        .build()

    data class Manifest(
        val id: String,
        val name: String,
        val types: List<String>,
        val streams: Boolean,
        val metadataOnly: Boolean = false,
    )

    sealed interface ManifestCheck {
        data class Ok(val manifest: Manifest) : ManifestCheck
        data class Rejected(val reason: String) : ManifestCheck
    }

    sealed interface StreamResult {
        data class Ok(val sources: List<Source>) : StreamResult
        data class Failed(val reason: String) : StreamResult
    }

    suspend fun manifest(base: String): ManifestCheck = withContext(Dispatchers.IO) {
        configurePageHint(base)?.let { return@withContext ManifestCheck.Rejected(it) }
        val url = "$base/manifest.json".toHttpUrlOrNull() ?: return@withContext ManifestCheck.Rejected("Not a web address")
        when (val resp = fetch(manifestHttp, url.toString())) {
            is FetchResult.Failed -> ManifestCheck.Rejected(resp.reason)
            is FetchResult.Ok -> {
                if (looksLikeHtml(resp.body)) {
                    return@withContext ManifestCheck.Rejected(
                        "That returned a web page instead of a manifest.json link. Finish setup with your TorBox key and copy the Install / Manifest link.",
                    )
                }
                val parsed = runCatching { Jsons.json.parseToJsonElement(resp.body) }.getOrNull()
                    ?: return@withContext ManifestCheck.Rejected("Not a Stremio add-on manifest")
                val m = parseManifest(parsed)
                    ?: return@withContext ManifestCheck.Rejected("Not a Stremio add-on manifest")
                if (!m.streams) {
                    val reason = if (m.metadataOnly) {
                        "${m.name} is a metadata/catalog add-on and doesn't offer streams—paste your AIOStreams manifest URL instead."
                    } else {
                        "${m.name} doesn't offer streams"
                    }
                    ManifestCheck.Rejected(reason)
                } else {
                    ManifestCheck.Ok(m)
                }
            }
        }
    }

    /**
     * Streams for a film (`tt…`) or an episode (`tt…:season:episode`), distinguishing real empty answers from
     * timeouts and HTTP errors so failures are reported and never cached as empty.
     */
    suspend fun fetchStreams(
        base: String,
        addonName: String,
        series: Boolean,
        imdbId: String,
        season: Int? = null,
        episode: Int? = null,
    ): StreamResult = withContext(Dispatchers.IO) {
        if (!IMDB.matches(imdbId)) return@withContext StreamResult.Ok(emptyList())
        val id = if (series && season != null && episode != null) "$imdbId:$season:$episode" else imdbId
        val type = if (series) "series" else "movie"
        when (val resp = fetch(streamHttp, "$base/stream/$type/$id.json")) {
            is FetchResult.Failed -> StreamResult.Failed(resp.reason)
            is FetchResult.Ok -> {
                val parsed = runCatching { Jsons.json.parseToJsonElement(resp.body) }.getOrNull()
                    ?: return@withContext StreamResult.Failed("bad response")
                StreamResult.Ok(parseStreams(parsed, addonName))
            }
        }
    }

    /** Convenience wrapper returning an empty list on failure. */
    suspend fun streams(base: String, addonName: String, series: Boolean, imdbId: String, season: Int? = null, episode: Int? = null): List<Source> =
        when (val r = fetchStreams(base, addonName, series, imdbId, season, episode)) {
            is StreamResult.Ok -> r.sources
            is StreamResult.Failed -> emptyList()
        }

    private sealed interface FetchResult {
        data class Ok(val body: String) : FetchResult
        data class Failed(val reason: String) : FetchResult
    }

    private fun fetch(client: OkHttpClient, url: String): FetchResult {
        val req = Request.Builder().url(url).header("Accept", "application/json").build()
        return try {
            client.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return FetchResult.Failed("HTTP ${r.code}")
                val body = r.body ?: return FetchResult.Failed("empty response")
                if (body.contentLength() > MAX_BYTES) return FetchResult.Failed("response too large")
                val src = body.source()
                src.request(MAX_BYTES + 1)
                if (src.buffer.size > MAX_BYTES) return FetchResult.Failed("response too large")
                FetchResult.Ok(src.buffer.readUtf8())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: SocketTimeoutException) {
            FetchResult.Failed("timed out")
        } catch (_: InterruptedIOException) {
            FetchResult.Failed("timed out")
        } catch (_: Exception) {
            FetchResult.Failed("didn't answer")
        }
    }

    companion object {
        private const val MAX_BYTES = 2L * 1024 * 1024
        val IMDB = Regex("^tt\\d{5,10}$")
        const val MAX_ADDONS = 10

        const val AIOSTREAMS_CONFIGURE_URL = "https://aiostreams.elfhosted.com/stremio/configure"
        const val DUCK_TOOLS_URL = "https://duck-tools.pages.dev/"

        private val MANIFEST_SUFFIX = Regex("(?i)/manifest\\.json$")
        private val UNCACHED_MARKERS = Regex("(?i)⏳|⌛|\\buncached\\b|\\bnot[ ._-]?cached\\b|\\[\\s*(?:tb|torbox)\\s+download\\s*\\]|\\bdownload\\s+to\\s+torbox\\b|\\bneeds?\\s+download\\b")
        private val CACHED_MARKERS = Regex("(?i)⚡|\\[\\s*tb\\+\\s*\\]|\\btb\\+\\b|\\binstant\\b|\\bcached\\b")

        /**
         * Detects when a user pasted an add-on's configuration web page (such as AIOStreams `/configure` or
         * `duck-tools.pages.dev`) instead of the generated `.../manifest.json` install link.
         */
        fun configurePageHint(raw: String): String? {
            var s = raw.trim()
            if (s.startsWith("stremio://", ignoreCase = true)) s = "https://" + s.substring("stremio://".length)
            val url = s.toHttpUrlOrNull() ?: return null
            val host = url.host.lowercase()
            val path = url.encodedPath.trimEnd('/').lowercase()
            val isDuckTools = host == "duck-tools.pages.dev" || host.endsWith(".duck-tools.pages.dev")
            val isConfigure = path == "/configure" || path.endsWith("/configure")
            return if (isDuckTools || isConfigure) {
                "That's the setup page—finish setup with your TorBox key, copy the Install / Manifest link (…/manifest.json), and paste that here (or use Import from Stremio)."
            } else {
                null
            }
        }

        /**
         * The add-on's base address from what a user pasted: `stremio://` becomes `https://`, a trailing
         * `/manifest.json` (with or without query parameters) or `/` is dropped. Plain `http` is accepted only for
         * addresses on the home network. Null when it can't be an add-on address.
         */
        fun normalise(raw: String, isPrivateHost: (String) -> Boolean = ::privateHost): String? {
            var s = raw.trim()
            if (s.startsWith("stremio://", ignoreCase = true)) s = "https://" + s.substring("stremio://".length)
            val parsed = s.toHttpUrlOrNull() ?: return null
            if (parsed.scheme == "http" && !isPrivateHost(parsed.host)) return null
            val rawPath = parsed.encodedPath
            val hadManifest = MANIFEST_SUFFIX.containsMatchIn(rawPath)
            val cleanPath = MANIFEST_SUFFIX.replace(rawPath, "").trimEnd('/')
            val rebuilt = parsed.newBuilder()
                .encodedPath(cleanPath.ifEmpty { "/" })
                .apply {
                    if (hadManifest || parsed.query != null) query(null)
                    fragment(null)
                }
                .build()
                .toString()
                .trimEnd('/')
            return rebuilt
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
            val resourceNames = resources.mapNotNull { r -> r.str() ?: (r as? JsonObject)?.get("name").str() }
            val streams = resourceNames.any { it == "stream" }
            val metadataOnly = !streams && resourceNames.any { it == "meta" || it == "catalog" }
            return Manifest(id, name.take(60), types, streams, metadataOnly)
        }

        /**
         * Direct/redirect URLs returned by AIOStreams or debrid add-ons can represent either cached instant streams
         * (`⚡`, `[TB+]`) or uncached download-on-click triggers (`⏳`, `Uncached`, `[TB Download]`).
         */
        fun directReadiness(name: String, title: String): Source.Readiness {
            val combined = "$name\n$title"
            if (UNCACHED_MARKERS.containsMatchIn(combined)) {
                // Only treat as uncached when no explicit instant/cached marker overrides it.
                val withoutUncached = combined.replace(Regex("(?i)uncached|not[ ._-]?cached"), "")
                if (!CACHED_MARKERS.containsMatchIn(withoutUncached)) return Source.Readiness.NEEDS_FETCH
            }
            return Source.Readiness.READY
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
                        readiness = directReadiness(name, title), label = label, bingeGroup = binge,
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

        private fun looksLikeHtml(body: String): Boolean {
            val lead = body.trimStart().take(32).lowercase()
            return lead.startsWith("<!doctype") || lead.startsWith("<html")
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
