package dev.relay.tv.player

import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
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
    fun liveCatchesUpOnlyAfterAStallTheViewerDidNotChoose() {
        assertTrue(LiveCatchUp.shouldJump(behindSec = 16, playing = true, viewerShifted = false, rebuffered = true))
        assertFalse(LiveCatchUp.shouldJump(15, true, false, true))
        assertFalse("paused or gone back on purpose", LiveCatchUp.shouldJump(120, true, true, true))
        assertFalse("paused", LiveCatchUp.shouldJump(120, false, false, true))
        // After going back to live a long way into the buffer, the estimate drifts with the average bitrate: with no
        // stall since, a large "behind" figure is not a lag and must not restart the stream.
        assertFalse("no stall since playback was placed", LiveCatchUp.shouldJump(40, true, false, false))
    }

    @Test
    fun aStillOrSlideChannelNeverArmsTheFrozenPictureWatch() {
        val watch = FrozenPictureWatch(clock = clock)
        // A radio channel's logo: a new frame every 3 s for two minutes. Never "frozen", never reconnected.
        var frames = 0
        for (t in 0..120) {
            now = 1_000L + t * 1_000L
            if (t % 3 == 0) frames++
            assertFalse("sparse video at t=$t s must not count as frozen", watch.tick(true, frames))
        }
        assertEquals(0, watch.fires)
    }

    @Test
    fun aFrozenPictureReconnectsAtMostTwicePerChannelEvenThoughReadyComesBetween() {
        val watch = FrozenPictureWatch(clock = clock)
        var frames = 0
        fun play(seconds: Int) {
            repeat(seconds) { now += 1_000; frames += 25; watch.tick(true, frames) }
        }
        fun freeze(): Boolean {
            var fired = false
            repeat(8) { now += 1_000; if (watch.tick(true, frames)) fired = true }
            return fired
        }
        now = 1_000
        play(3); assertTrue("first freeze is caught", freeze())
        watch.reset() // the reconnect reaches READY
        play(3); assertTrue("second freeze is caught", freeze())
        watch.reset()
        play(3); assertFalse("third: the watch has given up on this channel", freeze())
        assertTrue(watch.off)
        watch.newChannel()
        play(3); assertTrue("another channel is watched again", freeze())
    }

    @Test
    fun timedRetriesBackOffAndStop() {
        now = 1_000
        val backoff = RetryBackoff(clock, firstMs = 15_000, maxMs = 60_000, maxTries = 3)
        assertTrue(backoff.mayTry("ep:2"))
        backoff.failed("ep:2")
        now = 2_000; assertFalse("not again a second later", backoff.mayTry("ep:2"))
        now = 16_000; assertTrue(backoff.mayTry("ep:2"))
        backoff.failed("ep:2")
        now = 31_000; assertFalse("the wait doubled to 30 s", backoff.mayTry("ep:2"))
        now = 46_000; assertTrue(backoff.mayTry("ep:2"))
        backoff.failed("ep:2")
        now = 1_000_000; assertFalse("three tries and no more", backoff.mayTry("ep:2"))
        assertTrue("another episode starts afresh", backoff.mayTry("ep:3"))
        backoff.forget()
        assertTrue(backoff.mayTry("ep:2"))
    }

    @Test fun readyWithTransientFocusLossResetsTheWatchAndUnsuppressedVideoCanStillFreeze() {
        val watch = FrozenPictureWatch(clock)
        // Ask Media3 for the playing flag without creating a Looper or a decoder on the host JVM.
        val isPlaying = SimpleBasePlayer::class.java.getDeclaredMethod("isPlaying", SimpleBasePlayer.State::class.java)
        isPlaying.isAccessible = true
        fun tick(frames: Int, suppression: Int = Player.PLAYBACK_SUPPRESSION_REASON_NONE,
                 state: Int = Player.STATE_READY, playWhenReady: Boolean = true): Boolean {
            val playback = SimpleBasePlayer.State.Builder()
                .setPlaylist(listOf(SimpleBasePlayer.MediaItemData.Builder("live").build()))
                .setPlaybackState(state)
                .setPlayWhenReady(playWhenReady, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                .setPlaybackSuppressionReason(suppression)
                .build()
            val playing = isPlaying.invoke(null, playback) as Boolean
            return watch.tick(FrozenPictureWatch.eligible(playing, firstFrame = true, videoSelected = true), frames)
        }
        assertFalse(tick(0))
        now = 1000
        assertFalse(tick(30))
        now = 7000
        assertFalse(tick(30, Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS))
        now = 14000
        assertFalse(tick(30))
        now = 15000
        assertFalse(tick(60))
        now = 21000
        assertTrue(tick(60))
        assertFalse(tick(60, playWhenReady = false))
        assertFalse(tick(60, state = Player.STATE_BUFFERING))
    }
}
