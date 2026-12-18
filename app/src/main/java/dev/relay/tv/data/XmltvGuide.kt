package dev.relay.tv.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.StringReader
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.zip.GZIPInputStream
import javax.xml.parsers.SAXParserFactory

/**
 * Optional external guide from an XMLTV URL (plain or .gz), used for channels where the
 * provider has no guide. The file is parsed while it streams in, never saved whole; only
 * programmes for your channels within yesterday..+2 days are kept (a few MB at most).
 */
class XmltvGuide(private val ctx: Context, private val http: OkHttpClient) {

    @Serializable
    internal class Prog(val s: Long, val e: Long, val t: String, val d: String = "")

    @Serializable
    internal class Cache(val url: String, val fetched: Long, val byChannel: Map<Int, List<Prog>>)

    @Volatile private var data: Cache? = null
    @Volatile private var loadAttempted = false
    private val loadLock = Mutex()
    private val file: File get() = File(ctx.filesDir, "xmltv.json")

    /** Shown in Settings. */
    var status by mutableStateOf<String?>(null)

    private fun updateStatus(value: String?) {
        Snapshot.withMutableSnapshot { status = value }
    }

    fun entries(channelId: Int): List<EpgEntry> =
        data?.byChannel?.get(channelId)?.map { EpgEntry(it.t, it.d, it.s, it.e, hasArchive = false) }.orEmpty()

    /** Programmes not yet over whose title matches, as (channel id, entry); soonest first. */
    fun search(match: (String) -> Boolean, limit: Int = 80): List<Pair<Int, EpgEntry>> {
        val d = data ?: return emptyList()
        val now = System.currentTimeMillis() / 1000
        val out = ArrayList<Pair<Int, EpgEntry>>()
        for ((id, progs) in d.byChannel) {
            for (p in progs) {
                if (p.e > now && match(p.t)) out += id to EpgEntry(p.t, p.d, p.s, p.e, hasArchive = false)
            }
            if (out.size > limit * 4) break
        }
        return out.sortedBy { it.second.start }.take(limit)
    }

    /** True when this guide was loaded from [key] (a URL, or "provider" for the provider's own). */
    val source: String? get() = data?.url

    /** Loads the saved guide once per session so cold-start channel rows and searches can read it immediately. */
    suspend fun ensureLoaded() {
        if (loadAttempted || data != null) return
        loadLock.withLock {
            if (!loadAttempted && data == null) {
                loadAttempted = true
                load()
            }
        }
    }

    suspend fun needsRefresh(url: String): Boolean {
        ensureLoaded()
        val d = data ?: return true
        return d.url != url || System.currentTimeMillis() - d.fetched > REFRESH_MS
    }

    private suspend fun load() = withContext(Dispatchers.IO) {
        try {
            if (file.exists()) {
                val loaded = readCache(file)
                data = loaded
                updateStatus(summary(loaded))
            }
        } catch (e: Exception) {
            AppLog.w("Epg", "Saved external guide unreadable", e)
        }
    }

    fun clear() {
        data = null
        loadAttempted = false
        val target = file
        if (target.exists()) {
            val dead = File(target.parentFile, "xmltv_${System.nanoTime()}.del")
            if (target.renameTo(dead)) Thread { dead.delete() }.start() else target.delete()
        }
        updateStatus(null)
    }

