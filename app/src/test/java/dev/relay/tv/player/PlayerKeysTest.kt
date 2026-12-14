package dev.relay.tv.player

import android.view.KeyEvent
import dev.relay.tv.player.PlayerKeys.Action
import dev.relay.tv.player.PlayerKeys.Key
import dev.relay.tv.player.PlayerKeys.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerKeysTest {
    private val film = State(live = false, controlsVisible = false)
    private val live = State(live = true, controlsVisible = false)

    @Test
    fun filmLeftAndRightSeekWithoutOpeningTheControls() {
        assertEquals(Action.Seek(forward = false), PlayerKeys.route(film, Key.LEFT))
        assertEquals(Action.Seek(forward = true), PlayerKeys.route(film, Key.RIGHT))
        // Held keys and quick repeats keep seeking.
        assertEquals(Action.Seek(forward = true), PlayerKeys.route(film, Key.RIGHT, repeat = 5))
    }

    @Test
    fun filmOkDownUpAndMenu() {
        assertEquals(Action.PlayPause, PlayerKeys.route(film, Key.CENTER))
        assertEquals(Action.PassThrough, PlayerKeys.route(film, Key.CENTER, repeat = 1))
        assertEquals(Action.Controls, PlayerKeys.route(film, Key.DOWN))
        assertEquals(Action.Options, PlayerKeys.route(film, Key.UP))
        assertEquals(Action.Options, PlayerKeys.route(film, Key.MENU))
        assertEquals(Action.Stats, PlayerKeys.route(film, Key.INFO))
        assertEquals(Action.PassThrough, PlayerKeys.route(film, Key.MENU, repeat = 2))
    }

    @Test
    fun withTheControlsUpTheDpadBelongsToThem() {
        val shown = film.copy(controlsVisible = true)
        for (k in listOf(Key.LEFT, Key.RIGHT, Key.UP, Key.DOWN, Key.CENTER)) {
            assertEquals(k.name, Action.PassThrough, PlayerKeys.route(shown, k))
        }
        // Menu and the transport keys still work.
        assertEquals(Action.Options, PlayerKeys.route(shown, Key.MENU))
        assertEquals(Action.Pause, PlayerKeys.route(shown, Key.PAUSE))
        assertEquals(Action.Seek(forward = true), PlayerKeys.route(shown, Key.FAST_FORWARD))
    }

    @Test
    fun liveUpAndChannelUpTuneToTheNextChannel() {
        assertEquals(Action.NextChannel, PlayerKeys.route(live, Key.UP))
        assertEquals(Action.NextChannel, PlayerKeys.route(live, Key.CHANNEL_UP))
        assertEquals(Action.PreviousChannel, PlayerKeys.route(live, Key.DOWN))
        assertEquals(Action.PreviousChannel, PlayerKeys.route(live, Key.CHANNEL_DOWN))
        // Channel keys zap even with the controls up.
        assertEquals(Action.NextChannel, PlayerKeys.route(live.copy(controlsVisible = true), Key.CHANNEL_UP))
        // Holding Up keeps zapping.
        assertEquals(Action.NextChannel, PlayerKeys.route(live, Key.UP, repeat = 3))
    }

    @Test
    fun liveLeftRightAndOk() {
        assertEquals(Action.ChannelList, PlayerKeys.route(live, Key.LEFT))
        assertEquals(Action.Controls, PlayerKeys.route(live, Key.RIGHT))
        assertEquals(Action.Controls, PlayerKeys.route(live, Key.CENTER))
        // With a pause buffer OK pauses and resumes too.
        assertEquals(Action.PlayPauseWithControls, PlayerKeys.route(live.copy(timeshift = true), Key.CENTER))
        assertEquals(Action.Digit, PlayerKeys.route(live, Key.DIGIT))
        // Menu opens the options; the old Right/Menu branch for live is gone.
        assertEquals(Action.Options, PlayerKeys.route(live, Key.MENU))
    }

    @Test
    fun behindLiveLeftAndRightMoveInThePauseBuffer() {
        val behind = live.copy(timeshift = true, behindLive = true)
        assertEquals(Action.BufferSeek(forward = false), PlayerKeys.route(behind, Key.LEFT))
        assertEquals(Action.BufferSeek(forward = true), PlayerKeys.route(behind, Key.RIGHT))
        assertEquals(Action.NextChannel, PlayerKeys.route(behind, Key.UP))
        assertEquals(Action.BufferSeek(forward = false), PlayerKeys.route(live.copy(timeshift = true), Key.REWIND))
        assertEquals(Action.PassThrough, PlayerKeys.route(live, Key.REWIND))
    }

    @Test
    fun okAnswersTheReminderAndUpNextFirst() {
        assertEquals(Action.WatchReminder, PlayerKeys.route(film.copy(reminderShown = true), Key.CENTER))
        assertEquals(Action.PlayUpNext, PlayerKeys.route(film.copy(upNextShown = true), Key.CENTER))
        // Up next leaves Up and Down alone, so the card isn't covered by the controls by accident.
        assertEquals(Action.PassThrough, PlayerKeys.route(film.copy(upNextShown = true), Key.UP))
        assertEquals(Action.Seek(forward = true), PlayerKeys.route(film.copy(upNextShown = true), Key.RIGHT))
    }

    @Test
    fun keyCodesMapToKeys() {
        assertEquals(Key.CENTER, PlayerKeys.keyOf(KeyEvent.KEYCODE_DPAD_CENTER))
        assertEquals(Key.CENTER, PlayerKeys.keyOf(KeyEvent.KEYCODE_NUMPAD_ENTER))
        assertEquals(Key.CHANNEL_UP, PlayerKeys.keyOf(KeyEvent.KEYCODE_CHANNEL_UP))
        assertEquals(Key.DIGIT, PlayerKeys.keyOf(KeyEvent.KEYCODE_7))
        assertEquals(Key.OTHER, PlayerKeys.keyOf(KeyEvent.KEYCODE_VOLUME_UP))
        assertEquals(Action.PassThrough, PlayerKeys.route(film, PlayerKeys.keyOf(KeyEvent.KEYCODE_VOLUME_UP)))
    }

    @Test
    fun quickSeeksAddUpAndSettleAfterAPause() {
        val run = PlayerKeys.SeekRun(settleMs = 1_500)
        assertFalse(run.active)
        assertEquals(70_000L, run.step(60_000, 600_000, 10_000, now = 0))
        // The player hasn't caught up yet: the next step still counts from where the run began.
        assertEquals(80_000L, run.step(61_000, 600_000, 10_000, now = 400))
        assertEquals(90_000L, run.step(62_000, 600_000, 10_000, now = 800))
        assertEquals(30_000L, run.deltaMs)
        assertEquals("+30 s", PlayerKeys.SeekRun.label(run.deltaMs))
        assertTrue(run.active)
        // After a pause a new run starts from the real position.
        assertEquals(80_000L, run.step(90_000, 600_000, -10_000, now = 5_000))
        assertEquals("−10 s", PlayerKeys.SeekRun.label(run.deltaMs))
    }

    @Test
    fun seeksStayWithinTheFilm() {
        val run = PlayerKeys.SeekRun()
        assertEquals(0L, run.step(5_000, 100_000, -10_000, now = 0))
        run.end()
        assertEquals(100_000L, run.step(95_000, 100_000, 30_000, now = 10))
        assertEquals("1:02:03", PlayerKeys.SeekRun.clock(3_723_000))
        assertEquals("2:03", PlayerKeys.SeekRun.clock(123_000))
        assertEquals("−1 min 10 s", PlayerKeys.SeekRun.label(-70_000))
        assertEquals("+2 min", PlayerKeys.SeekRun.label(120_000))
    }
}
