package dev.relay.tv.data

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * Gap 5: a provider-copy download that kept no provider container gets the provider's own one before it starts,
 * asked of the provider when the library isn't loaded, without guessing and without losing a resumable partial file.
 */
class ProviderCopyTest {
    private lateinit var server: MockWebServer
    @Volatile private var vod: () -> MockResponse = { MockResponse().setResponseCode(404) }
    private lateinit var api: XtreamApi

    @Before fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                when {
                    request.path.orEmpty().contains("action=get_series_info") -> MockResponse().setBody(
                        """{"episodes":{"1":[{"id":31,"episode_num":1,"container_extension":" "}]}}""",
                    )
                    request.path.orEmpty().contains("action=get_vod_info") -> vod()
                    request.path == "/7.mkv" && request.getHeader("Range") == "bytes=3-" && request.getHeader("If-Range") == "\"v1\"" ->
                        MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 3-5/6").setBody("def")
                    else -> MockResponse().setResponseCode(404)
                }
        }
        server.start()
        api = XtreamApi(OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build()) { "test" }.apply {
            account = Account("Test", listOf(server.url("/").toString().trimEnd('/')), "u", "p")
        }
    }

    @After fun stop() = server.shutdown()

    /** A film whose chosen copy failed, after "Use provider copy": the chosen file's .mkv, nothing saved. */
    private val useProviderCopy = Download(key = "movie:7", kind = "movie", title = "Film", streamId = "7", ext = "mkv")

    private fun lookup(d: Download) = runBlocking {
        ProviderExtLookups.forDownload(
            d,
            libraryMovieExt = { null }, // the library isn't loaded yet (Android closed Relay)
            cachedEpisodes = { null },
            vodInfo = { id -> api.vodInfo(id) },
            seriesEpisodes = { emptyList() },
            timeoutMs = 5_000,
        )
    }

    @Test fun libraryUnloadedTheProviderSaysMp4() {
        vod = { MockResponse().setBody("""{"info":{"plot":"x"},"movie_data":{"stream_id":7,"container_extension":"mp4"}}""") }
        val l = lookup(useProviderCopy)
        assertEquals(ProviderExtLookup.Known("mp4"), l)
        val plan = useProviderCopy.providerCopyPlan(l) as ProviderCopyPlan.Use
        assertEquals("ask the provider for its own container", "mp4", plan.ext)
        assertEquals("and remember it", "mp4", plan.saveProviderExt)
        assertTrue("a different container starts afresh under the new name", !plan.keepPartial)
    }

    @Test fun libraryUnloadedTheProviderIsDownMeansTryLaterNotGuess() {
        vod = { MockResponse().setResponseCode(503) }
        val l = lookup(useProviderCopy)
        assertTrue("a provider that can't be reached is temporary, got $l", l is ProviderExtLookup.Temporary)
        assertEquals(ProviderCopyPlan.TryLater, useProviderCopy.providerCopyPlan(l))
    }

    @Test fun theLibraryAnswersWithoutAskingTheProvider() = runBlocking {
        var asked = false
        val l = ProviderExtLookups.forDownload(
            useProviderCopy, libraryMovieExt = { "ts" }, cachedEpisodes = { null },
            vodInfo = { asked = true; error("not expected") }, seriesEpisodes = { emptyList() },
        )
        assertEquals(ProviderExtLookup.Known("ts"), l)
        assertTrue(!asked)
    }

    @Test fun aGenuineOlderProviderDownloadResumesWithItsPartialFile() {
        // Queued before providerExt existed, straight from the provider, half done.
        val older = Download(
            key = "movie:9", kind = "movie", title = "Film", streamId = "9", ext = "mp4",
            file = "Movies/Film.mp4", partialUri = "content://drive/relay-9.part", bytes = 400_000_000L, total = 900_000_000L,
        )
        vod = { MockResponse().setBody("""{"info":{},"movie_data":{"container_extension":"mp4"}}""") }
        val plan = older.providerCopyPlan(lookup(older)) as ProviderCopyPlan.Use
        assertTrue("same container: keep the file and the partial bytes", plan.keepPartial)
        assertEquals("mp4", plan.ext)
        assertEquals("the confirmed container is saved", "mp4", plan.saveProviderExt)
        // A provider that names no container keeps the download as it is, and saves nothing.
        val unknown = older.providerCopyPlan(ProviderExtLookup.Unknown) as ProviderCopyPlan.Use
        assertTrue(unknown.keepPartial)
        assertEquals("", unknown.saveProviderExt)
    }

    @Test fun anEpisodeIsLookedUpInTheSeriesListWhenNotCached() = runBlocking {
        val ep = Download(key = "ep:31", kind = "episode", title = "Show", streamId = "31", ext = "mkv", seriesId = 5)
        val l = ProviderExtLookups.forDownload(
            ep, libraryMovieExt = { null }, cachedEpisodes = { null },
            vodInfo = { error("not a film") },
            seriesEpisodes = { listOf(Episode("30", 1, 1, "One", "mp4", null, null, null), Episode("31", 1, 2, "Two", "avi", null, null, null)) },
        )
        assertEquals(ProviderExtLookup.Known("avi"), l)
        val failing = ProviderExtLookups.forDownload(
            ep, libraryMovieExt = { null }, cachedEpisodes = { null },
            vodInfo = { error("not a film") }, seriesEpisodes = { throw java.io.IOException("down") },
        )
        assertTrue(failing is ProviderExtLookup.Temporary)
    }

    @Test fun missingAndBlankExtensionsAreNotPlaybackDefaults() = runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("catalog").toFile()
        try {
            CatalogFiles.plain(dir, "get_vod_streams").writeText("""[{"stream_id":7,"name":"Film"}]""")
            val movie = CatalogParser.parse(dir, false).movies.single()
            vod = { MockResponse().setBody("""{"movie_data":{}}""") }
            val eps = api.seriesInfo(3).seasons.values.flatten()
            for (d in listOf(useProviderCopy, useProviderCopy.copy(kind = "episode", streamId = "31", seriesId = 3))) {
                val lookup = ProviderExtLookups.forDownload(d, { movie.ext }, { eps }, { api.vodInfo(it) }, { eps })
                assertEquals(ProviderExtLookup.Unknown, lookup)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun legacyMkvSurvivesDiskReloadAndResumesWithRangeAfterMissingOrUnavailableMetadata() {
        val dir = java.nio.file.Files.createTempDirectory("resume").toFile()
        try {
            for (status in listOf(200, 503)) {
                val part = dir.resolve("7.mkv.part").apply { writeText("abc") }
                val url = server.url("/7.mkv").toString()
                val record = useProviderCopy.copy(partialUri = part.toURI().toString(), file = "7.mkv", bytes = 3, total = 6,
                    representation = Downloader.urlIdentity(url), validator = "\"v1\"", accountId = "owner", localId = "local")
                val file = dir.resolve("downloads.json")
                replaceText(file, Jsons.json.encodeToString(Download.serializer(), record))
                val d = Jsons.json.decodeFromString(Download.serializer(), file.readText())
                vod = { MockResponse().setResponseCode(status).setBody("""{"movie_data":{}}""") }
                val lookup = lookup(d)
                val plan = d.providerCopyPlan(d.afterMetadataRetries(lookup)) as ProviderCopyPlan.Use
                assertTrue(plan.keepPartial)
                assertEquals("", plan.saveProviderExt)
                val resumed = d.copy(providerExt = plan.saveProviderExt)
                val outcome = Downloader(OkHttpClient()).fetch(server.url("/7.${plan.ext}").toString(), emptyMap(),
                    LocalPart(java.io.File(java.net.URI(resumed.partialUri!!))), { Long.MAX_VALUE }, { null },
                    resumed.representation, resumed.validator, resumed.total, progress = { _, _ -> })
                assertEquals(Downloader.Outcome.Done(6), outcome)
                assertEquals("abcdef", part.readText())
                val chosen = d.copy(match = SavedSource(kind = "addon"))
                assertEquals(lookup, chosen.afterMetadataRetries(lookup))
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
