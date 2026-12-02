package dev.relay.tv.data

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.IOException
import java.io.OutputStream

/**
 * Where one download's bytes go: a folder on a drive ([DirSink]) or a folder chosen with Android's folder picker,
 * which is how a network share shows up ([TreeSink]). The downloader only sees [part].
 */
interface DownloadSink {
    val part: PartFile

    /** True when the place can be reached now (a drive that is plugged in; a folder we still may write to). */
    fun present(): Boolean

    /** The size of the finished file if it is already there, else null. */
    fun completeSize(): Long?

    /** Makes what was written the finished file; its size, or null if that failed. */
    fun complete(): Long?

    /** Room left, or -1 when the place can't say (a network folder). */
    fun freeBytes(): Long

    /** The finished file's address when it is a document (not a plain file). */
    fun uri(): String?

    fun deleteAll()
}

/** A folder on a drive: `<dir>/<file>.part` while downloading, renamed to `<dir>/<file>` when done. */
class DirSink(private val dir: String, private val file: String) : DownloadSink {
    private val target get() = File(dir, file)
    private val partial get() = File(dir, "$file.part")
    override val part: PartFile = LocalPart(partial)

    override fun present(): Boolean = try {
        val d = File(dir)
        d.isDirectory && Environment.getExternalStorageState(d).let { it == Environment.MEDIA_MOUNTED || it == Environment.MEDIA_UNKNOWN }
    } catch (e: Exception) {
        false
    }

    override fun completeSize(): Long? = target.takeIf { it.isFile && it.length() > 0 }?.length()

    override fun complete(): Long? {
        target.parentFile?.mkdirs()
        target.delete()
        return if (partial.renameTo(target)) target.length() else null
    }

    override fun freeBytes(): Long = DownloadCenter.freeBytes(File(dir))
    override fun uri(): String? = null

    override fun deleteAll() {
        target.delete()
        partial.delete()
    }
}

/** A folder chosen with Android's picker; the file is written under its final name (no rename across providers). */
class TreeSink(private val ctx: Context, private val tree: String, private val relative: String) : DownloadSink {
    private fun root(): DocumentFile? = try {
        DocumentFile.fromTreeUri(ctx, Uri.parse(tree))
    } catch (e: Exception) {
        null
    }

    /** The file's document; made (with the folders on its way) when [create]. */
    private fun doc(create: Boolean): DocumentFile? {
        var cur = root() ?: return null
        val names = relative.split('/').filter { it.isNotEmpty() }
        for ((i, n) in names.withIndex()) {
            val last = i == names.lastIndex
            val found = cur.findFile(n)
            cur = when {
                found != null -> found
                !create -> return null
                last -> cur.createFile(mimeFor(n), n) ?: return null
                else -> cur.createDirectory(n) ?: return null
            }
        }
        return cur
    }

    override val part: PartFile = object : PartFile {
        override fun length(): Long = doc(false)?.length() ?: 0L
        override fun delete() {
            doc(false)?.delete()
        }

        override fun append(): OutputStream {
            val d = doc(true) ?: throw IOException("could not create the file in that folder")
            // "wa" adds to a partial file; "w" starts an empty one. Some shares refuse to append: that download then restarts.
            val mode = if (d.length() > 0) "wa" else "w"
            return ctx.contentResolver.openOutputStream(d.uri, mode) ?: throw IOException("could not open the file in that folder")
        }
    }

    override fun present(): Boolean = try {
        val held = ctx.contentResolver.persistedUriPermissions.any { it.uri.toString() == tree && it.isWritePermission }
        held && root()?.exists() == true
    } catch (e: Exception) {
        false
    }

    override fun completeSize(): Long? = null
    override fun complete(): Long? = doc(false)?.length()?.takeIf { it > 0 }
    override fun freeBytes(): Long = -1L
    override fun uri(): String? = doc(false)?.uri?.toString()
    override fun deleteAll() {
        doc(false)?.delete()
    }

    private fun mimeFor(name: String): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
}

object DownloadSinks {
    fun isTree(place: String) = place.startsWith("content:")

    fun of(ctx: Context, place: String, file: String): DownloadSink = if (isTree(place)) TreeSink(ctx, place, file) else DirSink(place, file)

    /** Name shown for a folder chosen with the picker. */
    fun treeLabel(ctx: Context, tree: String): String = try {
        DocumentFile.fromTreeUri(ctx, Uri.parse(tree))?.name?.let { "Folder: $it" } ?: "Chosen folder"
    } catch (e: Exception) {
        "Chosen folder"
    }
}
