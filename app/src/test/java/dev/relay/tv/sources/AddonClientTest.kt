package dev.relay.tv.sources

import dev.relay.tv.data.AddonClient
import dev.relay.tv.data.Jsons
import dev.relay.tv.data.Source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AddonClientTest {
    @Test fun pastedAddressesAreNormalised() {
        assertEquals("https://addon.example/abc", AddonClient.normalise("stremio://addon.example/abc/manifest.json"))
        assertEquals("https://addon.example/abc", AddonClient.normalise(" https://addon.example/abc/ "))
        // Plain http only on the home network.
        assertNull(AddonClient.normalise("http://addon.example/abc"))
        assertEquals("http://192.168.1.20:7000", AddonClient.normalise("http://192.168.1.20:7000/manifest.json"))
        assertNull(AddonClient.normalise("not a url"))
        assertEquals("Torrentio · addon.example", AddonClient.displayName("Torrentio", "https://addon.example/secret-key-in-path"))
    }

    @Test fun manifestMustOfferStreams() {
        val m = AddonClient.parseManifest(Jsons.json.parseToJsonElement(
            """{"id":"org.example","name":"Example","types":["movie","series"],"resources":["catalog",{"name":"stream","types":["movie"]}]}""",
        ))!!
        assertTrue(m.streams)
        val noStreams = AddonClient.parseManifest(Jsons.json.parseToJsonElement("""{"id":"x","name":"X","resources":["catalog"]}"""))!!
        assertFalse(noStreams.streams)
    }

    @Test fun streamsBecomeSources() {
        val hash = "a".repeat(40)
        val json = """{"streams":[
          {"name":"TorBox\n4K","title":"Film.2019.2160p.DV.HDR10.HEVC.TrueHD.7.1\n💾 18.2 GB","url":"https://cdn.example/f.mkv",
           "behaviorHints":{"bingeGroup":"grp-4k","proxyHeaders":{"request":{"User-Agent":"X","Host":"evil"}}}},
          {"name":"Torrentio 1080p","title":"Film.2019.1080p.WEB-DL.DDP5.1","infoHash":"${hash.uppercase()}","fileIdx":2,
           "behaviorHints":{"filename":"Film.2019.1080p.mkv","videoSize":3000000000}},
          {"name":"Trailer","ytId":"abc"},
          {"name":"Browser","externalUrl":"https://example.com"}
        ]}"""
        val list = AddonClient.parseStreams(Jsons.json.parseToJsonElement(json), "Example")
        assertEquals(2, list.size)
        val direct = list[0]
        // "TorBox 4K" says nothing about caching: unverified, not guessed as ready.
        assertEquals(Source.Readiness.UNVERIFIED, direct.readiness)
        assertEquals(2160, direct.traits.height)
        assertEquals("grp-4k", direct.bingeGroup)
        val k = direct.kind as Source.Kind.DirectUrl
        assertEquals(mapOf("User-Agent" to "X"), k.headers)
        val torrent = list[1]
        assertEquals(Source.Readiness.NEEDS_FETCH, torrent.readiness)
        val h = torrent.kind as Source.Kind.TorBoxHash
        assertEquals(hash, h.infoHash)
        assertEquals(2, h.fileIdx)
        assertEquals(3_000_000_000L, torrent.traits.sizeBytes)
    }

    @Test fun detectsConfigurePagesAndNormalisesQueryManifestUrls() {
        assertTrue(AddonClient.configurePageHint("https://aiostreams.elfhosted.com/stremio/configure") != null)
        assertTrue(AddonClient.configurePageHint("https://duck-tools.pages.dev/") != null)
        assertTrue(AddonClient.configurePageHint("https://duck-tools.pages.dev/quickstart") != null)
        assertNull(AddonClient.configurePageHint("https://aiostreams.elfhosted.com/stremio/enc-cfg-123/manifest.json"))
        // Non-empty query parameters are preserved safely so token parameters are never silently truncated.
        val normalized = AddonClient.normalise("https://aiostreams.elfhosted.com/stremio/enc-cfg-123/manifest.json?token=secret12345")
        assertEquals("https://aiostreams.elfhosted.com/stremio/enc-cfg-123?token=secret12345", normalized)
        assertEquals(
            "https://aiostreams.elfhosted.com/stremio/enc-cfg-123/manifest.json?token=secret12345",
            AddonClient.resourceUrl(normalized!!, "manifest.json").toString(),
        )
        assertEquals(
            "https://aiostreams.elfhosted.com/stremio/enc-cfg-123/catalog/movie/top%2F250%20picks.json?token=secret12345",
            AddonClient.resourceUrl(normalized, "catalog", "movie", "top/250 picks.json").toString(),
        )
        val longToken = "a".repeat(1200)
        assertEquals(
            "https://aiostreams.elfhosted.com/stremio/$longToken",
            AddonClient.normalise("stremio://aiostreams.elfhosted.com/stremio/$longToken/manifest.json"),
        )
        val secrets = dev.relay.tv.data.SourceSecrets.of(listOf(normalized))
        assertTrue(secrets.contains("secret12345"))
    }

    @Test fun dedupeCollapsesExactDuplicatesPreservesSameHostAndRemapsMeta() {
        val rawDup1 = "https://pengu.uk/manifest.json"
        val rawDup2 = "stremio://PENGU.UK/"
        val torrentioRd = "https://torrentio.strem.fun/realdebrid=aaa"
        val torrentioTb = "https://torrentio.strem.fun/torbox=bbb"

        val legacyRawId = AddonClient.rawAddonIdentity(rawDup1)
        val canonPenguId = AddonClient.addonIdentity("https://pengu.uk")
        val rdId = AddonClient.addonIdentity(torrentioRd)
        val tbId = AddonClient.addonIdentity(torrentioTb)

        // Two distinct configs on the same host get distinct IDs and safe non-secret disambiguators.
        assertTrue(rdId != tbId)
        assertTrue(AddonClient.disambiguator(rdId).startsWith("#"))
        assertEquals(5, AddonClient.disambiguator(rdId).length)

        // One duplicate disabled + one enabled => surviving canonical entry stays enabled.
        val legacyMeta = dev.relay.tv.data.AddonMeta(id = legacyRawId, name = "PenguPlay", lastCheckedAt = 1_000L)
        val res = dev.relay.tv.data.AddonUrls.dedupe(
            urls = listOf(rawDup1, rawDup2, torrentioRd, torrentioTb),
            disabledIds = setOf(legacyRawId, rdId),
            metas = mapOf(legacyRawId to legacyMeta, "orphan123456" to dev.relay.tv.data.AddonMeta(id = "orphan123456", name = "Gone")),
        )
        assertEquals(listOf("https://pengu.uk", torrentioRd, torrentioTb), res.urls)
        assertEquals(setOf(rdId), res.disabledIds)
        assertEquals(setOf(canonPenguId), res.metas.keys)
        assertEquals("PenguPlay", res.metas[canonPenguId]?.name)
        assertEquals(canonPenguId, res.metas[canonPenguId]?.id)

        // When ALL collapsed copies were disabled, surviving entry stays disabled.
        val allDisabled = dev.relay.tv.data.AddonUrls.dedupe(
            urls = listOf(rawDup1, rawDup2),
            disabledIds = setOf(legacyRawId, canonPenguId),
        )
        assertEquals(setOf(canonPenguId), allDisabled.disabledIds)
    }

    @Test fun aiostreamsCachedAndUncachedDirectUrlsGetAccurateReadiness() {
        val json = """{"streams":[
          {"name":"⚡ [TB+] AIOStreams\n2160p","description":"Film.2024.2160p.DV.HDR.HEVC\n💾 16.4 GB","url":"https://aiostreams.elfhosted.com/resolve/cached"},
          {"name":"⏳ [TB Download] AIOStreams\n2160p","description":"Film.2024.2160p.REMUX\nUncached · 💾 52.0 GB","url":"https://aiostreams.elfhosted.com/resolve/uncached"}
        ]}"""
        val list = AddonClient.parseStreams(Jsons.json.parseToJsonElement(json), "AIOStreams")
        assertEquals(2, list.size)
        assertEquals(Source.Readiness.READY, list[0].readiness)
        assertEquals(Source.Readiness.NEEDS_FETCH, list[1].readiness)
    }

    @Test fun stylizedUnicodeBadgesAndMetadataOnlyManifestsAreHandled() {
        val meta = AddonClient.parseManifest(Jsons.json.parseToJsonElement(
            """{"id":"aio-metadata","name":"Duck Streams (AIOMetadata)","resources":["catalog","meta","subtitles"],"types":["movie","series"]}""",
        ))!!
        assertFalse(meta.streams)
        assertTrue(meta.metadataOnly)

        val json = """{"streams":[
          {"name":"𝟰𝗞 ᵈᵛ ⁄  ʰᵈʳ","description":"▫ BluRay Remux · 57 GB\n▫ TrueHD · Atmos 7.1\n▫ [TB] StremThru Torz","url":"https://streams.example/1"},
          {"name":"𝗙𝗛𝗗  ","description":"▫ BluRay · 2 GB\n▫ OPUS 5.1\n▫ [TB] StremThru Torz","url":"https://streams.example/2"}
        ]}"""
        val list = AddonClient.parseStreams(Jsons.json.parseToJsonElement(json), "AIOStreams")
        assertEquals(2, list.size)
        assertEquals(2160, list[0].traits.height)
        assertEquals(dev.relay.tv.data.Hdr.DOLBY_VISION, list[0].traits.hdr)
        // A bare "[TB]" tag doesn't say whether TorBox has it.
        assertEquals(Source.Readiness.UNVERIFIED, list[0].readiness)
        assertEquals(1080, list[1].traits.height)
        assertEquals(Source.Readiness.UNVERIFIED, list[1].readiness)
    }

    @Test fun debridServiceInDescriptionAndProxyHeaderSanitization() {
        val json = """{"streams":[
          {"name":"4K","description":"[RD+] Same.Release.mkv","url":"https://rd.example/1",
           "behaviorHints":{"filename":"Same.Release.mkv","proxyHeaders":{"request":{"X-Ok":"abc","Bad\nName":"x","Range":"bytes=0-1","Null":null}}}},
          {"name":"4K","description":"[TB+] Same.Release.mkv","url":"https://tb.example/1",
           "behaviorHints":{"filename":"Same.Release.mkv"}}
        ]}"""
        val list = AddonClient.parseStreams(Jsons.json.parseToJsonElement(json), "AIOStreams")
        assertEquals(2, list.size)
        assertEquals(dev.relay.tv.data.DebridService.REAL_DEBRID, list[0].service)
        assertEquals(dev.relay.tv.data.DebridService.TORBOX, list[1].service)
        val hdrs = (list[0].kind as Source.Kind.DirectUrl).headers
        assertEquals(mapOf("X-Ok" to "abc"), hdrs)
    }

    @Test fun subtitleOnlyManifestIsAcceptedAndCatalogOnlyIsRejected() = kotlinx.coroutines.runBlocking {
        val server = okhttp3.mockwebserver.MockWebServer()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): okhttp3.mockwebserver.MockResponse = when (request.path) {
                "/subs/manifest.json" -> okhttp3.mockwebserver.MockResponse()
                    .setBody("""{"id":"org.subs","name":"OpenSubtitles","resources":["subtitles"],"types":["movie","series"]}""")
                "/cat/manifest.json" -> okhttp3.mockwebserver.MockResponse()
                    .setBody("""{"id":"org.cat","name":"CatalogOnly","resources":["catalog","meta"],"types":["movie"]}""")
                else -> okhttp3.mockwebserver.MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val http = okhttp3.OkHttpClient.Builder()
                .dns(object : okhttp3.Dns { override fun lookup(hostname: String) = listOf(java.net.InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))) })
                .build()
            val client = AddonClient(http)
            val port = server.port

            val subsRes = client.manifest("http://addon.example.test:$port/subs")
            assertTrue(subsRes is AddonClient.ManifestCheck.Ok)
            val ok = subsRes as AddonClient.ManifestCheck.Ok
            assertTrue(ok.manifest.subtitles)
            assertFalse(ok.manifest.streams)
            assertEquals("Subtitles only", ok.meta?.compatibilityNote)

            val catRes = client.manifest("http://addon.example.test:$port/cat")
            assertTrue(catRes is AddonClient.ManifestCheck.Rejected)
        } finally {
            server.shutdown()
        }
    }

    @Test fun rateLimit429ParsesRetryAfterAndRedirectsRejectSsrf() = kotlinx.coroutines.runBlocking {
        val server = okhttp3.mockwebserver.MockWebServer()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): okhttp3.mockwebserver.MockResponse = when (request.path) {
                "/rl/manifest.json" -> okhttp3.mockwebserver.MockResponse()
                    .setResponseCode(429)
                    .addHeader("Retry-After", "30")
                "/ssrf-loopback/manifest.json" -> okhttp3.mockwebserver.MockResponse()
                    .setResponseCode(302)
                    .addHeader("Location", "http://127.0.0.1/secret")
                "/ssrf-linklocal/manifest.json" -> okhttp3.mockwebserver.MockResponse()
                    .setResponseCode(302)
                    .addHeader("Location", "http://169.254.169.254/latest/meta-data")
                "/ssrf-private/manifest.json" -> okhttp3.mockwebserver.MockResponse()
                    .setResponseCode(302)
                    .addHeader("Location", "http://192.168.1.50/manifest.json")
                "/ssrf-http-public/manifest.json" -> okhttp3.mockwebserver.MockResponse()
                    .setResponseCode(302)
                    .addHeader("Location", "http://other.example.com/manifest.json")
                else -> okhttp3.mockwebserver.MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val http = okhttp3.OkHttpClient.Builder()
                .dns(object : okhttp3.Dns { override fun lookup(hostname: String) = listOf(java.net.InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))) })
                .build()
            val client = AddonClient(http)
            val port = server.port

            val rl = client.manifest("http://addon.example.test:$port/rl") as AddonClient.ManifestCheck.Rejected
            assertEquals(30, rl.retryAfterSec)
            assertTrue(rl.reason.contains("429"))

            for (path in listOf("ssrf-loopback", "ssrf-linklocal", "ssrf-private", "ssrf-http-public")) {
                val r = client.manifest("http://addon.example.test:$port/$path")
                assertTrue("$path should be rejected", r is AddonClient.ManifestCheck.Rejected)
                assertTrue((r as AddonClient.ManifestCheck.Rejected).reason.contains("blocked"))
            }
        } finally {
            server.shutdown()
        }
    }
}
