package dev.relay.tv.player

import dev.relay.tv.data.Download
import dev.relay.tv.data.PlayItem
import dev.relay.tv.data.PlayRequest
import dev.relay.tv.data.smb.*
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class SmbDataSourceTest {
    private val data = ByteArray(640 * 1024) { (it % 179).toByte() }
    private inner class Reader(override val index: Long = 7, var drop: Boolean = false) : SmbReader {
        override val length = data.size.toLong()
        var closed = false
        var calls = 0
        override fun read(position: Long, bytes: ByteArray, count: Int): Int {
            calls++
            check(!closed && count <= 256 * 1024)
            if (drop) throw SmbFailure(SmbError.OFFLINE)
            val start = position.toInt()
            data.copyInto(bytes, 0, start, start + count)
            return count
        }
        override fun close() { closed = true }
    }

    @Test fun buffersSequentialReadsAndBoundsSeeksAndEof() {
        val readers = mutableListOf<Reader>()
        SmbReadWindow { Reader().also { readers += it } }.use { w ->
            assertEquals(data.size.toLong(), w.open(0, -1))
            val out = ByteArray(800)
            repeat(8) { assertEquals(100, w.read(out, it * 100, 100)) }
            assertArrayEquals(data.copyOf(800), out)
            assertEquals(1, readers.single().calls)
            assertEquals(14, w.open(300001, 14))
            assertTrue(readers.first().closed)
            assertEquals(14, w.read(out, 7, 60))
            assertArrayEquals(data.copyOfRange(300001, 300015), out.copyOfRange(7, 21))
            assertEquals(-1, w.read(out, 0, 1))
            assertEquals(0, w.read(out, 0, 0))
            assertEquals(1, w.open(data.size - 1L, 40))
            assertEquals(1, w.read(out, 0, 20))
            assertEquals(0, w.open(data.size.toLong(), -1))
            assertEquals(-1, w.read(out, 0, 1))
            assertThrows(java.io.IOException::class.java) { w.open(data.size + 1L, -1) }
        }
        assertTrue(readers.all { it.closed })
    }

    @Test fun reconnectContinuesAtDeliveredOffset() {
        val first = Reader()
        val next = Reader()
        SmbReadWindow { if (!first.closed) first else next }.use { w ->
            val out = ByteArray(data.size)
            w.open(0, -1)
            val n = w.read(out, 0, out.size)
            first.drop = true
            var pos = n
            while (pos < data.size) pos += w.read(out, pos, data.size - pos)
            assertArrayEquals(data, out)
        }
        assertTrue(first.closed && next.closed)
    }

    @Test fun reconnectRefusesSubstitutedFile() {
        val first = Reader(drop = true)
        val next = Reader(index = 9)
        SmbReadWindow { if (!first.closed) first else next }.use { w ->
            w.open(5, -1)
            val e = assertThrows(SmbFailure::class.java) { w.read(ByteArray(4), 0, 4) }
            assertEquals(SmbError.CONFLICT, e.category)
            assertEquals(0, next.calls)
        }
        assertTrue(first.closed && next.closed)
    }

    @Test fun onlyCurrentProfileAccountAndAdmittedQueueCanOpenOpaqueIds() {
        val id = UUID.randomUUID().toString()
        val d = Download("movie:1", "movie", "Film", streamId = "1", ext = "mkv", state = Download.DONE,
            accountId = "account", localId = id, dir = "smb:${UUID.randomUUID()}", uri = "private-name")
        val url = SmbPlayback.playbackUri(d)
        assertEquals("relay-smb://download/$id", url)
        val item = PlayItem(d.key, d.kind, d.title, streamId = d.streamId, ext = d.ext, urls = listOf(url), downloadId = id)
        val access = SmbPlayback(PlayRequest("p", listOf(item), 0, downloadAccountId = d.accountId))
        assertTrue(access.authorized(url, d, d.accountId, "p") { true })
        assertFalse(access.authorized(url, d, "another", "p") { true })
        assertFalse(access.authorized(url, d, d.accountId, "kids") { true })
        assertFalse(access.authorized(url, d, d.accountId, "p") { false })
        assertFalse(access.authorized(url, d.copy(localId = "other"), d.accountId, "p") { true })
        assertFalse(access.authorized("$url?file=other", d, d.accountId, "p") { true })
    }
}
