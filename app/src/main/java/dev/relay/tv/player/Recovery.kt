package dev.relay.tv.player

/**
 * Decides what the pause-buffer recorder does after each connection to the provider ends.
 *
 * A clean close is not trusted: providers that are overloaded often answer 200 and close the
 * stream immediately. So a connection that delivered little data, or one of several quick
 * disconnects, counts as a failure and moves to the next server. After three full rounds of
 * all servers the recorder gives up and the player falls back to direct playback.
 */
class RecorderPolicy(private val hostCount: Int, private val clock: () -> Long) {

    sealed interface Decision {
        /** Reconnect to the same server. */
        data object Retry : Decision

        /** Move to the next server. */
        data object NextHost : Decision

        data class GiveUp(val reason: String) : Decision
    }

    var host = 0
        private set
    var failures = 0
        private set
    private val quickEnds = ArrayDeque<Long>()

    /**
     * Called when a connection ends. [bytes] received on it, [durationMs] it lasted, and whether
     * it ended with an error (HTTP error, timeout, reset) rather than a clean close.
     */
    fun onEnded(bytes: Long, durationMs: Long, error: Boolean): Decision {
        val healthy = bytes >= MIN_GOOD_BYTES && durationMs >= HEALTHY_MS
        if (healthy) {
            // A long, productive connection: earlier trouble is forgotten.
            failures = 0
            quickEnds.clear()
        }
        val failed = when {
            error || bytes < MIN_GOOD_BYTES -> true
            healthy -> false
            else -> {
                // Real data but a short connection: tolerate a few, not a stream of them.
                val now = clock()
                quickEnds.addLast(now)
                while (quickEnds.isNotEmpty() && now - quickEnds.first() > QUICK_WINDOW_MS) quickEnds.removeFirst()
                if (quickEnds.size >= QUICK_LIMIT) {
                    quickEnds.clear()
                    true
                } else {
                    false
                }
            }
        }
        if (!failed) return Decision.Retry
        failures++
        if (failures >= hostCount.coerceAtLeast(1) * ROUNDS) {
            return Decision.GiveUp("No server delivered the stream after $failures attempts")
        }
        host = (host + 1) % hostCount.coerceAtLeast(1)
        return Decision.NextHost
    }

    companion object {
        const val MIN_GOOD_BYTES = 1024L * 1024
        const val HEALTHY_MS = 30_000L
        const val QUICK_WINDOW_MS = 30_000L
        const val QUICK_LIMIT = 3
        const val ROUNDS = 3

        /** No data this long after connecting counts as a failed connection. */
        const val FIRST_DATA_TIMEOUT_MS = 12_000L
    }
}

/**
 * Notices playback stuck buffering. [tick] is called about once a second; it returns true once
 * buffering has lasted [limit] (and then starts counting again). Paused playback never counts.
 * The limit is asked each time, so live TV can reconnect sooner the first time ([LIVE_FIRST_MS]).
 */
class StallWatchdog(private val limit: () -> Long, private val clock: () -> Long) {
    constructor(limitMs: Long, clock: () -> Long) : this({ limitMs }, clock)

    private var since = 0L

    fun tick(buffering: Boolean): Boolean {
        if (!buffering) {
            since = 0L
            return false
        }
        val now = clock()
        if (since == 0L) {
            since = now
            return false
        }
        if (now - since >= limit()) {
            since = 0L
            return true
        }
        return false
    }

    fun reset() {
        since = 0L
    }

    companion object {
        /**
         * A live channel's first reconnect: most IPTV freezes are a dead connection, and a fresh one at the live
         * edge mends them, so it isn't worth 20 s of a frozen picture.
         */
        const val LIVE_FIRST_MS = 6_000L
        const val LIVE_MS = 20_000L
        const val VOD_MS = 30_000L

        /** The live limit for the next stall, given how many reconnects this channel has had since it last played. */
        fun liveLimit(stallsSoFar: Int): Long = if (stallsSoFar == 0) LIVE_FIRST_MS else LIVE_MS

        /** Live reconnects before giving up and showing Retry / Next channel. */
        const val LIVE_TRIES = 3
    }
}

