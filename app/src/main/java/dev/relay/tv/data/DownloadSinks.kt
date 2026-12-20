package dev.relay.tv.data

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.webkit.MimeTypeMap
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.File
import java.io.IOException

internal interface TransferSink {
    fun present(): Boolean
    fun freeBytes(): Long
    fun createPart(download: Download): String
    fun part(handle: String): PartFile
    fun delete(handle: String)
}

/** Creates new files and opens them by the handle returned at creation. */
class DownloadSink(private val ctx: Context, private val place: String) : TransferSink {
    init { require(!place.startsWith("smb:")) }
    override fun createPart(download: Download): String {
        val name = "relay-${download.localId}-${java.util.UUID.randomUUID()}.part"
        val dir = download.file.substringBeforeLast('/', "")
        return create(if (dir.isEmpty()) name else "$dir/$name", partial = true)
    }

    private val tree get() = DownloadSinks.isTree(place)
    private val resolver get() = ctx.contentResolver
    private fun root(): Uri {
        val uri = Uri.parse(place)
        return DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
    }

    private fun children(dir: Uri): Map<String, Pair<String, String>> {
        val listUri = DocumentsContract.buildChildDocumentsUriUsingTree(dir, DocumentsContract.getDocumentId(dir))
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        return resolver.query(listUri, columns, null, null, null)?.use { rows ->
            buildMap {
                while (rows.moveToNext()) {
                    val docId = rows.getString(0) ?: continue
                    val name = rows.getString(1) ?: continue
                    val mime = rows.getString(2).orEmpty()
                    put(name, docId to mime)
                }
            }
        } ?: throw IOException("Could not list the download folder")
    }
    private fun local(path: File): File {
        if (!DownloadDestination.confined(File(place), path)) throw IOException("Outside download folder")
        return path
    }

    private fun file(handle: String): File {
        val uri = Uri.parse(handle)
        if (uri.scheme != "file") throw IOException("Invalid download handle")
        return local(File(requireNotNull(uri.path)))
    }

    private fun document(handle: String): Uri {
        val uri = Uri.parse(handle)
        val base = Uri.parse(place)
        if (uri.scheme != "content" || uri.authority != base.authority ||
            DocumentsContract.getTreeDocumentId(uri) != DocumentsContract.getTreeDocumentId(base) ||
            DocumentsContract.getDocumentId(uri) == DocumentsContract.getTreeDocumentId(base))
            throw IOException("Outside download tree")
        return uri
    }

    override fun present(): Boolean = runCatching {
        if (tree) {
            ctx.contentResolver.persistedUriPermissions.any { it.uri.toString() == place && it.isWritePermission } &&
                resolver.query(root(), arrayOf(Document.COLUMN_DOCUMENT_ID), null, null, null)
                    ?.use { it.moveToFirst() } == true
        } else {
            val dir = File(place)
            dir.isDirectory && Environment.getExternalStorageState(dir).let {
                it == Environment.MEDIA_MOUNTED || it == Environment.MEDIA_UNKNOWN
            }
        }
    }.getOrDefault(false)

    override fun freeBytes(): Long = if (tree) Long.MAX_VALUE else DownloadCenter.freeBytes(File(place))

    fun create(relative: String, partial: Boolean): String {
        val names = relative.split('/')
        if (names.any { it.isBlank() || it == "." || it == ".." }) throw IOException("Invalid download path")
        val leaf = names.last()
        if (tree) {
            var dir = root()
            for (name in names.dropLast(1)) {
                val existing = children(dir)[name]
                if (existing != null && existing.second != Document.MIME_TYPE_DIR) {
                    throw IOException("Download folder name already in use")
                }
                dir = if (existing != null) DocumentsContract.buildDocumentUriUsingTree(dir, existing.first)
                    else DocumentsContract.createDocument(resolver, dir, Document.MIME_TYPE_DIR, name)
                        ?: throw IOException("Could not create the download folder")
            }
            val existing = children(dir)
            for (index in 0..999) {
                val name = numbered(leaf, index)
                if (name in existing) continue
                val mime = if (partial) "application/octet-stream"
                    else MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
                        ?: "application/octet-stream"
                val created = DocumentsContract.createDocument(resolver, dir, mime, name)
                    ?: throw IOException("Could not create a new download document")
                if (existing.values.any { it.first == DocumentsContract.getDocumentId(created) }) {
                    throw IOException("The storage provider returned an existing document")
                }
                return created.toString()
            }
        } else {
            val dir = local(File(place, names.dropLast(1).joinToString("/")))
            if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Could not create the download folder")
            for (index in 0..999) {
                val target = File(dir, numbered(leaf, index))
                if (target.createNewFile()) return Uri.fromFile(target).toString()
            }
        }
        throw IOException("Could not find a free download filename")
    }

