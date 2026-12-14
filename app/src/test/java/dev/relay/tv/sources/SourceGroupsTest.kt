package dev.relay.tv.sources

import dev.relay.tv.data.AddonClient
import dev.relay.tv.data.DebridService
import dev.relay.tv.data.Jsons
import dev.relay.tv.data.MediaTraits
import dev.relay.tv.data.Source
import dev.relay.tv.data.Source.Readiness
import dev.relay.tv.data.SourceGroups
import dev.relay.tv.data.SourcesLookup
import dev.relay.tv.data.TorBoxClient
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The legends on Choose a source (colours and places as filters), and which service a copy plays through. */
class SourceGroupsTest {
    private fun copy(id: String, place: String, r: Readiness) =
        Source(id, if (place == "IPTV") Source.Origin.IPTV else Source.Origin.ADDON, place, Source.Kind.Iptv(id), MediaTraits(), r, id)

    private val all = listOf(
        copy("1", "IPTV", Readiness.IPTV),
        copy("2", "Torrentio TB", Readiness.READY),
        copy("3", "Torrentio TB", Readiness.NEEDS_FETCH),
        copy("4", "PenguPlay", Readiness.UNVERIFIED),
        copy("5", "Torrentio RD", Readiness.READY),
    )

    @Test fun iptvCopiesAreDrawnAsReady() {
        assertEquals(SourceGroups.Dot.READY, SourceGroups.dot(Readiness.IPTV))
        assertEquals(SourceGroups.Dot.READY, SourceGroups.dot(Readiness.READY))
        assertEquals(SourceGroups.Dot.UNVERIFIED, SourceGroups.dot(Readiness.UNVERIFIED))
    }

    @Test fun aLegendShowsOnlyThoseCopiesAndTheyCombine() {
        val ready = SourceGroups.apply(all, SourceGroups.Filter(dot = SourceGroups.Dot.READY))
        assertEquals(listOf("1", "2", "5"), ready.map { it.id })
        val tbReady = SourceGroups.apply(all, SourceGroups.Filter(SourceGroups.Dot.READY, "Torrentio TB"))
        assertEquals(listOf("2"), tbReady.map { it.id })
        assertEquals(all, SourceGroups.apply(all, SourceGroups.Filter()))
        assertTrue(SourceGroups.apply(all, SourceGroups.Filter(SourceGroups.Dot.NEEDS_FETCH, "PenguPlay")).isEmpty())
    }

    @Test fun countsFollowTheOtherFilterAndIptvComesFirst() {
        assertEquals(mapOf(SourceGroups.Dot.READY to 3, SourceGroups.Dot.NEEDS_FETCH to 1, SourceGroups.Dot.UNVERIFIED to 1), SourceGroups.dotCounts(all, SourceGroups.Filter()))
        assertEquals(
            mapOf(SourceGroups.Dot.READY to 1, SourceGroups.Dot.NEEDS_FETCH to 1, SourceGroups.Dot.UNVERIFIED to 0),
            SourceGroups.dotCounts(all, SourceGroups.Filter(place = "Torrentio TB")),
        )
        assertEquals(
            listOf("IPTV" to 1, "Torrentio TB" to 1, "PenguPlay" to 0, "Torrentio RD" to 1),
            SourceGroups.placeCounts(all, SourceGroups.Filter(dot = SourceGroups.Dot.READY)),
        )
    }

    @Test fun theServiceIsReadFromTheAddOnAndStreamNames() {
        assertEquals(DebridService.REAL_DEBRID, DebridService.detect("Torrentio RD", ""))
        assertEquals(DebridService.TORBOX, DebridService.detect("Torrentio TB", ""))
        assertEquals(DebridService.TORBOX, DebridService.detect("Add-on", "[TB+] 4K"))
        assertEquals(DebridService.REAL_DEBRID, DebridService.detect("Add-on", "Real-Debrid 1080p"))
        assertEquals(DebridService.ALL_DEBRID, DebridService.detect("AIOStreams", "AD+ 1080p"))
        assertNull(DebridService.detect("PenguPlay", "1080p"))
        assertNull("a word that contains the letters is not a service", DebridService.detect("Ads and Downloads", "Heard Pmwave"))
        assertEquals("the add-on's own name is read first", DebridService.REAL_DEBRID, DebridService.detect("Torrentio RD", "[TB+] x"))
    }

    @Test fun packedTagsAreCutFromNamesAndTwoAddOnsDoNotShareAKey() {
        val hash = "c".repeat(40)
        val json = Jsons.json.parseToJsonElement(
            """{"streams":[
              {"name":"P 1080p","title":"Friends.S01E01.1080p.mkv|^|1080pMKVx","url":"https://x.example/a"},
              {"name":"P 1080p","title":"Friends.S01E01.1080p.mkv|^|1080pMKVx","url":"https://x.example/b"},
              {"name":"T","title":"Film.1080p","infoHash":"$hash"}]}""",
        )
        val a = AddonClient.parseStreams(json, "Torrentio RD", "id-a")
        val b = AddonClient.parseStreams(json, "Torrentio TB", "id-b")
        assertEquals("the packed tail is gone", "Friends.S01E01.1080p.mkv", a.first().label)
        assertEquals("identical copies from one add-on show once", 2, a.size)
        assertTrue(a.map { it.id }.toSet().intersect(b.map { it.id }.toSet()).isEmpty())
        assertEquals(DebridService.REAL_DEBRID, a.first().service)
    }

