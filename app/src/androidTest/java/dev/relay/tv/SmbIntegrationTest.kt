package dev.relay.tv

import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.test.platform.app.InstrumentationRegistry
import com.hierynomus.security.jce.JceSecurityProvider
import dev.relay.tv.data.Download
import dev.relay.tv.data.DownloadDestination
import dev.relay.tv.data.smb.*
import dev.relay.tv.player.SmbDataSource
import dev.relay.tv.player.SmbPlayback
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID

@OptIn(UnstableApi::class)
class SmbIntegrationTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** Use local test files for the wire boundary. The sink, handles, rename journal, reader,
     * Media3 DataSpec and DataSource all use production code. No network credentials needed. */
    @Test fun partialToMedia3WithSeekAndReconnect() {
        val root = File(context.cacheDir, UUID.randomUUID().toString())
        val dest = DownloadDestination.Smb(UUID.randomUUID().toString())
        val d = Download("movie:3", "movie", "Film", streamId = "3", ext = "mkv",
            accountId = "profile-account", localId = UUID.randomUUID().toString(), dir = dest.path,
            file = "Relay/Movies/Film (2026).mkv")
        var offline = false
        var opens = 0
        val files = object : SmbFiles {
            override fun freeBytes() = Long.MAX_VALUE
            override fun open(name: String, create: Boolean): RemoteFile? {
                val path = root.resolve(name)
                if (create) {
                    path.parentFile!!.mkdirs()
                    check(path.createNewFile())
                } else if (!path.exists()) return null
                val file = RandomAccessFile(path, "rw")
                opens++
                return object : RemoteFile {
                    override val index = android.system.Os.stat(path.absolutePath).st_ino
                    override val length = file.length()
                    override fun read(position: Long, bytes: ByteArray, count: Int): Int {
                        if (offline) {
                            offline = false
                            throw SmbFailure(SmbError.OFFLINE)
                        }
                        file.seek(position)
                        return file.read(bytes, 0, count)
                    }
                    override fun write(position: Long, bytes: ByteArray, offset: Int, count: Int) {
                        file.seek(position)
                        file.write(bytes, offset, count)
                    }
                    override fun truncate() = file.setLength(0)
                    override fun flush() = file.fd.sync()
                    override fun rename(name: String): Boolean {
                        val target = root.resolve(name)
                        return !target.exists() && path.renameTo(target)
                    }
                    override fun remove() { check(path.delete()) }
                    override fun close() { file.close(); opens-- }
                }
            }
        }
        try {
            val data = ByteArray(400000) { (it % 193).toByte() }
            val sink = SmbDownloadSink(dest, d, files)
            val handle = sink.createPart(d)
            val first = sink.part(handle)
            assertEquals(0L, first.length())
            first.append().use { it.write(data, 0, 6317) }
            val resumed = SmbDownloadSink(dest, d, files).part(handle)
            val pos = resumed.length().toInt()
            assertEquals(6317, pos)
            resumed.append().use { it.write(data, pos, data.size - pos) }
            var journal: String? = null
            val final = sink.finish(handle, data.size.toLong(), null) { journal = it }
            assertEquals(journal, final)
            assertTrue(root.resolve(d.file).isFile)
            val done = d.copy(state = Download.DONE, uri = final, bytes = data.size.toLong())
            val url = SmbPlayback.playbackUri(done)
            val source = SmbDataSource { token ->
                assertEquals("relay-smb://download/${d.localId}", token)
                SmbDownloadSink(dest, done, files).reader()
            }
            val spec = DataSpec(Uri.parse(url))
            try {
                assertEquals(data.size.toLong(), source.open(spec))
                val out = ByteArray(data.size)
                val n = source.read(out, 0, out.size)
                offline = true
                assertEquals(data.size - n, source.read(out, n, out.size - n))
                assertEquals(C.RESULT_END_OF_INPUT, source.read(out, 0, 1))
                assertArrayEquals(data, out)
                source.close()
                assertEquals(101L, source.open(spec.subrange(779L, 101L)))
                assertEquals(101, source.read(out, 0, out.size))
                assertArrayEquals(data.copyOfRange(779, 880), out.copyOf(101))
            } finally { source.close() }
            assertEquals(0, opens)
        } finally { root.deleteRecursively() }
    }

    @Test fun restoredTargetUsesDeviceKeystoreAndNeedsLocalValidation() {
        val root = File(context.noBackupFilesDir, UUID.randomUUID().toString())
        try {
            val credentials = SmbCredentialStore(root)
            val t = SmbTarget("192.168.1.2", "Movies", "person", "test-secret")
            val id = credentials.restore(listOf(t)).single()
            val reopened = SmbCredentialStore(root)
            assertEquals(t, reopened.load(id))
            assertNull(reopened.validated(id))
            assertFalse(root.listFiles()!!.single().readText().contains(t.password))
        } finally { root.deleteRecursively() }
    }

    @Test fun installedJceCapabilities() {
        val jce = JceSecurityProvider()
        val key = ByteArray(16)
        for (algorithm in listOf("HMACSHA256", "HMACT64", "HMACMD5", "AesCmac", "AES-CMAC", "AESGMAC")) {
            val available = runCatching {
                val mac = jce.getMac(algorithm)
                mac.init(key)
                mac.update(byteArrayOf(1, 2, 3))
                check(mac.doFinal().isNotEmpty())
            }.isSuccess
            Log.i("RelayJceTest", "$algorithm available=$available")
            if (algorithm.startsWith("HMAC")) assertTrue(algorithm, available)
        }
        assertEquals(16, jce.getDigest("MD4").digest().size)
    }
}
