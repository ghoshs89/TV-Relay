package dev.relay.tv.companion

import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore

/** The few pieces of plain HTTP that Relay's small home-network servers share (the phone page and Play on TV). */
object LanHttp {
    const val MAX_HEADERS = 64

    /** A parsed request: method, path without its query, the Host header (null when missing), and the body. */
    class Request(val method: String, val path: String, val body: ByteArray, val host: String? = null, val origin: String? = null)

    /** The request line and the headers Relay reads. A length that is missing or not a number counts as 0. */
    class Head(val method: String, val path: String, val host: String?, val length: Int, val origin: String? = null)

    /** Reads the request line and headers from [input]; null when they are malformed or exceed [MAX_HEADERS]. */
    fun readHead(input: InputStream): Head? {
        val requestLine = readLine(input) ?: return null
        val parts = requestLine.split(" ")
        val method = parts.getOrNull(0)?.takeIf { it.isNotEmpty() } ?: return null
        val path = parts.getOrNull(1)?.substringBefore('?') ?: return null
        var length = 0
        var host: String? = null
        var origin: String? = null
        var count = 0
        while (true) {
            val h = readLine(input) ?: break
            if (h.isEmpty()) break
            if (++count > MAX_HEADERS) return null
            val name = h.substringBefore(':').trim()
            val value = h.substringAfter(':', "").trim()
            when {
                name.equals("content-length", ignoreCase = true) -> length = value.toIntOrNull() ?: 0
                name.equals("host", ignoreCase = true) -> host = value
                name.equals("origin", ignoreCase = true) -> origin = value
            }
        }
        return Head(method, path, host, length, origin)
    }

    /**
     * Reads one request from [input]. Null when it is malformed. A body over [maxBody] (or a negative
     * length) is answered with 413 here and also gives null. A request addressed to any name other
     * than this device's own address and port (see [hostMatches]), or carrying a cross-origin `Origin`
     * header on a POST, is answered with 403 and gives null.
     */
    fun read(sock: Socket, input: InputStream, maxBody: Int): Request? {
        val head = readHead(input) ?: return null
        return finish(sock, input, head, maxBody)
    }

    /** The checks and body read of [read], for a caller that has already read and looked at [head]. */
    fun finish(sock: Socket, input: InputStream, head: Head, maxBody: Int): Request? {
        if (head.length < 0 || head.length > maxBody) {
            respond(sock, 413, "text/plain", "Too large".toByteArray())
            return null
        }
        if (!hostMatches(head.host, sock.localAddress, sock.localPort)) {
            respond(sock, 403, "text/plain", "Wrong address".toByteArray())
            return null
        }
        if (head.method == "POST" && !originAllowed(head.origin, sock.localAddress, sock.localPort)) {
            respond(sock, 403, "text/plain", "Wrong origin".toByteArray())
            return null
        }
        return Request(head.method, head.path, readBytes(input, head.length), head.host, head.origin)
    }

    /** Non-browser clients send no Origin; browsers send `http://<host>:<port>` (or `"null"`), which must match this server. */
    fun originAllowed(origin: String?, local: InetAddress, port: Int): Boolean {
        if (origin == null) return true
        val o = origin.trim().lowercase()
        if (!o.startsWith("http://")) return false
        val authority = o.removePrefix("http://").substringBefore('/')
        return hostMatches(authority, local, port)
    }

    /**
     * True when the Host header names this device by its own address and the port the request came in
     * on. A web page elsewhere that points a name of its own at this device (DNS rebinding) sends that
     * name, so it is refused. Names are never looked up; only address literals can match.
     */
    fun hostMatches(header: String?, local: InetAddress, port: Int): Boolean {
        val h = header?.trim()?.lowercase() ?: return false
        val (addr, p) = when {
            h.startsWith("[") -> {
                val end = h.indexOf(']')
                if (end < 0) return false
                val rest = h.substring(end + 1)
                if (!rest.startsWith(":")) return false
                h.substring(1, end) to rest.substring(1)
            }
            h.count { it == ':' } == 1 -> h.substringBefore(':') to h.substringAfter(':')
            else -> return false
        }
        if (p.toIntOrNull() != port) return false
        val bytes = literal(addr) ?: return false
        return bytes.contentEquals(plain(local.address))
    }

    /** The bytes of an IPv4 or IPv6 address literal (zone dropped), or null for anything else, which is never looked up. */
    internal fun literal(s: String): ByteArray? {
        val a = s.substringBefore('%')
        if (a.isEmpty()) return null
        if (':' !in a) {
            val parts = a.split('.')
            if (parts.size != 4) return null
            val out = ByteArray(4)
            for ((i, part) in parts.withIndex()) {
                if (part.isEmpty() || part.length > 3 || !part.all { it in '0'..'9' }) return null
                val n = part.toInt()
                if (n > 255) return null
                out[i] = n.toByte()
            }
            return out
        }
        if (!a.all { it in '0'..'9' || it in 'a'..'f' || it == ':' || it == '.' }) return null
        return try {
            plain(InetAddress.getByName(a).address)
        } catch (_: Exception) {
            null
        }
    }

