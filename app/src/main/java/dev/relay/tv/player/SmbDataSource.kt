package dev.relay.tv.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import dev.relay.tv.RelayApp
import dev.relay.tv.data.Download
import dev.relay.tv.data.DownloadCenter
import dev.relay.tv.data.DownloadDestination
import dev.relay.tv.data.PlayItem
import dev.relay.tv.data.PlayRequest
import dev.relay.tv.data.smb.*
import java.io.Closeable
import java.io.IOException

/** A network playlist must never be able to open an arbitrary saved download. Only IDs in
 * the admitted queue can be resolved. Check the active account and profile again on reconnect. */
class SmbPlayback internal constructor(req: PlayRequest) {
    private val profile = req.profileId
    private val account = req.downloadAccountId
    private val items = req.items.filter { it.downloadId != null }.associateBy { it.downloadId }

    companion object {
        const val PREFIX = "relay-smb://download/"
        internal fun playbackUri(d: Download): String {
            if (DownloadDestination.smb(d.dir) != null) return PREFIX + d.localId
            return requireNotNull(d.uri)
        }
    }

    internal fun authorized(uri: String, d: Download, active: String?, pid: String, allowed: (PlayItem) -> Boolean): Boolean {
        val item = items[d.localId] ?: return false
        return account != null && active == account && d.accountId == account && account.isNotEmpty() &&
            pid == profile && item.key == d.key && item.streamId == d.streamId && item.kind == d.kind &&
            item.seriesId == d.seriesId && d.done && d.uri != null && DownloadDestination.smb(d.dir) != null &&
            SmbCredentialStore.validId(d.localId) && uri == PREFIX + d.localId && item.urls.firstOrNull() == uri && allowed(item)
    }

    internal fun open(uri: String): SmbReader {
        val app = RelayApp.instance
        val item = items[uri.removePrefix(PREFIX)] ?: throw SmbFailure(SmbError.SECURITY)
        val d = DownloadCenter.ready(item.key) ?: throw SmbFailure(SmbError.SECURITY)
        val access = app.catalog.restrictions(app.session.restrict(app.store.settings))
        if (!authorized(uri, d, DownloadCenter.accountId(), app.session.profileId, access::allows))
            throw SmbFailure(SmbError.SECURITY)
        return SmbDownloadSink.openReader(app.store.smbCredentials, d)
    }
}

/** One positioned read at a time. The cursor advances only for bytes delivered to Media3. */
@OptIn(UnstableApi::class)
internal class SmbReadWindow(private val connect: () -> SmbReader) : Closeable {
    private val buffer = ByteArray(SmbClient.READ_BUFFER_SIZE)
    private var file: SmbReader? = null
    private var offset = 0
    private var buffered = 0
    private var position = 0L
    private var remaining = 0L

    fun open(start: Long, length: Long): Long {
        close()
        val f = connect()
        if (start < 0 || start > f.length || length < C.LENGTH_UNSET) {
            f.close()
            throw DataSourceException(androidx.media3.common.PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        }
        file = f
        position = start
        remaining = if (length == C.LENGTH_UNSET.toLong()) f.length - start else minOf(length, f.length - start)
        return remaining
    }

    private fun refill() {
        val previous = file ?: throw IOException("Closed download")
        val size = minOf(buffer.size.toLong(), remaining).toInt()
        fun readChunk(f: SmbReader): Int {
            val n = f.read(position, buffer, size)
            if (n !in 1..size) throw SmbFailure(SmbError.IO)
            return n
        }
        offset = 0
        buffered = try {
            readChunk(previous)
        } catch (e: SmbFailure) {
            if (e.category != SmbError.OFFLINE && e.category != SmbError.IO) throw e
            file = null
            runCatching { previous.close() }
            val replacement = connect()
            if (replacement.index != previous.index || replacement.length != previous.length) {
                replacement.close()
                throw SmbFailure(SmbError.CONFLICT)
            }
            file = replacement
            readChunk(replacement)
        }
    }

    fun read(bytes: ByteArray, off: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        if (buffered == 0) refill()
        val n = minOf(length, buffered)
        buffer.copyInto(bytes, off, offset, offset + n)
        buffered -= n
        offset += n
        position += n
        remaining -= n
        return n
    }

    override fun close() {
        val current = file
        file = null
        remaining = 0
        buffered = 0
        offset = 0
        current?.close()
    }
}

@OptIn(UnstableApi::class)
internal class SmbDataSource(private val openReader: (String) -> SmbReader) : BaseDataSource(true) {
    private var current: Uri? = null
    private val window = SmbReadWindow { openReader(requireNotNull(current).toString()) }
    override fun getUri(): Uri? = current

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        current = dataSpec.uri
        try {
            val length = window.open(dataSpec.position, dataSpec.length)
            transferStarted(dataSpec)
            return length
        } catch (e: Exception) {
            current = null
            window.close()
            throw e
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        window.read(buffer, offset, length).also { if (it > 0) bytesTransferred(it) }

    override fun close() {
        if (current == null) return
        current = null
        try { window.close() } finally { transferEnded() }
    }
}

/** Route before HTTP header resolution. Keep the read buffer out of ordinary web requests. */
@OptIn(UnstableApi::class)
internal class SmbRoutingSource(private val web: DataSource, private val openReader: ((String) -> SmbReader)?) : DataSource {
    private val listeners = mutableListOf<TransferListener>()
    private var smb: SmbDataSource? = null
    private var selected: DataSource? = null
    override fun addTransferListener(listener: TransferListener) {
        listeners.add(listener)
        web.addTransferListener(listener)
        smb?.addTransferListener(listener)
    }
    override fun open(dataSpec: DataSpec): Long {
        close()
        val source = when (dataSpec.uri.scheme?.lowercase()) {
            "relay-smb" -> smb ?: SmbDataSource(openReader ?: throw SmbFailure(SmbError.SECURITY)).also { source ->
                listeners.forEach(source::addTransferListener)
                smb = source
            }
            "smb" -> throw SmbFailure(SmbError.SECURITY)
            else -> web
        }
        selected = source
        return source.open(dataSpec)
    }
    override fun read(buffer: ByteArray, offset: Int, length: Int) = checkNotNull(selected).read(buffer, offset, length)
    override fun getUri(): Uri? = selected?.uri
    override fun getResponseHeaders(): Map<String, List<String>> = selected?.responseHeaders.orEmpty()
    override fun close() {
        val source = selected
        selected = null
        source?.close()
    }
}
