package dev.relay.tv.player

import dev.relay.tv.data.DeviceTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BufferPlanTest {
    @Test
    fun liveKeepsACushionAgainstNetworkHiccups() {
        val live = BufferPlan.forLive(true)
        val movie = BufferPlan.forLive(false)
        assertEquals(2_500, live.startMs)
        assertEquals(5_000, live.afterStallMs)
        assertEquals(2_000, movie.startMs)
        assertEquals(4_000, movie.afterStallMs)
        // A live stream can't read far ahead, so what it holds before playing is all it has against a hiccup.
        assertTrue(live.startMs > movie.startMs && live.afterStallMs > movie.afterStallMs)
    }

    @Test
    fun bothKeepTheSameReadAhead() {
        assertEquals(BufferPlan.forLive(true).minMs, BufferPlan.forLive(false).minMs)
        assertEquals(BufferPlan.forLive(true).maxMs, BufferPlan.forLive(false).maxMs)
    }

    @Test
    fun theStartBufferIsNeverLargerThanTheMinimumReadAhead() {
        // DefaultLoadControl rejects a playback buffer larger than the minimum buffer.
        for (live in listOf(true, false)) {
            val p = BufferPlan.forLive(live)
            assertTrue(p.startMs <= p.minMs && p.afterStallMs <= p.minMs)
        }
    }

    @Test
    fun lowRamDeviceCapsBufferAt32Mb() {
        assertEquals(BufferPlan.LOW_RAM_BYTES, BufferPlan.targetBytes(DeviceTier.STANDARD, lowRam = true))
        assertEquals(BufferPlan.LOW_RAM_BYTES, BufferPlan.targetBytes(DeviceTier.fast(8, 120f), lowRam = true))
    }

    @Test
    fun standardTvCapsBufferAt64Mb() {
        assertEquals(BufferPlan.STANDARD_TV_BYTES, BufferPlan.targetBytes(DeviceTier.STANDARD, lowRam = false))
    }

    @Test
    fun fastDeviceKeepsMedia3DefaultByteBudget() {
        assertEquals(BufferPlan.UNBOUNDED_BYTES, BufferPlan.targetBytes(DeviceTier.fast(8, 120f), lowRam = false))
    }

    @Test
    fun capLimitedTriggersOnlyWhenLoadingPausedAtByteCapBeforeMaxDuration() {
        assertTrue(
            BufferPlan.capLimited(
                keepLoading = false,
                allocatedBytes = BufferPlan.STANDARD_TV_BYTES,
                capBytes = BufferPlan.STANDARD_TV_BYTES,
                bufferedUs = 20_000_000L,
                maxMs = 60_000,
            ),
        )
        assertFalse(
            BufferPlan.capLimited(
                keepLoading = true,
                allocatedBytes = BufferPlan.STANDARD_TV_BYTES,
                capBytes = BufferPlan.STANDARD_TV_BYTES,
                bufferedUs = 20_000_000L,
                maxMs = 60_000,
            ),
        )
        assertFalse(
            BufferPlan.capLimited(
                keepLoading = false,
                allocatedBytes = 10_000_000,
                capBytes = BufferPlan.STANDARD_TV_BYTES,
                bufferedUs = 20_000_000L,
                maxMs = 60_000,
            ),
        )
        assertFalse(
            BufferPlan.capLimited(
                keepLoading = false,
                allocatedBytes = BufferPlan.STANDARD_TV_BYTES,
                capBytes = BufferPlan.STANDARD_TV_BYTES,
                bufferedUs = 60_000_000L,
                maxMs = 60_000,
            ),
        )
        assertFalse(
            BufferPlan.capLimited(
                keepLoading = false,
                allocatedBytes = BufferPlan.STANDARD_TV_BYTES,
                capBytes = BufferPlan.UNBOUNDED_BYTES,
                bufferedUs = 20_000_000L,
                maxMs = 60_000,
            ),
        )
    }

    @Test
    fun aStandardTvWithTwoGigabytesGetsTheSmallerCapAndThreeGigabytesGetsStandardCap() {
        assertEquals(BufferPlan.SMALL_RAM_TV_BYTES, BufferPlan.targetBytes(DeviceTier.STANDARD, lowRam = false, totalRamMb = 1917))
        assertEquals(BufferPlan.SMALL_RAM_TV_BYTES, BufferPlan.targetBytes(DeviceTier.STANDARD, lowRam = false, totalRamMb = 2559))
        assertEquals(BufferPlan.STANDARD_TV_BYTES, BufferPlan.targetBytes(DeviceTier.STANDARD, lowRam = false, totalRamMb = 2560))
        assertEquals(BufferPlan.STANDARD_TV_BYTES, BufferPlan.targetBytes(DeviceTier.STANDARD, lowRam = false, totalRamMb = 2928))
        assertEquals(BufferPlan.STANDARD_TV_BYTES, BufferPlan.targetBytes(DeviceTier.STANDARD, lowRam = false, totalRamMb = 3900))
        assertEquals(BufferPlan.LOW_RAM_BYTES, BufferPlan.targetBytes(DeviceTier.STANDARD, lowRam = true, totalRamMb = 1917))
        assertEquals(BufferPlan.UNBOUNDED_BYTES, BufferPlan.targetBytes(DeviceTier.fast(8, 120f), lowRam = false, totalRamMb = 1917))
    }
}