    /** An IPv4 address carried as IPv6 (::ffff:a.b.c.d) as its four bytes; anything else unchanged. */
    private fun plain(b: ByteArray): ByteArray {
        if (b.size != 16) return b
        for (i in 0 until 10) if (b[i] != 0.toByte()) return b
        if (b[10] != 0xff.toByte() || b[11] != 0xff.toByte()) return b
        return b.copyOfRange(12, 16)
    }

    fun respond(sock: Socket, code: Int, type: String, bytes: ByteArray, extra: String = "") {
        val out = sock.getOutputStream()
        out.write(responseHead(code, type, bytes.size, extra).toByteArray())
        out.write(bytes)
        out.flush()
    }

    /**
     * The status line and headers of every answer. `Referrer-Policy: no-referrer` keeps the secret path
     * out of the Referer header if a page ever links elsewhere.
     */
    internal fun responseHead(code: Int, type: String, length: Int, extra: String = ""): String {
        val status = when (code) {
            200 -> "OK"
            202 -> "Accepted"
            400 -> "Bad Request"
            403 -> "Forbidden"
            404 -> "Not Found"
            409 -> "Conflict"
            413 -> "Payload Too Large"
            else -> "Error"
        }
        return "HTTP/1.1 $code $status\r\nContent-Type: $type\r\nContent-Length: $length\r\n" +
            "Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\n${extra}Connection: close\r\n\r\n"
    }

    fun readLine(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val c = input.read()
            if (c < 0) return if (buf.size() == 0) null else buf.toString(Charsets.UTF_8.name())
            if (c == '\n'.code) break
            if (c != '\r'.code) buf.write(c)
            if (buf.size() > 8192) return null
        }
        return buf.toString(Charsets.UTF_8.name())
    }

    fun readBytes(input: InputStream, n: Int): ByteArray {
        val out = ByteArray(n)
        var off = 0
        while (off < n) {
            val r = input.read(out, off, n - off)
            if (r < 0) break
            off += r
        }
        return if (off == n) out else out.copyOf(off)
    }

    /**
     * An input stream that gives up once [ms] have passed since it was made, whatever the socket's
     * per-read timeout says, so a client that sends one byte just inside each timeout can't hold a
     * reader for ever. [clear] lifts the limit (for a body that may take longer).
     */
    class Deadline(inner: InputStream, ms: Long, private val now: () -> Long = System::nanoTime) : FilterInputStream(inner) {
        private var until: Long = now() + ms * 1_000_000

        fun clear() {
            until = Long.MAX_VALUE
        }

        private fun check() {
            if (until != Long.MAX_VALUE && now() - until > 0) throw SocketTimeoutException("Request took too long")
        }

        override fun read(): Int {
            check()
            return super.read()
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            check()
            return super.read(b, off, len)
        }
    }
}

/**
 * Accepts connections on [server] and hands each to [serve] on its own thread, at most [maxActive] at
 * once. A connection beyond that is closed straight away, so the accept loop never waits and a handful
 * of idle connections from elsewhere on the network can't stop the page answering for long.
 */
class LanAcceptor(
    private val server: ServerSocket,
    private val maxActive: Int,
    private val name: String,
    private val onTurnedAway: (count: Int) -> Unit = {},
    private val serve: (Socket) -> Unit,
) {
    private val slots = Semaphore(maxActive)
    private val pool: ExecutorService = Executors.newCachedThreadPool { r -> Thread(r, name).apply { isDaemon = true } }
    private var turnedAway = 0

    fun start() {
        Thread({
            while (!server.isClosed) {
                val client = try {
                    server.accept()
                } catch (_: Exception) {
                    break
                }
                if (!slots.tryAcquire()) {
                    turnedAway++
                    closeQuietly(client)
                    onTurnedAway(turnedAway)
                    continue
                }
                try {
                    pool.execute {
                        try {
                            serve(client)
                        } finally {
                            closeQuietly(client)
                            slots.release()
                        }
                    }
                } catch (_: Exception) {
                    // Closing: turn the connection away instead of crashing.
                    slots.release()
                    closeQuietly(client)
                }
            }
        }, "$name-accept").apply { isDaemon = true }.start()
    }

    fun stop() {
        pool.shutdownNow()
    }

    private fun closeQuietly(s: Socket) {
        try {
            s.close()
        } catch (_: Exception) {
        }
    }
}
