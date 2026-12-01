package dev.relay.tv.sources

import dev.relay.tv.data.AddonClient
import dev.relay.tv.data.MediaTraits
import dev.relay.tv.data.Source
import dev.relay.tv.data.SourceParser
import dev.relay.tv.data.SourcesLookup
import dev.relay.tv.data.TitleWords
import dev.relay.tv.data.TorBoxClient
import dev.relay.tv.data.TorBoxClient.Failure
import dev.relay.tv.data.TorBoxClient.Result
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * TorBox behaviour that other TorBox apps ran into (from the NuvioTV research, checked against TorBox's API docs):
 * alternative hashes, 429 account limits, device codes that end, season packs listed alphabetically, copies that
 * fall out of the cache, Usenet and web downloads. No real keys.
 */
class TorBoxEdgeCasesTest {
    private lateinit var server: MockWebServer
    private lateinit var tb: TorBoxClient
    private val key = "test-key-0000"

    @Before fun start() {
        server = MockWebServer().also { it.start() }
        tb = TorBoxClient(OkHttpClient(), server.url("/"))
    }

    @After fun stop() = server.shutdown()

    private fun ok(data: String) = MockResponse().setBody("""{"success":true,"error":null,"detail":"ok","data":$data}""")
    private fun err(code: Int, error: String) = MockResponse().setResponseCode(code).setBody("""{"success":false,"error":"$error","detail":"$error detail","data":null}""")
    private val file = """"files":[{"id":3,"short_name":"Show.S01E02.mkv","size":4000,"mimetype":"video/x-matroska"}]"""

    @Test fun aSingleHashAnsweredUnderItsCanonicalHashCountsAsCached() = runBlocking {
        val asked = "a".repeat(40)
        val canonical = "f".repeat(40)
        server.enqueue(ok("""{"$canonical":{"name":"Show","size":4000,"hash":"$canonical",$file}}"""))
        val r = tb.checkCached(key, listOf(asked)) as Result.Ok
        assertEquals(setOf(asked), r.value.keys)
    }

    @Test fun hashesMissingFromABatchWithStrayAnswersAreAskedAboutAlone() = runBlocking {
        val a = "a".repeat(40)
        val b = "b".repeat(40)
        val canonical = "f".repeat(40)
        // The batch answers a under its own hash and an alias for b under a hash nobody asked about.
        server.enqueue(ok("""{"$a":{"name":"A","size":1,"hash":"$a",$file},"$canonical":{"name":"B","size":1,"hash":"$canonical",$file}}"""))
        server.enqueue(ok("""{"$canonical":{"name":"B","size":1,"hash":"$canonical",$file}}"""))
        val r = tb.checkCached(key, listOf(a, b)) as Result.Ok
        assertEquals(setOf(a, b), r.value.keys)
        server.takeRequest()
        assertTrue(server.takeRequest().body.readUtf8().contains(b))
    }

    @Test fun accountLimitsAreNotReportedAsWaitAFewSeconds() = runBlocking {
        server.enqueue(err(429, "ACTIVE_LIMIT").setHeader("Retry-After", "5"))
        val r = tb.add(key, "c".repeat(40), allowUncached = false) as Result.Err
        assertEquals("ACTIVE_LIMIT", (r.failure as Failure.Refused).code)
        assertEquals("Your TorBox downloads are all busy. Try again later.", SourcesLookup.messageFor(r.failure))
        server.enqueue(err(429, "RATE_LIMIT_EXCEEDED").setHeader("Retry-After", "5"))
        assertEquals(Result.Err(Failure.RateLimited(5)), tb.add(key, "c".repeat(40), allowUncached = false))
        server.enqueue(err(400, "DOWNLOAD_TOO_LARGE"))
        val big = tb.add(key, "c".repeat(40), allowUncached = false) as Result.Err
        assertTrue(SourcesLookup.messageFor(big.failure).contains("200 GB"))
    }

    @Test fun aStorageNodeOutageIsRetriedOnce() = runBlocking {
        server.enqueue(err(503, "DOWNLOAD_SERVER_OFFLINE"))
        server.enqueue(ok("\"https://cdn.example/x.mkv\""))
        assertEquals(Result.Ok("https://cdn.example/x.mkv"), tb.link(key, 1, 1))
        assertEquals(2, server.requestCount)
    }

    @Test fun aValidationErrorKeepsItsCode() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(422).setBody("""{"detail":[{"loc":["query","id"],"msg":"bad"}]}"""))
        val r = tb.account(key) as Result.Err
        assertEquals("HTTP 422", (r.failure as Failure.Refused).code)
    }

    @Test fun deviceSignInStopsWhenTheCodeExpiredOrWasUsed() = runBlocking {
        server.enqueue(err(400, "DEVICE_CODE_NOT_USED"))
        assertEquals(Result.Ok(null), tb.deviceToken("dc"))
        server.enqueue(err(404, "ITEM_NOT_FOUND"))
        assertTrue(tb.deviceToken("dc") is Result.Err)
        server.enqueue(err(400, "DEVICE_CODE_USED"))
        assertTrue(tb.deviceToken("dc") is Result.Err)
    }

    @Test fun seasonPackFilesArePickedByExactSizeNotByIndex() {
        // TorBox lists these alphabetically ("12" before "19" before "8"), unlike the torrent's own order, and the
        // names carry no SxxEyy: fileIdx would play the wrong episode, the add-on's videoSize doesn't.
        val files = listOf(
            TorBoxClient.TbFile(10, "[One Pace][12-19] Orange Town 02 [1080p].mkv", 2_002, null),
            TorBoxClient.TbFile(11, "[One Pace][19-21] Orange Town 03 [1080p].mkv", 2_003, null),
            TorBoxClient.TbFile(12, "[One Pace][8-11] Orange Town 01 [1080p].mkv", 2_001, null),
        )
        assertEquals(12L, TorBoxClient.pickFile(files, null, 1, 1, videoSize = 2_001)!!.id)
        assertNull("no guess for an episode", TorBoxClient.pickFile(files, null, 1, 1))
    }

    @Test fun usenetAndWebDownloadsUseTheirOwnLinkEndpoints() = runBlocking {
        server.enqueue(ok("\"https://cdn.example/u.mkv\""))
        tb.link(key, 5, 2, Source.DownloadType.USENET)
        val u = server.takeRequest().requestUrl!!
        assertEquals("/v1/api/usenet/requestdl", u.encodedPath)
        assertEquals("5", u.queryParameter("usenet_id"))
        server.enqueue(ok("\"https://cdn.example/w.mkv\""))
        tb.link(key, 6, 2, Source.DownloadType.WEBDL)
        assertEquals("6", server.takeRequest().requestUrl!!.queryParameter("web_id"))
    }

    @Test fun titleMatchingHandlesApostrophesShortTitlesAndStopWords() {
        assertTrue(TitleWords.matches("Schindlers.List.1993.2160p.mkv", TitleWords.of("EN - Schindler's List (1993)"), "1993"))
        assertFalse(TitleWords.matches("Pick.Up.Lines.2009.mkv", TitleWords.of("Up (2009)"), "2009"))
        assertTrue(TitleWords.matches("Up.2009.1080p.mkv", TitleWords.of("Up (2009)"), "2009"))
        assertTrue(TitleWords.matches("The.Lord.of.the.Rings.2001.mkv", TitleWords.of("Lord of the Rings (2001)"), "2001"))
        assertFalse("words must be in order", TitleWords.matches("List.Schindlers.1993.mkv", TitleWords.of("Schindler's List"), "1993"))
    }

    @Test fun languagesAreReadButShortCodesOnlyInCapitals() {
        assertEquals(listOf("ENG", "HIN"), SourceParser.traits("Film.2024.HINDI.ENG.1080p").languages)
        assertEquals(listOf("BEN"), SourceParser.languagesIn("Film.2023.BEN.1080p"))
        assertEquals(emptyList<String>(), SourceParser.languagesIn("Ben-Hur.1959.1080p"))
        assertEquals(listOf("ITA", "MULTI"), SourceParser.languagesIn("Film.iTALiAN.MULTi.1080p"))
    }
}

