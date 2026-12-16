package dev.relay.tv.player

/** The arithmetic behind pause and rewind on live TV, apart from the player so it can be tested. */
object TimeshiftMath {
    /** MPEG-TS packets are 188 bytes; a seek has to start on a packet boundary. */
    const val TS_PACKET = 188

    /** Byte position of what's on screen now, estimated from the recording's average bitrate. */
    fun playingByte(offset: Long, positionMs: Long, bytesPerSecond: Double): Long =
        offset + (positionMs / 1000.0 * bytesPerSecond).toLong()

    /** How many seconds the picture is behind the live edge (0 while the bitrate is unknown). */
    fun behindSec(written: Long, playingByte: Long, bytesPerSecond: Double): Int {
        if (bytesPerSecond <= 0) return 0
        return ((written - playingByte) / bytesPerSecond).toInt().coerceAtLeast(0)
    }

    /**
     * The closest a restart may come to the newest byte written. Playing again from the buffer starts at a
     * random byte, so the picture waits for the next keyframe, which is still arriving in real time; two
     * seconds of lead left fast-forward to live stuck "buffering", five are enough to start at once.
     */
    const val LIVE_LEAD_SEC = 5

    /** Within this many seconds of the newest byte the picture counts as live: no "behind live" bar, live keys. */
    const val AT_LIVE_SEC = LIVE_LEAD_SEC + 2

    /**
     * True when skipping [deltaSec] forward would land within [LIVE_LEAD_SEC] of the newest byte: the viewer is
     * going back to live. Decided on the requested target, before it is clamped, so a skip of +30 s from a little
     * behind live goes live instead of being pulled back to a place just short of it.
     */
    fun goesLive(playingByte: Long, deltaSec: Int, bytesPerSecond: Double, written: Long): Boolean {
        if (deltaSec <= 0 || bytesPerSecond <= 0) return false
        val requested = playingByte + (deltaSec * bytesPerSecond).toLong()
        return requested >= written - (LIVE_LEAD_SEC * bytesPerSecond).toLong()
    }

    /** Where "live" starts: [LIVE_LEAD_SEC] before the newest byte, on a packet boundary, never before the oldest kept. */
    fun liveTarget(bytesPerSecond: Double, written: Long, firstAvailable: Long): Long =
        aligned(written - (LIVE_LEAD_SEC * bytesPerSecond).toLong(), firstAvailable)

    /**
     * Where to start playing after skipping [deltaSec] seconds (negative is back): never closer than
     * [LIVE_LEAD_SEC] to the newest byte, never before the oldest byte still kept. The answer is on a
     * packet boundary; at the oldest end it is the first whole packet still kept, not one that starts
     * in a piece already deleted. A forward skip that [goesLive] should use [liveTarget] instead.
     */
    fun seekTarget(playingByte: Long, deltaSec: Int, bytesPerSecond: Double, written: Long, firstAvailable: Long): Long {
        val floor = written - (LIVE_LEAD_SEC * bytesPerSecond).toLong()
        return aligned((playingByte + (deltaSec * bytesPerSecond).toLong()).coerceAtMost(floor), firstAvailable)
    }

    private fun aligned(byte: Long, firstAvailable: Long): Long {
        val target = byte.coerceAtLeast(firstAvailable)
        val aligned = target - target % TS_PACKET
        return if (aligned < firstAvailable) aligned + TS_PACKET else aligned
    }

    /** The text over the video, or null when there is nothing to show (playing and within [AT_LIVE_SEC] of live). */
    fun barText(behindSec: Int, paused: Boolean, tv: Boolean): String? {
        if (!paused && behindSec <= AT_LIVE_SEC) return null
        val t = if (behindSec >= 3600) "%d:%02d:%02d".format(behindSec / 3600, behindSec / 60 % 60, behindSec % 60)
        else "%d:%02d".format(behindSec / 60, behindSec % 60)
        val hints = if (tv) "   ◀ −10s   ▶ +30s" + (if (paused) "   OK play" else "") else ""
        return (if (paused) "⏸  Paused · " else "") + "$t behind live$hints"
    }
}
