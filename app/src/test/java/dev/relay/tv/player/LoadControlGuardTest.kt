package dev.relay.tv.player

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The load control the player is built with must answer the Media3 1.8 calls ExoPlayer makes while it is
 * built. A Kotlin wrapper ("by delegate") left getBackBufferDurationUs(PlayerId) on its throwing Java
 * default, so every movie and channel failed to start on TVs (device-check, run 189).
 */
@OptIn(UnstableApi::class)
class LoadControlGuardTest {
    @Test fun cappedLoadControlAnswersTheCallsExoPlayerMakesAtStart() {
        val plan = BufferPlan.forLive(true)
        val load = DefaultLoadControl.Builder()
            .setBufferDurationsMs(plan.minMs, plan.maxMs, plan.startMs, plan.afterStallMs)
            .setTargetBufferBytes(BufferPlan.STANDARD_TV_BYTES)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
        assertTrue(load.getBackBufferDurationUs(PlayerId.UNSET) >= 0)
        load.retainBackBufferFromKeyframe(PlayerId.UNSET)
        assertTrue(load.allocator.totalBytesAllocated >= 0)
    }
}