/** Library names in another language, the report, and moving on to the next ready copy. */
class SourcesLookupEdgeCasesTest {
    private lateinit var server: MockWebServer
    private val gone = "a".repeat(40)
    private val good = "b".repeat(40)
    private val searches = mutableListOf<String>()

    private fun ok(data: String) = MockResponse().setBody("""{"success":true,"error":null,"detail":"ok","data":$data}""")

    @Before fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path!!
                return when {
                    p.startsWith("/v1/api/downloads/search") -> {
                        val q = request.requestUrl!!.queryParameter("query").orEmpty()
                        synchronized(searches) { searches += q }
                        if (q == "boat") ok("""[{"download_type":"usenet","id":5,"name":"The.Boat.2024.1080p","cached":true,
                            "files":[{"id":1,"short_name":"The.Boat.2024.1080p.mkv","size":5000,"mimetype":"video/x-matroska"}]}]""")
                        else ok("[]")
                    }
                    p.startsWith("/v1/api/torrents/createtorrent") -> {
                        val body = request.body.readUtf8()
                        if (body.contains(gone)) MockResponse().setResponseCode(404).setBody("""{"success":false,"error":"DOWNLOAD_NOT_CACHED","detail":"x","data":null}""")
                        else ok("""{"hash":"$good","torrent_id":8,"auth_id":"x"}""")
                    }
                    p.startsWith("/v1/api/torrents/mylist") -> ok("""{"id":8,"files":[{"id":2,"short_name":"Film.2024.1080p.mkv","size":7,"mimetype":"video/x-matroska"}]}""")
                    p.startsWith("/v1/api/torrents/requestdl") -> ok("\"https://cdn.example/good.mkv\"")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }

