package dev.relay.tv.player

import dev.relay.tv.data.PlayItem
import org.junit.Assert.*
import org.junit.Test

class PlaybackRecoveryTest {
    @Test fun failedSwitchCannotPropagateItsMatchOrCompleteOldLookups() {
        val original = PlayItem("ep:1", "episode", "Show", streamId = "1", ext = "mp4")
        val replacement = original.copy(urls = listOf("new"))
        val gate = BingePrefetch { 0L }
        val old = gate.begin("old")!!
        gate.switching(replacement)
        assertFalse(gate.current(old))
        assertNull(gate.begin("new"))
        gate.switching(null)
        assertFalse(gate.ready(original))
        assertFalse(gate.ready(replacement))
        assertNotNull(gate.begin("old"))
        gate.switching(replacement)
        assertTrue(gate.ready(replacement))
        assertFalse(gate.ready(replacement))
    }

    @Test fun missingEpisodeCoordinatesRetryOnBackoffOnlyForTheCurrentGeneration() {
        var time = 0L
        val gate = BingePrefetch { time }
        assertEquals(2 to 3, episodeCoordinates("S2 E3 · Name"))
        assertNull(episodeCoordinates(null))
        val first = gate.begin("missing")!!
        gate.failed(first)
        assertNull(gate.begin("missing"))
        time = 15_000
        val retry = gate.begin("missing")!!
        gate.failed(first)
        assertNull(gate.begin("missing"))
        gate.failed(retry)
        time += 30_000
        gate.failed(gate.begin("missing")!!)
        time += 60_000
        gate.failed(gate.begin("missing")!!)
        time += 600_000
        assertNull(gate.begin("missing"))
    }

    @Test fun suppressedPlaybackResetsTheArmedWatch() {
        var time = 0L
        val watch = FrozenPictureWatch { time }
        fun tick(playing: Boolean, frames: Int) = watch.tick(FrozenPictureWatch.eligible(playing, true, true), frames)
        assertFalse(tick(true, 0))
        time += 1000
        assertFalse(tick(true, 30))
        time += 6000
        assertFalse(tick(false, 30))
        assertFalse(tick(true, 30))
        assertFalse(FrozenPictureWatch.eligible(true, false, true))
        assertFalse(FrozenPictureWatch.eligible(true, true, false))
    }
}
