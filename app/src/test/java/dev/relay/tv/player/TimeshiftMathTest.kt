package dev.relay.tv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimeshiftMathTest {
    private val rate = 1_000_000.0 // bytes per second

    @Test
    fun playingByteIsTheOffsetPlusWhatHasPlayed() {
        assertEquals(5_000_000L + 12_500_000L, TimeshiftMath.playingByte(5_000_000L, 12_500, rate))
        assertEquals(0L, TimeshiftMath.playingByte(0L, 0, rate))
    }

    @Test
    fun behindIsTheRecordedBytesNotYetPlayedInSeconds() {
        assertEquals(30, TimeshiftMath.behindSec(100_000_000L, 70_000_000L, rate))
    }

    @Test
    fun behindIsNeverNegativeAndZeroWhenTheBitrateIsUnknown() {
        assertEquals(0, TimeshiftMath.behindSec(1_000L, 5_000L, rate))
        assertEquals(0, TimeshiftMath.behindSec(100_000_000L, 0L, 0.0))
    }

    @Test
    fun seekingBackMovesEarlierByTheSecondsAsked() {
        val t = TimeshiftMath.seekTarget(70_000_000L, -10, rate, 100_000_000L, 0L)
        assertEquals(60_000_000L - 60_000_000L % 188, t)
    }

    @Test
    fun seekingForwardStopsFiveSecondsShortOfTheNewestByte() {
        val t = TimeshiftMath.seekTarget(70_000_000L, 600, rate, 100_000_000L, 0L)
        assertEquals(95_000_000L - 95_000_000L % 188, t)
    }

    /** The F-03 case: paused well behind live, +30 s would land inside the five-second lead, so it goes live. */
    @Test
    fun aForwardSkipEndingNearTheNewestByteGoesLive() {
        // 1 MB/s: playing 28 s behind, +30 s asks for 2 s past the newest byte.
        assertTrue(TimeshiftMath.goesLive(72_000_000L, 30, rate, 100_000_000L))
        // Asking for exactly five seconds short of the newest byte is already live.
        assertTrue(TimeshiftMath.goesLive(65_000_000L, 30, rate, 100_000_000L))
        assertEquals(95_000_000L - 95_000_000L % 188, TimeshiftMath.liveTarget(rate, 100_000_000L, 0L))
    }

    @Test
    fun aForwardSkipThatStaysBehindLiveIsAnOrdinarySeek() {
        // 60 s behind, +30 s lands 30 s behind: not live, and not clamped.
        assertFalse(TimeshiftMath.goesLive(40_000_000L, 30, rate, 100_000_000L))
        assertEquals(70_000_000L - 70_000_000L % 188, TimeshiftMath.seekTarget(40_000_000L, 30, rate, 100_000_000L, 0L))
        // Backwards never goes live, however close to the newest byte it starts.
        assertFalse(TimeshiftMath.goesLive(99_000_000L, -10, rate, 100_000_000L))
        // An unknown bitrate decides nothing.
        assertFalse(TimeshiftMath.goesLive(99_000_000L, 30, 0.0, 100_000_000L))
    }

    @Test
    fun liveNeverStartsBeforeTheOldestByteKept() {
        // Only three seconds recorded so far: live starts at the oldest whole packet.
        val t = TimeshiftMath.liveTarget(rate, 3_000_000L, 1_000_001L)
        assertTrue(t >= 1_000_001L)
        assertEquals(0L, t % TimeshiftMath.TS_PACKET)
    }

    @Test
    fun seekingBackStopsAtTheOldestByteStillKept() {
        val t = TimeshiftMath.seekTarget(10_000_000L, -600, rate, 100_000_000L, 4_000_000L)
        // The first whole packet at or after the oldest byte, never one that starts in a deleted piece.
        assertEquals(4_000_000L - 4_000_000L % 188 + 188, t)
    }

    @Test
    fun theEarliestRewindIsPacketAlignedAndNeverBeforeTheOldestByte() {
        for (first in listOf(0L, 188L * 1000, TimeshiftBuffer.SEG, TimeshiftBuffer.SEG * 7, 4_000_001L)) {
            val t = TimeshiftMath.seekTarget(first + 5_000_000L, -3600, rate, first + 90_000_000L, first)
            assertEquals(0L, t % TimeshiftMath.TS_PACKET)
            assertTrue("$t before $first", t >= first)
            assertTrue(t < first + TimeshiftMath.TS_PACKET)
        }
    }

    @Test
    fun seekTargetsLandOnTsPacketBoundaries() {
        val t = TimeshiftMath.seekTarget(70_000_017L, -7, rate, 100_000_000L, 0L)
        assertEquals(0L, t % TimeshiftMath.TS_PACKET)
    }

    @Test
    fun aHugeForwardSkipGoesLiveAndLandsWhereLiveDoes() {
        assertTrue(TimeshiftMath.goesLive(70_000_000L, Int.MAX_VALUE / 4, rate, 100_000_000L))
        val clamped = TimeshiftMath.seekTarget(70_000_000L, Int.MAX_VALUE / 4, rate, 100_000_000L, 0L)
        assertEquals(TimeshiftMath.liveTarget(rate, 100_000_000L, 0L), clamped)
    }

    @Test
    fun nothingShowsWhilePlayingAtLive() {
        assertNull(TimeshiftMath.barText(0, paused = false, tv = true))
        assertNull(TimeshiftMath.barText(3, paused = false, tv = false))
        // Back at live after a fast-forward sits five seconds behind the newest byte: still no bar.
        assertNull(TimeshiftMath.barText(TimeshiftMath.LIVE_LEAD_SEC, paused = false, tv = true))
        assertNull(TimeshiftMath.barText(TimeshiftMath.AT_LIVE_SEC, paused = false, tv = true))
        assertEquals("0:08 behind live", TimeshiftMath.barText(TimeshiftMath.AT_LIVE_SEC + 1, paused = false, tv = false))
    }

    @Test
    fun barShowsTheDelayWhenPlayingBehind() {
        assertEquals("1:05 behind live   ◀ −10s   ▶ +30s", TimeshiftMath.barText(65, paused = false, tv = true))
        assertEquals("1:05 behind live", TimeshiftMath.barText(65, paused = false, tv = false))
    }

    @Test
    fun pausedAlwaysShowsAndTvAddsThePlayHint() {
        assertEquals("⏸  Paused · 0:00 behind live   ◀ −10s   ▶ +30s   OK play", TimeshiftMath.barText(0, paused = true, tv = true))
        assertEquals("⏸  Paused · 0:02 behind live", TimeshiftMath.barText(2, paused = true, tv = false))
    }

    @Test
    fun anHourOrMoreBehindShowsHours() {
        assertEquals("1:01:01 behind live", TimeshiftMath.barText(3661, paused = false, tv = false))
    }
}
