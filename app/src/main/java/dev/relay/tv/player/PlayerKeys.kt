package dev.relay.tv.player

import android.view.KeyEvent

/**
 * What a remote key does in the player, decided from the player's state alone, so the whole remote
 * map is one table that unit tests can read. [PlayerActivity] only performs the [Action].
 *
 * Films and episodes:
 * - Left / Right with the controls hidden seek by the skip sizes and show the seek bar ([Action.Seek]);
 *   pressing again (or holding) keeps adding to the same seek, and focus never moves into the controls.
 * - OK plays or pauses and briefly shows where the film is. Down opens the controls on Play/Pause.
 *   Up and Menu open the options (Switch source, audio, subtitles, Stats for nerds), as before 2.0.305.
 *
 * Live TV:
 * - Up and CH+ tune to the next channel; Down and CH- to the previous one.
 * - OK opens the controls, and with a pause buffer also pauses or resumes.
 * - Left opens the channel list; Right opens the controls, with Options (audio and subtitle tracks) above them.
 * - While paused or behind live, Left and Right rewind and skip in the pause buffer instead.
 *
 * With the controls up, focus moves between Media3's buttons and the bar above them (Options and the
 * rest, drawn by [PlayerChrome] in Compose) by [handoff]: two toolkits can't link their buttons, so the
 * activity moves focus across, and nothing else lets it cross.
 */
object PlayerKeys {
    enum class Key {
        UP, DOWN, LEFT, RIGHT, CENTER, MENU, INFO, CHANNEL_UP, CHANNEL_DOWN, DIGIT,
        PLAY, PAUSE, PLAY_PAUSE, REWIND, FAST_FORWARD, OTHER,
    }

    data class State(
        val live: Boolean,
        /** Media3's controls are shown or fading in (focus belongs to its buttons). */
        val controlsVisible: Boolean,
        /** The live pause buffer is recording. */
        val timeshift: Boolean = false,
        /** Live, and paused or more than a few seconds behind. */
        val behindLive: Boolean = false,
        val upNextShown: Boolean = false,
        val reminderShown: Boolean = false,
    )

    sealed interface Action {
        data object NextChannel : Action
        data object PreviousChannel : Action
        data object ChannelList : Action
        /** Opens Media3's controls with focus on Play/Pause. */
        data object Controls : Action
        /** Plays or pauses, then shows where playback is. */
        data object PlayPause : Action
        /** Live with a pause buffer: plays or pauses, and opens the controls. */
        data object PlayPauseWithControls : Action
        data object Play : Action
        data object Pause : Action
        data class Seek(val forward: Boolean) : Action
        /** A seek in the live pause buffer. */
        data class BufferSeek(val forward: Boolean) : Action
        data object Options : Action
        data object Stats : Action
        data object Digit : Action
        data object PlayUpNext : Action
        data object WatchReminder : Action
        /** Not the player's key: let the focused view (or Android) have it. */
        data object PassThrough : Action
    }

    fun keyOf(code: Int): Key = when (code) {
        KeyEvent.KEYCODE_DPAD_UP -> Key.UP
        KeyEvent.KEYCODE_DPAD_DOWN -> Key.DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> Key.LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> Key.RIGHT
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
        KeyEvent.KEYCODE_BUTTON_A -> Key.CENTER
        KeyEvent.KEYCODE_MENU -> Key.MENU
        KeyEvent.KEYCODE_INFO -> Key.INFO
        KeyEvent.KEYCODE_CHANNEL_UP -> Key.CHANNEL_UP
        KeyEvent.KEYCODE_CHANNEL_DOWN -> Key.CHANNEL_DOWN
        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> Key.DIGIT
        KeyEvent.KEYCODE_MEDIA_PLAY -> Key.PLAY
        KeyEvent.KEYCODE_MEDIA_PAUSE -> Key.PAUSE
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> Key.PLAY_PAUSE
        KeyEvent.KEYCODE_MEDIA_REWIND -> Key.REWIND
        KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> Key.FAST_FORWARD
        else -> Key.OTHER
    }

