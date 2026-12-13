package dev.relay.tv.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.GZIPOutputStream

/** What Relay keeps on the device: compressed lists and guide, sized posters, a swept TMDB cache. */
class StorageFootprintTest {
    @get:Rule val tmp = TemporaryFolder()

    private val lists = mapOf(
        "get_live_categories" to """[{"category_id":"1","category_name":"News"}]""",
        "get_vod_categories" to """[{"category_id":"2","category_name":"Films"}]""",
        "get_series_categories" to """[{"category_id":"3","category_name":"Drama"}]""",
        "get_live_streams" to """[{"num":1,"name":"News 1","stream_id":101,"category_id":"1"}]""",
        "get_vod_streams" to """[{"name":"Film (2019)","stream_id":201,"category_id":"2","rating":"7.5","added":"100"}]""",
        "get_series" to """[{"name":"Show","series_id":301,"category_id":"3","releaseDate":"2021-05-01"}]""",
    )

    private fun gzip(f: File, text: String) =
        GZIPOutputStream(f.outputStream()).use { it.write(text.toByteArray()) }

    @Test
    fun gzipStreamsAreReadAsJsonAndPlainOnesAsTheyAre() {
        val text = """[{"a":1}]"""
        val g = tmp.newFile("a.json.gz").also { gzip(it, text) }
        val p = tmp.newFile("a.json").also { it.writeText(text) }
        assertEquals(text, CatalogFiles.open(g).use { String(it.readBytes()) })
        assertEquals(text, CatalogFiles.open(p).use { String(it.readBytes()) })
        assertEquals(text.length.toLong(), CatalogFiles.plainLength(g))
        assertEquals(text.length.toLong(), CatalogFiles.plainLength(p))
        assertEquals("a", CatalogFiles.action(g))
        assertEquals("a", CatalogFiles.action(p))
    }

    @Test
    fun theCompressedListIsPreferredAndAnOldPlainOneStillFound() {
        val dir = tmp.newFolder()
        assertEquals("get_series.json.gz", CatalogFiles.of(dir, "get_series").name) // where a new one goes
        File(dir, "get_series.json").writeText("[]")
        assertEquals("get_series.json", CatalogFiles.of(dir, "get_series").name)
        gzip(File(dir, "get_series.json.gz"), "[]")
        assertEquals("get_series.json.gz", CatalogFiles.of(dir, "get_series").name)
    }

    @Test
    fun compressedAndOldPlainListsGiveTheSameLibrary() {
        val gzDir = tmp.newFolder()
        val plainDir = tmp.newFolder()
        val mixedDir = tmp.newFolder()
        lists.entries.forEachIndexed { i, (a, text) ->
            gzip(CatalogFiles.gz(gzDir, a), text)
            CatalogFiles.plain(plainDir, a).writeText(text)
            if (i % 2 == 0) gzip(CatalogFiles.gz(mixedDir, a), text) else CatalogFiles.plain(mixedDir, a).writeText(text)
        }
        val a = CatalogParser.parse(plainDir, strict = true)
        val b = CatalogParser.parse(gzDir, strict = true)
        val c = CatalogParser.parse(mixedDir, strict = true)
        assertEquals(a.counts, b.counts)
        assertEquals(a.counts, c.counts)
        assertEquals(a.movies, b.movies)
        assertEquals(a.series, c.series)
    }

    @Test
    fun committingACompressedRefreshRemovesTheOldPlainLists() {
        val staging = tmp.newFolder()
        val live = tmp.newFolder()
        lists.forEach { (a, text) ->
            CatalogFiles.plain(live, a).writeText(text)
            gzip(CatalogFiles.gz(staging, a), text)
        }
        CatalogParser.commit(staging, live)
        lists.keys.forEach { a ->
            assertTrue(CatalogFiles.gz(live, a).isFile)
            assertFalse("$a.json left behind", CatalogFiles.plain(live, a).exists())
        }
        assertEquals(1, CatalogParser.parse(live, strict = true).movies.size)
    }