    /** [key] is saved instead of the URL, so a URL with a login in it never reaches the disk. */
    suspend fun refresh(url: String, channels: List<Channel>, key: String = url) {
        updateStatus("Downloading…")
        val started = System.currentTimeMillis()
        val cache = withContext(Dispatchers.IO) {
            val req = Request.Builder().url(url).header("User-Agent", "RelayTV/1.0").build()
            http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) throw IOException("Guide download failed (HTTP ${r.code})")
                val body = r.body ?: throw IOException("Empty guide")
                val input = bounded(maybeGunzip(body.byteStream()), MAX_STREAM_BYTES)
                if (DeviceTier.current.constrained) {
                    val staging = File.createTempFile("xmltv-", ".db", ctx.cacheDir)
                    try {
                        SQLiteDatabase.openOrCreateDatabase(staging, null).use { db ->
                            parseWithStaging(input, channels, key, db)
                        }
                    } finally {
                        SQLiteDatabase.deleteDatabase(staging)
                    }
                } else parseStream(input, channels, key)
            }
        }
        withContext(Dispatchers.IO) { writeCache(file, cache) }
        data = cache
        loadAttempted = true
        updateStatus(summary(cache))
        AppLog.i(
            "Epg",
            "External guide: ${cache.byChannel.size} channels matched in ${(System.currentTimeMillis() - started) / 1000}s, " +
                "${file.length() / 1024} KB saved",
        )
    }

    private fun summary(c: Cache): String {
        val ago = (System.currentTimeMillis() - c.fetched) / 60_000
        return "${c.byChannel.size} channels matched · updated ${if (ago < 60) "${ago}m" else "${ago / 60}h"} ago"
    }

    companion object {
        private const val REFRESH_MS = 12 * 3600_000L
        internal const val MAX_PER_CHANNEL = 150
        internal const val MAX_STREAM_BYTES = 256L * 1_048_576L
        private val PREFIX = Regex("^\\s*[\\[(|]?\\s*[A-Za-z]{2,3}\\s*[\\])|]?\\s*[:|\\-]\\s*")
        private val QUALITY = Regex("\\b(hd|fhd|uhd|4k|sd|hevc)\\b")
        private val NON_ALNUM = Regex("[^\\p{L}\\p{N}]+")

        /** "CA: CBC News HD" and "CBC News" compare equal. */
        fun norm(name: String): String = name.replace(PREFIX, "")
            .lowercase()
            .replace(QUALITY, "")
            .replace(NON_ALNUM, "")

        /** Streams [cache] directly to a temp file and swaps it into [target], avoiding a whole-guide String. */
        @OptIn(ExperimentalSerializationApi::class)
        internal fun writeCache(target: File, cache: Cache) {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "${target.name}.${System.nanoTime()}.tmp")
            try {
                // Compressed: a guide cache is mostly repeated words, about a fifth of the size this way.
                java.util.zip.GZIPOutputStream(BufferedOutputStream(tmp.outputStream(), 64 * 1024), 64 * 1024).use { out ->
                    Jsons.json.encodeToStream(Cache.serializer(), cache, out)
                }
                if (!tmp.renameTo(target)) throw IOException("Could not replace the saved guide")
            } catch (e: Exception) {
                tmp.delete()
                throw e
            }
        }

        @OptIn(ExperimentalSerializationApi::class)
        internal fun readCache(target: File): Cache =
            // Older versions saved it uncompressed; both are read.
            Gzip.maybeGunzip(BufferedInputStream(target.inputStream(), 64 * 1024)).use { input ->
                Jsons.json.decodeFromStream(Cache.serializer(), input)
            }

        internal fun maybeGunzip(input: InputStream): InputStream = Gzip.maybeGunzip(input)

        internal fun bounded(input: InputStream, maxBytes: Long): InputStream = object : InputStream() {
            private var seen = 0L
            override fun read(): Int {
                val r = input.read()
                if (r >= 0 && ++seen > maxBytes) throw IOException("Guide exceeds ${maxBytes / 1_048_576} MB limit")
                return r
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val n = input.read(b, off, len)
                if (n > 0) {
                    seen += n
                    if (seen > maxBytes) throw IOException("Guide exceeds ${maxBytes / 1_048_576} MB limit")
                }
                return n
            }

            override fun close() = input.close()
        }

        private fun parseWithStaging(input: InputStream, channels: List<Channel>, key: String, db: SQLiteDatabase): Cache {
            val counts = HashMap<Int, Int>()
            db.execSQL("CREATE TABLE guide (channel INTEGER, start INTEGER, end INTEGER, title TEXT, description TEXT)")
            db.execSQL("CREATE INDEX guide_channel_time ON guide(channel, start)")
            db.beginTransaction()
            try {
                val parsed = db.compileStatement("INSERT INTO guide VALUES (?, ?, ?, ?, ?)").use { insert ->
                    db.compileStatement(
                        "DELETE FROM guide WHERE rowid = (SELECT rowid FROM guide WHERE channel = ? " +
                            "ORDER BY start DESC, rowid DESC LIMIT 1)",
                    ).use { trim ->
                        parseStream(input, channels, key, stage = { channel, programme ->
                            insert.bindLong(1, channel.toLong())
                            insert.bindLong(2, programme.s)
                            insert.bindLong(3, programme.e)
                            insert.bindString(4, programme.t)
                            insert.bindString(5, programme.d)
                            insert.executeInsert()
                            val count = counts[channel] ?: 0
                            if (count >= MAX_PER_CHANNEL) {
                                trim.bindLong(1, channel.toLong())
                                trim.executeUpdateDelete()
                            } else counts[channel] = count + 1
                        })
                    }
                }
                val rows = LinkedHashMap<Int, MutableList<Prog>>()
                // Keep the nearest schedules when even the compact guide exceeds the TV's heap budget.
                val now = System.currentTimeMillis() / 1000
                db.rawQuery(
                    "SELECT channel, start, end, title, description FROM guide " +
                        "ORDER BY CASE WHEN end > ? THEN 0 ELSE 1 END, start LIMIT 100000",
                    arrayOf(now.toString()),
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        rows.getOrPut(cursor.getInt(0)) { ArrayList() }.add(
                            Prog(cursor.getLong(1), cursor.getLong(2), cursor.getString(3), cursor.getString(4)),
                        )
                    }
                }
                rows.values.forEach { it.sortBy { programme -> programme.s } }
                db.setTransactionSuccessful()
                return Cache(parsed.url, parsed.fetched, rows)
            } finally {
                db.endTransaction()
            }
        }

        internal fun parseStream(
            input: InputStream,
            channels: List<Channel>,
            url: String,
            nowSec: Long = System.currentTimeMillis() / 1000,
            maxProgrammes: Int = 450_000,
            stage: ((Int, Prog) -> Unit)? = null,
        ): Cache {
            val byEpgId = channels.filter { !it.epgId.isNullOrBlank() }.groupBy { it.epgId!!.lowercase() }
            val byName = channels.groupBy { norm(it.name) }
            val from = nowSec - 86_400
            val to = nowSec + 2 * 86_400

            val xmlToIds = HashMap<String, List<Int>>()
            val out = HashMap<Int, java.util.PriorityQueue<Prog>>()
            var retained = 0
            val latestFirst = compareByDescending<Prog> { it.s }.thenByDescending { it.e }.thenByDescending { it.t }

            val fmtZone = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US)
            val fmtUtc = SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
            fun parseTime(v: String?): Long {
                if (v.isNullOrBlank()) return 0
                val t = v.trim()
                return try {
                    (if (t.length > 14) fmtZone.parse(t) else fmtUtc.parse(t.take(14)))?.time?.div(1000) ?: 0
                } catch (_: Exception) {
                    try {
                        fmtUtc.parse(t.take(14))?.time?.div(1000) ?: 0
                    } catch (_: Exception) {
                        0
                    }
                }
            }

            val factory = SAXParserFactory.newInstance().apply {
                isNamespaceAware = false
                isValidating = false
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
                runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
            }

            var chId: String? = null
            val names = mutableListOf<String>()
            var progCh: String? = null
            var start = 0L
            var stop = 0L
            var title = ""
            var desc = ""
            var captureTag: String? = null
            val textBuf = StringBuilder()

            val handler = object : DefaultHandler() {
                override fun resolveEntity(publicId: String?, systemId: String?): InputSource =
                    InputSource(StringReader(""))

                private fun attr(a: Attributes, name: String): String? =
                    a.getValue("", name) ?: a.getValue(name)

                override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes) {
                    val tag = if (!localName.isNullOrEmpty()) localName else qName.orEmpty()
                    when (tag) {
                        "channel" -> {
                            chId = attr(attributes, "id")
                            names.clear()
                        }
                        "display-name" -> if (chId != null) {
                            captureTag = tag
                            textBuf.setLength(0)
                        }
                        "programme" -> {
                            progCh = attr(attributes, "channel")
                            start = parseTime(attr(attributes, "start"))
                            stop = parseTime(attr(attributes, "stop"))
                            title = ""
                            desc = ""
                        }
                        "title" -> if (progCh != null && title.isEmpty()) {
                            captureTag = tag
                            textBuf.setLength(0)
                        }
                        "desc" -> if (progCh != null && desc.isEmpty()) {
                            captureTag = tag
                            textBuf.setLength(0)
                        }
                    }
                }

                override fun characters(ch: CharArray, offset: Int, length: Int) {
                    if (captureTag != null && textBuf.length < 4096) {
                        textBuf.append(ch, offset, minOf(length, 4096 - textBuf.length))
                    }
                }

                override fun endElement(uri: String?, localName: String?, qName: String?) {
                    val tag = if (!localName.isNullOrEmpty()) localName else qName.orEmpty()
                    if (tag == captureTag) {
                        val text = textBuf.toString()
                        when (tag) {
                            "display-name" -> names += text
                            "title" -> title = text
                            "desc" -> desc = text
                        }
                        captureTag = null
                        textBuf.setLength(0)
                    }
                    when (tag) {
                        "channel" -> {
                            val id = chId
                            if (id != null) {
                                val hits = byEpgId[id.lowercase()] ?: names.firstNotNullOfOrNull { byName[norm(it)] }
                                if (hits != null) xmlToIds[id] = hits.map { it.id }
                            }
                            chId = null
                        }
                        "programme" -> {
                            val pc = progCh
                            if (pc != null && start > 0 && stop > start && stop > from && start < to && title.isNotBlank()) {
                                val ids = xmlToIds[pc] ?: byEpgId[pc.lowercase()]?.map { it.id }
                                if (!ids.isNullOrEmpty()) {
                                    val programme = Prog(start, stop, title.trim(), desc.trim().take(300))
                                    ids.forEach { cid ->
                                        if (stage != null) {
                                            stage(cid, programme)
                                            return@forEach
                                        }
                                        val queue = out.getOrPut(cid) { java.util.PriorityQueue(16, latestFirst) }
                                        if (queue.size < MAX_PER_CHANNEL) {
                                            if (retained >= maxProgrammes) throw IOException("Guide exceeds the programme memory limit")
                                            retained++
                                            queue.add(programme)
                                        } else if (latestFirst.compare(programme, queue.peek()) > 0) {
                                            queue.remove()
                                            queue.add(programme)
                                        }
                                    }
                                }
                            }
                            progCh = null
                        }
                    }
                }
            }

            factory.newSAXParser().parse(InputSource(input), handler)
            return Cache(
                url,
                System.currentTimeMillis(),
                out.mapValues { (_, v) -> v.sortedWith(latestFirst.reversed()) },
            )
        }
    }
}
