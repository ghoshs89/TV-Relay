package dev.relay.tv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Plan 12: live channels that freeze reconnect sooner, notice a stopped picture, and change version. */
class LiveFreezeTest {
    private var now = 0L
    private val clock = { now }

    @Test
    fun theFirstLiveReconnectComesAfterSixSecondsThenTwenty() {
        var stalls = 0
        // A real clock is never 0 (the watchdog's "not started").
        now = 1_000
        val watch = StallWatchdog({ StallWatchdog.liveLimit(stalls) }, clock)
        assertFalse(watch.tick(buffering = true))
        now = 6_999; assertFalse(watch.tick(true))
        now = 7_000; assertTrue("first reconnect at 6 s", watch.tick(true))
        stalls = 1
        now = 7_001; assertFalse(watch.tick(true))
        now = 20_000; assertFalse(watch.tick(true))
        now = 27_001; assertTrue("later reconnects at 20 s", watch.tick(true))
        assertEquals(6_000L, StallWatchdog.liveLimit(0))
        assertEquals(20_000L, StallWatchdog.liveLimit(2))
    }

    @Test
    fun aPictureThatStopsWhilePlayingIsNoticedAfterFiveSeconds() {
        val watch = FrozenPictureWatch(clock = clock)
        assertFalse(watch.tick(shouldMove = true, framesDrawn = 10))
        now = 1_000; assertFalse(watch.tick(true, 35))
        now = 5_999; assertFalse(watch.tick(true, 35))
        now = 6_000; assertTrue(watch.tick(true, 35))
    }

    @Test
    fun aMovingOrPausedPictureIsNeverFrozen() {
        val watch = FrozenPictureWatch(clock = clock)
        for (i in 0..20) {
            now = i * 1_000L
            assertFalse(watch.tick(true, i * 25))
        }
        // Paused (or buffering, or no video track): not counted, and counting starts again afterwards.
        for (i in 21..40) {
            now = i * 1_000L
            assertFalse(watch.tick(false, 500))
        }
        now = 41_000; assertFalse(watch.tick(true, 500))
        now = 45_000; assertFalse(watch.tick(true, 500))
        assertFalse("no frame count (no video decoder yet)", watch.tick(true, null))
    }

    @Test
    fun theSecondFreezeInAMinuteChangesVersion() {
        val freezes = LiveFreezes(clock)
        now = 0; assertFalse(freezes.record())
        now = 59_000; assertTrue(freezes.record())
        freezes.clear()
        now = 100_000; assertFalse(freezes.record())
        now = 161_000; assertFalse("more than a minute apart", freezes.record())
    }

    @Test
    fun liveCatchesUpOnlyWhenTheViewerDidNotChooseToBeBehind() {
        assertTrue(LiveCatchUp.shouldJump(behindSec = 16, playing = true, viewerShifted = false))
        assertFalse(LiveCatchUp.shouldJump(15, true, false))
        assertFalse("paused or gone back on purpose", LiveCatchUp.shouldJump(120, true, true))
        assertFalse("paused", LiveCatchUp.shouldJump(120, false, false))
    }
}
