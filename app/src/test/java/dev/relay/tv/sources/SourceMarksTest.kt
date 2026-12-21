package dev.relay.tv.sources

import dev.relay.tv.data.AddonClient
import dev.relay.tv.data.AudioCodec
import dev.relay.tv.data.DeviceCaps
import dev.relay.tv.data.Hdr
import dev.relay.tv.data.MediaTraits
import dev.relay.tv.data.Source
import dev.relay.tv.data.Source.Readiness
import dev.relay.tv.data.SourceFacts
import dev.relay.tv.data.SourceRank
import dev.relay.tv.data.SourcesLookup
import dev.relay.tv.data.TorBoxClient
import dev.relay.tv.data.VideoCodec
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Ready / Download first / Unverified / IPTV marks: what add-ons write, what TorBox says, and the order. */
class SourceMarksTest {
    private fun state(name: String, title: String = "") = AddonClient.directState(name, title).first

    @Test fun cachedMarksFromCommonAddOnFormats() {
        assertEquals(Readiness.READY, state("[TB+] Torrentio\n4k"))
        assertEquals(Readiness.READY, state("TB+ 4K"))
        assertEquals(Readiness.READY, state("[TB⚡] AIOStreams 2160p"))
        assertEquals(Readiness.READY, state("⚡ MediaFusion 4K"))
        assertEquals(Readiness.READY, state("Comet", "Instant · 4K"))
    }

    @Test fun uncachedMarksFromCommonAddOnFormats() {
        assertEquals(Readiness.NEEDS_FETCH, state("[TB download] Torrentio\n4k"))
        assertEquals(Readiness.NEEDS_FETCH, state("[TB⏳] AIOStreams 2160p"))
        assertEquals(Readiness.NEEDS_FETCH, state("⏳ MediaFusion"))
        assertEquals(Readiness.NEEDS_FETCH, state("Comet", "Uncached · 52 GB"))
        assertEquals(Readiness.NEEDS_FETCH, state("Add-on", "Not cached"))
    }

    @Test fun silentOrMixedLinksAreUnverifiedNotReady() {
        assertEquals(Readiness.UNVERIFIED, state("[TB] StremThru 4K"))
        assertEquals(Readiness.UNVERIFIED, state("Some add-on 4K", "Film.2024.2160p.WEB-DL.DDP5.1"))
        assertEquals(Readiness.UNVERIFIED, state("⚡ 4K", "Uncached"))
        // "WEB-DL" and "DD+" aren't service tags.
        assertEquals(Readiness.UNVERIFIED, state("WEB-DL DD+ 5.1"))
        // "[EN+]" is a language tag, not a debrid service; "[EN ⚡]" and "[EasyNews+]" are explicit.
        assertEquals(Readiness.UNVERIFIED, state("[EN+] Some release 1080p"))
        assertEquals(Readiness.READY, state("[EN ⚡] EasyNews 4K"))
        assertEquals(Readiness.READY, state("[EasyNews+] 4K"))
    }

    @Test fun aiostreamsFileSizeIconsAndCheckmarkPrecedence() {
        // Cached glyph + file-size icon (📥: 14.2 GB / ⬇ 450 MB) must stay READY, not UNVERIFIED.
        assertEquals(Readiness.READY, state("⚡ [TB+] AIOStreams 4K", "Film.2024.mkv\n📥: 14.2 GB · ⬇ 450 MB"))
        assertEquals(Readiness.READY, state("🟢 Duck Streams 4K", "Film.2024.mkv\n📥 12.4 GB"))
        assertEquals(Readiness.READY, state("✅ AIOStreams 1080p", "Film.2024.mkv"))
        // Explicit uncached markers take precedence over generic checkmarks (✅ / ✔ / 🟢).
        assertEquals(Readiness.NEEDS_FETCH, state("✅ ⏳ AIOStreams 4K", "Film.2024.mkv"))
        assertEquals(Readiness.NEEDS_FETCH, state("🟢 [TB download] 4K", "Film.2024.mkv"))
        assertEquals(Readiness.NEEDS_FETCH, state("✔ Uncached 4K", "Film.2024.mkv"))
        assertEquals(Readiness.NEEDS_FETCH, state("❌ 4K", "Film.2024.mkv"))
    }

    @Test fun theTorrentBehindALinkIsFoundInTheFieldOrThePath() {
        val h = "c".repeat(40)
        assertEquals(h, AddonClient.hashOf(h.uppercase(), "https://x.example/play"))
        assertEquals(h, AddonClient.hashOf(null, "https://torrentio.example/resolve/torbox/KEY/$h/Film.mkv/0"))
        assertEquals(null, AddonClient.hashOf(null, "https://aio.example/playback/abc"))
    }