    @After fun stop() = server.shutdown()

    private fun lookup() = SourcesLookup(TorBoxClient(OkHttpClient(), server.url("/")), AddonClient(OkHttpClient()))
    private val iptv = Source("iptv:m:1", Source.Origin.IPTV, "IPTV", Source.Kind.Iptv("1"), MediaTraits(height = 1080), Source.Readiness.IPTV, "x")

    @Test fun aLibraryNameInAnotherLanguageMatchesThroughTmdbTitles() = runBlocking {
        val q = SourcesLookup.Query(tv = false, title = "BN - নৌকা (2024)", year = "2024", imdbId = null, iptv = iptv, altTitles = listOf("The Boat"))
        val (found, report) = lookup().findWithReport(q, "key", emptyList())
        val mine = found.single { it.origin == Source.Origin.MY_TORBOX }
        assertEquals(Source.DownloadType.USENET, (mine.kind as Source.Kind.TorBoxFile).type)
        assertEquals(listOf("নৌকা", "boat"), synchronized(searches) { searches.toList() })
        assertEquals(1, report.mine)
        val line = report.logLine("m:1")
        assertTrue(line, line.contains("My TorBox 1") && line.contains("add-ons none"))
        assertFalse(line.contains("key"))
    }

    @Test fun aCopyGoneFromTheCacheMovesOnToTheNextReadyOne() = runBlocking {
        fun hashSource(h: String) = Source("hash:$h", Source.Origin.TORBOX, "TorBox", Source.Kind.TorBoxHash(h), MediaTraits(height = 2160), Source.Readiness.READY, h)
        val first = hashSource(gone)
        val second = hashSource(good)
        val skipped = mutableListOf<String>()
        val got = lookup().resolveFirst(first, listOf(first, second, iptv), "key", null, null) { s, _ -> skipped += s.id }
        assertEquals(second.id, got!!.first.id)
        assertEquals("https://cdn.example/good.mkv", got.second.url)
        assertEquals(listOf(first.id), skipped)
    }

