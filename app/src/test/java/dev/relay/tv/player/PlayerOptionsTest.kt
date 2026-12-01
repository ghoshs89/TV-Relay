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
}