    /**
     * The action for a key press. [repeat] is the key's repeat count: held D-pad keys keep seeking and
     * zapping, but a held OK, Menu or Info acts only once.
     */
    fun route(s: State, key: Key, repeat: Int = 0): Action {
        // Transport keys work whatever is on screen.
        when (key) {
            Key.PLAY -> return Action.Play
            Key.PAUSE -> return Action.Pause
            Key.PLAY_PAUSE -> return if (repeat == 0) Action.PlayPause else Action.PassThrough
            Key.REWIND, Key.FAST_FORWARD -> return when {
                s.live && s.timeshift -> Action.BufferSeek(key == Key.FAST_FORWARD)
                !s.live -> Action.Seek(key == Key.FAST_FORWARD)
                else -> Action.PassThrough
            }
            Key.CHANNEL_UP -> return if (s.live) Action.NextChannel else Action.PassThrough
            Key.CHANNEL_DOWN -> return if (s.live) Action.PreviousChannel else Action.PassThrough
            Key.INFO -> return if (repeat == 0) Action.Stats else Action.PassThrough
            Key.MENU -> return if (repeat == 0) Action.Options else Action.PassThrough
            else -> Unit
        }
        if (key == Key.CENTER && repeat == 0) {
            if (s.reminderShown) return Action.WatchReminder
            if (s.upNextShown && !s.controlsVisible) return Action.PlayUpNext
        }
        // With the controls up, the D-pad moves between Media3's buttons.
        if (s.controlsVisible) return Action.PassThrough
        if (s.live) {
            if (s.timeshift && s.behindLive) {
                when (key) {
                    Key.LEFT -> return Action.BufferSeek(forward = false)
                    Key.RIGHT -> return Action.BufferSeek(forward = true)
                    else -> Unit
                }
            }
            return when (key) {
                Key.UP -> Action.NextChannel
                Key.DOWN -> Action.PreviousChannel
                Key.LEFT -> if (repeat == 0) Action.ChannelList else Action.PassThrough
                Key.RIGHT -> if (repeat == 0) Action.Controls else Action.PassThrough
                Key.CENTER -> when {
                    repeat > 0 -> Action.PassThrough
                    s.timeshift -> Action.PlayPauseWithControls
                    else -> Action.Controls
                }
                Key.DIGIT -> Action.Digit
                else -> Action.PassThrough
            }
        }
        return when (key) {
            Key.LEFT -> Action.Seek(forward = false)
            Key.RIGHT -> Action.Seek(forward = true)
            Key.CENTER -> if (repeat == 0) Action.PlayPause else Action.PassThrough
            Key.DOWN -> if (repeat == 0 && !s.upNextShown) Action.Controls else Action.PassThrough
            Key.UP -> if (repeat == 0 && !s.upNextShown) Action.Options else Action.PassThrough
            else -> Action.PassThrough
        }
    }

    /** Where focus is while the controls show. */
    enum class Zone {
        /** One of Media3's buttons (play/pause, skips, previous and next). */
        CONTROLS,

        /** Media3's seek bar, below the buttons. */
        SEEK_BAR,

        /** A button in the bar above the controls. */
        TOP_BAR,

        /** Anything else, or nowhere. */
        OTHER,
    }

    enum class Handoff { TO_TOP_BAR, TO_CONTROLS, STAY }

    /**
     * Moves between Media3's controls and the top bar. Up from a control button reaches the top bar
     * (its right-most button); Up from the seek bar is left to Media3, which moves to the buttons above
     * it. Down from the top bar goes back to the controls; Up from the top bar stays put, as does Up
     * from the controls when there is no top bar. Null: not a move between the two.
     */
    fun handoff(zone: Zone, key: Key, topBar: Boolean): Handoff? = when {
        zone == Zone.CONTROLS && key == Key.UP -> if (topBar) Handoff.TO_TOP_BAR else Handoff.STAY
        zone == Zone.TOP_BAR && key == Key.DOWN -> Handoff.TO_CONTROLS
        zone == Zone.TOP_BAR && key == Key.UP -> Handoff.STAY
        else -> null
    }

    /**
     * Seeks that follow each other quickly add up: +10 s, +20 s, +30 s from where the first one started,
     * so the seek bar can show the whole jump. [now] is a monotonic clock in milliseconds.
     */
    class SeekRun(private val settleMs: Long = 1_500) {
        var startMs = 0L
            private set
        var deltaMs = 0L
            private set
        private var lastAt = Long.MIN_VALUE

        val active: Boolean get() = lastAt != Long.MIN_VALUE

        /** Adds [stepMs] (negative to go back) and returns the position to seek to, within 0..[durationMs]. */
        fun step(positionMs: Long, durationMs: Long, stepMs: Long, now: Long): Long {
            if (!active || now - lastAt > settleMs) {
                startMs = positionMs
                deltaMs = 0
            }
            lastAt = now
            val max = if (durationMs > 0) durationMs else Long.MAX_VALUE
            val target = (startMs + deltaMs + stepMs).coerceIn(0, max)
            deltaMs = target - startMs
            return target
        }

        fun end() {
            lastAt = Long.MIN_VALUE
            deltaMs = 0
        }

        companion object {
            /** "+30 s", "−1 min 10 s". */
            fun label(deltaMs: Long): String {
                val sec = kotlin.math.abs(deltaMs) / 1000
                val sign = if (deltaMs < 0) "−" else "+"
                val m = sec / 60
                val s = sec % 60
                return sign + when {
                    m == 0L -> "$s s"
                    s == 0L -> "$m min"
                    else -> "$m min $s s"
                }
            }

            /** "1:02:03" or "2:03". */
            fun clock(ms: Long): String {
                val t = (ms.coerceAtLeast(0)) / 1000
                val h = t / 3600
                val m = (t % 3600) / 60
                val s = t % 60
                return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
            }
        }
    }
}