    @Test fun multiFilmTorBoxPackMatchesSmallerRequestedFilmAndOmitsAmbiguousPacks() = runBlocking {
        val packServer = MockWebServer()
        packServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path!!
                if (!p.startsWith("/v1/api/downloads/search")) return MockResponse().setResponseCode(404)
                return MockResponse().setBody(
                    """{"success":true,"error":null,"detail":"ok","data":[
                      {"download_type":"torrent","id":50,"name":"The.Matrix.1999.and.Inception.2010.Double.Feature","cached":true,"files":[
                        {"id":1,"short_name":"The.Matrix.1999.1080p.mkv","name":"DoubleFeature/The.Matrix.1999.1080p.mkv","size":8000000000,"mimetype":"video/x-matroska"},
                        {"id":2,"short_name":"Inception.2010.2160p.mkv","name":"DoubleFeature/Inception.2010.2160p.mkv","size":25000000000,"mimetype":"video/x-matroska"}
                      ]},
                      {"download_type":"torrent","id":51,"name":"The.Matrix.1999.Collection","cached":true,"files":[
                        {"id":10,"short_name":"Disc1.mkv","name":"The.Matrix.1999.Collection/Disc1.mkv","size":8000000000,"mimetype":"video/x-matroska"},
                        {"id":11,"short_name":"Disc2.mkv","name":"The.Matrix.1999.Collection/Disc2.mkv","size":25000000000,"mimetype":"video/x-matroska"}
                      ]},
                      {"download_type":"torrent","id":52,"name":"Matrix.Trilogy","cached":true,"files":[
                        {"id":20,"short_name":"The.Matrix.1999.mkv","name":"Matrix.Trilogy/The.Matrix.1999.mkv","size":10000000000,"mimetype":"video/x-matroska"},
                        {"id":21,"short_name":"The.Matrix.Reloaded.2003.mkv","name":"Matrix.Trilogy/The.Matrix.Reloaded.2003.mkv","size":12000000000,"mimetype":"video/x-matroska"}
                      ]}
                    ]}""",
                )
            }
        }
        packServer.start()
        try {
            val l = SourcesLookup(TorBoxClient(OkHttpClient(), packServer.url("/")), AddonClient(OkHttpClient()))
            // 1. With year 1999: double feature matches smaller file (id=1, 1080p), Trilogy matches 1999 only (id=20), ambiguous Disc1/Disc2 pack omitted.
            val qWithYear = SourcesLookup.Query(tv = false, title = "The Matrix", year = "1999", imdbId = "tt0133093", iptv = iptv)
            val withYear = l.find(qWithYear, "key", emptyList()).filter { it.origin == Source.Origin.MY_TORBOX }
            val pickedIds = withYear.map { (it.kind as Source.Kind.TorBoxFile).let { f -> f.torrentId to f.fileId } }.toSet()
            assertEquals(setOf(50L to 1L, 52L to 20L), pickedIds)
            assertTrue(withYear.none { (it.kind as Source.Kind.TorBoxFile).torrentId == 51L })

            // 2. Without a year: Trilogy matches both Matrix 1999 and Matrix Reloaded 2003 ambiguously -> pack 52 must be omitted!
            val qNoYear = SourcesLookup.Query(tv = false, title = "The Matrix", year = null, imdbId = "tt0133093", iptv = iptv)
            val noYear = l.find(qNoYear, "key", emptyList()).filter { it.origin == Source.Origin.MY_TORBOX }
            assertEquals(setOf(50L to 1L), noYear.map { (it.kind as Source.Kind.TorBoxFile).let { f -> f.torrentId to f.fileId } }.toSet())
        } finally {
            packServer.shutdown()
        }
    }
}
