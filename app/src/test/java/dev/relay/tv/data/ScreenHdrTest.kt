package dev.relay.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScreenHdrTest {
    @Test fun nothingReportedAnywhereIsUnknownNotSdr() {
        assertNull(ScreenHdr.merge(null))
        assertNull(ScreenHdr.merge(emptyList()))
        assertNull(ScreenHdr.merge(listOf(99)))
    }

    @Test fun typesFromEveryPlaceAreJoined() {
        // Display caps empty, current (SDR menu) mode empty, the 4K mode says HDR10 and Dolby Vision.
        val raw = emptyList<Int>() + emptyList() + listOf(ScreenHdr.HDR10, ScreenHdr.DOLBY_VISION, ScreenHdr.HDR10)
        assertEquals(setOf(Hdr.HDR10, Hdr.DOLBY_VISION), ScreenHdr.merge(raw))
    }

    @Test fun unknownScreenRanksHdrAsBefore() {
        val caps = DeviceCaps(dolbyVision = false, hevc = true, av1 = false, screenHdr = ScreenHdr.merge(emptyList()))
        assertEquals(Hdr.HDR10, SourceRank.shownHdr(Hdr.HDR10, caps))
    }

    @Test fun namesInOrder() {
        assertEquals("Dolby Vision, HDR10, HLG", ScreenHdr.names(setOf(Hdr.HLG, Hdr.HDR10, Hdr.DOLBY_VISION)))
    }
}
