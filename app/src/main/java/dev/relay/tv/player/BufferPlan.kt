package dev.relay.tv.player

import dev.relay.tv.data.DeviceTier

/**
 * How much ExoPlayer buffers before it starts and after it stalls. Live keeps a slightly larger cushion than
 * films (see [LIVE_START_MS]): a live stream can't read far ahead, so the start buffer is all it has against a
 * network hiccup. Pure, so the numbers are in one tested place.
 */
data class BufferPlan(
    val minMs: Int,
    val maxMs: Int,
    val startMs: Int,
    val afterStallMs: Int,
) {
    companion object {
        /**
         * Live starts after 2.5 s in hand and resumes after 5 s following a stall. 1 s and 3 s started channels a
         * little sooner but left nothing to ride out a network hiccup, so live froze often; a channel change now
         * takes about 1.5 s longer.
         */
        const val LIVE_START_MS = 2_500
        const val LIVE_AFTER_STALL_MS = 5_000

        /** Leaves Media3's default video byte budget (~128 MB) in place. */
        const val UNBOUNDED_BYTES = -1
        /** Cap on low-RAM devices (`ActivityManager.isLowRamDevice`). */
        const val LOW_RAM_BYTES = 32 * 1024 * 1024
        /** Cap on standard TVs (~20 s of a 25 Mbps 4K channel, staying above the 15 s minimum buffer). */
        const val STANDARD_TV_BYTES = 64 * 1024 * 1024
        /**
         * Cap on standard TVs with under [SMALL_RAM_MB] of RAM (2 GB sticks such as the onn 4K): ~19 s of a
         * 17 Mbps film. With a 260,000-title library already in memory, the 64 MB buffer made the process
         * large enough for Android to close Relay after playback, whereas 3 GB boxes (~2928 MB) can use 64 MB.
         */
        const val SMALL_RAM_TV_BYTES = 40 * 1024 * 1024
        const val SMALL_RAM_MB = 2560

        fun forLive(live: Boolean): BufferPlan =
            if (live) BufferPlan(15_000, 60_000, LIVE_START_MS, LIVE_AFTER_STALL_MS) else BufferPlan(15_000, 60_000, 2_000, 4_000)

        /**
         * Target byte cap for ExoPlayer's load control. Keeps a 60 s 4K stream from holding over
         * 100 MB alongside a 166k-title library on 2 GB TVs, without capping below the 15 s
         * minimum buffer on standard TVs or limiting fast devices.
         */
        fun targetBytes(tier: DeviceTier, lowRam: Boolean, totalRamMb: Long = Long.MAX_VALUE): Int = when {
            lowRam -> LOW_RAM_BYTES
            !tier.fast && totalRamMb < SMALL_RAM_MB -> SMALL_RAM_TV_BYTES
            !tier.fast -> STANDARD_TV_BYTES
            else -> UNBOUNDED_BYTES
        }

        /** True when loading paused because [allocatedBytes] hit [capBytes] before [maxMs] was buffered. */
        fun capLimited(
            keepLoading: Boolean,
            allocatedBytes: Int,
            capBytes: Int,
            bufferedUs: Long,
            maxMs: Int,
        ): Boolean = !keepLoading && capBytes > 0 && allocatedBytes >= capBytes && bufferedUs < maxMs * 1_000L
    }
}
