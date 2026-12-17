package dev.relay.tv.data

import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Plan 12: downloads from a copy chosen in Sources. */
class DownloadFromSourceTest {
    private val pick = SavedSource(
        kind = "addon", originName = "Torrentio RD", label = "Film.2160p.DV.mkv", addonId = "torrentio",
        infoHash = "ABCDEF0123", bingeGroup = "torrentio|2160p|DV", sizeBytes = 12_000_000_000, height = 2160,
        fileIdx = 3, fileName = "Film.2160p.DV.mkv", imdbId = "tt0000001",
    )

    @Test
    fun aDownloadKeepsItsChosenSourceThroughSaving() {
        val d = Download("movie:1", "movie", "Film", streamId = "1", ext = "mkv", source = pick, sourceLabel = "Torrentio RD · 4K DV")
        val text = Jsons.json.encodeToString(ListSerializer(Download.serializer()), listOf(d))
        val back = Jsons.json.decodeFromString(ListSerializer(Download.serializer()), text).single()
        assertEquals(pick, back.source)
        assertEquals("Torrentio RD · 4K DV", back.sourceLabel)
        assertNull(back.match)
    }

    @Test
    fun downloadsSavedBeforeSourcesLoadAsProviderCopies() {
        val old = """[{"key":"movie:1","kind":"movie","title":"Film","streamId":"1","ext":"mp4","state":"DONE"}]"""
        val back = Jsons.json.decodeFromString(ListSerializer(Download.serializer()), old).single()
        assertNull(back.source)
        assertNull(back.match)
        assertNull(back.sourceLabel)
    }

    @Test
    fun aChosenCopyKeepsOneIdentityWhenItsLinkRenews() {
        // The same torrent file, whatever URL the debrid service hands out this time.
        assertEquals("src:hash:abcdef0123:3", SourceQueries.identity(pick))
        assertEquals("src:tb:7:9", SourceQueries.identity(SavedSource(kind = "torbox_file", torrentId = 7, fileId = 9)))
        assertEquals("src:url:00ff", SourceQueries.identity(SavedSource(kind = "addon", urlHash = "00ff")))
        assertNotEquals(SourceQueries.identity(pick), SourceQueries.identity(pick.copy(fileIdx = 4)))
    }

    @Test
    fun theFileTypeComesFromTheChosenCopy() {
        assertEquals("mkv", DownloadNames.extensionOf("Film.2160p.DV.mkv", "mp4"))
        assertEquals("mp4", DownloadNames.extensionOf("Film.1080p.MP4", "mkv"))
        assertEquals("mkv", DownloadNames.extensionOf("Film.2160p", "mkv"))
        assertEquals("mkv", DownloadNames.extensionOf(null, "mkv"))
        assertEquals("mkv", DownloadNames.extensionOf("archive.rar", "mkv"))
    }

    @Test
    fun effectiveProviderExtPreservesOriginalProviderContainer() {
        val d = Download(
            key = "ep:10",
            kind = "episode",
            title = "Show",
            streamId = "10",
            ext = "mkv",
            providerExt = "mp4",
            match = pick,
        )
        assertEquals("mp4", d.effectiveProviderExt())
        assertEquals("mkv", d.copy(providerExt = "").effectiveProviderExt())
    }
}