    /** Moves/renames [from] into [relative] when supported on the same volume/directory; returns null when a copy is needed. */
    fun move(from: String, relative: String): String? {
        val names = relative.split('/')
        if (names.any { it.isBlank() || it == "." || it == ".." }) throw IOException("Invalid download path")
        val leaf = names.last()
        if (!tree) {
            val src = runCatching { file(from) }.getOrNull() ?: return null
            if (!src.exists()) return null
            val dir = local(File(place, names.dropLast(1).joinToString("/")))
            if (!dir.isDirectory && !dir.mkdirs()) return null
            for (index in 0..999) {
                val target = File(dir, numbered(leaf, index))
                if (target.exists()) continue
                val moved = if (android.os.Build.VERSION.SDK_INT >= 26) {
                    runCatching {
                        java.nio.file.Files.move(src.toPath(), target.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
                        true
                    }.getOrElse { src.renameTo(target) }
                } else {
                    src.renameTo(target)
                }
                if (moved) return Uri.fromFile(target).toString()
            }
            return null
        }
        return runCatching {
            var dir = root()
            for (name in names.dropLast(1)) {
                val existing = children(dir)[name] ?: return null
                if (existing.second != Document.MIME_TYPE_DIR) return null
                dir = DocumentsContract.buildDocumentUriUsingTree(dir, existing.first)
            }
            val existing = children(dir)
            val fromId = DocumentsContract.getDocumentId(document(from))
            if (existing.values.none { it.first == fromId }) return null
            for (index in 0..999) {
                val name = numbered(leaf, index)
                if (name in existing) continue
                val renamed = DocumentsContract.renameDocument(resolver, document(from), name) ?: return null
                return renamed.toString()
            }
            null
        }.getOrNull()
    }

    private fun numbered(name: String, index: Int): String {
        if (index == 0) return name
        val dot = name.lastIndexOf('.')
        return if (dot <= 0) "$name ($index)" else name.substring(0, dot) + " ($index)" + name.substring(dot)
    }

    fun lengthOrNull(handle: String): Long? =
        if (tree) resolver.query(document(handle), arrayOf(Document.COLUMN_SIZE), null, null, null)
            ?.use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null }
        else file(handle).let { if (it.exists()) it.length() else 0L }

    fun length(handle: String): Long = lengthOrNull(handle) ?: 0L

    private fun output(handle: String, append: Boolean) =
        if (tree) ctx.contentResolver.openOutputStream(document(handle), if (append) "wa" else "wt")
            ?: throw IOException("Could not write to the download document")
        else java.io.FileOutputStream(file(handle), append)

    override fun part(handle: String): PartFile = object : PartFile {
        override fun length() = length(handle)
        override fun delete() = output(handle, false).use {}
        override fun append() = try {
            output(handle, length() > 0)
        } catch (e: IOException) {
            if (length() == 0L) throw e
            delete()
            throw IOException("The storage provider refused to append", e)
        } catch (e: UnsupportedOperationException) {
            if (length() == 0L) throw IOException("The storage provider refused to write", e)
            delete()
            throw IOException("The storage provider refused to append", e)
        } catch (e: IllegalArgumentException) {
            if (length() == 0L) throw IOException("The storage provider refused to write", e)
            delete()
            throw IOException("The storage provider refused to append", e)
        }
    }

    fun copy(from: String, to: String, still: () -> Boolean): Long {
        val input = (if (tree) ctx.contentResolver.openInputStream(document(from)) else file(from).inputStream())
            ?: throw IOException("Could not read the partial download")
        return input.use { source ->
            output(to, false).use copy@{ target ->
                val buffer = ByteArray(128 * 1024)
                var copied = 0L
                while (still()) {
                    val n = source.read(buffer)
                    if (n < 0) return@copy copied
                    target.write(buffer, 0, n)
                    copied += n
                }
                throw java.io.InterruptedIOException()
            }
        }
    }

    override fun delete(handle: String) {
        if (tree) DocumentsContract.deleteDocument(resolver, document(handle)) else file(handle).delete()
    }
}

object DownloadSinks {
    fun isTree(place: String) = place.startsWith("content:")

    fun treeLabel(ctx: Context, tree: String): String = try {
        val uri = Uri.parse(tree)
        val doc = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
        ctx.contentResolver.query(doc, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0)?.let { name -> "Folder: $name" } else null }
            ?: "Chosen folder"
    } catch (e: Exception) {
        "Chosen folder"
    }
}