/** The pause buffer records raw MPEG-TS; HLS playlists must play directly. */
object TimeshiftSupport {
    const val PLAYLIST_PREFIX_BYTES = 19L

    fun isHls(url: String): Boolean {
        val path = url.substringBefore('?').lowercase()
        return path.endsWith(".m3u8") || path.endsWith(".m3u")
    }

    /** True when the first bytes of a response are a playlist rather than a transport stream. */
    fun looksLikePlaylist(head: ByteArray, n: Int): Boolean {
        // Some servers put a UTF-8 byte order mark (EF BB BF) in front; read as plain bytes it is not a character to trim.
        val skip = if (n >= 3 && head[0] == 0xEF.toByte() && head[1] == 0xBB.toByte() && head[2] == 0xBF.toByte()) 3 else 0
        val s = String(head, skip, minOf(n - skip, 16), Charsets.ISO_8859_1).trimStart(' ', '\r', '\n', '\t')
        return s.startsWith("#EXTM3U")
    }
}

/**
 * A live picture that stopped while the player still says it is playing (the decoder gets nothing, the stream sent
 * only sound, or the server keeps the connection open without video). [tick] gets whether the picture should be
 * moving and the count of frames drawn so far; it returns true once that count hasn't moved for [limitMs].
 *
 * It only watches a picture it has seen move at a real rate: [armFrames] frames within [armWindowMs]. A channel
 * whose video is a still logo or a slide every few seconds (radio, info channels) never arms, so it is never taken
 * for frozen and reconnected over and over, cutting its sound. After [maxFires] frozen pictures on one channel it
 * stops watching that channel; [newChannel] starts afresh, while [reset] (a reconnect, READY) keeps the count.
 */
class FrozenPictureWatch(
    private val limitMs: Long = LIMIT_MS,
    private val armFrames: Int = ARM_FRAMES,
    private val armWindowMs: Long = ARM_WINDOW_MS,
    private val maxFires: Int = MAX_FIRES,
    private val clock: () -> Long,
) {
    constructor(clock: () -> Long) : this(LIMIT_MS, ARM_FRAMES, ARM_WINDOW_MS, MAX_FIRES, clock)

    private var armed = false
    private var baseFrames = -1
    private var baseAt = 0L
    private var last = -1
    private var since = 0L

    /** Frozen pictures caught on this channel. */
    var fires = 0
        private set

    /** Gave up on this channel: its picture froze [maxFires] times, so another reconnect wouldn't help. */
    val off: Boolean get() = fires >= maxFires

    fun tick(shouldMove: Boolean, framesDrawn: Int?): Boolean {
        if (off) return false
        if (!shouldMove || framesDrawn == null) {
            reset()
            return false
        }
        val now = clock()
        if (!armed) {
            if (baseFrames < 0 || framesDrawn < baseFrames || now - baseAt >= armWindowMs) {
                baseFrames = framesDrawn
                baseAt = now
                return false
            }
            if (framesDrawn - baseFrames >= armFrames) {
                armed = true
                last = framesDrawn
                since = now
            }
            return false
        }
        if (framesDrawn != last) {
            last = framesDrawn
            since = now
            return false
        }
        if (now - since >= limitMs) {
            fires++
            reset()
            return true
        }
        return false
    }

    /** Watch again from scratch on this channel (after a reconnect or a pause); the frozen count stays. */
    fun reset() {
        armed = false
        baseFrames = -1
        baseAt = 0L
        last = -1
        since = 0L
    }

    /** Another channel, or another version of it. */
    fun newChannel() {
        reset()
        fires = 0
    }

    companion object {
        fun eligible(isPlaying: Boolean, firstFrame: Boolean, videoSelected: Boolean) =
            isPlaying && firstFrame && videoSelected

        const val LIMIT_MS = 5_000L
        /** About 2 frames a second over [ARM_WINDOW_MS]: real video, not a still that changes now and then. */
        const val ARM_FRAMES = 10
        const val ARM_WINDOW_MS = 5_000L
        const val MAX_FIRES = 2
    }
}