    @Test
    fun oldPlainListsAreCompressedOnceKeepingTheirDates() {
        val dir = tmp.newFolder()
        val big = "[" + (1..2_000).joinToString(",") { """{"name":"Film $it","stream_id":$it,"category_id":"2"}""" } + "]"
        val file = CatalogFiles.plain(dir, "get_vod_streams").apply { writeText(big); setLastModified(1_700_000_000_000L) }
        val plainLength = file.length()
        val told = mutableListOf<String>()
        val freed = CatalogFiles.compressLegacy(dir, listOf("get_vod_streams", "get_series")) { a, g, oldLength, modified ->
            told += a
            assertEquals(plainLength, oldLength)
            assertEquals(1_700_000_000_000L, modified)
            assertEquals(1_700_000_000_000L, g.lastModified())
        }
        assertEquals(listOf("get_vod_streams"), told)
        assertFalse(file.exists())
        val g = CatalogFiles.gz(dir, "get_vod_streams")
        assertTrue(g.length() * 5 < plainLength)
        assertEquals(plainLength - g.length(), freed)
        assertEquals(big, CatalogFiles.open(g).use { String(it.readBytes()) })
        assertEquals(plainLength, CatalogFiles.plainLength(g))
        // Nothing left to do the second time.
        assertEquals(0L, CatalogFiles.compressLegacy(dir, listOf("get_vod_streams")))
        assertTrue(dir.list()!!.none { it.endsWith(".tmp") })
    }

    @Test
    fun aLeftoverPlainListBesideACompressedOneIsDeleted() {
        val dir = tmp.newFolder()
        CatalogFiles.plain(dir, "get_series").writeText("[1,2,3]")
        gzip(CatalogFiles.gz(dir, "get_series"), "[4]")
        assertEquals(7L, CatalogFiles.compressLegacy(dir, listOf("get_series")))
        assertEquals("[4]", CatalogFiles.open(CatalogFiles.gz(dir, "get_series")).use { String(it.readBytes()) })
    }

    @Test
    fun theGuideCacheIsCompressedAndAnOldPlainOneStillLoads() {
        val dir = tmp.newFolder()
        val cache = XmltvGuide.Cache(
            url = "provider",
            fetched = 1_764_200_000_000L,
            byChannel = mapOf(10 to List(200) { XmltvGuide.Prog(1_000L + it * 1800, 2_800L + it * 1800, "Morning News $it", "Daily briefing") }),
        )
        val target = File(dir, "xmltv.json")
        XmltvGuide.writeCache(target, cache)
        val magic = target.inputStream().use { byteArrayOf(it.read().toByte(), it.read().toByte()) }
        assertArrayEquals(byteArrayOf(0x1f, 0x8b.toByte()), magic)
        val loaded = XmltvGuide.readCache(target)
        assertEquals(200, loaded.byChannel.getValue(10).size)

        // An uncompressed cache from an older version.
        val plain = File(dir, "old.json")
        plain.writeBytes(XmltvGuide.maybeGunzip(target.inputStream()).use { it.readBytes() })
        assertTrue(plain.length() > target.length() * 3)
        assertEquals("Morning News 199", XmltvGuide.readCache(plain).byChannel.getValue(10).last().t)
    }

    @Test
    fun tmdbPostersAreFetchedAtTheSizeShown() {
        val base = "https://image.tmdb.org/t/p/"
        assertEquals("${base}w342/a.jpg", TmdbImages.poster("${base}original/a.jpg", 300))
        assertEquals("${base}w185/a.jpg", TmdbImages.poster("${base}w500/a.jpg", 150))
        assertEquals("${base}w500/a.jpg", TmdbImages.poster("${base}w500/a.jpg", 400)) // never larger
        assertEquals("${base}w185/a.jpg", TmdbImages.poster("${base}w185/a.jpg", 300))
        assertEquals("${base}original/a.jpg", TmdbImages.poster("${base}original/a.jpg", 2000))
        assertEquals("http://provider/p.jpg", TmdbImages.poster("http://provider/p.jpg", 100))
        assertNull(TmdbImages.poster(null, 100))
        assertEquals("${base}w780/a.jpg", TmdbImages.posterAt("${base}w342/a.jpg", "w780"))
        assertEquals("http://provider/p.jpg", TmdbImages.posterAt("http://provider/p.jpg", "w780"))
    }

    @Test
    fun theTmdbCacheSweepsOldAnswersOnItsFirstWrite() {
        val dir = tmp.newFolder()
        var now = 10L * 86_400_000L
        val day = 86_400_000L
        repeat(5) { i -> File(dir, "old$i.json").apply { writeText("{}"); setLastModified(now - 8 * day) } }
        repeat(3) { i -> File(dir, "recent$i.json").apply { writeText("{}"); setLastModified(now - day) } }
        val cache = TmdbDiskCache(dir, maxFiles = 3, clock = { now })
        cache.write("k", "v", kotlinx.serialization.serializer<String>())
        val left = dir.list()!!.toSet()
        assertTrue(left.none { it.startsWith("old") })
        assertEquals(3, left.size) // the newest three, the new answer among them
        assertEquals("v", cache.read("k", kotlinx.serialization.serializer<String>()))
        // An answer past its time is not used.
        now += 8 * day
        assertNull(cache.read("k", kotlinx.serialization.serializer<String>()))
    }
}
