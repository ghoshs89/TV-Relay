package dev.relay.tv.data.smb

import dev.relay.tv.data.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class SmbDownloadSinkTest {
    private class Entry(val id: Long, var data: ByteArray = byteArrayOf())
    private class Share : SmbFiles {
        val entries = mutableMapOf<String, Entry>()
        var created = 0L
        var dropWrite = false
        var failRename = false
        var loseReply = false
        var flushes = 0
        var writers = 0
        override fun freeBytes() = Long.MAX_VALUE
        override fun open(name: String, create: Boolean): RemoteFile? {
            check(name.split('/').all(::safeSegment))
            if (create) {
                check(name !in entries)
                entries[name] = Entry(++created)
            }
            val entry = entries[name] ?: return null
            val oldName = name
            writers++
            return object : RemoteFile {
                override val index = entry.id
                override val length = entry.data.size.toLong()
                override fun read(position: Long, bytes: ByteArray, count: Int): Int {
                    val n = minOf(count, entry.data.size - position.toInt())
                    if (n <= 0) return -1
                    entry.data.copyInto(bytes, 0, position.toInt(), position.toInt() + n)
                    return n
                }
                override fun truncate() { entry.data = byteArrayOf() }
                override fun write(position: Long, bytes: ByteArray, offset: Int, count: Int) {
                    if (dropWrite) throw SmbFailure(SmbError.OFFLINE)
                    check(position == entry.data.size.toLong() && count <= 65536)
                    entry.data += bytes.copyOfRange(offset, offset + count)
                }
                override fun flush() { flushes++ }
                override fun close() { writers-- }
                override fun remove() { entries.remove(oldName) }
                override fun rename(name: String): Boolean {
                    check(writers == 1 && flushes > 0)
                    if (name in entries) return false
                    if (failRename) throw SmbFailure(SmbError.CONFLICT)
                    entries[name] = entries.remove(oldName)!!
                    if (loseReply) throw SmbFailure(SmbError.OFFLINE)
                    return true
                }
            }
        }
    }

    private val owner = UUID.randomUUID().toString()
    private val dest = DownloadDestination.Smb(UUID.randomUUID().toString())
    private val share = Share()
    private fun connect() = SmbDownloadSink(dest, download, share)
    private var pending: String? = null
    private fun SmbDownloadSink.finish(handle: String, bytes: Long) = finish(handle, bytes, pending) { pending = it }
    private val download = Download("movie:1", "movie", "Film", streamId = "1", ext = "mkv",
        dir = dest.path, localId = owner, file = "Relay/Movies/Test.mkv")

    private fun partial(bytes: ByteArray = "abc".toByteArray()): String {
        val handle = connect().createPart(download)
        val part = connect().part(handle)
        assertEquals(0L, part.length())
        part.append().use { it.write(bytes) }
        return handle
    }

    @Test fun onlyRegisteredOpaqueDestinationsAndRemovableDrivesOnTv() {
        val network = DownloadPlace(dest.path, "Network", -1)
        val usb = DownloadPlace("/usb", "USB", 100, true)
        val allowed = DownloadPlaces.allowed(true, listOf(DownloadPlace("/internal", "Device", 100), usb, network))
        assertEquals(listOf(usb, network), allowed)
        assertEquals(dest, DownloadDestination.resolve(allowed, dest.path))
        for (value in listOf("/internal", "smb://nas/Movies", dest.path + "/x", "smb:" + UUID.randomUUID()))
            assertNull(DownloadDestination.resolve(allowed, value))
    }

    @Test fun brokenWriterResumesAndReadsOnlyTheCommittedServerFile() {
        val handle = partial()
        val part = connect().part(handle)
        share.dropWrite = true
        part.length()
        val error = assertThrows(SmbFailure::class.java) { part.append().use { it.write(0) } }
        assertEquals(SmbError.OFFLINE, error.category)
        share.dropWrite = false
        val reopened = connect().part(handle)
        assertEquals(3, reopened.length())
        reopened.append().use { it.write("def".toByteArray()) }
        val final = connect().finish(handle, 6)
        val done = download.copy(uri = final, accountId = "owner", bytes = 6, state = Download.DONE)
        fun reader() = SmbDownloadSink(dest, done, share).reader()
        dev.relay.tv.player.SmbReadWindow(::reader).use { window ->
            assertEquals(4, window.open(2, -1))
            val out = ByteArray(4)
            assertEquals(4, window.read(out, 0, 4))
            assertArrayEquals("cdef".toByteArray(), out)
        }
        share.entries[done.file] = Entry(900, "abcdef".toByteArray())
        assertThrows(SmbFailure::class.java) { reader() }
        assertEquals(0, share.writers)
    }

    @Test fun upgradeKeepsLegacyUsbDownloadPlayable() {
        val raw = """{"key":"movie:1","kind":"movie","title":"Film","streamId":"1","ext":"mp4","state":"DONE","dir":"/usb","uri":"file:///usb/Relay/Film.mp4"}"""
        val d = Jsons.json.decodeFromString(Download.serializer(), raw)
        assertEquals("file:///usb/Relay/Film.mp4", dev.relay.tv.player.SmbPlayback.playbackUri(d))
        assertNull(DownloadDestination.smb(d.dir))
    }

    @Test fun reconnectUsesRemoteLengthAndSavedValidatorForRealHttpRange() {
        val d = download.copy(partialUri = partial(), bytes = 1, total = 6,
            validator = "\"demo\"", representation = "identity")
        val restored = Jsons.json.decodeFromString(Download.serializer(), Jsons.json.encodeToString(Download.serializer(), d))
        val sink = connect()
        val handle = restored.partialUri!!
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 3-5/6")
                .setHeader("ETag", "\"demo\"").setBody("def"))
            val result = Downloader(OkHttpClient()).fetch(server.url("/film").toString(), emptyMap(),
                sink.part(handle), sink::freeBytes, { null }, restored.representation, restored.validator,
                restored.total, identity = "identity", progress = { _, _ -> })
            assertTrue(result is Downloader.Outcome.Done)
            val request = server.takeRequest()
            assertEquals("bytes=3-", request.getHeader("Range"))
            assertEquals(d.validator, request.getHeader("If-Range"))
        }
        val final = sink.finish(handle, 6)
        assertArrayEquals("abcdef".toByteArray(), share.entries.values.single().data)
        assertEquals(0, share.writers)
        sink.delete(final)
        assertTrue(share.entries.isEmpty())
    }

    @Test fun refusesRaceBetweenRangeAndAppendAndChangedLengthBeforeRename() {
        val handle = partial(ByteArray(140000))
        val part = connect().part(handle)
        assertEquals(140000L, part.length())
        share.entries.values.single().data = byteArrayOf(0)
        assertThrows(SmbFailure::class.java) { part.append() }
        assertThrows(SmbFailure::class.java) { connect().finish(handle, 140000) }
        assertEquals(0, share.writers)
    }

    @Test fun renameFailureDoesNotCopyAndLostReplyReconciles() {
        val handle = partial()
        share.failRename = true
        assertThrows(SmbFailure::class.java) { connect().finish(handle, 3) }
        assertTrue(share.entries.keys.single().endsWith(".part"))
        share.failRename = false
        share.loseReply = true
        assertThrows(SmbFailure::class.java) { connect().finish(handle, 3) }
        assertTrue(share.entries.keys.single().endsWith(".mkv"))
        connect().finish(handle, 3)
        assertEquals(1, share.created)
        connect().delete(pending!!) // cancellation racing a successful rename
        assertTrue(share.entries.isEmpty())
    }

    @Test fun doesNotOverwriteOrAdoptExistingFinal() {
        val handle = partial()
        assertTrue(share.entries.keys.single().startsWith("Relay/Movies/relay-$owner-"))
        share.entries[download.file] = Entry(42, "xyz".toByteArray())
        share.loseReply = true
        assertThrows(SmbFailure::class.java) { connect().finish(handle, 3) }
        val final = connect().finish(handle, 3)
        assertTrue("Relay/Movies/Test (1).mkv#" in final)
        connect().delete(final)
        assertEquals(42, share.entries.values.single().id)
    }

    @Test fun seriesUsesReadableSameDirectoryRename() {
        val ep = download.copy(file = "Relay/Series/Show/Season 01/S01E02 Title.mkv")
        val sink = SmbDownloadSink(dest, ep, share)
        val handle = sink.createPart(ep)
        val part = sink.part(handle)
        part.length()
        part.append().use { it.write(1) }
        assertTrue(handle.contains("/Season 01/relay-"))
        assertTrue(sink.finish(handle, 1).contains(ep.file))
    }

    @Test fun deletionRequiresMatchingFolderOwnerNameAndFileIndex() {
        assertThrows(SmbFailure::class.java) { connect().createPart(download.copy(file = "../file.mkv")) }
        val target = SmbTarget("nas", "share", "login", "password", subfolder = "A/B")
        assertEquals("A\\B\\file", target.path("file"))
        for (bad in listOf("../x", "/x", "a//b", "a\\b", "a:stream", "x."))
            assertThrows(IllegalArgumentException::class.java) { target.path(bad) }
        val handle = partial()
        for (bad in listOf(handle.replace(owner, UUID.randomUUID().toString()), handle.replace(dest.id, owner),
            handle.replace("/relay-", "/../relay-"), handle.replace(".part", ".part/other"), "$handle.invalid"))
            assertThrows(SmbFailure::class.java) { connect().delete(bad) }
        val name = share.entries.keys.single()
        share.entries[name] = Entry(90)
        assertThrows(SmbFailure::class.java) { connect().delete(handle) }
        assertEquals(90, share.entries.values.single().id)
    }
}