    @Test fun torBoxsCacheAnswerIsNotUsedForAnotherServicesLink() = runBlocking {
        val hash = "a".repeat(40)
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path!!
                return when {
                    p == "/rd/manifest.json" -> MockResponse().setBody("""{"id":"rd","name":"Torrentio RD","resources":["stream"],"types":["movie"]}""")
                    p == "/tb/manifest.json" -> MockResponse().setBody("""{"id":"tb","name":"Torrentio TB","resources":["stream"],"types":["movie"]}""")
                    p.startsWith("/rd/stream/") ->
                        MockResponse().setBody("""{"streams":[{"name":"x","title":"Film.1080p.WEB","url":"https://r.example/resolve/realdebrid/k/$hash/f.mkv/0"}]}""")
                    p.startsWith("/tb/stream/") ->
                        MockResponse().setBody("""{"streams":[{"name":"x","title":"Film.1080p.WEB","url":"https://r.example/resolve/torbox/k/$hash/f.mkv/0"}]}""")
                    p.startsWith("/v1/api/torrents/checkcached") ->
                        MockResponse().setBody("""{"success":true,"error":null,"detail":"ok","data":{"$hash":{"name":"F","size":1,"hash":"$hash","files":[]}}}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val iptv = Source("iptv:1", Source.Origin.IPTV, "IPTV", Source.Kind.Iptv("1"), MediaTraits(height = 1080), Readiness.IPTV, "x")
            val q = SourcesLookup.Query(tv = false, title = "Film", year = null, imdbId = "tt0000001", iptv = iptv)
            val found = SourcesLookup(TorBoxClient(OkHttpClient(), server.url("/")), AddonClient(OkHttpClient()))
                .find(q, "key", listOf(server.url("/rd").toString().trimEnd('/'), server.url("/tb").toString().trimEnd('/')))
            val rd = found.first { it.originName == "Torrentio RD" }
            val tb = found.first { it.originName == "Torrentio TB" }
            assertEquals("TorBox has the torrent, and says so for a TorBox link", Readiness.READY, tb.readiness)
            assertEquals("a Real-Debrid link keeps what its add-on wrote", Readiness.UNVERIFIED, rd.readiness)
            assertFalse(rd.why!!, rd.why!!.contains("TorBox confirmed"))
        } finally {
            server.shutdown()
        }
    }

    @Test fun qualityChipAndLanguageFiltersWorkWithCounts() {
        val s4kHdr = Source(
            "4k", Source.Origin.ADDON, "AIOStreams", Source.Kind.Iptv("4k"),
            MediaTraits(height = 2160, hdr = dev.relay.tv.data.Hdr.HDR10, languages = listOf("ENG", "BEN")),
            Readiness.READY, "4k",
        )
        val s1080 = Source(
            "1080", Source.Origin.ADDON, "AIOStreams", Source.Kind.Iptv("1080"),
            MediaTraits(height = 1080, languages = listOf("HIN")),
            Readiness.READY, "1080",
        )
        val s720 = Source(
            "720", Source.Origin.IPTV, "IPTV", Source.Kind.Iptv("720"),
            MediaTraits(height = 720, languages = listOf("ENG")),
            Readiness.IPTV, "720",
        )
        val items = listOf(s4kHdr, s1080, s720)

        assertFalse(SourceGroups.Filter().active)
        assertTrue(SourceGroups.Filter(quality = SourceGroups.QualityChip.UHD_4K).active)
        assertTrue(SourceGroups.Filter(lang = "BEN").active)

        assertEquals(listOf("4k"), SourceGroups.apply(items, SourceGroups.Filter(quality = SourceGroups.QualityChip.UHD_4K)).map { it.id })
        assertEquals(listOf("1080"), SourceGroups.apply(items, SourceGroups.Filter(quality = SourceGroups.QualityChip.FHD_1080)).map { it.id })
        assertEquals(listOf("720"), SourceGroups.apply(items, SourceGroups.Filter(quality = SourceGroups.QualityChip.HD_720)).map { it.id })
        assertEquals(listOf("4k"), SourceGroups.apply(items, SourceGroups.Filter(quality = SourceGroups.QualityChip.HDR)).map { it.id })
        assertEquals(listOf("4k", "720"), SourceGroups.apply(items, SourceGroups.Filter(lang = "ENG")).map { it.id })
        assertEquals(listOf("4k"), SourceGroups.apply(items, SourceGroups.Filter(quality = SourceGroups.QualityChip.HDR, lang = "BEN")).map { it.id })

        val qCounts = SourceGroups.qualityCounts(items, SourceGroups.Filter(lang = "ENG"))
        assertEquals(2, qCounts[SourceGroups.QualityChip.ALL])
        assertEquals(1, qCounts[SourceGroups.QualityChip.UHD_4K])
        assertEquals(0, qCounts[SourceGroups.QualityChip.FHD_1080])
        assertEquals(1, qCounts[SourceGroups.QualityChip.HD_720])
        assertEquals(1, qCounts[SourceGroups.QualityChip.HDR])

        val lCounts = SourceGroups.langCounts(items, SourceGroups.Filter(quality = SourceGroups.QualityChip.UHD_4K)).toMap()
        assertEquals(1, lCounts["ENG"])
        assertEquals(1, lCounts["BEN"])
        assertEquals(0, lCounts["HIN"])
    }
}
