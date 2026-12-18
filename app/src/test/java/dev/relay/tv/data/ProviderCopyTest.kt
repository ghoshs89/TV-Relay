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
                if (request.path.orEmpty().contains("action=get_vod_info")) vod() else MockResponse().setResponseCode(404)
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
}
