package dev.relay.tv.companion

import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import kotlin.concurrent.thread

/** G2: a client dripping one byte at a time is cut off near the deadline, not a whole read timeout after it. */
class DeadlineSocketTest {
    @Test fun aSlowDripIsCutOffNearTheDeadlineNotDeadlinePlusReadTimeout() {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            Socket(server.inetAddress, server.localPort).use { client ->
                server.accept().use { sock ->
                    // One byte every 300 ms, for longer than the test will read.
                    val dripper = thread(isDaemon = true) {
                        try {
                            repeat(40) {
                                client.getOutputStream().write('x'.code)
                                client.getOutputStream().flush()
                                Thread.sleep(300)
                            }
                        } catch (_: Exception) {
                        }
                    }
                    val readTimeout = 5_000
                    val deadline = 1_000L
                    sock.soTimeout = readTimeout
                    val input = LanHttp.Deadline(sock.getInputStream(), deadline, socket = sock, readTimeoutMs = readTimeout)
                    val t0 = System.nanoTime()
                    try {
                        while (true) input.read()
                    } catch (_: SocketTimeoutException) {
                    } catch (e: Exception) {
                        fail("expected a timeout, got $e")
                    }
                    val tookMs = (System.nanoTime() - t0) / 1_000_000
                    assertTrue("cut off after $tookMs ms: near the 1 s deadline, far from 1 s + 5 s", tookMs in 900..2_000)
                    // The socket's read timeout was tightened, never set to 0 (which would mean "wait for ever").
                    assertTrue(sock.soTimeout in 1..readTimeout)
                    dripper.interrupt()
                }
            }
        }
    }

    @Test fun aSilentClientIsCutOffAtTheDeadlineByTheTightenedReadTimeout() {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            Socket(server.inetAddress, server.localPort).use { _ ->
                server.accept().use { sock ->
                    val input = LanHttp.Deadline(sock.getInputStream(), 800, socket = sock, readTimeoutMs = 15_000)
                    val t0 = System.nanoTime()
                    try {
                        input.read()
                        fail("nothing was sent")
                    } catch (_: SocketTimeoutException) {
                    }
                    val tookMs = (System.nanoTime() - t0) / 1_000_000
                    assertTrue("a silent client waits about the deadline ($tookMs ms), not 15 s", tookMs < 2_000)
                }
            }
        }
    }

    @Test fun aDeadlineAlreadyPassedThrowsBeforeReading() {
        var t = 0L
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            Socket(server.inetAddress, server.localPort).use { _ ->
                server.accept().use { sock ->
                    sock.soTimeout = 7_000
                    val d = LanHttp.Deadline(sock.getInputStream(), 100, socket = sock, readTimeoutMs = 7_000) { t }
                    t = 100_000_000
                    try {
                        d.read()
                        fail("the deadline has passed")
                    } catch (_: SocketTimeoutException) {
                    }
                    assertTrue("never set to 0", sock.soTimeout > 0)
                }
            }
        }
    }
}
