package dev.relay.tv.player

import dev.relay.tv.player.DecoderLabel.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DecoderLabelTest {
    @Test
    fun decodersAreNamedByWhatTheyAre() {
        assertEquals(Kind.SOFTWARE, DecoderLabel.kindByName("c2.android.avc.decoder"))
        assertEquals(Kind.SOFTWARE, DecoderLabel.kindByName("OMX.google.h264.decoder"))
        assertEquals(Kind.SOFTWARE, DecoderLabel.kindByName("ffmpeg6.0-ac3"))
        assertEquals(Kind.HARDWARE, DecoderLabel.kindByName("c2.amlogic.hevc.decoder"))
        assertEquals(Kind.HARDWARE, DecoderLabel.kindByName("OMX.amlogic.avc.decoder.awesome2"))
        assertEquals(Kind.UNKNOWN, DecoderLabel.kindByName("something"))
    }

    @Test
    fun theLineNamesVideoAndAudio() {
        assertEquals(
            "Decoders: video c2.amlogic.hevc.decoder (hardware)  ·  audio FFmpeg ac3 (software)",
            DecoderLabel.line("c2.amlogic.hevc.decoder", Kind.HARDWARE, "ffmpeg6.0-ac3", Kind.UNKNOWN, "audio/ac3"),
        )
        assertEquals(
            "Decoders: video c2.android.avc.decoder (software)  ·  audio c2.android.aac.decoder (software)",
            DecoderLabel.line("c2.android.avc.decoder", Kind.SOFTWARE, "c2.android.aac.decoder", Kind.SOFTWARE, "audio/mp4a-latm"),
        )
    }

    @Test
    fun dolbyWithNoDecoderGoesToTheReceiver() {
        assertEquals(
            "Decoders: video OMX.mtk.video.decoder.hevc (hardware)  ·  audio passthrough to receiver",
            DecoderLabel.line("OMX.mtk.video.decoder.hevc", Kind.HARDWARE, null, Kind.UNKNOWN, "audio/eac3"),
        )
        assertEquals("Decoders: video x", DecoderLabel.line("x", Kind.UNKNOWN, null, Kind.UNKNOWN, "audio/mp4a-latm"))
        assertNull(DecoderLabel.line(null, Kind.UNKNOWN, null, Kind.UNKNOWN, null))
    }
}
