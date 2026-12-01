package dev.relay.tv.player

import dev.relay.tv.data.PlayItem
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Origin-scoped external add-on headers for playback. Applies add-on `proxyHeaders` strictly to requests on the
 * selected external source's scheme/host/port (covering HLS master playlists, variant playlists, decryption keys,
 * and media segments on that origin), and clears them immediately for cross-origin hosts, subsequent items
 * without headers, or IPTV fallback URLs (`attempt >= item.externalUrls`).
 */
object SourceHeaders {
    data class Origin(val scheme: String, val host: String, val port: Int)
    data class Scope(val origin: Origin, val headers: Map<String, String>)

    fun originOf(url: String): Origin? {
        val parsed = url.toHttpUrlOrNull() ?: return null
        return Origin(parsed.scheme.lowercase(), parsed.host.lowercase(), parsed.port)
    }

    fun scopeFor(item: PlayItem?, attempt: Int): Scope? {
        if (item == null || attempt < 0 || attempt >= item.externalUrls) return null
        val activeUrl = item.urls.getOrNull(attempt) ?: return null
        val hdrs = item.urlHeaders[activeUrl]?.takeIf { it.isNotEmpty() } ?: return null
        val origin = originOf(activeUrl) ?: return null
        return Scope(origin, hdrs)
    }

    fun headersForRequest(scope: Scope?, requestUrl: String): Map<String, String> {
        if (scope == null || scope.headers.isEmpty()) return emptyMap()
        val reqOrigin = originOf(requestUrl) ?: return emptyMap()
        return if (reqOrigin == scope.origin) scope.headers else emptyMap()
    }
}
