package dev.relay.tv.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.InterruptedIOException
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/**
 * A client for Stremio-style add-ons, written from the public add-on protocol (a `manifest.json`, then
 * `/stream/{movie|series}/{id}.json`). No code from Stremio or NuvioTV. Stream add-ons are household choices.
 * The built-in OpenSubtitles endpoint is used only for explicit subtitle searches.
 *
 * Add-on addresses often carry an account key or encrypted configuration in their path, so they are secrets: never
 * logged (AppLog.secrets), never shown in full (only name and host), stripped from backups.
 */
class AddonClient(client: OkHttpClient) {
    private val manifestHttp = client.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    // Aggregators such as AIOStreams fan out to multiple scrapers plus TorBox cache checks before answering,
    // which routinely takes 7–14 seconds; cutting off at 6–8 s drops valid results.
    private val streamHttp = client.newBuilder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(18, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val catalogHttp = client.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    data class CatalogItem(
        val type: String,
        val imdbId: String? = null,
        val tmdbId: String? = null,
        val name: String = "",
        val year: String? = null,
    )

    sealed interface CatalogResult {
        data class Ok(val items: List<CatalogItem>) : CatalogResult
        data class Failed(val reason: String) : CatalogResult
    }

    data class Manifest(
        val id: String,
        val name: String,
        val types: List<String>,
        val streams: Boolean,
        val metadataOnly: Boolean = false,
        val subtitles: Boolean = false,
        val version: String = "",
        val description: String = "",
        val logo: String = "",
        val resources: List<String> = emptyList(),
        val idPrefixes: List<String> = emptyList(),
        val configurable: Boolean = false,
        val configurationRequired: Boolean = false,
        val subtitleTypes: List<String>? = null,
        val subtitlePrefixes: List<String>? = null,
        val catalogs: List<AddonCatalogSummary> = emptyList(),
    )

    @Serializable
    data class ExternalSubtitle(
        val id: String,
        val url: String,
        val langCode: String,
        val rawLang: String,
        val label: String,
        val addonName: String,
    )

    sealed interface ManifestCheck {
        data class Ok(val manifest: Manifest, val meta: AddonMeta? = null) : ManifestCheck
        data class Rejected(val reason: String, val retryAfterSec: Int? = null) : ManifestCheck
    }

    sealed interface StreamResult {
        data class Ok(val sources: List<Source>) : StreamResult
        data class Failed(val reason: String) : StreamResult
    }

    suspend fun manifest(base: String): ManifestCheck = withContext(Dispatchers.IO) {
        configurePageHint(base)?.let { return@withContext ManifestCheck.Rejected(it) }
        val url = resourceUrl(base, "manifest.json") ?: return@withContext ManifestCheck.Rejected("Not a web address")
        when (val resp = fetch(manifestHttp, url.toString())) {
            is FetchResult.Failed -> ManifestCheck.Rejected(safeError(resp.reason), resp.retryAfterSec)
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
                val hasCatalogs = "catalog" in m.resources && m.catalogs.isNotEmpty()
                if (!m.streams && !m.subtitles && !hasCatalogs) {
                    val reason = if (m.metadataOnly) {
                        "${m.name} is a metadata-only add-on with no streams, catalogs, or subtitles."
                    } else {
                        "${m.name} doesn't offer streams, catalogs, or subtitles"
                    }
                    ManifestCheck.Rejected(reason)
                } else {
                    val now = System.currentTimeMillis()
                    val compatible = (m.streams || m.subtitles || hasCatalogs) && !m.configurationRequired
                    val note = when {
                        m.configurationRequired -> "Configuration required"
                        !m.streams && !hasCatalogs && m.subtitles -> "Subtitles only"
                        !m.streams && hasCatalogs && !m.subtitles -> "Catalogs only"
                        else -> ""
                    }
                    val meta = AddonMeta(
                        id = addonIdentity(base),
                        name = m.name,
                        version = m.version,
                        description = m.description,
                        logo = m.logo,
                        resources = m.resources,
                        manifestId = m.id,
                        subtitleTypes = m.subtitleTypes,
                        subtitlePrefixes = m.subtitlePrefixes,
                        types = m.types,
                        idPrefixes = m.idPrefixes,
                        configurable = m.configurable,
                        configurationRequired = m.configurationRequired,
                        compatible = compatible,
                        compatibilityNote = note,
                        lastCheckedAt = now,
                        lastOkAt = now,
                        lastError = "",
                        catalogs = m.catalogs,
                    )
                    ManifestCheck.Ok(m, meta)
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
        addonId: String = addonIdentity(base),
    ): StreamResult = withContext(Dispatchers.IO) {
        if (!IMDB.matches(imdbId)) return@withContext StreamResult.Ok(emptyList())
        val id = if (series && season != null && episode != null) "$imdbId:$season:$episode" else imdbId
        val type = if (series) "series" else "movie"
        val url = resourceUrl(base, "stream", type, "$id.json") ?: return@withContext StreamResult.Failed("not a web address")
        when (val resp = fetch(streamHttp, url.toString())) {
            is FetchResult.Failed -> StreamResult.Failed(safeError(resp.reason))
            is FetchResult.Ok -> {
                val parsed = runCatching { Jsons.json.parseToJsonElement(resp.body) }.getOrNull()
                    ?: return@withContext StreamResult.Failed("bad response")
                StreamResult.Ok(parseStreams(parsed, addonName, addonId))
            }
        }
    }

    /**
     * Subtitles for a film (`tt…`) or an episode (`tt…:season:episode`). Checks [meta] capabilities when provided.
     * Rejects `file://`, loopback, and link-local subtitle URLs.
     */
    suspend fun fetchSubtitles(
        base: String,
        addonName: String,
        type: String,
        imdbId: String,
        season: Int? = null,
        episode: Int? = null,
        meta: AddonMeta? = null,
    ): List<ExternalSubtitle> = subtitleBatch(base, addonName, type, imdbId, season, episode, meta).hits

    internal data class SubtitleBatch(
        val hits: List<ExternalSubtitle> = emptyList(),
        val raw: Int = 0,
        val error: String? = null,
    )

    internal suspend fun subtitleBatch(
        base: String,
        addonName: String,
        type: String,
        imdbId: String,
        season: Int? = null,
        episode: Int? = null,
        meta: AddonMeta? = null,
    ): SubtitleBatch = withContext(Dispatchers.IO) {
        if (!IMDB.matches(imdbId) || (type == "series" && (season == null || episode == null)))
            return@withContext SubtitleBatch(error = "invalid title ID")
        if (!supportsSubtitles(meta, type)) return@withContext SubtitleBatch(error = "unsupported")
        val id = if (type == "series") "$imdbId:$season:$episode" else imdbId
        val url = resourceUrl(base, "subtitles", type, "$id.json") ?: return@withContext SubtitleBatch(error = "invalid address")
        val resp = fetch(streamHttp, url.toString())
        if (resp is FetchResult.Failed) return@withContext SubtitleBatch(error = resp.reason.substringBefore(" ("))
        val parsed = runCatching { Jsons.json.parseToJsonElement((resp as FetchResult.Ok).body) }.getOrNull()
        val arr = parsed?.at("subtitles").arr() ?: return@withContext SubtitleBatch(error = "invalid response")
        val addonId = addonIdentity(base)
        val seen = HashSet<String>()
        val hits = arr.mapIndexedNotNull { i, el ->
            val o = el as? JsonObject ?: return@mapIndexedNotNull null
            val subUrl = o["url"].str()?.trim() ?: return@mapIndexedNotNull null
            val httpUrl = subUrl.toHttpUrlOrNull() ?: return@mapIndexedNotNull null
            if (isLoopbackOrLinkLocal(httpUrl.host)) return@mapIndexedNotNull null
            if (httpUrl.scheme == "http" && !isLanHost(httpUrl.host)) return@mapIndexedNotNull null
            if (!seen.add(subUrl)) return@mapIndexedNotNull null
            val rawLang = (o["lang"].str() ?: o["language"].str()).orEmpty().trim()
            val langCode = SubtitleFetcher.normalizeLangCode(rawLang)
            val subId = "$addonId:$i:" + addonIdentity(subUrl)
            val name = (o["name"].str() ?: o["title"].str() ?: o["release"].str() ?: o["filename"].str())
                ?: langCode.ifEmpty { rawLang.ifEmpty { "Subtitle" } } + " ${i + 1}"
            val label = name + (if (o["hearingImpaired"].flag() == true || o["hearing_impaired"].flag() == true) " [HI]" else "") +
                (if (o["forced"].flag() == true) " [Forced]" else "")
            ExternalSubtitle(
                id = subId,
                url = subUrl,
                langCode = langCode,
                rawLang = rawLang,
                label = label.take(120),
                addonName = addonName,
            )
        }
        SubtitleBatch(hits, arr.size)
    }

    /** Convenience wrapper returning an empty list on failure. */
    suspend fun streams(base: String, addonName: String, series: Boolean, imdbId: String, season: Int? = null, episode: Int? = null): List<Source> =
        when (val r = fetchStreams(base, addonName, series, imdbId, season, episode)) {
            is StreamResult.Ok -> r.sources
            is StreamResult.Failed -> emptyList()
        }

    /**
     * Fetches a Stremio catalog (`/catalog/{type}/{id}.json`) with URL-encoded path segments, strict 1 MB cap,
     * and bounded item parsing suitable for 32-bit Android TVs.
     */
    suspend fun fetchCatalog(base: String, type: String, catalogId: String): CatalogResult = withContext(Dispatchers.IO) {
        val cleanType = type.trim().lowercase()
        if (cleanType != "movie" && cleanType != "series") return@withContext CatalogResult.Failed("unsupported type")
        val cleanId = catalogId.trim()
        if (cleanId.isEmpty()) return@withContext CatalogResult.Failed("empty catalog id")
        val url = resourceUrl(base, "catalog", cleanType, "$cleanId.json")
            ?: return@withContext CatalogResult.Failed("not a web address")
        when (val resp = fetch(catalogHttp, url.toString(), maxBytes = MAX_CATALOG_BYTES)) {
            is FetchResult.Failed -> CatalogResult.Failed(safeError(resp.reason))
            is FetchResult.Ok -> {
                val parsed = runCatching { Jsons.json.parseToJsonElement(resp.body) }.getOrNull()
                    ?: return@withContext CatalogResult.Failed("bad response")
                CatalogResult.Ok(parseCatalog(parsed, cleanType))
            }
        }
    }

    private sealed interface FetchResult {
        data class Ok(val body: String) : FetchResult
        data class Failed(val reason: String, val retryAfterSec: Int? = null) : FetchResult
    }

    private fun fetch(client: OkHttpClient, url: String, maxBytes: Long = MAX_BYTES): FetchResult {
        var current = url.toHttpUrlOrNull() ?: return FetchResult.Failed("not a web address")
        return try {
            var hops = 0
            while (true) {
                val req = Request.Builder().url(current).header("Accept", "application/json").build()
                client.newCall(req).execute().use { r ->
                    if (r.code in 300..399 && r.code != 304) {
                        val loc = r.header("Location")?.trim()
                        if (loc.isNullOrEmpty()) return FetchResult.Failed("HTTP ${r.code}")
                        if (++hops > MAX_REDIRECTS) return FetchResult.Failed("too many redirects")
                        val next = current.resolve(loc) ?: return FetchResult.Failed("bad redirect")
                        if (isLoopbackOrLinkLocal(next.host)) return FetchResult.Failed("blocked redirect")
                        if (!next.host.equals(current.host, ignoreCase = true) && privateHost(next.host)) {
                            return FetchResult.Failed("blocked redirect")
                        }
                        if (next.scheme == "http" && !privateHost(next.host)) {
                            return FetchResult.Failed("blocked redirect")
                        }
                        current = next
                        return@use
                    }
                    if (r.code == 429) {
                        val retryRaw = r.header("Retry-After")?.trim()
                        val retrySec = retryRaw?.toIntOrNull()?.takeIf { it > 0 }
                        val reason = when {
                            retrySec != null -> "HTTP 429 (retry after ${retrySec}s)"
                            !retryRaw.isNullOrEmpty() -> "HTTP 429 (retry after $retryRaw)"
                            else -> "HTTP 429"
                        }
                        return FetchResult.Failed(reason, retrySec)
                    }
                    if (!r.isSuccessful) return FetchResult.Failed("HTTP ${r.code}")
                    val body = r.body ?: return FetchResult.Failed("empty response")
                    if (body.contentLength() > maxBytes) return FetchResult.Failed("response too large")
                    val src = body.source()
                    src.request(maxBytes + 1)
                    if (src.buffer.size > maxBytes) return FetchResult.Failed("response too large")
                    return FetchResult.Ok(src.buffer.readUtf8())
                }
            }
            @Suppress("UNREACHABLE_CODE")
            FetchResult.Failed("didn't answer")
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
        private const val MAX_CATALOG_BYTES = 1L * 1024 * 1024
        private const val MAX_CATALOG_ITEMS = 60
        private const val MAX_REDIRECTS = 3
        val IMDB = Regex("^tt\\d{5,10}$")
        private val TMDB_PREFIX = Regex("(?i)^tmdb:(\\d+)$")
        private val YEAR_FOUR = Regex("\\b(19\\d{2}|20\\d{2})\\b")

        fun parseCatalog(e: JsonElement, fallbackType: String): List<CatalogItem> {
            val arr = e.at("metas").arr() ?: return emptyList()
            val out = ArrayList<CatalogItem>(minOf(arr.size, MAX_CATALOG_ITEMS))
            for (el in arr) {
                val o = el as? JsonObject ?: continue
                val type = (o["type"].str()?.trim()?.lowercase() ?: fallbackType)
                if (type != "movie" && type != "series") continue
                val rawId = o["id"].str()?.trim().orEmpty()
                val explicitImdb = o["imdb_id"].str()?.trim()?.lowercase()?.takeIf { IMDB.matches(it) }
                val idImdb = rawId.lowercase().takeIf { IMDB.matches(it) }
                val imdbId = explicitImdb ?: idImdb
                val tmdbFromId = TMDB_PREFIX.find(rawId)?.groupValues?.get(1)?.let { Tmdb.validTmdbId(it) }
                val tmdbExplicit = o["tmdb_id"].str()?.let { Tmdb.validTmdbId(it) }
                val tmdbId = tmdbExplicit ?: tmdbFromId
                val name = o["name"].str()?.trim().orEmpty().take(120)
                if (imdbId == null && tmdbId == null && name.isEmpty()) continue
                val rawYear = o["releaseInfo"].str() ?: o["year"].str()
                val year = rawYear?.let { YEAR_FOUR.find(it)?.groupValues?.get(1) }
                out += CatalogItem(type = type, imdbId = imdbId, tmdbId = tmdbId, name = name, year = year)
                if (out.size >= MAX_CATALOG_ITEMS) break
            }
            return out
        }

        internal fun supportsSubtitles(meta: AddonMeta?, type: String): Boolean {
            if (meta == null) return true
            val types = meta.subtitleTypes ?: meta.types
            val prefixes = meta.subtitlePrefixes ?: meta.idPrefixes
            return !meta.configurationRequired && (meta.resources.isEmpty() || "subtitles" in meta.resources) &&
                (types.isEmpty() || type in types) && (prefixes.isEmpty() || "tt" in prefixes)
        }

        const val MAX_ADDONS = 10

        const val AIOSTREAMS_CONFIGURE_URL = "https://aiostreams.elfhosted.com/stremio/configure"
        const val DUCK_TOOLS_URL = "https://duck-tools.pages.dev/"

        private val MANIFEST_SUFFIX = Regex("(?i)/manifest\\.json$")
        // Debrid service short names add-ons put in their stream names (no bare `en` to avoid `[EN+]` language tags).
        private const val SERVICES = "tb|trb|torbox|rd|ad|pm|dl|ed|oc|pkp|eb|easynews|nzb|usenet"
        /**
         * Explicit uncached markers: `⏳`, `⌛`, `❌`, `🔴`, `[TB download]`, `[TB⏳]`, "Uncached", "Not cached",
         * "Download to TorBox", and `⬇`/`📥` when not used as a file-size icon (e.g. `📥: 14.2 GB`, `⬇ 450 MB`).
         */
        private val UNCACHED_MARKERS = Regex(
            "(?i)⏳|⌛|❌|🔴|(?:⬇|📥)(?!\\s*:?\\s*\\d+(?:\\.\\d+)?\\s*(?:[kmgt]?i?b|mbps|kbps|gbps)\\b)|" +
                "\\buncached\\b|\\bnot[ ._-]?cached\\b|\\[\\s*(?:$SERVICES|en)\\s*(?:download|dl|⏳|⬇|❌)[^\\]]*\\]|" +
                "\\bdownload\\s+to\\b|\\bneeds?\\s+download\\b",
        )
        /** Strong cached markers: `[TB+]`, `TB+`, `[TB⚡]`, `[EN ⚡]`, `⚡`, "Instant", "Cached". */
        private val STRONG_CACHED_MARKERS = Regex(
            "(?i)⚡|\\[\\s*(?:$SERVICES)\\s*(?:\\+|⚡|✅|✔)\\s*\\]|\\[\\s*en\\s*⚡\\s*\\]|" +
                "(?<![a-z])(?:$SERVICES)\\+|\\binstant\\b|(?<!un)(?<!not )(?<!not-)(?<!not_)(?<!not\\.)\\bcached\\b",
        )
        /** Generic positive checkmarks used by some AIOStreams templates; explicit uncached markers take precedence. */
        private val SOFT_CACHED_MARKERS = Regex("✅|✔️|✔|🟢")
        /** A 40-hex torrent hash as its own path segment of a link (Torrentio, MediaFusion resolve links). */
        private val HASH_IN_PATH = Regex("(?i)(?:^|/)([0-9a-f]{40})(?:/|$)")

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
         * The add-on's base address from what a user pasted: `stremio://` becomes `https://` (or `http://` for LAN
         * hosts), a trailing `/manifest.json` or `/` is dropped, and non-empty query parameters are preserved safely
         * so query-based tokens are never silently truncated. Plain `http` is accepted only on the home network.
         */
        fun normalise(raw: String, isPrivateHost: (String) -> Boolean = ::privateHost): String? {
            var s = raw.trim().trim('"', '\'')
            val isStremio = s.startsWith("stremio://", ignoreCase = true)
            if (isStremio) s = "https://" + s.substring("stremio://".length)
            val parsed = s.toHttpUrlOrNull() ?: return null
            if (parsed.scheme == "http" && !isPrivateHost(parsed.host)) return null
            val scheme = if (isStremio && isLanHost(parsed.host)) "http" else parsed.scheme
            val cleanPath = MANIFEST_SUFFIX.replace(parsed.encodedPath, "").trimEnd('/')
            val rebuilt = parsed.newBuilder()
                .scheme(scheme)
                .encodedPath(cleanPath.ifEmpty { "/" })
                .fragment(null)
                .build()
                .toString()
            return if (parsed.encodedQuery == null) rebuilt.trimEnd('/') else rebuilt
        }

        /**
         * Builds an add-on resource URL by URL-encoding every path segment and preserving any query parameters
         * attached to [base].
         */
        fun resourceUrl(base: String, vararg segments: String): HttpUrl? {
            val parsed = base.toHttpUrlOrNull() ?: return null
            val cleanPath = MANIFEST_SUFFIX.replace(parsed.encodedPath, "").trimEnd('/')
            val b = parsed.newBuilder()
                .encodedPath(cleanPath.ifEmpty { "/" })
                .fragment(null)
            for (seg in segments) b.addPathSegment(seg)
            return b.build()
        }

        /** Redacts any secret URL/token fragments and caps an error message for storage or UI display. */
        fun safeError(reason: String): String =
            AppLog.redact(reason).replace(Regex("\\s+"), " ").trim().take(120)

        /** "Torrentio · torrentio.strem.fun": what Relay shows for an add-on; never the full address. */
        fun displayName(name: String, base: String): String = "$name · " + (base.toHttpUrlOrNull()?.host ?: "add-on")

        /** Safe non-secret 4-hex disambiguator derived from [addonIdentity], shown when 2+ add-ons share a host. */
        fun disambiguator(addonId: String): String = "#${addonId.take(4)}"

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

        internal fun isLoopbackOrLinkLocal(host: String): Boolean {
            val h = host.trim().trim('[', ']').lowercase()
            if (h.isEmpty()) return true
            if (h == "localhost" || h == "::1" || h == "0.0.0.0" || h == "::") return true
            if (h.startsWith("127.") || h.startsWith("169.254.") || h.startsWith("fe80:") || h.startsWith("fe80%")) return true
            if (!h.matches(Regex("^[0-9.]+$|^[0-9a-fA-F:]+$"))) return false
            return try {
                val a = InetAddress.getByName(h)
                a.isLoopbackAddress || a.isLinkLocalAddress || a.isAnyLocalAddress
            } catch (_: Exception) {
                false
            }
        }

        internal fun isLanHost(host: String): Boolean {
            if (isLoopbackOrLinkLocal(host)) return false
            val h = host.trim().trim('[', ']').lowercase()
            if (h.endsWith(".local")) return true
            if (!h.matches(Regex("^[0-9.]+$|^[0-9a-fA-F:]+$"))) return false
            return try {
                InetAddress.getByName(h).isSiteLocalAddress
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
            val resourceNames = resources.mapNotNull { r -> r.str() ?: (r as? JsonObject)?.get("name").str() }.distinct()
            val streams = resourceNames.any { it == "stream" }
            val subtitles = resourceNames.any { it == "subtitles" }
            val catalogs = parseManifestCatalogs(o["catalogs"])
            val finalResources = if (catalogs.isNotEmpty() && "catalog" !in resourceNames) {
                resourceNames + "catalog"
            } else {
                resourceNames
            }
            val resource = resources.filterIsInstance<JsonObject>().firstOrNull { it["name"].str() == "subtitles" }
            val metadataOnly = !streams && !subtitles && catalogs.isEmpty() && finalResources.any { it == "meta" || it == "catalog" }
            val hints = o["behaviorHints"] as? JsonObject
            val configurable = hints?.get("configurable")?.flag() == true
            val configurationRequired = hints?.get("configurationRequired")?.flag() == true
            val version = o["version"].str().orEmpty().take(32)
            val description = o["description"].str().orEmpty().take(300)
            val logo = o["logo"].str()?.takeIf { it.startsWith("https://") || it.startsWith("http://") }.orEmpty().take(500)
            val idPrefixes = o["idPrefixes"].arr()?.mapNotNull { it.str() }.orEmpty()
            return Manifest(
                id = id,
                name = name.take(60),
                types = types,
                streams = streams,
                metadataOnly = metadataOnly,
                subtitles = subtitles,
                subtitleTypes = resource?.get("types").arr()?.mapNotNull { it.str() },
                subtitlePrefixes = resource?.get("idPrefixes").arr()?.mapNotNull { it.str() },
                version = version,
                description = description,
                logo = logo,
                resources = finalResources,
                idPrefixes = idPrefixes,
                configurable = configurable,
                configurationRequired = configurationRequired,
                catalogs = catalogs,
            )
        }

        private fun parseManifestCatalogs(el: JsonElement?): List<AddonCatalogSummary> {
            val arr = el.arr() ?: return emptyList()
            val out = ArrayList<AddonCatalogSummary>()
            val seen = HashSet<String>()
            for (item in arr) {
                val obj = item as? JsonObject ?: continue
                val type = obj["type"].str()?.trim()?.lowercase() ?: continue
                if (type != "movie" && type != "series") continue
                val id = obj["id"].str()?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                val key = "$type:$id"
                if (!seen.add(key)) continue
                val name = obj["name"].str()?.trim().orEmpty().take(60)
                val extra = obj["extra"].arr().orEmpty()
                val requiresSearch = extra.any { ex ->
                    val eo = ex as? JsonObject ?: return@any false
                    eo["name"].str() == "search" && eo["isRequired"]?.flag() == true
                }
                out += AddonCatalogSummary(type = type, id = id.take(120), name = name, requiresSearch = requiresSearch)
                if (out.size >= 32) break
            }
            return out
        }

        /**
         * Whether an add-on's link is cached on TorBox, from structured hints or what the add-on writes in the stream's
         * name and title/description. Explicit uncached markers take precedence over generic checkmarks (`✅`, `✔`, `🟢`),
         * while conflicting strong cached + uncached markers return [Source.Readiness.UNVERIFIED].
         */
        fun directState(name: String, title: String, explicitCached: Boolean? = null): Pair<Source.Readiness, String> {
            if (explicitCached == true) return Source.Readiness.READY to "add-on marked it cached"
            if (explicitCached == false) return Source.Readiness.NEEDS_FETCH to "add-on marked it not cached"
            val text = "$name\n$title"
            val unc = UNCACHED_MARKERS.find(text)?.value?.trim()
            val strongCac = STRONG_CACHED_MARKERS.find(text)?.value?.trim()
            val softCac = SOFT_CACHED_MARKERS.find(text)?.value?.trim()
            return when {
                unc != null && strongCac == null -> Source.Readiness.NEEDS_FETCH to "add-on marked it not cached ($unc)"
                strongCac != null && unc == null -> Source.Readiness.READY to "add-on marked it cached ($strongCac)"
                strongCac != null -> Source.Readiness.UNVERIFIED to "add-on gave mixed marks ($strongCac, $unc)"
                softCac != null -> Source.Readiness.READY to "add-on marked it cached ($softCac)"
                else -> Source.Readiness.UNVERIFIED to "add-on didn't say whether it is cached"
            }
        }

        fun directReadiness(name: String, title: String): Source.Readiness = directState(name, title).first

        /** The torrent hash behind a link, when the add-on gives it as `infoHash` or in the link's path. */
        fun hashOf(infoHash: String?, url: String): String? =
            infoHash?.lowercase()?.takeIf { HASH.matches(it) }
                ?: url.toHttpUrlOrNull()?.encodedPath?.let { HASH_IN_PATH.find(it)?.groupValues?.get(1)?.lowercase() }

        /** Legacy raw-URL 12-hex hash (before canonical normalization), used only for Store init migration. */
        internal fun rawAddonIdentity(raw: String): String {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
                .digest(raw.trim().trimEnd('/').toByteArray(Charsets.UTF_8))
            return digest.take(6).joinToString("") { "%02x".format(it) }
        }

        /**
         * Stable, secret-free 12-hex identifier for one configured add-on address (normalized before hashing) so two
         * configurations sharing the same manifest name or host never collide on stream IDs, disabled state, or keys.
         */
        fun addonIdentity(base: String): String {
            val canonical = normalise(base) ?: base.trim().trimEnd('/')
            return rawAddonIdentity(canonical)
        }

        private fun explicitBoolean(el: JsonElement?): Boolean? {
            val p = el as? JsonPrimitive ?: return null
            if (p is kotlinx.serialization.json.JsonNull) return null
            return p.content.lowercase().toBooleanStrictOrNull()
        }

        fun parseStreams(e: JsonElement, addonName: String, addonId: String = addonName): List<Source> {
            val list = e.at("streams").arr() ?: return emptyList()
            return list.mapIndexedNotNull { i, s ->
                val o = s as? JsonObject ?: return@mapIndexedNotNull null
                val hints = o["behaviorHints"] as? JsonObject
                val name = o["name"].str().orEmpty()
                val rawTitle = o["title"].str().orEmpty()
                val rawDesc = o["description"].str().orEmpty()
                val primaryText = rawTitle.ifBlank { rawDesc }
                val details = listOf(rawTitle, rawDesc).filter { it.isNotBlank() }.distinct().joinToString("\n")
                val fileName = hints?.get("filename").str()
                val size = hints?.get("videoSize").long() ?: hints?.get("videoSize").str()?.toLongOrNull()
                val text = listOfNotNull(name, details, fileName).joinToString(" ")
                val traits = SourceParser.traits(text, size)
                // Some add-ons (PenguPlay) pack search tags after "|^|"; they are for machines, not people.
                val label = (fileName ?: primaryText.lineSequence().firstOrNull()?.trim()).orEmpty().ifEmpty { name }
                    .substringBefore("|^|").trim().take(200)
                val service = DebridService.detect(addonName, name, details)
                val binge = hints?.get("bingeGroup").str()
                val url = o["url"].str()
                val hash = o["infoHash"].str()?.lowercase()?.takeIf { HASH.matches(it) }
                val explicitCached = explicitBoolean((o["streamData"] as? JsonObject)?.get("cached"))
                    ?: explicitBoolean(hints?.get("cached"))
                val direct = directState(name, details, explicitCached)
                when {
                    url != null && (url.startsWith("https://") || url.startsWith("http://")) -> Source(
                        id = "addon:$addonId:$i", origin = Source.Origin.ADDON, originName = addonName,
                        kind = Source.Kind.DirectUrl(url, headersOf(hints), hashOf(o["infoHash"].str(), url)), traits = traits,
                        readiness = direct.first, label = label, bingeGroup = binge, why = direct.second, service = service,
                        addonId = addonId,
                    )
                    hash != null -> Source(
                        // The add-on is part of the id: two add-ons returning the same torrent must not share a list key.
                        id = "hash:$addonId:$hash:${o["fileIdx"].int() ?: -1}", origin = Source.Origin.ADDON, originName = addonName,
                        kind = Source.Kind.TorBoxHash(hash, o["fileIdx"].int(), fileName, size), traits = traits,
                        // Until TorBox says it is cached.
                        readiness = Source.Readiness.NEEDS_FETCH, label = label, bingeGroup = binge, service = service,
                        addonId = addonId,
                    )
                    // externalUrl (opens a browser) and ytId (YouTube) can't play here.
                    else -> null
                }
            }.distinctBy { listOf(it.id.substringBeforeLast(':'), it.label, it.traits.sizeBytes, it.traits.height, it.readiness, it.service) }
        }

        private fun looksLikeHtml(body: String): Boolean {
            val lead = body.trimStart().take(32).lowercase()
            return lead.startsWith("<!doctype") || lead.startsWith("<html")
        }

        private val HASH = Regex("^[0-9a-f]{40}$")
        private val BLOCKED_HEADERS = setOf("host", "range", "content-length", "transfer-encoding", "connection", "upgrade")

        private fun isValidHeaderName(name: String): Boolean =
            name.isNotEmpty() && name.length < 64 && name.all { it in '\u0021'..'\u007e' }

        private fun isValidHeaderValue(value: String): Boolean =
            value.length <= 1024 && value.all { it == '\t' || (it in '\u0020'..'\u007e') }

        private fun headersOf(hints: JsonObject?): Map<String, String> {
            val req = hints?.get("proxyHeaders").at("request") as? JsonObject ?: return emptyMap()
            return req.entries.mapNotNull { (k, v) ->
                val prim = v as? JsonPrimitive ?: return@mapNotNull null
                if (prim is kotlinx.serialization.json.JsonNull) return@mapNotNull null
                val s = prim.content
                if (!isValidHeaderName(k) || k.lowercase() in BLOCKED_HEADERS || !isValidHeaderValue(s)) null else k to s
            }.take(8).toMap()
        }
    }
}

object AddonInstallIntent {
    data class Parsed(val baseUrl: String, val host: String, val isLan: Boolean)

    fun parse(uri: String?): Parsed? {
        val raw = uri?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val isStremio = raw.startsWith("stremio://", ignoreCase = true)
        val isHttps = raw.startsWith("https://", ignoreCase = true)
        val isHttp = raw.startsWith("http://", ignoreCase = true)
        if (!isStremio && !isHttps && !isHttp) return null

        val candidate = when {
            isStremio -> "https://" + raw.substring("stremio://".length)
            else -> raw
        }
        val initial = candidate.toHttpUrlOrNull() ?: return null
        if (AddonClient.isLoopbackOrLinkLocal(initial.host)) return null
        val isLan = AddonClient.isLanHost(initial.host)
        if (isHttp && !isLan) return null

        val normalizedInput = if (isStremio && isLan) {
            "http://" + raw.substring("stremio://".length)
        } else {
            candidate
        }
        if (AddonClient.configurePageHint(normalizedInput) != null) return null
        val baseUrl = AddonClient.normalise(normalizedInput) ?: return null
        val parsed = baseUrl.toHttpUrlOrNull() ?: return null
        return Parsed(baseUrl = baseUrl, host = parsed.host, isLan = isLan)
    }
}
