package dev.relay.tv.data.smb

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.smbj.share.DiskShare
import dev.relay.tv.data.Download
import dev.relay.tv.data.DownloadDestination
import dev.relay.tv.data.PartFile
import dev.relay.tv.data.TransferSink
import java.io.Closeable
import java.io.OutputStream
import java.util.UUID

internal interface RemoteFile : Closeable {
    val index: Long
    val length: Long
    fun truncate()
    fun write(position: Long, bytes: ByteArray, offset: Int, count: Int)
    fun flush()
    fun rename(name: String): Boolean
    fun remove()
}

internal interface SmbFiles {
    fun freeBytes(): Long
    /** Null means a confirmed missing leaf only. */
    fun open(name: String, create: Boolean = false): RemoteFile?
}

private class DiskFiles(private val disk: DiskShare, private val target: SmbTarget) : SmbFiles {
    override fun freeBytes() = smbOperation { disk.shareInformation.callerFreeSpace }

    override fun open(name: String, create: Boolean): RemoteFile? = smbOperation {
        require(name.split('/').all(::safeSegment))
        val file = try {
            disk.openFile(target.path(name), setOf(AccessMask.GENERIC_READ, AccessMask.GENERIC_WRITE, AccessMask.DELETE),
                null, setOf(SMB2ShareAccess.FILE_SHARE_READ),
                if (create) SMB2CreateDisposition.FILE_CREATE else SMB2CreateDisposition.FILE_OPEN,
                setOf(SMB2CreateOptions.FILE_OPEN_REPARSE_POINT))
        } catch (e: SMBApiException) {
            if (!create && e.statusCode == 0xc0000034L) return null
            throw e
        }
        try {
            val info = file.fileInformation
            if (info.basicInformation.fileAttributes and 0x400L != 0L || info.standardInformation.numberOfLinks != 1L)
                throw SmbFailure(SmbError.SECURITY)
            object : RemoteFile {
                override val index = info.internalInformation.indexNumber
                override val length = info.standardInformation.endOfFile
                override fun truncate() = smbOperation { file.setLength(0L); file.flush() }
                override fun write(position: Long, bytes: ByteArray, offset: Int, count: Int) = smbOperation {
                    if (file.write(bytes, position, offset, count) != count.toLong()) throw SmbFailure(SmbError.IO)
                }
                override fun flush() = smbOperation { file.flush() }
                override fun rename(name: String) = smbOperation {
                    require(name.split('/').all(::safeSegment))
                    try {
                        file.rename(target.path(name), false)
                        true
                    } catch (e: SMBApiException) {
                        if (e.statusCode != 0xc0000035L) throw e
                        false
                    }
                }
                override fun remove() = smbOperation { file.deleteOnClose() }
                override fun close() = smbOperation { file.close() }
            }
        } catch (e: Exception) {
            file.close()
            throw e
        }
    }
}

/** Handles are local records, never network URLs. The server file index survives rename and
 * prevents a file substituted at the old path from being resumed, adopted or deleted. */
