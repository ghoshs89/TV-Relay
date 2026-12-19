package dev.relay.tv.companion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** The phone page and Play on TV: what reaches them, how much they read, and for how long. */
class LanLimitsTest {
    private val token = "abc23"

    @Test fun pairingPathsAreRefusedUnlessThisScreenIsWaitingToJoin() {
        assertNull("not joining: a pairing path is a 404", CompanionServer.bodyLimit("/pair/hello", token, pairingOpen = false))
        assertEquals(CompanionServer.PAIR_MAX_BODY, CompanionServer.bodyLimit("/pair/send", token, pairingOpen = true))
        assertEquals(16 * 1024, CompanionServer.PAIR_MAX_BODY)
        assertTrue(dev.relay.tv.data.SourceCredentials.fitsPairingRequest(ByteArray(16 * 1024)))
        assertFalse(dev.relay.tv.data.SourceCredentials.fitsPairingRequest(ByteArray(16 * 1024 + 1)))
        assertEquals(CompanionServer.MAX_BODY, CompanionServer.bodyLimit("/$token/restore", token, pairingOpen = false))
        assertNull(CompanionServer.bodyLimit("/other/restore", token, pairingOpen = true))
    }

    @Test fun contentLengthIsReadAsALongAndAnythingOddIsRefused() {
        assertEquals(0L, LanHttp.parseLength("0"))
        assertEquals(4_194_304L, LanHttp.parseLength("4194304"))
        assertEquals("past Int, not wrapped to 0", 99_999_999_999L, LanHttp.parseLength("99999999999"))
        assertEquals(LanHttp.BAD_LENGTH, LanHttp.parseLength("99999999999999999999999"))
        assertEquals(LanHttp.BAD_LENGTH, LanHttp.parseLength("-5"))
        assertEquals(LanHttp.BAD_LENGTH, LanHttp.parseLength("12abc"))
        assertEquals(LanHttp.BAD_LENGTH, LanHttp.parseLength(""))
        val head = LanHttp.readHead(ByteArrayInputStream("POST /x HTTP/1.1\r\nContent-Length: 99999999999\r\n\r\n".toByteArray()))!!
        assertEquals(99_999_999_999L, head.length)
    }

    @Test fun anOverlongOrBadLengthIsAnsweredWithoutReadingABody() {
        fun answer(lengthHeader: String, max: Int): String {
            ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
                Socket(server.inetAddress, server.localPort).use { client ->
                    server.accept().use { sock ->
                        client.getOutputStream().write("POST /x HTTP/1.1\r\nHost: 127.0.0.1:${server.localPort}\r\nContent-Length: $lengthHeader\r\n\r\n".toByteArray())
                        val input = sock.getInputStream()
                        val head = LanHttp.readHead(input)!!
                        assertNull(LanHttp.finish(sock, input, head, max))
                        sock.shutdownOutput()
                        client.soTimeout = 3_000
                        return client.getInputStream().readBytes().decodeToString().lineSequence().first()
                    }
                }
            }
        }
        assertTrue(answer("99999999999", 16 * 1024).startsWith("HTTP/1.1 413"))
        assertTrue(answer("20000", 16 * 1024).startsWith("HTTP/1.1 413"))
        assertTrue(answer("1e9", 16 * 1024).startsWith("HTTP/1.1 400"))
    }

    @Test fun aBodyIsReadAsItArrivesNotAllocatedUpFront() {
        // Announced 4 MB, sent 10 bytes then the end: 10 bytes come back, nothing waits for the rest.
        val short = object : ByteArrayInputStream(ByteArray(10)) {
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                assertTrue("body read buffer grew to ${b.size}", b.size <= 16 * 1024)
                return super.read(b, off, len)
            }
        }
        // These counters are available on the test JVM but absent from Android's compile classpath.
        val bean = Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null)
        val counter = Class.forName("com.sun.management.ThreadMXBean").getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType)
        fun allocatedBytes() = counter.invoke(bean, Thread.currentThread().id) as Long
        val before = allocatedBytes()
        val bytes = LanHttp.readBytes(short, 4 * 1024 * 1024)
        val allocated = allocatedBytes() - before
        assertTrue("allocated $allocated bytes for a short body", before >= 0 && allocated in 1..512 * 1024L)
        assertEquals(10, bytes.size)
        assertEquals(5, LanHttp.readBytes(ByteArrayInputStream(ByteArray(50)), 5).size)
    }

    @Test fun aSlowBodyStillHasADeadline() {
        var t = 0L
        val slow = object : InputStream() {
            override fun read(): Int = 'x'.code
        }
        val d = LanHttp.Deadline(slow, 3_000) { t }
        d.extend(10_000)
        t = 9_000_000_000
        assertEquals('x'.code, d.read())
        t = 10_000_000_001
        try {
            d.read()
            fail("one byte at a time must not hold the connection past the body deadline")
        } catch (_: SocketTimeoutException) {
        }
    }

    @Test fun onlyHomeNetworkPeersAreServed() {
        val none = emptyList<Pair<ByteArray, Int>>()
        fun ip(s: String) = InetAddress.getByName(s)
        assertTrue(LanHttp.peerAllowed(ip("192.168.1.20"), none))
        assertTrue(LanHttp.peerAllowed(ip("10.0.0.5"), none))
        assertTrue(LanHttp.peerAllowed(ip("172.20.1.1"), none))
        assertTrue(LanHttp.peerAllowed(ip("127.0.0.1"), none))
        assertTrue(LanHttp.peerAllowed(ip("::ffff:192.168.1.20"), none))
        assertTrue(LanHttp.peerAllowed(ip("fe80::1"), none))
        assertTrue(LanHttp.peerAllowed(ip("fd12:3456::1"), none))
        assertFalse("mobile data / CGNAT", LanHttp.peerAllowed(ip("100.72.1.9"), none))
        assertFalse("a public address", LanHttp.peerAllowed(ip("8.8.8.8"), none))
        // A home network numbered in public space is still home when it is this TV's own Wi-Fi subnet.
        val home = listOf(ip("203.0.113.0").address to 24)
        assertTrue(LanHttp.peerAllowed(ip("203.0.113.77"), home))
        assertFalse(LanHttp.peerAllowed(ip("203.0.114.1"), home))
        assertTrue(LanHttp.inSubnet(ip("10.1.2.3").address, ip("10.0.0.0").address, 8))
        assertFalse(LanHttp.inSubnet(ip("11.1.2.3").address, ip("10.0.0.0").address, 8))
    }

    @Test fun aRefusedPeerIsClosedAtOnceAndNotServed() {
        val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        val served = AtomicInteger()
        val refused = CountDownLatch(1)
        val acceptor = LanAcceptor(server, 4, "test-lan", allowPeer = { false }, onRefusedPeer = { refused.countDown() }) {
            served.incrementAndGet()
        }
        acceptor.start()
        Socket(server.inetAddress, server.localPort).use { s ->
            s.soTimeout = 3_000
            val closed = try {
                s.getInputStream().read() == -1
            } catch (e: SocketTimeoutException) {
                throw AssertionError("Refused socket was still open after 3 seconds", e)
            } catch (_: java.net.SocketException) {
                true
            }
            assertTrue(closed)
        }
        assertTrue(refused.await(3, TimeUnit.SECONDS))
        assertEquals(0, served.get())
        server.close()
        acceptor.stop()
    }
}
