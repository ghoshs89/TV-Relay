package dev.relay.tv.player

import dev.relay.tv.data.BackupException
import dev.relay.tv.data.BackupFile
import dev.relay.tv.data.Backups
import dev.relay.tv.data.Profile
import dev.relay.tv.data.Settings
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.TimeUnit

class TimeshiftCapTest {

    @get:Rule val tmp = TemporaryFolder()

    private val server = MockWebServer()
    private var buffer: TimeshiftBuffer? = null

    @Before fun up() {
        server.start()
    }

    @After fun down() {
        buffer?.close()
        server.shutdown()
    }

    @Test
    fun timeshiftMaxMbSettingsRoundTripAndValidation() {
        val validCaps = listOf(0, 128, 256, 512, 1024)
        for (capMb in validCaps) {
            val b = BackupFile(
                profiles = listOf(Profile("p1", "Main")),
                settings = Settings(timeshiftMaxMb = capMb),
            )
            val decoded = Backups.decode(Backups.encode(b))
            assertEquals(capMb, decoded.settings.timeshiftMaxMb)
        }
        try {
            val bad = Backups.encode(BackupFile(profiles = listOf(Profile("p1", "Main")), settings = Settings(timeshiftMaxMb = -1)))
            Backups.decode(bad)
            fail("negative timeshiftMaxMb should be rejected")
        } catch (_: BackupException) {
        }
    }

    @Test
    fun zeroMaxBytesDoesNotTrimByCap() {
        val size = 24 * 1024 * 1024
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setBody(Buffer().write(ByteArray(size) { 0x47 }))
                    .throttleBody(4L * 1024 * 1024, 50, TimeUnit.MILLISECONDS)
        }
        val t = TimeshiftBuffer(
            tmp.newFolder(),
            OkHttpClient(),
            listOf(server.url("/live/1.ts").toString()),
            "test",
            bufferMinutes = 60,
            clock = { System.currentTimeMillis() },
            retryDelayMs = 10,
            firstDataTimeoutMs = 2_000,
            maxBytes = 0L,
        )
        buffer = t
        t.start()
        val end = System.currentTimeMillis() + 10_000
        while (t.written < size && System.currentTimeMillis() < end) Thread.sleep(15)
        assertTrue("recorded ${t.written} bytes", t.written >= size)
        assertEquals(0L, t.firstAvailable)
    }

    @Test
    fun positiveMaxBytesCapTrimsOldestSegments() {
        val size = 28 * 1024 * 1024
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setBody(Buffer().write(ByteArray(size) { 0x47 }))
                    .throttleBody(4L * 1024 * 1024, 50, TimeUnit.MILLISECONDS)
        }
        val capBytes = 12L * 1024 * 1024
        val t = TimeshiftBuffer(
            tmp.newFolder(),
            OkHttpClient(),
            listOf(server.url("/live/1.ts").toString()),
            "test",
            bufferMinutes = 240,
            clock = { System.currentTimeMillis() },
            retryDelayMs = 10,
            firstDataTimeoutMs = 2_000,
            maxBytes = capBytes,
        )
        buffer = t
        t.start()
        val end = System.currentTimeMillis() + 10_000
        while (t.written < size && System.currentTimeMillis() < end) Thread.sleep(15)
        assertTrue("recorded ${t.written} bytes", t.written >= size)
        assertTrue("expected trimming when written=${t.written} > cap=$capBytes", t.firstAvailable > 0L)
        val retained = t.written - t.firstAvailable
        assertTrue("retained=$retained exceeded cap+SEG", retained <= capBytes + TimeshiftBuffer.SEG)
    }
}
