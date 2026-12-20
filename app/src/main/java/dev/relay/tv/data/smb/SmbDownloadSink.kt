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
    fun rename(name: String)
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
        require(safeSegment(name))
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
                    require(safeSegment(name))
                    file.rename(target.path(name), false)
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
    private val owner: String,
    private val files: SmbFiles,
) : TransferSink {
    init { require(SmbCredentialStore.validId(owner)) }
    private val prefix = "relay-$owner-"
    private val root = destination.path + "/"

    companion object {
        fun <T> use(store: SmbCredentialStore, download: Download, block: (SmbDownloadSink) -> T): T {
            val dest = DownloadDestination.smb(download.dir) ?: throw SmbFailure(SmbError.SECURITY)
            val target = store.validated(dest.id) ?: throw SmbFailure(SmbError.SECURITY)
            return SmbClient.use(target) { disk, _ ->
                block(SmbDownloadSink(dest, download.localId, DiskFiles(disk, target)))
            }
        }
    }

    private data class Handle(val name: String, val index: Long)

    private fun parse(handle: String, partial: Boolean): Handle {
        if (!handle.startsWith(root)) throw SmbFailure(SmbError.SECURITY)
        val name = handle.removePrefix(root).substringBefore('#')
        val index = handle.substringAfter('#', "").toLongOrNull() ?: throw SmbFailure(SmbError.SECURITY)
        val final = if (partial) name.removeSuffix(".part") else name
        if (index == 0L || name.endsWith(".part") != partial || !final.startsWith(prefix) ||
            !SmbCredentialStore.validId(final.removePrefix(prefix).substringBeforeLast('.', "")) ||
            !extension.matches(final.substringAfterLast('.')) || final.endsWith(".part"))
            throw SmbFailure(SmbError.SECURITY)
        return Handle(name, index)
    }

    private val extension = Regex("[a-z0-9]{1,12}")

    override fun present() = true // Only constructed inside a validated, connected share.
    override fun freeBytes() = files.freeBytes()
    override fun createPart(download: Download): String {
        if (download.localId != owner || download.dir != destination.path || !download.file.split('/').all(::safeSegment))
            throw SmbFailure(SmbError.SECURITY)
        val ext = download.file.substringAfterLast('.', "")
        if (!extension.matches(ext) || ext == "part") throw SmbFailure(SmbError.SECURITY)
        val name = "$prefix${UUID.randomUUID()}.$ext.part"
        return files.open(name, create = true)?.use {
            if (it.index == 0L) {
                it.remove()
                throw SmbFailure(SmbError.SECURITY)
            }
            "$root$name#${it.index}"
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
    fun finish(handle: String, bytes: Long): String {
        val part = parse(handle, partial = true)
        val final = part.copy(name = part.name.removeSuffix(".part"))
        if (bytes <= 0) throw SmbFailure(SmbError.CONFLICT)
        openOwned(part)?.use {
            if (it.length != bytes) throw SmbFailure(SmbError.CONFLICT)
            it.rename(final.name) // Server-side, same directory, replaceIfExists=false. No copy fallback.
        }
        if (openOwned(final)?.use { it.length } != bytes) throw SmbFailure(SmbError.CONFLICT)
        return "$root${final.name}#${final.index}"
    }

    override fun delete(handle: String) {
        val partial = handle.substringBefore('#').endsWith(".part")
        val h = parse(handle, partial)
        val file = openOwned(h) ?: if (partial) openOwned(h.copy(name = h.name.removeSuffix(".part"))) else null
        file?.use { it.remove() }
    }
}
