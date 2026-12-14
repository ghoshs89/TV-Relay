package dev.relay.tv.sources

import dev.relay.tv.data.DeviceCaps
import dev.relay.tv.data.Hdr
import dev.relay.tv.data.MediaTraits
import dev.relay.tv.data.Source
import dev.relay.tv.data.SourcePolicy
import dev.relay.tv.data.SourceRank
import dev.relay.tv.data.VideoCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SourcePolicyTest {

    private val caps = DeviceCaps(dolbyVision = true, hevc = true, av1 = true)

    private fun direct(
        id: String,
        url: String = "https://good.example/$id.mkv",
        height: Int? = 1080,
        hdr: Hdr = Hdr.SDR,
        sizeBytes: Long? = null,
        langs: List<String> = emptyList(),
        readiness: Source.Readiness = Source.Readiness.READY,
        origin: Source.Origin = Source.Origin.ADDON,
    ) = Source(
        id = id,
        origin = origin,
        originName = origin.name,
        kind = if (origin == Source.Origin.IPTV) Source.Kind.Iptv(id) else Source.Kind.DirectUrl(url),
        traits = MediaTraits(height = height, hdr = hdr, sizeBytes = sizeBytes, languages = langs, video = VideoCodec.HEVC),
        readiness = readiness,
        label = id,
    )

    @Test
    fun maxHeightDemotesCopiesAboveCap() {
        val uhd = direct("uhd", height = 2160)
        val fhd = direct("fhd", height = 1080)
        val ranked = SourceRank.rank(listOf(uhd, fhd), caps, policy = SourcePolicy(maxHeight = 1080))
        assertEquals(listOf("fhd", "uhd"), ranked.map { it.id })
    }

    @Test
    fun preferredLangsOrdersMatchingLanguagesFirst() {
        val en = direct("en", height = 2160, langs = listOf("ENG"))
        val bn = direct("bn", height = 1080, langs = listOf("BEN"))
        val hi = direct("hi", height = 1080, langs = listOf("HIN"))
        val ranked = SourceRank.rank(
            listOf(en, hi, bn),
            caps,
            policy = SourcePolicy(preferredLangs = listOf("BEN", "HIN")),
        )
        assertEquals(listOf("bn", "hi", "en"), ranked.map { it.id })
    }

    @Test
    fun preferReliabilityAndSmallerChangeRankingOrder() {
        val unverified4k = direct("unv4k", height = 2160, sizeBytes = 20_000_000_000L, readiness = Source.Readiness.UNVERIFIED)
        val ready1080 = direct("rdy1080", height = 1080, sizeBytes = 4_000_000_000L, readiness = Source.Readiness.READY)
        val small720 = direct("small720", height = 720, sizeBytes = 1_000_000_000L, readiness = Source.Readiness.UNVERIFIED)

        val quality = SourceRank.rank(listOf(small720, ready1080, unverified4k), caps, policy = SourcePolicy(prefer = "quality"))
        assertEquals("unv4k", quality.first().id)

        val reliable = SourceRank.rank(listOf(small720, unverified4k, ready1080), caps, policy = SourcePolicy(prefer = "reliability"))
        assertEquals("rdy1080", reliable.first().id)

        val smaller = SourceRank.rank(listOf(unverified4k, ready1080, small720), caps, policy = SourcePolicy(prefer = "smaller"))
        assertEquals("small720", smaller.first().id)
    }

    @Test
    fun failedHostsAreDemoted() {
        val badHost = direct("bad", url = "https://bad.cdn.example/video.mkv", height = 2160)
        val okHost = direct("ok", url = "https://ok.cdn.example/video.mkv", height = 1080)
        val ranked = SourceRank.rank(
            listOf(badHost, okHost),
            caps,
            policy = SourcePolicy(failedHosts = setOf("BAD.CDN.EXAMPLE")),
        )
        assertEquals(listOf("ok", "bad"), ranked.map { it.id })
    }

    @Test
    fun playDecisionRespectsAskSmartAutoAndNeverAutoPlaysNeedsFetch() {
        val iptv = direct("iptv", origin = Source.Origin.IPTV, readiness = Source.Readiness.IPTV, height = 1080)
        val fetch4k = direct("fetch4k", origin = Source.Origin.ADDON, readiness = Source.Readiness.NEEDS_FETCH, height = 2160)

        // When IPTV ranks best: smart & auto play IPTV, ask chooses source.
        val iptvFirst = listOf(iptv, fetch4k)
        assertTrue(SourceRank.playDecision(iptvFirst, SourcePolicy(playPolicy = "smart")) is SourceRank.PlayDecision.PlayIptv)
        assertTrue(SourceRank.playDecision(iptvFirst, SourcePolicy(playPolicy = "auto")) is SourceRank.PlayDecision.PlayIptv)
        assertEquals(SourceRank.PlayDecision.ChooseSource, SourceRank.playDecision(iptvFirst, SourcePolicy(playPolicy = "ask")))
        assertEquals(SourceRank.PlayDecision.ChooseSource, SourceRank.playDecision(iptvFirst, SourcePolicy(playPolicy = "always_ask")))

        // When NEEDS_FETCH ranks first: never auto-plays (ChooseSource even under smart/auto).
        val fetchFirst = listOf(fetch4k, iptv)
        assertEquals(SourceRank.PlayDecision.ChooseSource, SourceRank.playDecision(fetchFirst, SourcePolicy(playPolicy = "smart")))
        assertEquals(SourceRank.PlayDecision.ChooseSource, SourceRank.playDecision(fetchFirst, SourcePolicy(playPolicy = "auto")))
    }

    @Test
    fun recommendedIndexRequiresReadyOrIptvAndPlayable() {
        val ready = direct("r", readiness = Source.Readiness.READY)
        val iptv = direct("i", origin = Source.Origin.IPTV, readiness = Source.Readiness.IPTV)
        val unverified = direct("u", readiness = Source.Readiness.UNVERIFIED)
        val fetch = direct("f", readiness = Source.Readiness.NEEDS_FETCH)
        val av1Only = direct("av1", readiness = Source.Readiness.READY).copy(
            traits = MediaTraits(height = 2160, video = VideoCodec.AV1),
        )

        assertEquals(0, SourceRank.recommendedIndex(listOf(ready), caps))
        assertEquals(0, SourceRank.recommendedIndex(listOf(iptv), caps))
        assertEquals(-1, SourceRank.recommendedIndex(listOf(unverified), caps))
        assertEquals(-1, SourceRank.recommendedIndex(listOf(fetch), caps))
        assertEquals(-1, SourceRank.recommendedIndex(emptyList(), caps))
        assertEquals(-1, SourceRank.recommendedIndex(listOf(av1Only), caps.copy(av1 = false)))
    }
}
