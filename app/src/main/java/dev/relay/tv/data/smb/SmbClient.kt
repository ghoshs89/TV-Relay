package dev.relay.tv.data.smb

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2Dialect
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.session.SMB2GuestSigningRequiredException
import com.hierynomus.smbj.share.DiskShare
import dev.relay.tv.companion.LanHttp
import kotlinx.serialization.Serializable
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

@Serializable
internal data class SmbTarget(
    val host: String, val share: String, val username: String, val password: String,
    val domain: String = "", val subfolder: String = "", val requireEncryption: Boolean = false,
    val label: String = "Network folder",
) {
    init {
        require(label.isNotBlank() && label.length <= 80 && label.none(Char::isISOControl))
        require(host.isNotBlank() && host.length <= 255 && host.none { it.isWhitespace() || it in "/\\@%?#" || it.isISOControl() })
        require(username.isNotBlank() && !username.trim().equals("guest", true) && password.isNotEmpty())
        require(listOf(username, password, domain).all { it.length <= 1024 && !it.contains('\u0000') })
        require(safeSegment(share) && subfolder.length <= 1024 && (subfolder.isEmpty() || subfolder.split('/').all(::safeSegment)))
    }

    fun path(relative: String): String {
        require(relative.split('/').all(::safeSegment))
        return listOf(subfolder, relative).filter { it.isNotEmpty() }.joinToString("/").replace('/', '\\')
    }

    override fun toString() = "SmbTarget(redacted)"
}

internal fun safeSegment(s: String) = s.isNotBlank() && s.length <= 255 && s == s.trim() && !s.endsWith('.') &&
    s.none { it.isISOControl() || it in "/\\:*?\"<>|" }

internal enum class SmbError { OFFLINE, AUTH, DENIED, SPACE, SECURITY, UNSUPPORTED_CRYPTO, CONFLICT, IO }

internal class SmbFailure(val category: SmbError) : IOException("SMB ${category.name}")

internal fun classifySmb(error: Throwable): SmbError {
    for (e in generateSequence(error) { it.cause }.take(12)) {
        when (e) {
            is SmbFailure -> return e.category
            is java.security.NoSuchAlgorithmException -> return SmbError.UNSUPPORTED_CRYPTO
            is SMB2GuestSigningRequiredException -> return SmbError.AUTH
            is SMBApiException -> return when (e.statusCode) {
                0xc0000064L, 0xc000006aL, 0xc000006dL, 0xc000006eL, 0xc0000071L, 0xc0000072L,
                0xc0000193L, 0xc0000224L, 0xc0000234L -> SmbError.AUTH
                0xc0000022L, 0xc00000a2L, 0xc0000061L -> SmbError.DENIED
                0xc0000044L, 0xc000007fL, 0xc0000802L -> SmbError.SPACE
                0xc0000035L, 0xc0000043L -> SmbError.CONFLICT
                0xc00000c9L, 0xc000020cL, 0xc000020dL, 0xc00000b5L -> SmbError.OFFLINE
                else -> SmbError.IO
            }
            is java.net.UnknownHostException, is java.net.SocketException, is java.net.SocketTimeoutException,
            is java.util.concurrent.TimeoutException, is java.io.EOFException -> return SmbError.OFFLINE
        }
    }
    return SmbError.IO
}

internal inline fun <T> smbOperation(block: () -> T): T = try {
    block()
} catch (e: InterruptedException) {
    throw e
} catch (e: java.util.concurrent.CancellationException) {
    throw e
} catch (e: Exception) {
    // Never let transport messages or suppressed close exceptions cross the logging boundary.
    throw SmbFailure(classifySmb(e))
}

internal object SmbClient {
    data class Security(val dialect: SMB2Dialect, val signingRequired: Boolean, val encrypted: Boolean)

    fun allowed(ip: InetAddress, subnets: List<Pair<ByteArray, Int>>): Boolean {
        val b = LanHttp.plain(ip.address)
        if (b.size == 16) return (b[0].toInt() and 0xfe) == 0xfc
        if (b.size != 4) return false
        val first = b[0].toInt() and 255
        val second = b[1].toInt() and 255
        return first == 10 || (first == 172 && second in 16..31) || (first == 192 && second == 168) ||
            (first == 100 && second in 64..127 && subnets.any { (net, bits) ->
                bits in 8..32 && LanHttp.inSubnet(b, net, bits)
            })
    }

