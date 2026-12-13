package dev.relay.tv.data

import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Reads a stream as gzip when it starts with gzip's two magic bytes, as it is otherwise. */
object Gzip {
    fun maybeGunzip(input: InputStream, bufferSize: Int = 64 * 1024): InputStream {
        val b = if (input is BufferedInputStream) input else BufferedInputStream(input, bufferSize)
        b.mark(2)
        val m1 = b.read()
        val m2 = b.read()
        b.reset()
        return if (m1 == 0x1f && m2 == 0x8b) GZIPInputStream(b, bufferSize) else b
    }
}

/**
 * Where the provider's six lists are kept. They are saved gzip-compressed (`get_series.json.gz`), a
 * fifth to a tenth of their size; lists saved by older versions (`get_series.json`) are still read,
 * and compressed once by [compressLegacy].
 */
object CatalogFiles {
    fun gz(dir: File, action: String) = File(dir, "$action.json.gz")
    fun plain(dir: File, action: String) = File(dir, "$action.json")

    /** The saved list for [action]: the compressed one, else an older plain one, else where a new one would go. */
    fun of(dir: File, action: String): File {
        val g = gz(dir, action)
        if (g.exists()) return g
        val p = plain(dir, action)
        return if (p.exists()) p else g
    }

    /**
     * How many bytes the list is as JSON: a compressed file says so in its last four bytes (gzip
     * keeps the size modulo 4 GB, far above any list). Used to estimate download progress.
     */
    fun plainLength(f: File): Long {
        if (!f.name.endsWith(".gz")) return f.length()
        return try {
            java.io.RandomAccessFile(f, "r").use { raf ->
                if (raf.length() < 4) return 0L
                raf.seek(raf.length() - 4)
                val b = ByteArray(4)
                raf.readFully(b)
                (b[0].toLong() and 0xFF) or ((b[1].toLong() and 0xFF) shl 8) or ((b[2].toLong() and 0xFF) shl 16) or ((b[3].toLong() and 0xFF) shl 24)
            }
        } catch (e: IOException) {
            f.length()
        }
    }

    /** The list's name without `.json` or `.json.gz`. */
    fun action(f: File): String = f.name.substringBefore(".json")

    /** Opens a saved list as plain JSON, whichever way it was saved. */
    fun open(f: File): InputStream = Gzip.maybeGunzip(f.inputStream())

    /**
     * Compresses each plain list in [dir] into its `.json.gz`, keeping its date, and deletes the plain
     * file. [renamed] is told each list's old and new length and date (for the library copy's stamps).
     * Returns the bytes freed. A list that fails is left as it was.
     */
    fun compressLegacy(dir: File, actions: List<String>, renamed: (String, File, Long, Long) -> Unit = { _, _, _, _ -> }): Long {
        var freed = 0L
        for (a in actions) {
            val p = plain(dir, a)
            if (!p.isFile) continue
            val g = gz(dir, a)
            if (g.exists()) {
                // A newer compressed list is already there; the plain one is left over.
                freed += p.length()
                p.delete()
                continue
            }
            val tmp = File(dir, "$a.json.gz.tmp")
            try {
                val oldLength = p.length()
                val modified = p.lastModified()
                p.inputStream().buffered(64 * 1024).use { input ->
                    GZIPOutputStream(tmp.outputStream().buffered(64 * 1024), 64 * 1024).use { out -> input.copyTo(out, 64 * 1024) }
                }
                tmp.setLastModified(modified)
                if (!tmp.renameTo(g)) throw IOException("Couldn't save ${g.name}")
                g.setLastModified(modified)
                p.delete()
                freed += oldLength - g.length()
                renamed(a, g, oldLength, modified)
            } catch (e: Exception) {
                tmp.delete()
                AppLog.w("Catalog", "Couldn't compress ${p.name}: ${e.javaClass.simpleName}")
            }
        }
        return freed
    }
}
