package dev.relay.tv.sources

import dev.relay.tv.data.AddonClient
import dev.relay.tv.data.MediaTraits
import dev.relay.tv.data.Source
import dev.relay.tv.data.SourceSecrets
import dev.relay.tv.data.SourcesLookup
import dev.relay.tv.data.TitleWords
import dev.relay.tv.data.TorBoxClient
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** A fake add-on and a fake TorBox on one local server: lookup, cache check, the user's own files, and playing. */
class SourcesLookupTest {
    private lateinit var server: MockWebServer
    private val cached = "a".repeat(40)
    private val uncached = "b".repeat(40)
    private val requests = mutableListOf<String>()

    private fun ok(data: String) = MockResponse().setBody("""{"success":true,"error":null,"detail":"ok","data":$data}""")

    @Before fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path!!
                synchronized(requests) { requests += p }
                return when {
                    p == "/addon/manifest.json" -> MockResponse().setBody("""{"id":"t","name":"Test add-on","resources":["stream"],"types":["movie"]}""")
                    p == "/addon/stream/movie/tt0111161.json" -> MockResponse().setBody("""{"streams":[
                        {"name":"4K","title":"Film.1994.2160p.HDR.HEVC.Atmos","infoHash":"$cached","behaviorHints":{"filename":"Film.1994.2160p.mkv"}},
                        {"name":"1080p","title":"Film.1994.1080p.x264","infoHash":"$uncached"}]}""")
                    p.startsWith("/v1/api/torrents/checkcached") -> ok("""{"$cached":{"name":"Film","size":1,"hash":"$cached","files":[
                        {"id":4,"short_name":"Film.1994.2160p.mkv","name":"Film/Film.1994.2160p.mkv","size":30000000000,"mimetype":"video/x-matroska"}]}}""")
                    p.startsWith("/v1/api/downloads/search") -> ok("""[
                        {"download_type":"torrent","id":9,"name":"Film 1994 1080p","cached":true,"files":[{"id":1,"short_name":"Film.1994.1080p.mkv","size":8000000000,"mimetype":"video/x-matroska"}]},
                        {"download_type":"torrent","id":10,"name":"Film 2005 Remake","cached":true,"files":[{"id":1,"short_name":"Film.2005.mkv","size":8000000000,"mimetype":"video/x-matroska"}]}]""")
                    p.startsWith("/v1/api/torrents/createtorrent") -> ok("""{"hash":"$cached","torrent_id":77,"auth_id":"x"}""")
                    p.startsWith("/v1/api/torrents/mylist") -> ok("""{"id":77,"files":[{"id":4,"short_name":"Film.1994.2160p.mkv","size":30000000000,"mimetype":"video/x-matroska"}]}""")
                    p.startsWith("/v1/api/torrents/requestdl") -> ok("\"https://cdn.example/one-time/film.mkv\"")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }

    @After fun stop() = server.shutdown()

    private fun lookup() = SourcesLookup(TorBoxClient(OkHttpClient(), server.url("/")), AddonClient(OkHttpClient()))
    private fun addonBase() = server.url("/addon").toString().trimEnd('/')

    private val iptv = Source("iptv:m:1", Source.Origin.IPTV, "IPTV", Source.Kind.Iptv("1"), MediaTraits(height = 1080), Source.Readiness.IPTV, "Film")
    private val q = SourcesLookup.Query(tv = false, title = "EN - Film (1994)", year = "1994", imdbId = "tt0111161", iptv = iptv)