    // DirectTcpTransport uses createSocket(String,int). Pin the checked address, bypass proxies
    // and refuse any additional transport requested by a referral or remote symlink.
    private class Pinned(private val ip: InetAddress) : SocketFactory() {
        private val used = java.util.concurrent.atomic.AtomicBoolean()
        override fun createSocket(host: String, port: Int): Socket {
            if (host != ip.hostAddress || port != 445 || !used.compareAndSet(false, true)) throw SmbFailure(SmbError.SECURITY)
            val socket = Socket(java.net.Proxy.NO_PROXY)
            try {
                socket.connect(InetSocketAddress(ip, port), 5_000)
                return socket
            } catch (e: Exception) {
                socket.close()
                throw e
            }
        }
        override fun createSocket(host: String, port: Int, local: InetAddress, bind: Int): Socket = throw SmbFailure(SmbError.SECURITY)
        override fun createSocket(host: InetAddress, port: Int): Socket = throw SmbFailure(SmbError.SECURITY)
        override fun createSocket(host: InetAddress, port: Int, local: InetAddress, bind: Int): Socket = throw SmbFailure(SmbError.SECURITY)
    }

    private val dialects = listOf(SMB2Dialect.SMB_3_1_1, SMB2Dialect.SMB_3_0_2, SMB2Dialect.SMB_3_0, SMB2Dialect.SMB_2_1)

    const val READ_BUFFER_SIZE = 256 * 1024

    internal fun config(ip: InetAddress, requireEncryption: Boolean = false): SmbConfig = SmbConfig.builder()
        .withSecurityProvider(SmbSecurityProvider()).withSocketFactory(Pinned(ip))
        .withDialects(dialects).withSigningEnabled(true).withSigningRequired(true)
        .withEncryptData(requireEncryption).withDfsEnabled(false).withMultiProtocolNegotiate(false)
        .withDirectoryLeasingEnabled(false).withBufferSize(128 * 1024).withReadBufferSize(READ_BUFFER_SIZE)
        .withTimeout(15, TimeUnit.SECONDS).withSoTimeout(30, TimeUnit.SECONDS).build()

    internal fun checkSecurity(security: Security, requireEncryption: Boolean) {
        if (security.dialect !in dialects || (!security.encrypted && (requireEncryption || !security.signingRequired)))
            throw SmbFailure(SmbError.SECURITY)
    }

    // Without encryption capabilities, a server requiring encryption may reject setup or
    // TREE_CONNECT with ACCESS_DENIED. It cannot be distinguished from a share ACL here.
    internal fun <T> securityStep(target: SmbTarget, block: () -> T): T = try {
        block()
    } catch (e: Exception) {
        if (!target.requireEncryption && classifySmb(e) == SmbError.DENIED)
            throw SmbFailure(SmbError.SECURITY)
        throw e
    }

    fun resolveLan(host: String): InetAddress = smbOperation {
        val addresses = InetAddress.getAllByName(host)
        val subnets = LanHttp.homeSubnets()
        if (addresses.isEmpty() || !addresses.all { allowed(it, subnets) }) throw SmbFailure(SmbError.SECURITY)
        addresses.first()
    }

    /** SMBJ sessions must outlive open file handles. Media3 keeps this scope until DataSource.close. */
    internal class Resources : java.io.Closeable {
        private val handles = java.util.ArrayDeque<AutoCloseable>()
        fun <T : AutoCloseable> keep(handle: T): T = handle.also { handles.addFirst(it) }
        override fun close() {
            while (handles.isNotEmpty()) runCatching { handles.removeFirst().close() }
        }
    }

    /** Blocking, scoped to one operation. A new connection always repeats name and policy checks. */
    fun <T> use(target: SmbTarget, block: (DiskShare, Security) -> T): T = smbOperation {
        Resources().use { resources ->
            val (share, security) = connect(target, resources)
            block(share, security)
        }
    }

    fun connect(target: SmbTarget, resources: Resources): Pair<DiskShare, Security> = smbOperation {
        val ip = resolveLan(target.host)
        val client = resources.keep(SMBClient(config(ip, target.requireEncryption)))
        val connection = resources.keep(client.connect(ip.hostAddress!!))
        val dialect = connection.negotiatedProtocol.dialect
        if (dialect !in dialects || (target.requireEncryption && !connection.connectionContext.supportsEncryption()))
            throw SmbFailure(SmbError.SECURITY)
        val password = target.password.toCharArray()
        val auth = try { AuthenticationContext(target.username, password, target.domain) } finally { password.fill('\u0000') }
        resources.keep(AutoCloseable { auth.password.fill('\u0000') })
        val session = resources.keep(securityStep(target) { connection.authenticate(auth) })
        if (session.isGuest || session.isAnonymous) throw SmbFailure(SmbError.AUTH)
        val security = Security(dialect, session.isSigningRequired, session.shouldEncryptData())
        checkSecurity(security, target.requireEncryption)
        val share = resources.keep(securityStep(target) { session.connectShare(target.share) })
        if (share !is DiskShare) throw SmbFailure(SmbError.DENIED)
        lockFolder(resources, share, target.subfolder)
        dev.relay.tv.data.AppLog.i("SMB", "dialect=$dialect signingRequired=${security.signingRequired} encrypted=${security.encrypted}")
        share to security
    }

