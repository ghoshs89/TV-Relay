package dev.relay.tv.sources

import dev.relay.tv.data.AddonCatalogSummary
import dev.relay.tv.data.AddonClient
import dev.relay.tv.data.AddonMeta
import dev.relay.tv.data.Jsons
import dev.relay.tv.data.LangRank
import dev.relay.tv.data.Movie
import dev.relay.tv.data.Series
import dev.relay.tv.data.StremioCatalogRailProvider
import dev.relay.tv.data.StremioImport
import dev.relay.tv.data.TitleRef
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AddonCatalogsTest {

    @Test fun parsesManifestCatalogsAndSkipsSearchRequired() {
        val json = """{
          "id": "com.recommendr.personal",
          "name": "Recommendr",
          "version": "1.2.0",
          "resources": ["catalog"],
          "types": ["movie", "series"],
          "catalogs": [
            {"type": "movie", "id": "rec_movies", "name": "For You Movies"},
            {"type": "series", "id": "rec_series", "name": "For You Series"},
            {"type": "movie", "id": "search_only", "name": "Search", "extra": [{"name": "search", "isRequired": true}]}
          ]
        }"""
        val m = AddonClient.parseManifest(Jsons.json.parseToJsonElement(json))!!
        assertEquals(3, m.catalogs.size)
        assertFalse(m.catalogs[0].requiresSearch)
        assertFalse(m.catalogs[1].requiresSearch)
        assertTrue(m.catalogs[2].requiresSearch)
        assertTrue("catalog" in m.resources)
    }

    @Test fun fetchesUrlEncodedCatalogAndMatchesAgainstLibraryWithoutDiskIo() = runBlocking {
        val server = MockWebServer()
        var seenPath: String? = null
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seenPath = request.path
                return when (request.path) {
                    "/catalog/movie/rec%20top%2F10.json?token=abc12345" -> MockResponse().setBody(
                        """{"metas":[
                          {"id":"tt0133093","type":"movie","name":"The Matrix","releaseInfo":"1999"},
                          {"id":"tmdb:27205","type":"movie","name":"Inception","releaseInfo":"2010"},
                          {"id":"tt9999999","type":"movie","name":"Dune","releaseInfo":"2021"},
                          {"id":"tt0000001","type":"movie","name":"Not In Library","releaseInfo":"2020"}
                        ]}""",
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/') + "/?token=abc12345"
            val client = AddonClient(OkHttpClient())
            val res = client.fetchCatalog(base, "movie", "rec top/10") as AddonClient.CatalogResult.Ok
            assertEquals("/catalog/movie/rec%20top%2F10.json?token=abc12345", seenPath)
            assertEquals(4, res.items.size)

            val movies = listOf(
                Movie(id = 1, name = "The Matrix (1999)", poster = null, categoryId = "1", rating = 8.7, added = 1L, ext = "mkv", tmdbId = "603", year = "1999"),
                Movie(id = 2, name = "Inception", poster = null, categoryId = "1", rating = 8.8, added = 2L, ext = "mkv", tmdbId = "27205", year = "2010"),
                Movie(id = 3, name = "Dune", poster = null, categoryId = "1", rating = 8.0, added = 3L, ext = "mkv", tmdbId = null, year = "2021"),
            )
            val id = AddonClient.addonIdentity(base)
            val meta = AddonMeta(
                id = id,
                name = "Recommendr",
                resources = listOf("catalog"),
                catalogs = listOf(AddonCatalogSummary("movie", "rec top/10", "For You")),
            )
            val provider = StremioCatalogRailProvider(client)
            val rails = provider.loadRails(
                addonUrls = listOf(base),
                disabledAddonIds = emptySet(),
                addonMetas = mapOf(id to meta),
                movies = movies,
                series = emptyList<Series>(),
                movieRef = { m -> TitleRef.of(m, "en", null) },
                seriesRef = { s -> TitleRef.of(s, "en", null) },
                // In-memory IMDb -> TMDB map resolves tt0133093 -> 603 with zero disk I/O.
                imdbToTmdb = mapOf((false to "tt0133093") to "603"),
                allowed = { true },
                dismissed = emptyMap(),
                langs = LangRank(listOf("en")),
            )
            assertEquals(1, rails.size)
            assertEquals(listOf(1, 2, 3), rails[0].items.map { it.id })
        } finally {
            server.shutdown()
        }
    }

    @Test fun selectTargetsRespectsPerAddonAndTotalCaps() {
        val url1 = "https://rec1.example"
        val url2 = "https://rec2.example"
        val url3 = "https://rec3.example"
        val id1 = AddonClient.addonIdentity(url1)
        val id2 = AddonClient.addonIdentity(url2)
        val id3 = AddonClient.addonIdentity(url3)
        val metas = mapOf(
            id1 to AddonMeta(
                id = id1,
                name = "Rec1",
                resources = listOf("catalog"),
                catalogs = listOf(
                    AddonCatalogSummary("movie", "c1", "C1"),
                    AddonCatalogSummary("movie", "c2", "C2"),
                    AddonCatalogSummary("movie", "c3", "C3"),
                    AddonCatalogSummary("movie", "search", "Search", requiresSearch = true),
                ),
            ),
            id2 to AddonMeta(
                id = id2,
                name = "Rec2",
                resources = listOf("catalog"),
                catalogs = listOf(
                    AddonCatalogSummary("series", "s1", "S1"),
                    AddonCatalogSummary("series", "s2", "S2"),
                ),
            ),
            id3 to AddonMeta(
                id = id3,
                name = "Rec3",
                resources = listOf("catalog"),
                catalogs = listOf(AddonCatalogSummary("movie", "m1", "M1")),
            ),
        )
        val targets = StremioCatalogRailProvider.selectTargets(listOf(url1, url2, url3), emptySet(), metas)
        assertEquals(4, targets.size)
        assertEquals(listOf("c1", "c2", "s1", "s2"), targets.map { it.catalog.id })
    }

    @Test fun stremioImportAcceptsCatalogAddonsAndSkipsCinemeta() {
        val raw = """[
          {"transportUrl":"https://v3-cinemeta.strem.io/manifest.json","manifest":{"id":"com.linvo.cinemeta","name":"Cinemeta","resources":["catalog","meta"],"catalogs":[{"type":"movie","id":"top"}]}},
          {"transportUrl":"https://recommendr.lizaine.com/u/token123/manifest.json","manifest":{"id":"recommendr","name":"Recommendr","resources":["catalog"],"catalogs":[{"type":"movie","id":"for_you","name":"For You"}]}}
        ]"""
        val arr = Jsons.json.parseToJsonElement(raw) as kotlinx.serialization.json.JsonArray
        val res = StremioImport.parseCollection(arr)
        assertEquals(1, res.addons.size)
        assertEquals("Recommendr", res.addons[0].name)
        assertEquals("https://recommendr.lizaine.com/u/token123", res.addons[0].baseUrl)
    }
}