    @Test fun seasonMatchingDistinguishesFailedRequestFromEmptyResponse() = runBlocking {
        val addon = addonBase()
        val prev = dev.relay.tv.data.SavedSource(
            kind = "addon", addonId = AddonClient.addonIdentity(addon), bingeGroup = "release",
        )
        val episode = q.copy(tv = true, season = 1, episode = 2)
        val resolver = lookup()
        assertTrue(resolver.resolveBingeNextOutcome(prev, episode, "", listOf(addon)) is SourcesLookup.ResolveOutcome.TemporaryFailure)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setBody("""{"streams":[]}""")
        }
        assertTrue(resolver.resolveBingeNextOutcome(prev, episode, "", listOf(addon)) is SourcesLookup.ResolveOutcome.NotFound)
    }

    @Test fun findsIptvMineAndAddonCopiesWithCacheState() = runBlocking {
        val updates = mutableListOf<Int>()
        val found = lookup().find(q, "key", listOf(addonBase())) { updates += it.size }
        assertEquals(1, updates.first())
        val byOrigin = found.groupBy { it.origin }
        assertEquals(1, byOrigin[Source.Origin.IPTV]?.size)
        // My TorBox: the 1994 film matches, the 2005 remake doesn't.
        assertEquals(listOf("mine:TORRENT:9:1"), byOrigin[Source.Origin.MY_TORBOX]?.map { it.id })
        val torbox = found.first { (it.kind as? Source.Kind.TorBoxHash)?.infoHash == cached }
        assertEquals(Source.Readiness.READY, torbox.readiness)
        assertEquals(2160, torbox.traits.height)
        assertEquals(30_000_000_000L, torbox.traits.sizeBytes)
        val fetch = found.first { (it.kind as? Source.Kind.TorBoxHash)?.infoHash == uncached }
        assertEquals(Source.Readiness.NEEDS_FETCH, fetch.readiness)
    }

    @Test fun withoutAKeyTorrentsAreLeftOutAndTorBoxIsNotAsked() = runBlocking {
        val found = lookup().find(q, "", listOf(addonBase()))
        assertTrue(found.none { it.kind is Source.Kind.TorBoxHash })
        assertTrue(synchronized(requests) { requests.none { it.startsWith("/v1/api") } })
    }

    @Test fun aCachedTorrentResolvesToAOneTimeLinkThatIsMasked() = runBlocking {
        val l = lookup()
        val found = l.find(q, "key", listOf(addonBase()))
        val ready = found.first { (it.kind as? Source.Kind.TorBoxHash)?.infoHash == cached }
        val r = l.resolve(ready, "key", null, null) as SourcesLookup.Resolved.Play
        assertEquals("https://cdn.example/one-time/film.mkv", r.url)
        assertTrue(r.url in SourceSecrets.of(emptyList()))
        // Added cached-only, never as an uncached download.
        val add = synchronized(requests) { requests.first { it.startsWith("/v1/api/torrents/createtorrent") } }
        assertFalse(add.contains("uncached"))
    }

    @Test fun titleWordsMatchByWordsAndYear() {
        val w = TitleWords.of("EN - The Film (1994)")
        assertTrue(TitleWords.matches("Film.1994.1080p.mkv", w, "1994"))
        assertFalse(TitleWords.matches("Film.2005.mkv", w, "1994"))
        assertFalse(TitleWords.matches("Other.1994.mkv", w, "1994"))
    }

    @Test fun failedAddonResponseIsNotCachedAsEmptyAndRecovers() = runBlocking {
        var flakyCalls = 0
        val flakyServer = MockWebServer()
        flakyServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/manifest.json" -> MockResponse().setBody("""{"id":"a","name":"AIOStreams","resources":["stream"],"types":["movie"]}""")
                "/stream/movie/tt0111161.json" -> {
                    flakyCalls++
                    if (flakyCalls == 1) MockResponse().setResponseCode(504)
                    else MockResponse().setBody("""{"streams":[{"name":"⚡ [TB+] 4K","title":"Film.1994.2160p.HDR","url":"https://cdn.example/a.mkv"}]}""")
                }
                else -> MockResponse().setResponseCode(404)
            }
        }
        flakyServer.start()
        try {
            val base = flakyServer.url("/").toString().trimEnd('/')
            val l = SourcesLookup(TorBoxClient(OkHttpClient(), server.url("/")), AddonClient(OkHttpClient()))
            val (firstList, firstReport) = l.findWithReport(q, "", listOf(base))
            assertEquals(1, firstList.size) // IPTV only
            assertTrue(firstReport.failures.any { it.contains("HTTP 504") })

            val (secondList, secondReport) = l.findWithReport(q, "", listOf(base))
            assertEquals(2, secondList.size) // IPTV + recovered AIOStreams link!
            assertTrue(secondReport.failures.isEmpty())
        } finally {
            flakyServer.shutdown()
        }
    }

    @Test fun probeChecksLiveSampleStreamsWithoutTouchingTorBoxAdd() = runBlocking {
        val sampleServer = MockWebServer()
        sampleServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/manifest.json" -> MockResponse().setBody("""{"id":"aio","name":"AIOStreams","resources":["stream"],"types":["movie"]}""")
                "/stream/movie/${SourcesLookup.SAMPLE_MOVIE_IMDB}.json" -> MockResponse().setBody(
                    """{"streams":[
                      {"name":"⚡ [TB+] 4K","title":"Matrix.1999.2160p","url":"https://cdn.example/1.mkv"},
                      {"name":"⏳ [TB Download] 4K","title":"Matrix.1999.2160p Uncached","url":"https://cdn.example/2.mkv"}
                    ]}""",
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        sampleServer.start()
        try {
            val base = sampleServer.url("/").toString().trimEnd('/')
            val lines = lookup().probe("key", listOf(base))
            val aioLine = lines.first { it.startsWith("AIOStreams") }
            assertTrue(aioLine, aioLine.contains("2 streams on test title"))
            assertTrue(aioLine, aioLine.contains("1 ready"))
            assertTrue(aioLine, aioLine.contains("1 uncached"))
            assertTrue(synchronized(requests) { requests.none { it.contains("createtorrent") } })
        } finally {
            sampleServer.shutdown()
        }
    }

    @Test fun identicallyNamedAddonsReturnDistinctIdsAtIndexZero() = runBlocking {
        fun serverWith(url: String): MockWebServer = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/manifest.json" -> MockResponse().setBody("""{"id":"aio","name":"AIOStreams","resources":["stream"],"types":["movie"]}""")
                    "/stream/movie/tt0111161.json" -> MockResponse().setBody("""{"streams":[{"name":"4K","title":"Film.1994.2160p.mkv","url":"$url"}]}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
            start()
        }
        val a = serverWith("https://cdn.example/one.mkv")
        val b = serverWith("https://cdn.example/two.mkv")
        try {
            val found = lookup().find(
                q,
                "",
                listOf(a.url("/").toString().trimEnd('/'), b.url("/").toString().trimEnd('/')),
            )
            val addonSources = found.filter { it.origin == Source.Origin.ADDON }
            assertEquals(2, addonSources.size)
            assertEquals("both direct streams survive dedupe with distinct IDs", 3, found.map { it.id }.distinct().size)
        } finally {
            a.shutdown()
            b.shutdown()
        }
    }

    @Test fun streamCacheEnforcesBoundExpiresStaleEntriesAndClears() = runBlocking {
        var now = 1_000_000L
        val bounded = SourcesLookup(
            TorBoxClient(OkHttpClient(), server.url("/")),
            AddonClient(OkHttpClient()),
            maxCacheEntries = 3,
            clock = { now },
        )
        val multiServer = MockWebServer()
        multiServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/manifest.json" -> MockResponse().setBody("""{"id":"aio","name":"AIOStreams","resources":["stream"],"types":["movie"]}""")
                request.path!!.startsWith("/stream/movie/") -> MockResponse().setBody(
                    """{"streams":[{"name":"1080p","title":"Film.1080p.mkv","url":"https://cdn.example/${request.path}"}]}""",
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        multiServer.start()
        try {
            val base = multiServer.url("/").toString().trimEnd('/')
            for (i in 1..5) {
                val qi = q.copy(imdbId = "tt000000$i")
                bounded.find(qi, "", listOf(base))
                assertTrue("cache size ${bounded.cacheSize()} must stay <= 3", bounded.cacheSize() <= 3)
            }
            assertEquals(3, bounded.cacheSize())

            // Advance past TTL: expired entries are evicted on lookup/size check.
            now += SourcesLookup.STREAM_TTL_MS + 1L
            assertEquals(0, bounded.cacheSize())

            bounded.find(q.copy(imdbId = "tt0000009"), "", listOf(base))
            assertEquals(1, bounded.cacheSize())
            bounded.clearCache()
            assertEquals(0, bounded.cacheSize())
        } finally {
            multiServer.shutdown()
        }
    }
}
