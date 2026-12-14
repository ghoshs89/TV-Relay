package dev.relay.tv.data

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import java.io.File

/**
 * TMDB answers kept on disk for [ttlMs] (7 days), one small JSON file per question, at most [maxFiles]
 * (the oldest go first). Lives in the cache folder, so Android may clear it; a missing or damaged
 * file is simply asked again. Never holds a key.
 */
class TmdbDiskCache(
    private val dir: File,
    private val ttlMs: Long = 7L * 86_400_000L,
    private val maxFiles: Int = 800,
    private val clock: () -> Long = System::currentTimeMillis,
    maxBytes: Long = Long.MAX_VALUE,
) {
    @Serializable
    private class Entry(val at: Long, val v: JsonElement)

    private val lock = Any()
    @Volatile private var maxBytesLimit: Long = maxBytes.coerceAtLeast(0L)
    @Volatile private var writes = 0

    private fun file(key: String): File = File(dir, SyncCodec.sha(key).take(24) + ".json")

    fun setMaxBytes(bytes: Long) {
        maxBytesLimit = bytes.coerceAtLeast(0L)
        trim()
    }

    fun <T> read(key: String, ser: KSerializer<T>): T? = try {
        val f = file(key)
        if (!f.isFile) null
        else {
            val e = Jsons.json.decodeFromString(Entry.serializer(), f.readText())
            val now = clock()
            if (now - e.at > ttlMs) {
                f.delete()
                null
            } else {
                f.setLastModified(now)
                Jsons.json.decodeFromJsonElement(ser, e.v)
            }
        }
    } catch (_: Exception) {
        null
    }

    fun <T> write(key: String, value: T, ser: KSerializer<T>) {
        try {
            dir.mkdirs()
            val now = clock()
            val e = Entry(now, Jsons.json.encodeToJsonElement(ser, value))
            val f = file(key)
            val tmp = File(dir, f.name + ".tmp")
            tmp.writeText(Jsons.json.encodeToString(Entry.serializer(), e))
            if (!tmp.renameTo(f)) tmp.delete() else f.setLastModified(now)
            // Once early in each run, then every 50 writes: a short session still sweeps old entries.
            if (writes++ % 50 == 0) trim()
        } catch (_: Exception) {
        }
    }

    /** Forgets everything kept here. */
    fun clear() {
        synchronized(lock) {
            dir.listFiles()?.forEach { it.delete() }
        }
    }

    /** Sweeps `.tmp` files, deletes expired entries, and enforces [maxFiles] and [maxBytesLimit] (LRU). */
    fun trim() {
        synchronized(lock) {
            val now = clock()
            val all = dir.listFiles() ?: return
            all.filter { it.name.endsWith(".tmp") }.forEach { it.delete() }
            val files = all.filter { it.name.endsWith(".json") }
            val (old, kept) = files.partition { now - it.lastModified() > ttlMs }
            old.forEach { it.delete() }
            if (kept.isEmpty()) return
            val sorted = kept.sortedBy { it.lastModified() }
            val overCount = (sorted.size - maxFiles).coerceAtLeast(0)
            for (i in 0 until overCount) sorted[i].delete()
            val remaining = sorted.drop(overCount)
            val limit = maxBytesLimit
            if (limit < Long.MAX_VALUE) {
                var total = remaining.sumOf { it.length() }
                var idx = 0
                while (total > limit && idx < remaining.size) {
                    val f = remaining[idx++]
                    val len = f.length()
                    if (f.delete()) total -= len
                }
            }
        }
    }
}
