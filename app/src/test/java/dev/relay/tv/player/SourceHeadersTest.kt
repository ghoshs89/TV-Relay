package dev.relay.tv.player

import dev.relay.tv.data.PlayItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SourceHeadersTest {
    @Test fun hlsVariantPlaylistsKeysAndSegmentsShareOriginHeaders() {
        val extUrl = "https://cdn.example:8443/hls/master.m3u8?token=abc"
        val iptvUrl = "https://cdn.example:8443/movie/user/pass/100001.ts"
        val headers = mapOf("X-Relay-Auth" to "secret-hdr", "Referer" to "https://addon.example")
        val item = PlayItem(
            key = "movie:1",
            kind = "movie",
            title = "Protected HLS",
            streamId = "1",
            ext = "m3u8",
            urls = listOf(extUrl, iptvUrl),
            externalUrls = 1,
            urlHeaders = mapOf(extUrl to headers),
        )

        val scope = SourceHeaders.scopeFor(item, attempt = 0)
        assertEquals(headers, SourceHeaders.headersForRequest(scope, extUrl))
        assertEquals(headers, SourceHeaders.headersForRequest(scope, "https://cdn.example:8443/hls/720p/variant.m3u8"))
        assertEquals(headers, SourceHeaders.headersForRequest(scope, "https://cdn.example:8443/hls/enc.key"))
        assertEquals(headers, SourceHeaders.headersForRequest(scope, "https://cdn.example:8443/hls/seg0.ts"))

        // Cross-origin or port mismatch receives no add-on headers.
        assertEquals(emptyMap<String, String>(), SourceHeaders.headersForRequest(scope, "https://other-cdn.example:8443/hls/seg0.ts"))
        assertEquals(emptyMap<String, String>(), SourceHeaders.headersForRequest(scope, "https://cdn.example:9000/hls/seg0.ts"))
        assertEquals(emptyMap<String, String>(), SourceHeaders.headersForRequest(scope, "http://cdn.example:8443/hls/seg0.ts"))

        // Switching to IPTV fallback (even on the same origin!) clears headers completely.
        val fallbackScope = SourceHeaders.scopeFor(item, attempt = 1)
        assertNull(fallbackScope)
        assertEquals(emptyMap<String, String>(), SourceHeaders.headersForRequest(fallbackScope, iptvUrl))
    }
}
