package dev.relay.tv.sources

import dev.relay.tv.data.toSavedSource
import dev.relay.tv.data.AddonClient
import dev.relay.tv.data.Cinemeta
import dev.relay.tv.data.MediaTraits
import dev.relay.tv.data.Source
import dev.relay.tv.data.SourcesLookup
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The IMDb fallback when TMDB has none, the add-on cache, the report wording and "Test sources". */
class CinemetaTest {
    private lateinit var server: MockWebServer
    private val paths = mutableListOf<String>()

    @Before fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path!!
                synchronized(paths) { paths += p }
                return when {
                    p.startsWith("/catalog/movie/top/search=") -> MockResponse().setBody("""{"metas":[
                        {"id":"tt0000001","imdb_id":"tt0000001","type":"movie","name":"The Boat","releaseInfo":"2024"},
                        {"id":"tt0000002","imdb_id":"tt0000002","type":"movie","name":"The Boat","releaseInfo":"1981"},
                        {"id":"tt0000003","imdb_id":"tt0000003","type":"movie","name":"The Boat Race","releaseInfo":"2024"}]}""")
                    p.startsWith("/catalog/series/top/search=") -> MockResponse().setBody("""{"metas":[
                        {"id":"tt0000010","type":"series","name":"Landman","releaseInfo":"2024-"}]}""")
                    p == "/addon/manifest.json" -> MockResponse().setBody("""{"id":"t","name":"Test add-on","resources":["stream"],"types":["movie","series"]}""")
                    p.startsWith("/addon/stream/movie/tt0000001.json") -> MockResponse().setBody("""{"streams":[{"name":"4K","title":"The.Boat.2024.2160p","url":"https://cdn.example/boat.mkv"}]}""")
                    p.startsWith("/v1/api/user/me") -> MockResponse().setBody("""{"success":true,"error":null,"detail":"ok","data":{"plan":1}}""")
                    p.startsWith("/v1/api/downloads/search") -> MockResponse().setBody("""{"success":true,"error":null,"detail":"ok","data":[]}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }

    @After fun stop() = server.shutdown()

    private fun cinemeta() = Cinemeta(OkHttpClient(), server.url("/"))
    private fun lookup() = SourcesLookup(TorBoxClient(OkHttpClient(), server.url("/")), AddonClient(OkHttpClient()), cinemeta())
    private fun addon() = server.url("/addon").toString().trimEnd('/')
    private val iptv = Source("iptv:m:1", Source.Origin.IPTV, "IPTV", Source.Kind.Iptv("1"), MediaTraits(height = 1080), Source.Readiness.IPTV, "x")

    @Test fun onlyAnExactTitleWithTheSameYearCounts() = runBlocking {
        assertEquals("tt0000001", cinemeta().imdbId(false, listOf("EN - The Boat (2024)"), "2024"))
        assertEquals("tt0000002", cinemeta().imdbId(false, listOf("The Boat"), "1981"))
        assertNull("no such year", cinemeta().imdbId(false, listOf("The Boat"), "2001"))
        assertNull("two films share the title and no year is known", cinemeta().imdbId(false, listOf("The Boat"), null))
        assertEquals("a running series' year range", "tt0000010", cinemeta().imdbId(true, listOf("Landman (US)"), "2024"))
    }

    @Test fun normalisingIgnoresCaseApostrophesAndPunctuation() {
        assertEquals("schindlers list", Cinemeta.norm("Schindler's List"))
        assertEquals("mr and mrs smith", Cinemeta.norm("Mr. & Mrs. Smith"))
    }

    @Test fun withoutATmdbNumberAddOnsAreAskedThroughCinemetaAndCached() = runBlocking {
        val l = lookup()
        val q = SourcesLookup.Query(tv = false, title = "EN - The Boat (2024)", year = "2024", imdbId = null, iptv = iptv)
        val (found, report) = l.findWithReport(q, "", listOf(addon()))
        assertTrue(found.any { it.origin == Source.Origin.ADDON })
        assertEquals("Cinemeta", report.imdbFrom)
        assertEquals("tt0000001", found.first { it.origin == Source.Origin.ADDON }.toSavedSource().imdbId)
        assertTrue(report.logLine("m:1").contains("IMDb Cinemeta"))
        l.findWithReport(q, "", listOf(addon()))
        assertEquals("the add-on is asked once in 10 minutes", 1, synchronized(paths) { paths.count { it.startsWith("/addon/stream/") } })
    }

    @Test fun withNoAddOnCinemetaIsNotAsked() = runBlocking {
        lookup().findWithReport(SourcesLookup.Query(tv = false, title = "The Boat", year = "2024", imdbId = null, iptv = iptv), "key", emptyList())
        assertFalse(synchronized(paths) { paths.any { it.startsWith("/catalog/") } })
    }

    @Test fun theReportNamesTheWordsSearched() = runBlocking {
        val (_, report) = lookup().findWithReport(SourcesLookup.Query(tv = false, title = "EN - Whalefall (2026)", year = "2026", imdbId = null, iptv = iptv), "key", emptyList())
        val line = report.logLine("m:2")
        assertTrue(line, line.contains("no download named \"whalefall\""))
    }

    @Test fun testSourcesChecksEverythingAndAddsNothing() = runBlocking {
        val lines = lookup().probe("key", listOf(addon()))
        assertTrue(lines.joinToString("\n"), lines[0].startsWith("TorBox: signed in, Essential plan"))
        assertTrue(lines.any { it.startsWith("Your TorBox downloads: searchable") })
        assertTrue(lines.any { it.startsWith("Test add-on · ") && it.contains("OK, movie/series") })
        assertTrue(lines.none { it.contains("/addon") })
        assertFalse(synchronized(paths) { paths.any { it.contains("createtorrent") || it.contains("requestdl") } })
    }
}
