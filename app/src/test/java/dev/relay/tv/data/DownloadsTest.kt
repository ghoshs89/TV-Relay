package dev.relay.tv.data

import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DownloadsTest {
    @Test
    fun wrongRangeOffsetIsRefusedBeforeAppending() {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(206).message("Partial Content").header("Content-Range", "bytes 2-3/4")
                .body("cd".toResponseBody()).build()
        }.build()
        val url = "https://provider.example/film"
        val part = tmp.newFile().apply { writeText("a") }
        val result = Downloader(client).fetch(
            url, emptyMap(), LocalPart(part), roomy, { null },
            representation = Downloader.urlIdentity(url), validator = "\"demo\"", expectedTotal = 4,
        ) { _, _ -> }
        assertTrue(result is Downloader.Outcome.Interrupted)
        assertFalse(part.exists())
    }

    @Test
    fun switchingEndpointsRestartsTheOwnedPartial() {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            assertEquals(null, chain.request().header("Range"))
            okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(200).message("OK").body("new bytes".toResponseBody()).build()
        }.build()
        val part = tmp.newFile().apply { writeText("old") }
        val result = Downloader(client).fetch(
            "https://backup.example/film", emptyMap(), LocalPart(part), roomy, { null },
            representation = Downloader.urlIdentity("https://provider.example/film"), validator = "\"demo\"",
        ) { _, _ -> }
        assertEquals(Downloader.Outcome.Done(9), result)
        assertEquals("new bytes", part.readText())
    }

    @get:Rule val tmp = TemporaryFolder()

    private val body = ByteArray(300_000) { (it % 251).toByte() }
    private val roomy = { 10L * 1024 * 1024 * 1024 }

    private fun serve(honourRange: Boolean = true, status: Int? = null): MockWebServer {
        val seen = mutableListOf<String?>()
        val srv = MockWebServer()
        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += request.getHeader("Range")
                if (status != null) return MockResponse().setResponseCode(status)
                val range = request.getHeader("Range")
                val from = range?.removePrefix("bytes=")?.substringBefore('-')?.toLongOrNull()
                return if (honourRange && from != null) {
                    if (from >= body.size) MockResponse().setResponseCode(416).setHeader("Content-Range", "bytes */${body.size}")
                    else MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes $from-${body.size - 1}/${body.size}").setHeader("ETag", "\"demo\"")
                        .setBody(Buffer().write(body, from.toInt(), body.size - from.toInt()))
                } else {
                    MockResponse().setResponseCode(200).setBody(Buffer().write(body))
                }
            }
        }
        srv.start()
        return srv
    }

    private fun fetch(srv: MockWebServer, part: File, free: () -> Long = roomy, stop: () -> Downloader.Stop? = { null }) =
        srv.url("/f.mp4").toString().let { url ->
            Downloader(OkHttpClient()).fetch(
                url, emptyMap(), LocalPart(part), free, stop,
                representation = Downloader.urlIdentity(url), validator = "\"demo\"", expectedTotal = body.size.toLong(),
            ) { _, _ -> }
        }

    @Test
    fun aWholeFileIsWritten() {
        val srv = serve()
        try {
            val part = File(tmp.root, "a.part")
            val r = fetch(srv, part)
            assertEquals(Downloader.Outcome.Done(body.size.toLong()), r)
            assertTrue(part.readBytes().contentEquals(body))
        } finally {
            srv.shutdown()
        }
    }

    @Test
    fun anInterruptedFilePicksUpWhereItStopped() {
        val srv = serve()
        try {
            val part = File(tmp.root, "b.part")
            part.writeBytes(body.copyOf(120_000))
            val r = fetch(srv, part)
            assertEquals(Downloader.Outcome.Done(body.size.toLong()), r)
            assertTrue("the finished file equals the original", part.readBytes().contentEquals(body))
            assertEquals("bytes=120000-", srv.takeRequest().getHeader("Range"))
        } finally {
            srv.shutdown()
        }
    }

    @Test
    fun aServerThatIgnoresRangesStartsOverInsteadOfDoublingTheStart() {
        val srv = serve(honourRange = false)
        try {
            val part = File(tmp.root, "c.part")
            part.writeBytes(body.copyOf(50_000))
            assertEquals(Downloader.Outcome.Done(body.size.toLong()), fetch(srv, part))
            assertTrue(part.readBytes().contentEquals(body))
        } finally {
            srv.shutdown()
        }
    }

    @Test
    fun aRangeRefusalCannotMarkAFileComplete() {
        val srv = serve()
        try {
            val part = File(tmp.root, "d.part")
            part.writeBytes(body)
            assertTrue(fetch(srv, part) is Downloader.Outcome.Interrupted)
            assertFalse(part.exists())
        } finally {
            srv.shutdown()
        }
    }

    @Test
    fun notEnoughSpaceIsRefusedBeforeAnythingIsWritten() {
        val srv = serve()
        try {
            val part = File(tmp.root, "e.part")
            val r = fetch(srv, part, free = { 1_000L })
            assertTrue(r is Downloader.Outcome.NoSpace)
            assertFalse(part.exists() && part.length() > 0)
        } finally {
            srv.shutdown()
        }
    }

    @Test
    fun pausingKeepsWhatWasWrittenAndResumingFinishesIt() {
        val srv = serve()
        try {
            val part = File(tmp.root, "f.part")
            var calls = 0
            val r = fetch(srv, part, stop = { if (++calls > 2) Downloader.Stop.PAUSE else null })
            assertTrue(r is Downloader.Outcome.Stopped)
            val kept = part.length()
            assertTrue(kept > 0 && kept < body.size)
            assertEquals(Downloader.Outcome.Done(body.size.toLong()), fetch(srv, part))
            assertTrue(part.readBytes().contentEquals(body))
        } finally {
            srv.shutdown()
        }
    }

    @Test
    fun aRefusalIsReportedWithItsCode() {
        val srv = serve(status = 403)
        try {
            assertEquals(Downloader.Outcome.Refused(403), fetch(srv, File(tmp.root, "g.part")))
        } finally {
            srv.shutdown()
        }
    }

    @Test
    fun aBrokenConnectionIsWorthTryingAgain() {
        val srv = MockWebServer()
        srv.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(body)).setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
        srv.start()
        try {
            val r = fetch(srv, File(tmp.root, "h.part"))
            assertTrue(r is Downloader.Outcome.Interrupted)
        } finally {
            srv.shutdown()
        }
    }

    @Test
    fun theRetryDelaysGrowAndStop() {
        assertEquals(listOf(2_000L, 4_000L, 8_000L, 16_000L, 30_000L), (0..4).map { DownloadRetry.delayMs(it) })
    }

    // ---------- Names ----------

    @Test
    fun filesAreNamedForPeopleAndSafeOnAnyDrive() {
        assertEquals("Relay/Movies/Heat (1995).mkv", DownloadNames.movie("Heat", "1995", "mkv"))
        assertEquals("Relay/Movies/What If.mp4", DownloadNames.movie("What If?", null, ".MP4"))
        assertEquals("Relay/Series/Show Name/Season 01/S01E02 Pilot.mkv", DownloadNames.episode("Show: Name", 1, 2, "Pilot", "mkv"))
        assertEquals("Untitled", DownloadNames.clean("???"))
        val d = Download(key = "ep:1", kind = "episode", title = "Show", subtitle = "S2 E5 · The One", streamId = "1", ext = "mp4", season = 2, episode = 5)
        assertEquals("Relay/Series/Show/Season 02/S02E05 The One.mp4", DownloadNames.forDownload(d))
    }

    @Test
    fun fractionAndStatesReadSensibly() {
        val d = Download(key = "movie:1", kind = "movie", title = "T", streamId = "1", ext = "mp4", bytes = 250, total = 1000)
        assertEquals(0.25f, d.fraction, 0.001f)
        assertTrue(d.copy(state = Download.QUEUED).active && d.copy(state = Download.RUNNING).active)
        assertFalse(d.copy(state = Download.PAUSED).active)
        assertTrue(d.copy(state = Download.DONE).done)
    }

    // ---------- Hardening ----------

    @Test
    fun theConfiguredUserAgentIsSent() {
        val srv = serve()
        try {
            val r = Downloader(OkHttpClient()).fetch(srv.url("/f.mp4").toString(), mapOf("User-Agent" to "RelayTV/9.9"), File(tmp.root, "ua.part"), roomy, { null }) { _, _ -> }
            assertTrue(r is Downloader.Outcome.Done)
            assertEquals("RelayTV/9.9", srv.takeRequest().getHeader("User-Agent"))
        } finally {
            srv.shutdown()
        }
    }

    @Test
    fun anAnswerWithNoSizeStillStopsWhenTheDriveRunsLow() {
        val srv = MockWebServer()
        srv.enqueue(MockResponse().setResponseCode(200).setChunkedBody(Buffer().write(body), 8 * 1024))
        srv.start()
        try {
            val part = File(tmp.root, "chunked.part")
            // The server gave no length. The drive is checked every 64 KB here, and has almost nothing left.
            val r = Downloader(OkHttpClient(), spaceCheckEvery = 64 * 1024).fetch(srv.url("/f").toString(), emptyMap(), part, { 1_000L }, { null }) { _, _ -> }
            assertTrue("was $r", r is Downloader.Outcome.NoSpace)
            assertTrue("it stopped well before the whole answer", part.length() < body.size)
        } finally {
            srv.shutdown()
        }
    }

    @Test
    fun anEmptyAnswerIsNotAFinishedDownload() {
        val srv = MockWebServer()
        srv.enqueue(MockResponse().setResponseCode(200).setBody(""))
        srv.start()
        try {
            val part = File(tmp.root, "empty.part")
            assertEquals(Downloader.Outcome.Empty, fetch(srv, part))
            assertFalse(part.exists())
        } finally {
            srv.shutdown()
        }
    }

    @Test
    fun twoCopiesOfTheSameFilmKeepAFileEach() {
        val first = DownloadNames.movie("Heat", "1995", "mkv")
        assertEquals(first, DownloadNames.unique(first, "11", emptySet()))
        val second = DownloadNames.unique(first, "99", setOf(first))
        assertEquals("Relay/Movies/Heat (1995) [99].mkv", second)
        assertEquals("Relay/Movies/Heat (1995) [99] 2.mkv", DownloadNames.unique(first, "99", setOf(first, second)))
    }

    @Test
    fun lastModifiedOrExpectedTotalResumesWithoutStrongEtag() {
        val srv = MockWebServer()
        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val from = request.getHeader("Range")?.removePrefix("bytes=")?.substringBefore('-')?.toLongOrNull()
                return if (from != null) {
                    MockResponse().setResponseCode(206)
                        .setHeader("Content-Range", "bytes $from-${body.size - 1}/${body.size}")
                        .setBody(Buffer().write(body, from.toInt(), body.size - from.toInt()))
                } else {
                    MockResponse().setResponseCode(200).setBody(Buffer().write(body))
                }
            }
        }
        srv.start()
        try {
            val url = srv.url("/film.mp4").toString()
            val part = File(tmp.root, "no-etag.part").apply { writeBytes(body.copyOf(100_000)) }
            val r = Downloader(OkHttpClient()).fetch(
                url, emptyMap(), LocalPart(part), roomy, { null },
                representation = Downloader.urlIdentity(url), validator = null, expectedTotal = body.size.toLong(),
            ) { _, _ -> }
            assertEquals(Downloader.Outcome.Done(body.size.toLong()), r)
            assertTrue(part.readBytes().contentEquals(body))
            assertEquals("bytes=100000-", srv.takeRequest().getHeader("Range"))
        } finally {
            srv.shutdown()
        }
    }

    @Test
    fun backupFailoverKeepsPartialBytesUntilNewUrlResponds200() {
        val srv = serve(status = 503)
        try {
            val part = File(tmp.root, "backup-fail.part").apply { writeBytes(body.copyOf(100_000)) }
            val r = Downloader(OkHttpClient()).fetch(
                srv.url("/backup.mp4").toString(), emptyMap(), LocalPart(part), roomy, { null },
                representation = Downloader.urlIdentity("https://primary.example/film.mp4"), validator = "\"demo\"",
            ) { _, _ -> }
            assertEquals(Downloader.Outcome.Refused(503), r)
            assertEquals(100_000L, part.length())
        } finally {
            srv.shutdown()
        }
    }
}
