package dev.relay.tv.player

import dev.relay.tv.data.Reminder
import dev.relay.tv.player.ChromeGrid.Dir
import dev.relay.tv.player.PlayerKeys.Handoff
import dev.relay.tv.player.PlayerKeys.Key
import dev.relay.tv.player.PlayerKeys.Zone
import dev.relay.tv.ui.ReminderCenter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** U-07: the player chrome's focus rules and its view model, without a device. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayerChromeTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun main() = Dispatchers.setMain(dispatcher)

    @After fun reset() {
        Dispatchers.resetMain()
        ReminderCenter.due = null
    }

    // ---- Between Media3's controls and the top bar ----

    @Test
    fun upFromTheControlsReachesTheTopBarAndDownComesBack() {
        assertEquals(Handoff.TO_TOP_BAR, PlayerKeys.handoff(Zone.CONTROLS, Key.UP, topBar = true))
        assertEquals(Handoff.TO_CONTROLS, PlayerKeys.handoff(Zone.TOP_BAR, Key.DOWN, topBar = true))
    }

    @Test
    fun noKeyLeavesFocusStrandedAtAnEdge() {
        // Nothing above the top bar, and nothing above the controls when the top bar isn't drawn.
        assertEquals(Handoff.STAY, PlayerKeys.handoff(Zone.TOP_BAR, Key.UP, topBar = true))
        assertEquals(Handoff.STAY, PlayerKeys.handoff(Zone.CONTROLS, Key.UP, topBar = false))
    }

    @Test
    fun movesInsideEachToolkitAreLeftToIt() {
        // The seek bar's Up goes to the buttons above it (Media3), Left/Right in the top bar to Compose.
        assertNull(PlayerKeys.handoff(Zone.SEEK_BAR, Key.UP, topBar = true))
        assertNull(PlayerKeys.handoff(Zone.CONTROLS, Key.DOWN, topBar = true))
        assertNull(PlayerKeys.handoff(Zone.CONTROLS, Key.LEFT, topBar = true))
        assertNull(PlayerKeys.handoff(Zone.TOP_BAR, Key.LEFT, topBar = true))
        assertNull(PlayerKeys.handoff(Zone.TOP_BAR, Key.CENTER, topBar = true))
        assertNull(PlayerKeys.handoff(Zone.OTHER, Key.UP, topBar = true))
    }

    // ---- Inside a panel ----

    @Test
    fun theTopBarStopsAtItsEnds() {
        val bar = listOf(3)
        assertEquals(0 to 0, ChromeGrid.move(bar, 0, 0, Dir.LEFT))
        assertEquals(0 to 1, ChromeGrid.move(bar, 0, 0, Dir.RIGHT))
        assertEquals(0 to 2, ChromeGrid.move(bar, 0, 2, Dir.RIGHT))
        assertEquals(0 to 2, ChromeGrid.move(bar, 0, 2, Dir.UP))
        assertEquals(0 to 2, ChromeGrid.move(bar, 0, 2, Dir.DOWN))
    }

    @Test
    fun theFailurePanelMovesBetweenRowsAndNeverOut() {
        val rows = listOf(1, 3) // Retry; Choose another source, Play IPTV copy, Return to details
        assertEquals(1 to 0, ChromeGrid.move(rows, 0, 0, Dir.DOWN))
        assertEquals(1 to 2, ChromeGrid.move(rows, 1, 1, Dir.RIGHT).let { ChromeGrid.move(rows, it.first, it.second, Dir.RIGHT) })
        assertEquals(0 to 0, ChromeGrid.move(rows, 1, 2, Dir.UP))
        assertEquals(0 to 0, ChromeGrid.move(rows, 0, 0, Dir.UP))
        assertEquals(1 to 2, ChromeGrid.move(rows, 1, 2, Dir.DOWN))
        assertEquals(1 to 0, ChromeGrid.move(rows, 1, 0, Dir.LEFT))
        // Every move from every button lands on a button.
        for (r in rows.indices) for (c in 0 until rows[r]) for (d in Dir.entries) {
            val (r2, c2) = ChromeGrid.move(rows, r, c, d)
            assertTrue("$r,$c $d -> $r2,$c2", r2 in rows.indices && c2 in 0 until rows[r2])
        }
    }

    @Test
    fun failureButtonsComeInTheOrderTheRemoteMeetsThem() {
        val vod = FailureInfo("x", "y", canChooseSource = true, canPlayIptv = true, canReturnToDetails = true)
        assertEquals(
            listOf(listOf(FailureAction.RETRY), listOf(FailureAction.CHOOSE_SOURCE, FailureAction.PLAY_IPTV, FailureAction.RETURN_TO_DETAILS)),
            vod.rows(),
        )
        val live = FailureInfo("x", "y", canSkip = true)
        assertEquals(listOf(listOf(FailureAction.RETRY, FailureAction.NEXT_CHANNEL)), live.rows())
    }

    // ---- The view model ----

    @Test
    fun theTopBarShowsOnlyWithTheControlsAndNeverOverAFailure() {
        val vm = PlayerViewModel()
        val buttons = listOf(TopButton(TopId.OPTIONS, "Options"), TopButton(TopId.CHANNELS, "Channels"))
        assertFalse(vm.chrome.topBarVisible)
        vm.controls(true, buttons)
        assertTrue(vm.chrome.topBarVisible)
        vm.showFailure(FailureInfo("Stopped", "hint"))
        assertFalse(vm.chrome.topBarVisible)
        vm.hideFailure()
        assertTrue(vm.chrome.topBarVisible)
        vm.controls(false, emptyList())
        assertFalse(vm.chrome.topBarVisible)
    }

    @Test
    fun aFailureCoversUpNextAndOnlyANewPanelMovesFocus() {
        val vm = PlayerViewModel()
        vm.showUpNext("Up next in 10 s", "Episode 2")
        vm.showFailure(FailureInfo("Stopped", "Checking what went wrong…"))
        assertNull(vm.chrome.upNext)
        assertEquals(1, vm.chrome.failureOpened)
        // The diagnosis changes the words, not the focus.
        vm.setFailureMessage("Provider unreachable", "Try again later.")
        assertEquals("Provider unreachable", vm.chrome.failure?.title)
        assertEquals(1, vm.chrome.failureOpened)
        vm.showUpNext("Up next in 9 s", "Episode 2")
        assertNull("OK belongs to the panel while it is up", vm.chrome.upNext)
    }

    @Test
    fun timesUpAndStillWatchingHaveOneButtonEach() {
        val vm = PlayerViewModel()
        vm.showTimesUp("Today's limit is used up.")
        assertEquals(listOf(listOf(FailureAction.CLOSE)), vm.chrome.failure?.rows())
        vm.hideFailure()
        vm.showStillWatching()
        assertEquals(listOf(listOf(FailureAction.KEEP_WATCHING)), vm.chrome.failure?.rows())
    }

    @Test
    fun favouriteIsRelabelledInPlace() {
        val vm = PlayerViewModel()
        vm.controls(true, listOf(TopButton(TopId.OPTIONS, "Options"), TopButton(TopId.FAVOURITE, "☆ Favourite")))
        vm.relabel(TopId.FAVOURITE, "★ Favourite")
        assertEquals(listOf("Options", "★ Favourite"), vm.chrome.topButtons.map { it.label })
    }

    @Test
    fun theReminderGoesByItselfAfterThirtySeconds() = runTest(dispatcher) {
        val vm = PlayerViewModel()
        val r = Reminder(1, "News 24", "Evening news", start = 1_000, end = 2_800)
        ReminderCenter.due = r
        vm.showReminder(r)
        advanceTimeBy(PlayerViewModel.REMINDER_MS - 1)
        runCurrent()
        assertEquals(r, vm.chrome.reminder)
        advanceTimeBy(2)
        runCurrent()
        assertNull(vm.chrome.reminder)
        assertNull("a dismissed reminder is no longer due", ReminderCenter.due)
    }

    @Test
    fun watchingTheReminderStopsItsTimer() = runTest(dispatcher) {
        val vm = PlayerViewModel()
        val r = Reminder(1, "News 24", "Evening news", start = 1_000, end = 2_800)
        vm.showReminder(r)
        assertEquals(r, vm.takeReminder())
        assertNull(vm.chrome.reminder)
        val later = Reminder(2, "Sport", "Match", start = 3_000, end = 9_000)
        vm.showReminder(later)
        advanceTimeBy(PlayerViewModel.REMINDER_MS - 1)
        runCurrent()
        assertEquals("the first banner's timer must not close the second", later, vm.chrome.reminder)
    }
}
