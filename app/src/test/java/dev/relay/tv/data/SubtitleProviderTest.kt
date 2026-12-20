package dev.relay.tv.data

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleProviderTest {
    private val endpoint = SubtitleProvider.PUBLIC
    private fun sources(s: Settings, adult: Boolean = true, kind: String = "movie", metas: Map<String, AddonMeta> = emptyMap()) =
        SubtitleProvider.enabled(s, metas, adult, kind)

    @Test fun defaultsToExplicitAdultVodSearchOnly() {
        val s = Jsons.json.decodeFromString(Settings.serializer(), "{}")
        assertEquals(listOf(endpoint), sources(s).map { it.base })
        assertTrue(s.addonUrls.isEmpty())
        assertTrue(sources(s, adult = false).isEmpty())
        assertTrue(sources(s, kind = "live").isEmpty())
        assertTrue(sources(s, kind = "catchup").isEmpty())
        assertTrue(sources(s.copy(openSubtitlesV3 = false)).isEmpty())
        assertTrue(SettingsSplit.changed(s, s.copy(openSubtitlesV3 = false)).isEmpty())
    }

    @Test fun normalizedInstallAndDisabledPublicSourceDoNotCauseDuplicateLookups() {
        val s = Settings(addonUrls = listOf("$endpoint/manifest.json", "$endpoint/"))
        assertEquals(1, sources(s).size)
        assertTrue(sources(s.copy(disabledAddonIds = setOf(AddonClient.addonIdentity(endpoint)))).isEmpty())
        val mirror = "https://subs.example/config"
        val id = AddonClient.addonIdentity(mirror)
        val meta = AddonMeta(id, manifestId = "org.stremio.opensubtitlesv3")
        assertEquals(listOf(mirror), sources(Settings(addonUrls = listOf(mirror)), metas = mapOf(id to meta)).map { it.base })
    }

    private fun lookup(server: MockWebServer): SourcesLookup {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val original = chain.request()
            val local = server.url(original.url.encodedPath)
            chain.proceed(original.newBuilder().url(local).header("X-Test-Host", original.url.host).build())
        }.build()
        return SourcesLookup(TorBoxClient(http), AddonClient(http), Cinemeta(http))
    }

    private val subtitles = """{"subtitles":[{"url":"https://subs.example/movie.srt","lang":"eng","id":"1"}]}"""

    @Test fun directIptvFilmResolvesViaCinemetaAndSearchesWithoutAStreamAddon() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setBody("""{"metas":[{"id":"tt0048473","name":"Pather Panchali","year":"1955"}]}"""))
            server.enqueue(MockResponse().setBody(subtitles))
            val item = PlayItem("movie:7", "movie", "BN - Pather Panchali (1955)", streamId = "7", ext = "mp4")
            val title = SubtitleSearch.title(item.title, null)
            val query = SourcesLookup.Query(false, title.title, title.year, SubtitleSearch.knownId(item))
            val result = lookup(server).fetchSubtitles(query, sources(Settings()))
            assertEquals("en", result.hits.single().langCode)
            assertEquals(2, server.requestCount)
            assertTrue(server.takeRequest().path!!.startsWith("/catalog/movie/"))
            val request = server.takeRequest()
            assertEquals("opensubtitles-v3.strem.io", request.getHeader("X-Test-Host"))
            assertEquals("/subtitles/movie/tt0048473.json", request.path)
        }
    }

    @Test fun chosenEpisodeQueriesBothSourcesAndDeduplicatesSharedTracks() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            repeat(2) { server.enqueue(MockResponse().setBody(subtitles)) }
            val item = PlayItem("ep:7", "episode", "Show", streamId = "7", ext = "mkv",
                sourceChoice = SavedSource("torbox_file", imdbId = "tt1234567"))
            val query = SourcesLookup.Query(true, item.title, null, SubtitleSearch.knownId(item), 2, 8)
            val extra = "https://subs.example/private-secret"
            val id = AddonClient.addonIdentity(extra)
            val enabled = sources(Settings(addonUrls = listOf(extra)), kind = item.kind,
                metas = mapOf(id to AddonMeta(id, resources = listOf("subtitles"))))
            val logs = java.util.concurrent.CopyOnWriteArrayList<String>()
            val result = lookup(server).fetchSubtitles(query, enabled) { logs.add(it) }
            assertEquals(1, result.hits.size)
            assertEquals(2, server.requestCount)
            repeat(2) { assertTrue(server.takeRequest().path!!.endsWith("/subtitles/series/tt1234567:2:8.json")) }
            assertTrue(logs.all { "raw=1 kept=1" in it })
            assertFalse(logs.any { "private-secret" in it })
        }
    }

    @Test fun serverFailureIsDistinguishedFromEmptyResults() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val query = SourcesLookup.Query(false, "Movie", null, "tt1234567")
            server.enqueue(MockResponse().setResponseCode(503))
            server.enqueue(MockResponse().setBody("""{"subtitles":[]}"""))
            val client = lookup(server)
            assertTrue(client.fetchSubtitles(query, sources(Settings())).message!!.contains("Try again"))
            assertTrue(client.fetchSubtitles(query, sources(Settings())).message!!.startsWith("No external"))
        }
    }
}