    // The parent is already locked by connect(). Only open the additional relative components.
    internal fun folderPaths(parent: String, folder: String): List<String> {
        val base = if (parent.isEmpty()) emptyList() else parent.split('/')
        val extra = if (folder.isEmpty()) emptyList() else folder.split('/')
        val all = base + extra
        if (all.size > 36 || !all.all(::safeSegment)) throw SmbFailure(SmbError.SECURITY)
        return (base.size until all.size).map { all.take(it + 1).joinToString("\\") }
    }

    // Hold each component without following reparse points or granting delete sharing.
    fun lockFolder(
        resources: Resources, disk: DiskShare, folder: String, lockedParent: String = "", create: Boolean = false,
    ) {
        for (path in folderPaths(lockedParent, folder)) {
            val dir = resources.keep(disk.openDirectory(path, setOf(AccessMask.FILE_READ_ATTRIBUTES), null,
                setOf(SMB2ShareAccess.FILE_SHARE_READ, SMB2ShareAccess.FILE_SHARE_WRITE),
                if (create) SMB2CreateDisposition.FILE_OPEN_IF else SMB2CreateDisposition.FILE_OPEN,
                setOf(SMB2CreateOptions.FILE_OPEN_REPARSE_POINT)))
            if (dir.fileInformation.basicInformation.fileAttributes and 0x400L != 0L) throw SmbFailure(SmbError.SECURITY)
        }
    }

    data class TestResult(val security: Security, val freeBytes: Long)

    fun folders(target: SmbTarget, create: String? = null): List<String> = use(target) { disk, _ ->
        val shareAccess = setOf(SMB2ShareAccess.FILE_SHARE_READ, SMB2ShareAccess.FILE_SHARE_WRITE)
        val options = setOf(SMB2CreateOptions.FILE_OPEN_REPARSE_POINT)
        if (create != null) {
            if (!safeSegment(create)) throw SmbFailure(SmbError.SECURITY)
            disk.openDirectory(target.path(create), setOf(AccessMask.FILE_READ_ATTRIBUTES), null, shareAccess,
                SMB2CreateDisposition.FILE_CREATE, options).use {
                if (it.fileInformation.basicInformation.fileAttributes and 0x400L != 0L) throw SmbFailure(SmbError.SECURITY)
            }
        }
        disk.openDirectory(target.subfolder.replace('/', '\\'), setOf(AccessMask.FILE_LIST_DIRECTORY, AccessMask.FILE_READ_ATTRIBUTES),
            null, shareAccess, SMB2CreateDisposition.FILE_OPEN, options).use { dir ->
            dir.iterator().asSequence().filter { it.fileAttributes and 0x410L == 0x10L && safeSegment(it.fileName) }
                .map { it.fileName }.sortedWith(String.CASE_INSENSITIVE_ORDER).toList()
        }
    }

    fun test(target: SmbTarget): TestResult = use(target) { disk, security ->
        val name = target.path(".relay-check-${UUID.randomUUID()}")
        disk.list(target.subfolder.replace('/', '\\'), ".relay-check-*")
        disk.openFile("$name.part", setOf(AccessMask.GENERIC_READ, AccessMask.GENERIC_WRITE, AccessMask.DELETE),
            null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_CREATE, setOf(SMB2CreateOptions.FILE_OPEN_REPARSE_POINT)).use { file ->
            try {
                val bytes = UUID.randomUUID().toString().toByteArray()
                if (file.write(bytes, 0L) != bytes.size.toLong()) throw SmbFailure(SmbError.IO)
                file.flush()
                file.rename(name, false)
                val read = ByteArray(bytes.size)
                if (file.read(read, 0L) != read.size || !bytes.contentEquals(read)) throw SmbFailure(SmbError.IO)
            } finally { file.deleteOnClose() }
        }
        if (disk.fileExists(name) || disk.fileExists("$name.part")) throw SmbFailure(SmbError.IO)
        TestResult(security, disk.shareInformation.callerFreeSpace)
    }
}
