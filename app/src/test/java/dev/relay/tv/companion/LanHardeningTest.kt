package dev.relay.tv.companion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** F-07: the phone page's header deadline, connection limit and response headers. */
class LanHardeningTest {

    @Test
    fun everyAnswerAsksBrowsersToSendNoReferrer() {
        val head = LanHttp.responseHead(200, "text/html", 5)
        assertTrue(head.contains("\r\nReferrer-Policy: no-referrer\r\n"))
        assertTrue(head.contains("\r\nCache-Control: no-store\r\n"))
        assertTrue(head.endsWith("Connection: close\r\n\r\n"))
    }

    @Test
    fun onlyTheSecretPathAndPairingGetTheLongerTimeout() {
        assertTrue(CompanionServer.pathAllowed("/abc23/", "abc23"))
        assertTrue(CompanionServer.pathAllowed("/abc23", "abc23"))
        assertTrue(CompanionServer.pathAllowed("/abc23/backup.json", "abc23"))
        assertTrue(CompanionServer.pathAllowed("/pair/hello", "abc23"))
        assertFalse(CompanionServer.pathAllowed("/", "abc23"))
        assertFalse(CompanionServer.pathAllowed("/abc2", "abc23"))
        assertFalse(CompanionServer.pathAllowed("/abc234/", "abc23"))
        assertFalse(CompanionServer.pathAllowed("/favicon.ico", "abc23"))
        assertTrue(CompanionServer.HEAD_TIMEOUT_MS < CompanionServer.BODY_TIMEOUT_MS)
    }

    @Test
    fun aSlowHeaderStopsAtTheDeadlineAndClearLiftsIt() {
        var t = 0L
        val d = LanHttp.Deadline(ByteArrayInputStream("GET / HTTP/1.1\r\n\r\n".toByteArray()), 3_000) { t }
        assertEquals('G'.code, d.read())
        t = 2_999_000_000
        assertEquals('E'.code, d.read())
        t = 3_001_000_000
        try {
            d.read()
            fail("expected the deadline to end the read")
        } catch (_: SocketTimeoutException) {
        }
        d.clear()
        assertEquals('T'.code, d.read())
    }

    @Test
    fun connectionsBeyondTheLimitAreClosedWithoutStoppingTheAcceptLoop() {
        val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        val release = CountDownLatch(1)
        val served = AtomicInteger()
        val busy = CountDownLatch(8)
        val turnedAway = AtomicInteger()
        val acceptor = LanAcceptor(server, 8, "test-lan", onTurnedAway = { turnedAway.set(it) }) {
            served.incrementAndGet()
            busy.countDown()
            release.await(10, TimeUnit.SECONDS)
        }
        acceptor.start()
        val held = (1..8).map { Socket(server.inetAddress, server.localPort) }
        assertTrue("eight requests are served at once", busy.await(5, TimeUnit.SECONDS))

        // Two more are closed straight away: the read ends instead of waiting for a worker.
        repeat(2) {
            Socket(server.inetAddress, server.localPort).use { extra ->
                extra.soTimeout = 3_000
                // Closed by the TV: an end of stream, or a reset on some systems. A timeout would mean it waited.
                val closed = try {
                    extra.getInputStream().read() == -1
                } catch (_: SocketTimeoutException) {
                    false
                } catch (_: java.io.IOException) {
                    true
                }
                assertTrue("an extra connection is closed at once", closed)
            }
        }
        assertEquals(8, served.get())
        assertEquals(2, turnedAway.get())

        // Once the held requests finish, the page answers again.
        release.countDown()
        held.forEach { it.close() }
        val deadline = System.currentTimeMillis() + 5_000
        while (served.get() < 9 && System.currentTimeMillis() < deadline) {
            Socket(server.inetAddress, server.localPort).use { it.soTimeout = 1_000; try { it.getInputStream().read() } catch (_: Exception) {} }
        }
        assertTrue("a freed slot serves a new connection", served.get() >= 9)
        server.close()
        acceptor.stop()
    }
}