internal class SmbDownloadSink(
    private val destination: DownloadDestination.Smb,
    private val download: Download,
    private val files: SmbFiles,
) : TransferSink {
    private val owner = download.localId
    private val folder = download.file.substringBeforeLast('/', "")
    init {
        if (!SmbCredentialStore.validId(owner) || destination.path != download.dir ||
            !validPath(download.file)) throw SmbFailure(SmbError.SECURITY)
    }
    private val prefix = "relay-$owner-"
    private val root = destination.path + "/"

    companion object {
        fun validPath(path: String): Boolean {
            val parts = path.split('/')
            return parts.all(::safeSegment) && parts.first() == "Relay" &&
                ((parts.size == 3 && parts[1] == "Movies") || (parts.size == 5 && parts[1] == "Series")) &&
                parts.last().substringAfterLast('.', "").matches(Regex("[a-z0-9]{1,12}")) && !path.endsWith(".part")
        }

        fun <T> use(store: SmbCredentialStore, download: Download, create: Boolean = false, block: (SmbDownloadSink) -> T): T {
            val dest = DownloadDestination.smb(download.dir) ?: throw SmbFailure(SmbError.SECURITY)
            val target = store.validated(dest.id) ?: throw SmbFailure(SmbError.SECURITY)
            return SmbClient.use(target) { disk, _ ->
                val sink = SmbDownloadSink(dest, download, DiskFiles(disk, target))
                val path = listOf(target.subfolder, sink.folder).filter { it.isNotEmpty() }.joinToString("/")
                val depth = if (target.subfolder.isEmpty()) 0 else target.subfolder.count { it == '/' } + 1
                SmbClient.withinFolder(disk, path, if (create) depth else Int.MAX_VALUE) { block(sink) }
            }
        }
    }

    private data class Handle(val name: String, val index: Long)

    private fun encode(h: Handle) = "$root${h.name}#$owner:${h.index}"

    private fun numbered(n: Int): String {
        val file = download.file
        return if (n == 0) file else file.substringBeforeLast('.') + " ($n)." + file.substringAfterLast('.')
    }

    private fun parse(handle: String, partial: Boolean): Handle {
        val name = handle.removePrefix(root).substringBeforeLast('#')
        val index = handle.substringAfterLast(':').toLongOrNull() ?: throw SmbFailure(SmbError.SECURITY)
        val h = Handle(name, index)
        val valid = if (partial) {
            val start = "$folder/$prefix"
            name.startsWith(start) && name.endsWith(".part") &&
                SmbCredentialStore.validId(name.removePrefix(start).removeSuffix(".part"))
        } else {
            val n = name.substringBeforeLast('.').substringAfterLast(" (", "").removeSuffix(")").toIntOrNull()
            name == download.file || (n != null && n in 1..999 && name == numbered(n))
        }
        if (!valid || index == 0L || encode(h) != handle) throw SmbFailure(SmbError.SECURITY)
        return h
    }

    override fun present() = true // Only constructed inside a validated, connected share.
    override fun freeBytes() = files.freeBytes()
    override fun createPart(download: Download): String {
        if (download.localId != owner || download.dir != destination.path || download.file != this.download.file)
            throw SmbFailure(SmbError.SECURITY)
        val name = "$folder/$prefix${UUID.randomUUID()}.part"
        return files.open(name, create = true)?.use {
            if (it.index == 0L) {
                it.remove()
                throw SmbFailure(SmbError.SECURITY)
            }
            encode(Handle(name, it.index))
        } ?: throw SmbFailure(SmbError.IO)
    }

    private fun openOwned(h: Handle): RemoteFile? {
        val f = files.open(h.name) ?: return null
        if (f.index != h.index) {
            f.close()
            throw SmbFailure(SmbError.CONFLICT)
        }
        return f
    }

    override fun part(handle: String): PartFile {
        val h = parse(handle, partial = true)
        fun open() = openOwned(h) ?: throw SmbFailure(SmbError.CONFLICT)
        return object : PartFile {
            private var offset = -1L
            override fun length() = open().use { it.length }.also { offset = it }
            override fun delete() {
                open().use {
                    if (it.length != offset) throw SmbFailure(SmbError.CONFLICT)
                    it.truncate()
                }
                offset = 0
            }
            override fun append(): OutputStream {
                val f = open()
                // Recheck after the HTTP range handshake, while holding the exclusive writer.
                if (offset < 0 || f.length != offset) {
                    f.close()
                    throw SmbFailure(SmbError.CONFLICT)
                }
                return object : OutputStream() {
                    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
                    override fun write(b: ByteArray, off: Int, len: Int) {
                        var sent = 0
                        while (sent < len) {
                            val n = minOf(64 * 1024, len - sent)
                            f.write(offset, b, off + sent, n)
                            offset += n
                            sent += n
                        }
                    }
                    override fun flush() = f.flush()
                    override fun close() = f.use { it.flush() }
                }
            }
        }
    }

    /** Called only after the expected length and finalizing state are durably recorded.
     * Missing partial + matching final means a previous rename succeeded but its reply was lost. */
    fun finish(handle: String, bytes: Long, pending: String?, record: (String) -> Unit): String {
        val part = parse(handle, partial = true)
        if (bytes <= 0) throw SmbFailure(SmbError.CONFLICT)
        var chosen = pending
        openOwned(part)?.use { file ->
            if (file.length != bytes) throw SmbFailure(SmbError.CONFLICT)
            for (n in 0..999) {
                val candidate = part.copy(name = numbered(n))
                // Journal the candidate before asking the server. After a lost reply only this
                // exact name and index can be adopted, even if another suffix is now free.
                chosen = encode(candidate)
                record(encode(candidate))
                if (file.rename(candidate.name)) break
                chosen = null
            }
        }
        val final = parse(chosen ?: throw SmbFailure(SmbError.CONFLICT), partial = false)
        if (final.index != part.index || openOwned(final)?.use { it.length } != bytes)
            throw SmbFailure(SmbError.CONFLICT)
        return encode(final)
    }

    override fun delete(handle: String) {
        val partial = handle.substringBeforeLast('#').endsWith(".part")
        openOwned(parse(handle, partial))?.use { it.remove() }
    }
}
