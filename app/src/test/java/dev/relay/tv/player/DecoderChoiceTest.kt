package dev.relay.tv.player

import androidx.media3.common.MimeTypes
import org.junit.Assert.assertEquals
import org.junit.Test

class DecoderChoiceTest {
    private data class Dec(val name: String, val hw: Boolean)

    @Test
    fun hardwareDecodersComeFirstInAndroidsOrder() {
        val list = listOf(Dec("c2.android.hevc", false), Dec("OMX.amlogic.hevc", true), Dec("c2.android.hevc2", false), Dec("c2.amlogic.hevc", true))
        assertEquals(listOf("OMX.amlogic.hevc", "c2.amlogic.hevc", "c2.android.hevc", "c2.android.hevc2"), DecoderChoice.hardwareFirst(list) { it.hw }.map { it.name })
    }

    @Test
    fun dolbyVisionFallsBackToHevc() {
        assertEquals(listOf(MimeTypes.VIDEO_DOLBY_VISION), DecoderChoice.dolbyVisionMimes(DecoderChoice.DV_AUTO, hasDolbyVisionDecoder = true))
        assertEquals(listOf(MimeTypes.VIDEO_H265), DecoderChoice.dolbyVisionMimes(DecoderChoice.DV_AUTO, hasDolbyVisionDecoder = false))
        assertEquals(MimeTypes.VIDEO_H265, DecoderChoice.dolbyVisionMimes(DecoderChoice.DV_HEVC, hasDolbyVisionDecoder = true).first())
        assertEquals(listOf(MimeTypes.VIDEO_DOLBY_VISION), DecoderChoice.dolbyVisionMimes(DecoderChoice.DV_OFF, hasDolbyVisionDecoder = false))
    }

    @Test
    fun theOldRefreshRateSettingPicksTheMode() {
        val s = dev.relay.tv.data.Settings()
        assertEquals(FrameRateMode.SEAMLESS, FrameRateMode.of(s))
        assertEquals(FrameRateMode.ALWAYS, FrameRateMode.of(s.copy(matchFrameRate = true)))
        assertEquals(FrameRateMode.OFF, FrameRateMode.of(s.copy(matchFrameRate = true, frameRateMode = "off")))
        assertEquals(FrameRateMode.OFF, FrameRateMode.next(FrameRateMode.ALWAYS))
    }
}
