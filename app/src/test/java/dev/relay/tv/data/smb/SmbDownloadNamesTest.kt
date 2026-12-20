package dev.relay.tv.data.smb

import dev.relay.tv.data.DownloadNames
import org.junit.Assert.*
import org.junit.Test

class SmbDownloadNamesTest {
    @Test fun trimsAfterTruncationAndRemovesIsoControls() {
        val prefix = "a".repeat(79)
        for ((input, clean) in listOf(
            " . Title . " to "Title", "$prefix plus" to prefix, "$prefix.more" to prefix,
            "A\u001f\u007f\u0085\u009f B" to "A B", " . . " to "Untitled", "\u00a0Title\u00a0" to "Title",
        )) {
            assertEquals(clean, DownloadNames.clean(input))
            assertTrue(SmbDownloadSink.validPath(DownloadNames.movie(input, null, "MKV")))
            assertTrue(SmbDownloadSink.validPath(DownloadNames.episode(input, 1, 2, input, ".MP4")))
        }
    }

    @Test fun extensionUsesTheSmbLeafRules() {
        for ((input, clean) in listOf(
            " .MKV " to "mkv", ".pArT" to "mp4", "part" to "mp4", " " to "mp4",
            "Ü" to "mp4", "1234567890ABC" to "1234567890ab",
        )) {
            assertEquals(clean, DownloadNames.extension(input))
            assertTrue(SmbDownloadSink.validPath(DownloadNames.movie("Title .", "2025", input)))
            assertTrue(SmbDownloadSink.validPath(DownloadNames.episode("Show .", 1, 1, "Episode", input)))
        }
    }
}