/**
 * Freezes on the channel being watched. The second within [WINDOW_MS] means this version is unreliable right now,
 * so the player tries another version of the channel rather than reconnecting to the same one again.
 */
class LiveFreezes(private val clock: () -> Long) {
    private val times = ArrayDeque<Long>()

    /** Records a freeze; true when it is at least the second within [WINDOW_MS]. */
    fun record(): Boolean {
        val now = clock()
        times.addLast(now)
        while (times.isNotEmpty() && now - times.first() > WINDOW_MS) times.removeFirst()
        return times.size >= 2
    }

    fun clear() = times.clear()

    companion object {
        const val WINDOW_MS = 60_000L
    }
}

/** Catching up with live after rebuffering has left playback behind (pause buffer only). */
object LiveCatchUp {
    /** Behind by more than this, without the viewer having paused or gone back, playback jumps forward. */
    const val BEHIND_SEC = 15

    /**
     * [rebuffered]: playback stalled since it was last placed in the buffer. Only a stall makes playback fall behind;
     * without one, a growing "behind" figure is the estimate drifting (it divides by the recording's average rate,
     * which moves over a long session), and jumping on it would restart a stream that is in fact at live.
     */
    fun shouldJump(behindSec: Int, playing: Boolean, viewerShifted: Boolean, rebuffered: Boolean): Boolean =
        playing && !viewerShifted && rebuffered && behindSec > BEHIND_SEC
}

/**
 * Spacing for a lookup that is tried again from a timer (the next episode's matching copy): at most [maxTries] tries
 * per key, [firstMs] apart and doubling up to [maxMs], so a failing add-on or TMDB isn't asked every second.
 */
class RetryBackoff(
    private val clock: () -> Long,
    private val firstMs: Long = 15_000L,
    private val maxMs: Long = 60_000L,
    private val maxTries: Int = 4,
) {
    private var key: String? = null
    private var tries = 0
    private var nextAt = 0L

    /** Whether [k] may be tried now: always for a new key, else once its wait is over and tries are left. */
    fun mayTry(k: String): Boolean {
        if (k != key) return true
        return tries < maxTries && clock() >= nextAt
    }

    /** [k] failed: wait longer before the next try. */
    fun failed(k: String) {
        if (k != key) {
            key = k
            tries = 0
        }
        tries++
        nextAt = clock() + minOf(maxMs, firstMs shl (tries - 1).coerceIn(0, 10))
    }

    fun forget() {
        key = null
        tries = 0
        nextAt = 0L
    }
}

/** A pending source switch blocks speculative queue edits until that exact item is ready. */
internal class BingePrefetch(clock: () -> Long) {
    private val backoff = RetryBackoff(clock)
    private var stamp: String? = null
    private var pending: dev.relay.tv.data.PlayItem? = null
    private var generation = 0L

    fun switching(item: dev.relay.tv.data.PlayItem?) {
        generation++
        pending = item
        stamp = null
        backoff.forget()
    }

    fun ready(item: dev.relay.tv.data.PlayItem?): Boolean {
        val expected = pending ?: return false
        pending = null
        return expected === item
    }

    fun begin(key: String): Long? {
        if (pending != null || stamp == key || !backoff.mayTry(key)) return null
        stamp = key
        return ++generation
    }

    fun current(ticket: Long) = generation == ticket

    fun failed(ticket: Long) {
        if (!current(ticket)) return
        stamp?.let(backoff::failed)
        stamp = null
    }
}
