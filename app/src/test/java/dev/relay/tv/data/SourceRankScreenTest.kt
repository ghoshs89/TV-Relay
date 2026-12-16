package dev.relay.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Plan 12: copies ranked by what the screen shows, where the sound goes, and which decoders exist. */
class SourceRankScreenTest {
    private fun copy(id: String, t: MediaTraits) =
        Source(id, Source.Origin.ADDON, "Add-on", Source.Kind.Iptv(id), t, Source.Readiness.READY, id)

    private val sdr = copy("sdr", MediaTraits(height = 2160, video = VideoCodec.HEVC))
    private val hdr10 = copy("hdr10", MediaTraits(height = 2160, hdr = Hdr.HDR10, video = VideoCodec.HEVC))
    private val dv = copy("dv", MediaTraits(height = 2160, hdr = Hdr.DOLBY_VISION, dvProfile = 8, video = VideoCodec.HEVC))
    private val plus = copy("plus", MediaTraits(height = 2160, hdr = Hdr.HDR10_PLUS, video = VideoCodec.HEVC))
    private val tv = DeviceCaps(dolbyVision = true, hevc = true, av1 = true)

    private fun order(caps: DeviceCaps, vararg s: Source) = SourceRank.rank(s.toList(), caps).map { it.id }

    @Test
    fun onAnSdrScreenHdrCopiesComeAfterSdrOnes() {
        val sdrScreen = tv.copy(screenHdr = emptySet())
        assertEquals("sdr", order(sdrScreen, hdr10, dv, sdr).first())
    }

    @Test
    fun dolbyVisionLeadsOnlyWithADolbyVisionScreenAndDecoder() {
        assertEquals("dv", order(tv.copy(screenHdr = setOf(Hdr.DOLBY_VISION, Hdr.HDR10)), hdr10, sdr, dv).first())
        // An HDR10 screen: Dolby Vision shows as its HDR10 base layer, level with HDR10, never above it.
        val hdr10Only = tv.copy(screenHdr = setOf(Hdr.HDR10))
        assertEquals(SourceRank.shownHdr(Hdr.DOLBY_VISION, hdr10Only), Hdr.HDR10)
        assertEquals(Hdr.HDR10, SourceRank.shownHdr(Hdr.HDR10_PLUS, hdr10Only))
        assertEquals("plus", order(tv.copy(screenHdr = setOf(Hdr.HDR10_PLUS, Hdr.HDR10)), hdr10, plus, sdr).first())
    }

    @Test
    fun anUnknownScreenKeepsTheOldOrder() {
        assertEquals(listOf("dv", "hdr10", "sdr"), order(tv, sdr, hdr10, dv))
    }

    @Test
    fun atmosCountsOnlyWhenItReachesTheReceiver() {
        val atmos = copy("atmos", MediaTraits(height = 1080, audio = AudioCodec.EAC3, atmos = true, channels = 6))
        val plain = copy("plain", MediaTraits(height = 1080, audio = AudioCodec.EAC3, channels = 8))
        assertEquals("atmos", order(tv.copy(atmosPassthrough = true), plain, atmos).first())
        assertEquals("plain", order(tv.copy(atmosPassthrough = false), atmos, plain).first())
    }

    @Test
    fun hevcWithoutAHardwareDecoderPlaysInSoftwareUpTo1080p() {
        val phone = DeviceCaps(dolbyVision = false, hevc = false, av1 = false)
        val hevc1080 = MediaTraits(height = 1080, video = VideoCodec.HEVC)
        val hevc4k = MediaTraits(height = 2160, video = VideoCodec.HEVC)
        assertTrue(SourceRank.playable(hevc1080, phone))
        assertFalse(SourceRank.playable(hevc4k, phone))
        assertTrue(SourceRank.needsSoftwareVideo(hevc1080, phone))
        // A copy the hardware plays comes first, even at a lower resolution.
        val h264 = copy("h264", MediaTraits(height = 720, video = VideoCodec.H264))
        assertEquals(listOf("h264", "hevc"), order(phone, copy("hevc", hevc1080), h264))
        // AV1 has no software decoder in Relay's FFmpeg build.
        assertFalse(SourceRank.playable(MediaTraits(height = 1080, video = VideoCodec.AV1), phone))
    }
}
