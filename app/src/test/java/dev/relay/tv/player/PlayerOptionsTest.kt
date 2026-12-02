package dev.relay.tv.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Audio track names in the player options, and the Stats for nerds lines. */
class PlayerOptionsTest {
    private fun audio(mime: String, ch: Int, lang: String?, label: String? = null) =
        Format.Builder().setSampleMimeType(mime).setChannelCount(ch).setLanguage(lang).setLabel(label).setSampleRate(48_000).build()

    @Test fun audioTracksReadAsLanguageFormatAndChannels() {
        assertEquals("Hindi · Dolby Digital+ 5.1", AudioTracks.label(audio(MimeTypes.AUDIO_E_AC3, 6, "hi")))
        assertEquals("English · AAC 2.0", AudioTracks.label(audio(MimeTypes.AUDIO_AAC, 2, "en")))
        assertEquals("English · Dolby Digital+ Atmos 7.1", AudioTracks.label(audio(MimeTypes.AUDIO_E_AC3_JOC, 8, "eng")))
        // The language's English name comes from the system's locale data ("Bengali" or "Bangla").
        val bn = java.util.Locale.forLanguageTag("bn").getDisplayLanguage(java.util.Locale.ENGLISH)
        assertEquals("$bn · TrueHD 7.1 · Director's commentary", AudioTracks.label(audio(MimeTypes.AUDIO_TRUEHD, 8, "bn", "Director's commentary")))
        assertEquals("Unknown language · Dolby Digital 5.1", AudioTracks.label(audio(MimeTypes.AUDIO_AC3, 6, "und")))
    }

    @Test fun statsLinesCoverVideoAudioNetworkBufferAndDrops() {
        val video = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H265).setWidth(3840).setHeight(2160).setFrameRate(23.976f)
            .setAverageBitrate(18_000_000).setPeakBitrate(18_000_000).build()
        val lines = StatsLines.build(
            StatsLines.Snapshot(
                video = video, audio = audio(MimeTypes.AUDIO_E_AC3, 6, "en"),
                videoDecoder = "c2.hw.hevc (hardware)", audioDecoder = null,
                networkBps = 54_000_000, bufferAheadMs = 32_500, droppedFrames = 3,
                source = "AIOStreams · 4K", host = "cdn.example", state = "playing",
            ),
        )
        val text = lines.joinToString("\n")
        assertTrue(text, text.contains("3840×2160@24"))
        assertTrue(text, text.contains("HEVC"))
        assertTrue(text, text.contains("English · Dolby Digital+ 5.1  48.0 kHz"))
        assertTrue(text, text.contains("Connection   54.0 Mbps"))
        assertTrue(text, text.contains("Buffer       32.5 s"))
        assertTrue(text, text.contains("Dropped      3 frames"))
        assertTrue(text, text.contains("AIOStreams · 4K  (cdn.example)"))
        assertEquals(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_AUDIO)
    }

    @Test
    fun streamBadgesComeFromTheRealFormats() {
        val video = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H265).setWidth(3840).setHeight(1600)
            .setColorInfo(androidx.media3.common.ColorInfo.Builder().setColorTransfer(C.COLOR_TRANSFER_ST2084).build()).build()
        val atmos = audio(MimeTypes.AUDIO_E_AC3_JOC, 6, "eng")
        assertEquals(listOf("4k", "hdr10", "atmos", "51"), StreamBadges.of(video, atmos))
        val dv = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION).setWidth(1920).setHeight(800).build()
        assertEquals(listOf("1080p", "dv", "truehd", "71"), StreamBadges.of(dv, audio(MimeTypes.AUDIO_TRUEHD, 8, "eng")))
        assertEquals(emptyList<String>(), StreamBadges.of(null, null))
    }

    @Test
    fun statsSayWhereAFileOnTheDeviceComesFrom() {
        assertEquals("Downloaded", StatsLines.sourceName(external = true, label = "Downloaded"))
        assertEquals("IPTV", StatsLines.sourceName(external = false, label = "Downloaded"))
        assertEquals("Other copy", StatsLines.sourceName(external = true, label = null))
        assertTrue(PlaybackSources.isLocal("file:///storage/emulated/0/Relay/Movies/Heat.mkv"))
        assertTrue(!PlaybackSources.isLocal("https://example.com/movie.mkv"))
        assertTrue(!PlaybackSources.isLocal(null))
    }
}