    @Test fun rankingAtEqualQualityIsReadyIptvUnverifiedDownloadFirst() {
        val q = MediaTraits(height = 2160)
        fun s(id: String, r: Readiness) = Source(id, if (r == Readiness.IPTV) Source.Origin.IPTV else Source.Origin.ADDON, id, Source.Kind.Iptv(id), q, r, id)
        val caps = DeviceCaps(dolbyVision = true, hevc = true, av1 = true)
        val order = SourceRank.rank(listOf(s("f", Readiness.NEEDS_FETCH), s("u", Readiness.UNVERIFIED), s("i", Readiness.IPTV), s("r", Readiness.READY)), caps)
        assertEquals(listOf("r", "i", "u", "f"), order.map { it.id })
    }

    @Test fun torBoxAnswersForLinksThatNameTheirTorrentAndAFailedCheckIsUnverified() = runBlocking {
        val cached = "a".repeat(40)
        val notCached = "b".repeat(40)
        var fail = false
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path!!
                return when {
                    p == "/addon/manifest.json" -> MockResponse().setBody("""{"id":"x","name":"Links","resources":["stream"],"types":["movie"]}""")
                    p.startsWith("/addon/stream/") -> MockResponse().setBody("""{"streams":[
                        {"name":"Links 4K","title":"Film.2160p","url":"https://r.example/resolve/torbox/K/$cached/f.mkv/0"},
                        {"name":"[TB+] Links 4K","title":"Film.2160p.HDR","url":"https://r.example/resolve/torbox/K/$notCached/f.mkv/0"},
                        {"name":"Links 1080p","title":"Film.1080p","infoHash":"${"d".repeat(40)}"}]}""")
                    p.startsWith("/v1/api/torrents/checkcached") ->
                        if (fail) MockResponse().setResponseCode(429).setHeader("Retry-After", "30")
                        else MockResponse().setBody("""{"success":true,"error":null,"detail":"ok","data":{"$cached":{"name":"F","size":1,"hash":"$cached","files":[]}}}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val iptv = Source("iptv:1", Source.Origin.IPTV, "IPTV", Source.Kind.Iptv("1"), MediaTraits(height = 1080), Readiness.IPTV, "x")
            val q = SourcesLookup.Query(tv = false, title = "Film", year = null, imdbId = "tt0000001", iptv = iptv)
            val base = server.url("/addon").toString().trimEnd('/')
            val found = SourcesLookup(TorBoxClient(OkHttpClient(), server.url("/")), AddonClient(OkHttpClient())).find(q, "key", listOf(base))
            val byHash = found.associateBy { (it.kind as? Source.Kind.DirectUrl)?.infoHash ?: (it.kind as? Source.Kind.TorBoxHash)?.infoHash }
            assertEquals("TorBox has it, though the add-on said nothing", Readiness.READY, byHash[cached]!!.readiness)
            assertEquals("TorBox's answer beats the add-on's [TB+]", Readiness.NEEDS_FETCH, byHash[notCached]!!.readiness)
            assertEquals(Readiness.NEEDS_FETCH, byHash["d".repeat(40)]!!.readiness)

            fail = true
            val failed = SourcesLookup(TorBoxClient(OkHttpClient(), server.url("/")), AddonClient(OkHttpClient())).find(q, "key", listOf(base))
            val torrent = failed.first { it.kind is Source.Kind.TorBoxHash }
            assertEquals(Readiness.UNVERIFIED, torrent.readiness)
            assertTrue(torrent.why!!, torrent.why!!.contains("RATE_LIMIT"))
            // Links keep what the add-on wrote when TorBox can't be asked.
            assertEquals(Readiness.READY, failed.first { (it.kind as? Source.Kind.DirectUrl)?.infoHash == notCached }.readiness)
        } finally {
            server.shutdown()
        }
    }

    @Test fun detailsSayWhatIsKnownAndNeverTheLink() {
        val s = Source(
            "a", Source.Origin.ADDON, "AIOStreams",
            Source.Kind.DirectUrl("https://cdn.example/secret-token/f.mkv", infoHash = "e".repeat(40)),
            MediaTraits(height = 2160, hdr = Hdr.DOLBY_VISION, dvProfile = 5, video = VideoCodec.HEVC, audio = AudioCodec.TRUEHD, atmos = true, channels = 8, sizeBytes = 60_000_000_000L, languages = listOf("ENG", "HIN")),
            Readiness.READY, "Film.2024.2160p.DV.TrueHD.Atmos-GRP", why = "add-on marked it cached (⚡)",
        )
        val caps = DeviceCaps(dolbyVision = false, hevc = true, av1 = false, bandwidthBps = 50_000_000)
        val lines = SourceFacts.lines(s, caps, 7200).toMap()
        assertEquals("add-on marked it cached (⚡)", lines["State"])
        assertEquals("cdn.example", lines["Host"])
        assertTrue(lines["Video"]!!.contains("Dolby Vision profile 5"))
        assertEquals("TrueHD · 7.1 · Atmos", lines["Audio"])
        assertEquals("66.7 Mbps", lines["Average bitrate"])
        assertTrue(lines["Your connection"]!!.contains("may not keep up"))
        assertEquals("Dolby Vision profile 5 needs a Dolby Vision TV", lines["On this TV"])
        assertTrue(lines.values.none { it.contains("secret-token") })
    }
}
