package dev.relay.tv.sources

import dev.relay.tv.data.AudioCodec
import dev.relay.tv.data.DeviceCaps
import dev.relay.tv.data.Hdr
import dev.relay.tv.data.MediaTraits
import dev.relay.tv.data.Source
import dev.relay.tv.data.SourceParser
import dev.relay.tv.data.SourceRank
import dev.relay.tv.data.VideoCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourcesTest {
    @Test fun releaseNamesAreRead() {
        val t = SourceParser.traits("Movie.2019.2160p.UHD.BluRay.REMUX.DV.P7.HDR10.HEVC.TrueHD.7.1.Atmos-GRP")
        assertEquals(2160, t.height)
        assertEquals(Hdr.DOLBY_VISION, t.hdr)
        assertEquals(7, t.dvProfile)
        assertEquals(VideoCodec.HEVC, t.video)
        assertEquals(AudioCodec.TRUEHD, t.audio)
        assertTrue(t.atmos)
        assertEquals(8, t.channels)
        assertTrue(t.remux)

        val w = SourceParser.traits("Show S01E02 1080p WEB-DL DDP5.1 H.264 💾 2.4 GB")
        assertEquals(1080, w.height)
        assertEquals(AudioCodec.EAC3, w.audio)
        assertEquals(6, w.channels)
        assertEquals(VideoCodec.H264, w.video)
        assertEquals(2_400_000_000L, w.sizeBytes)
        assertEquals(Hdr.SDR, w.hdr)

        assertEquals(Hdr.HDR10_PLUS, SourceParser.traits("Film 2160p HDR10+ AV1").hdr)
        assertEquals(5, SourceParser.traits("Film.2160p.WEB-DL.DV.Profile.5.HEVC").dvProfile)
        assertNull(SourceParser.traits("Film DVDRip x264").height.takeIf { false })
        assertEquals(Hdr.SDR, SourceParser.traits("Film DVDRip x264").hdr)
        assertEquals("4K DV", SourceParser.badge(t))
    }

    private val noDvTv = DeviceCaps(dolbyVision = false, hevc = true, av1 = false)

    private fun src(id: String, origin: Source.Origin, t: MediaTraits, r: Source.Readiness) =
        Source(id, origin, origin.name, Source.Kind.Iptv(id), t, r, id)

    @Test fun dolbyVisionProfile5IsNeverFirstOnATvWithoutDolbyVision() {
        val p5 = src("p5", Source.Origin.ADDON, MediaTraits(height = 2160, hdr = Hdr.DOLBY_VISION, dvProfile = 5, video = VideoCodec.HEVC), Source.Readiness.READY)
        val p8 = src("p8", Source.Origin.ADDON, MediaTraits(height = 2160, hdr = Hdr.DOLBY_VISION, dvProfile = 8, video = VideoCodec.HEVC), Source.Readiness.READY)
        val iptv = src("iptv", Source.Origin.IPTV, MediaTraits(height = 1080), Source.Readiness.IPTV)
        assertFalse(SourceRank.playable(p5.traits, noDvTv))
        assertTrue(SourceRank.playable(p8.traits, noDvTv))
        assertEquals(listOf("p8", "iptv", "p5"), SourceRank.rank(listOf(p5, iptv, p8), noDvTv).map { it.id })
        // AV1 on a TV without an AV1 decoder goes last too.
        assertFalse(SourceRank.playable(MediaTraits(video = VideoCodec.AV1), noDvTv))
    }

    @Test fun atEqualQualityReadyBeatsIptvBeatsNeedsFetching() {
        val q = MediaTraits(height = 1080)
        val ready = src("ready", Source.Origin.TORBOX, q, Source.Readiness.READY)
        val iptv = src("iptv", Source.Origin.IPTV, q, Source.Readiness.IPTV)
        val fetch = src("fetch", Source.Origin.ADDON, q, Source.Readiness.NEEDS_FETCH)
        assertEquals(listOf("ready", "iptv", "fetch"), SourceRank.rank(listOf(fetch, iptv, ready), noDvTv).map { it.id })
    }

    @Test fun sizeCountsOnlyOnceBandwidthIsMeasured() {
        val remux = src("remux", Source.Origin.TORBOX, MediaTraits(height = 2160, sizeBytes = 60_000_000_000L), Source.Readiness.READY)
        val iptv = src("iptv", Source.Origin.IPTV, MediaTraits(height = 1080), Source.Readiness.IPTV)
        // Unmeasured: the 4K remux still ranks first.
        assertEquals("remux", SourceRank.rank(listOf(iptv, remux), noDvTv, runtimeSec = 7200).first().id)
        // Measured 20 Mbit/s: 60 GB over two hours (~67 Mbit/s) doesn't fit, so IPTV goes first.
        val slow = noDvTv.copy(bandwidthBps = 20_000_000)
        assertEquals("iptv", SourceRank.rank(listOf(iptv, remux), slow, runtimeSec = 7200).first().id)
    }

    @Test fun playStartsIptvOnlyWhenItRanksBest() {
        val iptv = src("iptv", Source.Origin.IPTV, MediaTraits(height = 2160), Source.Readiness.IPTV)
        val tb = src("tb", Source.Origin.TORBOX, MediaTraits(height = 1080), Source.Readiness.READY)
        assertTrue(SourceRank.playDecision(SourceRank.rank(listOf(tb, iptv), noDvTv)) is SourceRank.PlayDecision.PlayIptv)
        val tb4k = src("tb4k", Source.Origin.TORBOX, MediaTraits(height = 2160, hdr = Hdr.HDR10), Source.Readiness.READY)
        assertEquals(SourceRank.PlayDecision.ChooseSource, SourceRank.playDecision(SourceRank.rank(listOf(iptv, tb4k), noDvTv)))
    }

    @Test fun audioTheTvCannotTakeOrDecodeMakesACopyUnplayable() {
        val tv = noDvTv.copy(softwareAudio = emptySet(), passthrough = setOf(AudioCodec.AC3))
        assertFalse(SourceRank.playable(MediaTraits(audio = AudioCodec.TRUEHD), tv))
        assertTrue(SourceRank.playable(MediaTraits(audio = AudioCodec.AC3), tv))
        assertTrue(SourceRank.playable(MediaTraits(audio = AudioCodec.TRUEHD), noDvTv))
    }
}
