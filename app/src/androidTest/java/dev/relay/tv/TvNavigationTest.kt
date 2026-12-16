package dev.relay.tv

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.os.SystemClock
import android.view.KeyEvent
import android.view.ViewConfiguration
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import dev.relay.tv.data.Account
import dev.relay.tv.data.PlayItem
import dev.relay.tv.data.PlayRequest
import dev.relay.tv.data.Profile
import dev.relay.tv.data.WatchEntry
import dev.relay.tv.player.PlayerActivity
import dev.relay.tv.ui.UiState
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On an Android TV emulator with the demo provider: in Live TV, Movies and Series, Right from the sidebar
 * moves into the screen, and Down from the top chips reaches the list. Runs in the screenshots job's TV leg.
 */
@RunWith(AndroidJUnit4::class)
class TvNavigationTest {
    // Driven by UI Automator only (a compose rule would hold the app's frames between its own waits).
    init { NativeFocus.rule = null }
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val app get() = RelayApp.instance
    private val profile = Profile("tv-nav", "Demo")

    private fun signIn() {
        val mode = app.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager
        assumeTrue("TV emulator only", mode.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION)
        val signIn = Account("Demo library", listOf("http://10.0.2.2:8099"), "bench", "bench")
        instrumentation.runOnMainSync {
            app.store.account = signIn
            app.api.account = signIn
            app.store.settings = app.store.settings.copy(setupDone = true, startScreen = "home", startOnLastChannel = false)
            app.store.profiles = listOf(profile)
            app.store.lastProfileId = profile.id
            app.store.parentPin = null
            app.session.profile = profile
            app.session.autoPickDone = false
            app.session.autoStartDone = true
            app.pendingPlay = null
            app.ui = UiState()
        }
        runBlocking { withTimeout(45_000) { app.catalog.load(force = true) } }
    }

    @Test fun sidebarAndChipsLeadIntoEveryBrowseScreen() {
        signIn()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            // Home first, so the tab switch below isn't undone by start-up.
            if (waitFor((By.desc("Live TV")), 30_000) == null) throw AssertionError("Home must open; showing: ${onScreen()}")
            Thread.sleep(2_000)
            check(scenario, tab = 1, ready = "Sort & filter", chipPrefix = "tb:", listPrefix = "ch:", name = "Live TV")
            check(scenario, tab = 2, ready = "Filter ▾", chipPrefix = "sp:", listPrefix = "mv:", name = "Movies")
            check(scenario, tab = 3, ready = "Filter ▾", chipPrefix = "sp:", listPrefix = "sr:", name = "Series")
        }
    }

    private fun check(scenario: ActivityScenario<MainActivity>, tab: Int, ready: String, chipPrefix: String, listPrefix: String, name: String) {
        // Start-up can still reset the screen once, so the tab is set again if it hasn't changed.
        var opened: androidx.test.uiautomator.UiObject2? = null
        repeat(3) {
            if (opened == null) {
                scenario.onActivity { app.ui.tab = tab }
                Thread.sleep(400)
                opened = waitFor((By.textContains(ready)), 8_000)
            }
        }
        if (opened == null) throw AssertionError("$name: the screen must open; showing: ${onScreen()}")
        Thread.sleep(1_500)
        // Into the sidebar, then Right.
        repeat(4) { device.pressDPadLeft(); Thread.sleep(150) }
        Thread.sleep(500)
        assertTrue("$name: Left must reach the sidebar (focus: ${NativeFocus.key})", NativeFocus.key == NativeFocus.NO_KEY)
        device.pressDPadRight()
        Thread.sleep(1_000)
        step(name, "Right")
        val entered = NativeFocus.key
        if (entered == null || entered == NativeFocus.NO_KEY) {
            throw AssertionError("$name: Right from the sidebar must move into the screen (focus: $entered; showing: ${onScreen()})")
        }
        // Up to the top chips (and no further: Up from there goes to the sidebar), then Down until the list.
        var atChips = NativeFocus.key?.startsWith(chipPrefix) == true
        repeat(8) {
            if (!atChips) {
                device.pressDPadUp()
                Thread.sleep(300)
                step(name, "Up")
                atChips = NativeFocus.key?.startsWith(chipPrefix) == true
            }
        }
        if (!atChips) throw AssertionError("$name: Up must reach the top chips (focus: ${NativeFocus.key}; showing: ${onScreen()})")
        var reached = false
        repeat(8) {
            if (!reached) {
                device.pressDPadDown()
                Thread.sleep(400)
                step(name, "Down")
                reached = NativeFocus.key?.startsWith(listPrefix) == true
            }
        }
        if (!reached) throw AssertionError("$name: Down from the chips must reach the list (focus: ${NativeFocus.key}; showing: ${onScreen()})")
        if (listPrefix == "ch:") {
            // The star at the end of a channel row: Right from the row, and Left back.
            device.pressDPadRight(); Thread.sleep(400); step(name, "Right to the star")
            if (NativeFocus.key?.startsWith("chfav:") != true) throw AssertionError("$name: Right from a row must reach its star (focus: ${NativeFocus.key})")
            device.pressDPadLeft(); Thread.sleep(400)
        }
        // And Up from the list goes back to the chips, not into the sidebar.
        device.pressDPadUp()
        Thread.sleep(400)
        step(name, "Up from the list")
        val back = NativeFocus.key
        if (back == null || back == NativeFocus.NO_KEY || back.startsWith(listPrefix) && name != "Live TV") {
            throw AssertionError("$name: Up from the list must go back towards the chips (focus: $back)")
        }
        if (listPrefix != "ch:") {
            var backInList = false
            repeat(4) {
                if (!backInList) {
                    device.pressDPadDown()
                    Thread.sleep(300)
                    backInList = NativeFocus.key?.startsWith(listPrefix) == true
                }
            }
            if (!backInList) throw AssertionError("$name: Down back from chips must enter list before See all (focus: ${NativeFocus.key})")
            seeAll(name, listPrefix)
        }
    }

    /** Along the first row to its "See all", which opens the grid; Up reaches Back chip, Down returns to grid, Back returns to rows. */
    private fun seeAll(name: String, listPrefix: String) {
        var at = false
        repeat(40) {
            if (!at) {
                device.pressDPadRight()
                Thread.sleep(200)
                at = NativeFocus.key?.startsWith("seeall:") == true
            }
        }
        step(name, "Right along the row")
        if (!at) throw AssertionError("$name: Right along a row must reach See all (focus: ${NativeFocus.key})")
        val seeAllOrigin = NativeFocus.key
        device.pressDPadCenter()
        // Wait for poster focus (which collapses the sidebar), then check ‹  Back is unobstructed.
        var inGrid = NativeFocus.key?.startsWith(listPrefix) == true
        repeat(50) {
            if (!inGrid) {
                Thread.sleep(200)
                inGrid = NativeFocus.key?.startsWith(listPrefix) == true
            }
        }
        if (!inGrid) {
            throw AssertionError("$name: See all must focus a grid poster (focus: ${NativeFocus.key}, activeLast: ${app.ui.activeFocus().lastKey}); showing: ${onScreen()}")
        }
        step(name, "See all opened")
        if (waitFor((By.text("‹  Back")), 5_000) == null) {
            throw AssertionError("$name: See all must show Back chip (focus: ${NativeFocus.key}); showing: ${onScreen()}")
        }
        device.pressDPadUp()
        Thread.sleep(400)
        step(name, "Up from See all grid row 0")
        if (NativeFocus.key?.startsWith("sp:") != true) {
            throw AssertionError("$name: Up from See all row 0 must reach top chips (focus: ${NativeFocus.key})")
        }
        device.pressDPadDown()
        Thread.sleep(400)
        step(name, "Down from See all top chips")
        if (NativeFocus.key?.startsWith(listPrefix) != true) {
            throw AssertionError("$name: Down from See all top chips must enter the grid (focus: ${NativeFocus.key})")
        }
        // Opening a title from See all and pressing Back must pop Details without closing See all underneath.
        val originalCard = NativeFocus.key
        val titleId = originalCard?.substringAfterLast(':')?.toIntOrNull()
        if (titleId != null) {
            val deadline = SystemClock.elapsedRealtime() + 3_000
            while (NativeFocus.heroTitleId() != titleId && SystemClock.elapsedRealtime() < deadline) Thread.sleep(50)
            assertEquals("The hero must describe the selected poster", titleId, NativeFocus.heroTitleId())
        }
        device.pressDPadCenter()
        Thread.sleep(600)
        step(name, "Opened detail from See all")
        device.pressBack()
        if (waitFor((By.text("‹  Back")), 5_000) == null) {
            throw AssertionError("$name: Back from detail must return directly to See all grid (focus: ${NativeFocus.key}); showing: ${onScreen()}")
        }
        val restored = SystemClock.elapsedRealtime() + 3_000
        while (NativeFocus.key != originalCard && SystemClock.elapsedRealtime() < restored) Thread.sleep(50)
        assertEquals("Back from details must restore the exact poster", originalCard, NativeFocus.key)
        device.pressBack()
        if (waitGone((By.text("‹  Back")), 10_000) != true || waitFor((By.text("Filter ▾")), 5_000) == null) {
            throw AssertionError("$name: Back from the grid must return to the rows; showing: ${onScreen()}")
        }
        repeat(20) {
            if (NativeFocus.key != seeAllOrigin) Thread.sleep(100)
        }
        if (NativeFocus.key != seeAllOrigin) {
            throw AssertionError("$name: Back from See all must restore focus to $seeAllOrigin (focus: ${NativeFocus.key})")
        }
    }

    @Test fun dialogsLiveTopBarAndPerTabFocus() {
        signIn()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            if (waitFor((By.desc("Live TV")), 30_000) == null) throw AssertionError("Home must open; showing: ${onScreen()}")
            Thread.sleep(2_000)
            var opened = false
            repeat(4) {
                if (!opened) {
                    scenario.onActivity { app.ui.tab = 1 }
                    Thread.sleep(600)
                    opened = waitFor((By.textContains("Sort & filter")), 8_000) != null ||
                        onScreen().any { it.contains("Sort & filter") }
                }
            }
            if (!opened) throw AssertionError("Live TV must open; showing: ${onScreen()}")
            Thread.sleep(1_200)
            // Part 1: enter content, reach Sort & filter chip, verify dialog close restores tb:filters, then Down reaches channel list.
            repeat(4) { device.pressDPadLeft(); Thread.sleep(150) }
            Thread.sleep(300)
            assertTrue("Live TV: Left must reach sidebar (focus: ${NativeFocus.key})", NativeFocus.key == NativeFocus.NO_KEY)
            device.pressDPadRight(); Thread.sleep(500)
            repeat(6) {
                if (NativeFocus.key?.startsWith("tb:") != true) {
                    device.pressDPadUp(); Thread.sleep(250)
                }
            }
            if (NativeFocus.key?.startsWith("tb:") != true) {
                throw AssertionError("Up must reach Live TV top bar (focus: ${NativeFocus.key})")
            }
            repeat(7) {
                if (NativeFocus.key != "tb:fav") {
                    device.pressDPadLeft(); Thread.sleep(200)
                }
            }
            repeat(7) {
                if (NativeFocus.key != "tb:filters") {
                    device.pressDPadRight(); Thread.sleep(200)
                }
            }
            if (NativeFocus.key != "tb:filters") throw AssertionError("Must reach tb:filters (focus: ${NativeFocus.key})")
            device.pressDPadCenter()
            if (waitFor((By.text("Sort")), 5_000) == null) {
                throw AssertionError("Sort & filter dialog must open; showing: ${onScreen()}")
            }
            Thread.sleep(400)
            device.pressBack()
            if (waitGone((By.text("Streams")), 5_000) != true) {
                throw AssertionError("Back must close Sort & filter dialog")
            }
            repeat(20) {
                if (NativeFocus.key != "tb:filters") Thread.sleep(100)
            }
            if (NativeFocus.key != "tb:filters") {
                throw AssertionError("Closing Sort & filter dialog must restore focus to tb:filters (focus: ${NativeFocus.key})")
            }
            Thread.sleep(200)
            device.pressDPadDown()
            repeat(15) {
                if (NativeFocus.key?.startsWith("ch:") != true) Thread.sleep(100)
            }
            val liveKey = NativeFocus.key
            if (liveKey?.startsWith("ch:") != true) {
                throw AssertionError("Down from Live TV top bar must reach channel list (focus: $liveKey)")
            }

            // Part 2 (two-step Back): Back from the list goes to the sidebar on Home. Choosing Movies there
            // switches tab and moves focus into Movies at once; Back returns to the sidebar on Home, and
            // choosing Live TV puts focus back on the channel it was on. From the channel list, Back first goes
            // up to the top bar.
            device.pressBack()
            repeat(15) {
                if (NativeFocus.key?.startsWith("tb:") != true) Thread.sleep(100)
            }
            if (NativeFocus.key?.startsWith("tb:") != true) {
                throw AssertionError("Back from the channel list must go to the top bar first (focus: ${NativeFocus.key})")
            }
            val leftFrom = NativeFocus.key
            device.pressBack()
            repeat(15) {
                if (NativeFocus.key != NativeFocus.NO_KEY) Thread.sleep(100)
            }
            assertTrue("Back from content must reach the sidebar (focus: ${NativeFocus.key})", NativeFocus.key == NativeFocus.NO_KEY)
            assertEquals("Back from content must switch to Home", 0, app.ui.tab)
            repeat(2) { device.pressDPadDown(); Thread.sleep(250) }
            device.pressDPadCenter()
            if (waitFor((By.textContains("Filter ▾")), 8_000) == null) {
                throw AssertionError("Movies must open; showing: ${onScreen()}")
            }
            repeat(25) {
                if (NativeFocus.key == null || NativeFocus.key == NativeFocus.NO_KEY) Thread.sleep(100)
            }
            if (NativeFocus.key == null || NativeFocus.key == NativeFocus.NO_KEY) {
                throw AssertionError("Choosing Movies in the sidebar must move focus into its content (focus: ${NativeFocus.key})")
            }

            device.pressBack()
            repeat(15) {
                if (NativeFocus.key != NativeFocus.NO_KEY) Thread.sleep(100)
            }
            assertTrue("Back must reach the sidebar again (focus: ${NativeFocus.key})", NativeFocus.key == NativeFocus.NO_KEY)
            device.pressDPadDown()
            Thread.sleep(300)
            device.pressDPadCenter()
            if (waitFor((By.textContains("Sort & filter")), 8_000) == null) {
                device.findObject(By.desc("Live TV"))?.click()
                if (waitFor((By.textContains("Sort & filter")), 8_000) == null) {
                    openTab(scenario, tab = 1, ready = "Sort & filter", name = "Live TV")
                }
            }
            repeat(30) {
                if (NativeFocus.key != leftFrom) Thread.sleep(100)
            }
            if (NativeFocus.key != leftFrom) {
                throw AssertionError("Choosing Live TV again must restore $leftFrom, where focus was when leaving (focus: ${NativeFocus.key})")
            }
        }
    }

    /** Presses [press] until the focus key passes [done] (at most [times] presses); the last key seen. */
    private fun pressUntil(times: Int, press: () -> Unit, done: (String?) -> Boolean): String? {
        repeat(times) {
            if (done(NativeFocus.key)) return NativeFocus.key
            press()
            Thread.sleep(350)
        }
        return NativeFocus.key
    }

    private fun openTab(scenario: ActivityScenario<MainActivity>, tab: Int, ready: String, name: String) {
        var opened = false
        repeat(4) {
            if (!opened) {
                scenario.onActivity { app.ui.tab = tab }
                Thread.sleep(600)
                opened = waitFor((By.textContains(ready)), 8_000) != null ||
                    onScreen().any { it.contains(ready) }
            }
        }
        if (!opened) throw AssertionError("$name: the screen must open; showing: ${onScreen()}")
        Thread.sleep(1_500)
    }

    /** Languages and details learned while browsing redraw the rows; the focused poster must keep focus. */
    @Test fun metadataArrivingKeepsFocusOnThePoster() {
        signIn()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            if (waitFor((By.desc("Live TV")), 30_000) == null) throw AssertionError("Home must open; showing: ${onScreen()}")
            Thread.sleep(2_000)
            openTab(scenario, tab = 2, ready = "Filter ▾", name = "Movies")
            repeat(4) { device.pressDPadLeft(); Thread.sleep(150) }
            device.pressDPadRight()
            Thread.sleep(800)
            val start = pressUntil(8, { device.pressDPadDown() }) { it?.startsWith("mv:") == true }
            if (start?.startsWith("mv:") != true) throw AssertionError("Movies: Down must reach a poster (focus: $start)")
            device.pressDPadRight()
            Thread.sleep(400)
            repeat(3) { round ->
                instrumentation.runOnMainSync {
                    app.catalog.movies.take(12).forEach { m ->
                        app.catalog.learnTitleMeta("m:${m.id}", if (round % 2 == 0) "hi" else "en", genres = listOf("Test $round"))
                    }
                }
                Thread.sleep(1_200)
                val now = NativeFocus.key
                if (now?.startsWith("mv:") != true) {
                    throw AssertionError("Movies: focus must stay on a poster after a metadata update (round $round, focus: $now; showing: ${onScreen()})")
                }
            }
        }
    }

    /** Up from a programme far to the right of the Guide reaches the top chips, never the sidebar. */
    @Test fun upFromTheGuideReachesTheChips() {
        signIn()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            if (waitFor((By.desc("Live TV")), 30_000) == null) throw AssertionError("Home must open; showing: ${onScreen()}")
            Thread.sleep(2_000)
            scenario.onActivity { app.ui.liveGrid = true }
            openTab(scenario, tab = 1, ready = "Sort & filter", name = "Guide")
            repeat(4) { device.pressDPadLeft(); Thread.sleep(150) }
            device.pressDPadRight()
            Thread.sleep(800)
            val inGrid = pressUntil(6, { device.pressDPadDown() }) { k -> k != null && (k.startsWith("gp:") || k.startsWith("gch:")) }
            if (inGrid == null || !(inGrid.startsWith("gp:") || inGrid.startsWith("gch:"))) {
                throw AssertionError("Guide: Down must reach the guide (focus: $inGrid; showing: ${onScreen()})")
            }
            repeat(5) { device.pressDPadRight(); Thread.sleep(250) }
            val top = pressUntil(12, { device.pressDPadUp() }) { it?.startsWith("tb:") == true || it == NativeFocus.NO_KEY }
            if (top?.startsWith("tb:") != true) throw AssertionError("Guide: Up from a far-right programme must reach the top chips (focus: $top)")
        }
    }

    /** My list: Up from the first row of the grid goes to the active chip, Down from the chips to the grid. */
    @Test fun myListGridAndChipsReachEachOther() {
        signIn()
        val picks = app.catalog.movies.take(14)
        instrumentation.runOnMainSync {
            app.store.setFavs(profile.id, picks.map { dev.relay.tv.data.FavItem("movie", it.id, it.name, it.poster) })
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            if (waitFor((By.desc("Live TV")), 30_000) == null) throw AssertionError("Home must open; showing: ${onScreen()}")
            Thread.sleep(2_000)
            openTab(scenario, tab = dev.relay.tv.ui.Tabs.MY_LIST, ready = "My list", name = "My list")
            repeat(4) { device.pressDPadLeft(); Thread.sleep(150) }
            device.pressDPadRight()
            Thread.sleep(800)
            val inGrid = pressUntil(4, { device.pressDPadDown() }) { it?.startsWith("my:movie:") == true }
            if (inGrid?.startsWith("my:movie:") != true) throw AssertionError("My list: Down from the chips must reach the grid (focus: $inGrid)")
            repeat(2) { device.pressDPadRight(); Thread.sleep(200) }
            device.pressDPadUp()
            Thread.sleep(500)
            val up = NativeFocus.key
            if (up != "my:all") throw AssertionError("My list: Up from the first row must reach the active chip (focus: $up)")
        }
        instrumentation.runOnMainSync { app.store.setFavs(profile.id, emptyList()) }
    }

    /** The focused top-bar button's key, or its text for anything else. */
    private fun topKey(): String? {
        NativeFocus.key?.takeIf { it.startsWith("pc:") }?.let { return it }
        return device.findObject(By.focused(true))?.let { o -> runCatching { o.text ?: o.resourceName }.getOrNull() }
    }

    @Test fun liveControlsReachChannelsAndFavourite() {
        signIn()
        val ch = app.catalog.channels.first()
        instrumentation.runOnMainSync {
            app.store.setFavs(profile.id, emptyList())
            app.pendingPlay = PlayRequest(
                profile.id, listOf(PlayItem("live:${ch.id}", "live", ch.name, streamId = ch.id.toString(), ext = "ts")), 0, live = true,
            )
        }
        ActivityScenario.launch(PlayerActivity::class.java).use {
            Thread.sleep(6_000)
            device.pressDPadRight() // the controls
            Thread.sleep(1_000)
            device.pressDPadUp()
            Thread.sleep(600)
            // The top bar is Compose (PlayerChrome): its buttons are found by key; the focused node carries the key
            // as its resource id, and its label only in the merged text, which UI Automator may not report.
            val focused = topKey()
            android.util.Log.i("RelayTest", "Player: after Up, focus '$focused'")
            if (focused != "pc:channels") throw AssertionError("Player: Up from the controls must reach Channels (focus: '$focused')")
            device.pressDPadLeft()
            Thread.sleep(400)
            val fav = topKey()
            if (fav != "pc:fav") throw AssertionError("Player: Left from Channels must reach Favourite (focus: '$fav')")
            device.pressDPadCenter()
            Thread.sleep(800)
            var isFav = false
            instrumentation.runOnMainSync { isFav = app.store.isFav(profile.id, "live", ch.id) }
            if (!isFav) throw AssertionError("Player: Favourite must add the channel")
        }
    }

    /**
     * A film on the remote: Up opens the options with something focused (Switch source on a grown-up profile),
     * Down opens the controls, and Up/Down move between the controls and the buttons above them.
     */
    @Test fun filmArrowKeysOpenOptionsAndMoveThroughTheControls() {
        signIn()
        instrumentation.runOnMainSync {
            app.pendingPlay = PlayRequest(
                profile.id, listOf(PlayItem("movie:100001", "movie", "Test movie", streamId = "100001", ext = "ts")), 0,
            )
        }
        ActivityScenario.launch(PlayerActivity::class.java).use {
            Thread.sleep(4_000)
            // Media3 shows its controls when playback starts; the keys below are for the picture alone, so wait
            // for them to hide (they time out after a few seconds), with Back as a last resort.
            // "Options" sits above the controls and shows only while they do.
            val controls = By.text("Options")
            if (!waitGone(controls, 10_000)) {
                device.pressBack()
                if (!waitGone(controls, 3_000)) throw AssertionError("Player: the controls must hide; showing: ${onScreen()}")
            }
            Thread.sleep(800)
            device.pressDPadUp()
            var key: String? = null
            repeat(20) { if (key?.startsWith("opt:") != true) { Thread.sleep(150); key = NativeFocus.key } }
            android.util.Log.i("RelayTest", "Player: after Up, focus $key")
            if (key?.startsWith("opt:") != true) throw AssertionError("Player: Up must open the options with a control focused (focus: $key; showing: ${onScreen()})")
            if (key != "opt:sources") throw AssertionError("Player: the options must open on Switch source (focus: $key)")
            device.pressBack()
            Thread.sleep(800)
            device.pressDPadDown()
            Thread.sleep(1_200)
            fun focusedText(): String? {
                NativeFocus.refresh()
                return device.findObject(By.focused(true))?.let { o -> runCatching { o.text ?: o.contentDescription }.getOrNull() ?: o.resourceName }
            }
            val onControls = device.findObject(By.focused(true))
            if (onControls == null) throw AssertionError("Player: Down must open the controls with a control focused; showing: ${onScreen()}")
            val first = focusedText()
            android.util.Log.i("RelayTest", "Player: after Down, focus '$first'")
            device.pressDPadUp()
            Thread.sleep(500)
            // Up may stop on the seek bar first; a second press reaches the buttons above the controls.
            if (topKey() != "pc:options") { device.pressDPadUp(); Thread.sleep(500) }
            val top = topKey()
            if (top != "pc:options") throw AssertionError("Player: Up from the controls must reach Options (focus: '$top')")
            // The top bar is Compose (PlayerChrome) over Media3's View controls: at its edges the remote must
            // neither drop focus nor slip into the video behind it.
            for ((name, press) in listOf<Pair<String, () -> Unit>>(
                "Left" to { device.pressDPadLeft() }, "Right" to { device.pressDPadRight() }, "Up" to { device.pressDPadUp() },
            )) {
                press()
                Thread.sleep(400)
                val k = NativeFocus.key
                if (k != "pc:options") throw AssertionError("Player: $name on Options (the only top button for a film on a TV) must stay on it (focus: $k)")
            }
            device.pressDPadDown()
            Thread.sleep(500)
            val back = focusedText()
            if (back == null || back.contains("Options") || topKey() == "pc:options") throw AssertionError("Player: Down from Options must return to the controls (focus: '$back')")
            // And back again: the hand-off works both ways more than once.
            device.pressDPadUp()
            Thread.sleep(500)
            if (topKey() != "pc:options") { device.pressDPadUp(); Thread.sleep(500) }
            if (NativeFocus.key != "pc:options") throw AssertionError("Player: a second Up must reach Options again (focus: ${NativeFocus.key})")
        }
    }

    /**
     * The failure panel (PlayerChrome, Compose) takes the remote: it opens with Retry focused, the arrows move
     * between its buttons and stop at its edges, and no press lands on the controls or the video behind it.
     */
    @Test fun playerFailurePanelKeepsTheRemoteInside() {
        signIn()
        instrumentation.runOnMainSync {
            app.pendingPlay = PlayRequest(
                profile.id, listOf(PlayItem("movie:100001", "movie", "Test movie", streamId = "100001", ext = "ts")), 0,
            )
        }
        ActivityScenario.launch(PlayerActivity::class.java).use { scenario ->
            Thread.sleep(3_000)
            // The panel the player shows when a source fails: Retry, then the three ways out.
            scenario.onActivity { a ->
                androidx.lifecycle.ViewModelProvider(a)[dev.relay.tv.player.PlayerViewModel::class.java].showFailure(
                    dev.relay.tv.player.FailureInfo(
                        "This source isn't responding", "Test failure.",
                        canChooseSource = true, canPlayIptv = true, canReturnToDetails = true,
                    ),
                )
            }
            var key: String? = null
            repeat(20) { if (key != "pf:retry") { Thread.sleep(150); key = NativeFocus.key } }
            if (key != "pf:retry") throw AssertionError("Failure panel: must open with Retry focused (focus: $key; showing: ${onScreen()})")
            val rows = listOf(listOf("pf:retry"), listOf("pf:source", "pf:iptv", "pf:details"))
            fun expect(step: String, want: String) {
                Thread.sleep(350)
                val k = NativeFocus.key
                if (k != want) throw AssertionError("Failure panel: $step must focus $want (focus: $k)")
            }
            device.pressDPadUp(); expect("Up from Retry", "pf:retry")
            device.pressDPadLeft(); expect("Left from Retry", "pf:retry")
            device.pressDPadRight(); expect("Right from Retry", "pf:retry")
            device.pressDPadDown(); expect("Down from Retry", rows[1][0])
            device.pressDPadLeft(); expect("Left from the first button of a row", rows[1][0])
            device.pressDPadRight(); expect("Right", rows[1][1])
            device.pressDPadRight(); expect("Right", rows[1][2])
            device.pressDPadRight(); expect("Right from the last button", rows[1][2])
            device.pressDPadDown(); expect("Down from the last row", rows[1][2])
            device.pressDPadUp(); expect("Up to the first row", "pf:retry")
            // Back on the panel leaves the player (as its still-watching wording says) instead of leaving focus
            // stranded behind a panel that is still up.
            device.pressBack()
            var closed = false
            repeat(20) { if (!closed) { Thread.sleep(200); closed = scenario.state == androidx.lifecycle.Lifecycle.State.DESTROYED } }
            if (!closed) throw AssertionError("Failure panel: Back must close the player (state ${scenario.state}; focus ${NativeFocus.key})")
        }
    }

    @Test fun homeRowsAlignToTopWithoutPreviousRowPeeking() {
        signIn()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            if (waitFor((By.desc("Live TV")), 30_000) == null) throw AssertionError("Home must open; showing: ${onScreen()}")
            Thread.sleep(2_000)
            repeat(4) { device.pressDPadLeft(); Thread.sleep(150) }
            Thread.sleep(400)
            assertTrue("Home: Left must reach sidebar (focus: ${NativeFocus.key})", NativeFocus.key == NativeFocus.NO_KEY)
            device.pressDPadRight()
            Thread.sleep(800)
            val initial = NativeFocus.key
            if (initial == null || initial == NativeFocus.NO_KEY) {
                throw AssertionError("Home: Right from sidebar must enter first row (focus: $initial; showing: ${onScreen()})")
            }
            var prev = initial
            repeat(2) { stepIndex ->
                device.pressDPadDown()
                Thread.sleep(900)
                val next = NativeFocus.key
                step("Home", "Down #${stepIndex + 1} ($prev -> $next)")
                if (next == null || next == NativeFocus.NO_KEY || next == prev) {
                    throw AssertionError("Home: Down #${stepIndex + 1} must advance to next row (prev=$prev, next=$next)")
                }
                prev = next
            }
            var summary = ""
            var activeVisualTop = Int.MAX_VALUE
            var activeIndex = -1
            var prevVisualBottom = Int.MIN_VALUE
            scenario.onActivity {
                val info = app.ui.homeList.layoutInfo
                val nonEmpty = info.visibleItemsInfo.filter { it.size > 0 }
                summary = "start=${info.beforeContentPadding} vpStart=${info.viewportStartOffset} " +
                    nonEmpty.joinToString { "[i=${it.index}, top=${it.offset - info.viewportStartOffset}, size=${it.size}]" }
                val active = nonEmpty.filter { (it.offset - info.viewportStartOffset) >= -24 }
                    .minByOrNull { it.offset - info.viewportStartOffset }
                if (active != null) {
                    activeVisualTop = active.offset - info.viewportStartOffset
                    activeIndex = active.index
                    val prevItem = nonEmpty.lastOrNull { it.index < activeIndex }
                    if (prevItem != null) {
                        prevVisualBottom = (prevItem.offset - info.viewportStartOffset) + prevItem.size
                    }
                }
            }
            android.util.Log.i("RelayTest", "Home scrolled layout: $summary")
            assertTrue("Home: active scrolled row must exist and align near top inset ($summary)", activeIndex >= 0 && activeVisualTop in 0..24)
            if (prevVisualBottom != Int.MIN_VALUE) {
                assertTrue("Home: previous row must stay clipped inside top inset so no titles peek ($summary)", prevVisualBottom <= 24)
            }
            repeat(2) { stepIndex ->
                val beforeUp = NativeFocus.key
                device.pressDPadUp()
                Thread.sleep(900)
                val afterUp = NativeFocus.key
                step("Home", "Up #${stepIndex + 1} ($beforeUp -> $afterUp)")
                if (afterUp == null || afterUp == NativeFocus.NO_KEY || afterUp == beforeUp) {
                    throw AssertionError("Home: Up #${stepIndex + 1} must move up to previous row without jumping to sidebar (before=$beforeUp, after=$afterUp)")
                }
            }

            // Movies: verify pinned Filter bar stays visible, Down x2 aligns rows cleanly without peeking,
            // and Up x2 steps row-by-row back to row 0 before Up #3 reaches the pinned chip bar.
            var moviesOpened = false
            repeat(3) {
                if (!moviesOpened) {
                    scenario.onActivity { app.ui.tab = 2 }
                    Thread.sleep(400)
                    moviesOpened = waitFor((By.text("Filter ▾")), 8_000) != null
                }
            }
            if (!moviesOpened || waitFor((By.text("Recently added")), 15_000) == null) {
                throw AssertionError("Movies must open before row alignment check; showing: ${onScreen()}")
            }
            Thread.sleep(1_200)
            repeat(4) { device.pressDPadLeft(); Thread.sleep(150) }
            Thread.sleep(300)
            assertTrue("Movies: Left must reach sidebar (focus: ${NativeFocus.key})", NativeFocus.key == NativeFocus.NO_KEY)
            device.pressDPadRight()
            Thread.sleep(800)
            if (NativeFocus.key?.startsWith("sp:") == true) {
                device.pressDPadDown()
                Thread.sleep(700)
            }
            var prevMv = NativeFocus.key
            if (prevMv == null || !prevMv.startsWith("mv:")) {
                throw AssertionError("Movies: must enter first poster row before Down checks (focus: $prevMv; showing: ${onScreen()})")
            }
            fun mvRowId(key: String?): String? = key?.removePrefix("mv:")?.substringBefore(':')
            repeat(2) { stepIndex ->
                device.pressDPadDown()
                Thread.sleep(900)
                val nextMv = NativeFocus.key
                step("Movies", "Down #${stepIndex + 1} ($prevMv -> $nextMv)")
                if (nextMv == null || !nextMv.startsWith("mv:") || mvRowId(nextMv) == mvRowId(prevMv)) {
                    throw AssertionError("Movies: Down #${stepIndex + 1} must advance to next row (prev=$prevMv, next=$nextMv)")
                }
                prevMv = nextMv
            }
            var mvSummary = ""
            var mvActiveVisualTop = Int.MAX_VALUE
            var mvActiveIndex = -1
            var mvPrevVisualBottom = Int.MIN_VALUE
            scenario.onActivity {
                val info = app.ui.movieRows.layoutInfo
                val nonEmpty = info.visibleItemsInfo.filter { it.size > 0 }
                mvSummary = "start=${info.beforeContentPadding} vpStart=${info.viewportStartOffset} " +
                    nonEmpty.joinToString { "[i=${it.index}, top=${it.offset - info.viewportStartOffset}, size=${it.size}]" }
                val active = nonEmpty.filter { (it.offset - info.viewportStartOffset) >= -24 }
                    .minByOrNull { it.offset - info.viewportStartOffset }
                if (active != null) {
                    mvActiveVisualTop = active.offset - info.viewportStartOffset
                    mvActiveIndex = active.index
                    val prevItem = nonEmpty.lastOrNull { it.index < mvActiveIndex }
                    if (prevItem != null) {
                        mvPrevVisualBottom = (prevItem.offset - info.viewportStartOffset) + prevItem.size
                    }
                }
            }
            android.util.Log.i("RelayTest", "Movies scrolled layout: $mvSummary")
            assertTrue("Movies: active scrolled row must exist and align near top inset ($mvSummary)", mvActiveIndex >= 0 && mvActiveVisualTop in 0..24)
            if (mvPrevVisualBottom != Int.MIN_VALUE) {
                assertTrue("Movies: previous row must stay clipped inside top inset so no titles peek ($mvSummary)", mvPrevVisualBottom <= 24)
            }
            assertTrue("Movies: pinned Filter ▾ chip must remain visible when scrolled down", device.findObject(By.text("Filter ▾")) != null)
            repeat(2) { stepIndex ->
                val beforeUpMv = NativeFocus.key
                device.pressDPadUp()
                Thread.sleep(900)
                val afterUpMv = NativeFocus.key
                step("Movies", "Up #${stepIndex + 1} ($beforeUpMv -> $afterUpMv)")
                if (afterUpMv == null || !afterUpMv.startsWith("mv:") || mvRowId(afterUpMv) == mvRowId(beforeUpMv)) {
                    throw AssertionError("Movies: Up #${stepIndex + 1} must step back row-by-row (before=$beforeUpMv, after=$afterUpMv)")
                }
            }
            device.pressDPadUp()
            Thread.sleep(700)
            step("Movies", "Up #3 to pinned chips")
            if (NativeFocus.key?.startsWith("sp:") != true) {
                throw AssertionError("Movies: Up #3 from row 0 must reach pinned chips (focus: ${NativeFocus.key})")
            }
        }
    }

    /**
     * The viewer's own path between tabs: Left into the sidebar, Up/Down to a tab, OK. Each time focus must end
     * up inside the page and stay there through a few more presses, never on nothing (which used to need Back).
     */
    @Test fun choosingEachTabFromTheSidebarLeavesFocusInThePage() {
        signIn()
        ActivityScenario.launch(MainActivity::class.java).use {
            if (waitFor((By.desc("Live TV")), 30_000) == null) throw AssertionError("Home must open; showing: ${onScreen()}")
            awaitContentFocus("Home at start-up", 8_000)
            // The sidebar from the top: the profile, then these, in this order.
            val order = listOf("Search", "Home", "Live TV", "Movies", "Series", "My list", "Downloads", "Settings")
            val tabs = mapOf(
                "Search" to dev.relay.tv.ui.Tabs.SEARCH, "Home" to dev.relay.tv.ui.Tabs.HOME, "Live TV" to dev.relay.tv.ui.Tabs.LIVE,
                "Movies" to dev.relay.tv.ui.Tabs.MOVIES, "Series" to dev.relay.tv.ui.Tabs.SERIES,
                "My list" to dev.relay.tv.ui.Tabs.MY_LIST, "Settings" to dev.relay.tv.ui.Tabs.SETTINGS,
            )
            for (label in listOf("Live TV", "Movies", "Series", "My list", "Search", "Settings", "Home", "Live TV")) {
                // Into the sidebar: Left until it opens (its labels show only then).
                repeat(8) { if (!sidebarOpen()) { device.pressDPadLeft(); Thread.sleep(300) } }
                if (!sidebarOpen()) throw AssertionError("$label: Left must reach the sidebar (focus: ${NativeFocus.key}; showing: ${onScreen()})")
                // Up or Down along the sidebar until its focused item is the tab (each item carries its label).
                repeat(12) {
                    val now = focusedLabel()?.substringBefore(" / ")
                    if (now == label) return@repeat
                    val at = order.indexOf(now)
                    if (at >= 0 && at > order.indexOf(label)) device.pressDPadUp() else device.pressDPadDown()
                    Thread.sleep(250)
                    if (!sidebarOpen()) throw AssertionError("$label: Up/Down must stay in the sidebar (focus: '${focusedLabel()}')")
                }
                val chosen = focusedLabel()
                if (chosen?.substringBefore(" / ") != label) throw AssertionError("$label: the sidebar must reach it (on '$chosen')")
                android.util.Log.i("RelayTest", "Tabs: on '$chosen' in the sidebar for $label")
                device.pressDPadCenter()
                val deadline = SystemClock.elapsedRealtime() + 3_000
                while (SystemClock.elapsedRealtime() < deadline && app.ui.tab != tabs.getValue(label)) Thread.sleep(100)
                if (app.ui.tab != tabs.getValue(label)) {
                    throw AssertionError("$label: OK in the sidebar must open it (tab ${app.ui.tab}, sidebar was on '$chosen', now '${focusedLabel()}'); showing: ${onScreen()}")
                }
                awaitContentFocus(label, 8_000)
                // Lists that finish loading after the switch must not take focus away with them.
                device.pressDPadDown(); Thread.sleep(500)
                device.pressDPadUp(); Thread.sleep(500)
                Thread.sleep(1_500)
                if (NativeFocus.key == null) throw AssertionError("$label: focus was lost a moment after the switch; showing: ${onScreen()}")
            }
        }
    }

    /** The focused control's description or text, with what is inside it (the sidebar's items carry their label). */
    private fun focusedLabel(): String? {
        NativeFocus.refresh()
        val o = device.findObject(By.focused(true)) ?: return null
        return runCatching {
            listOfNotNull(o.contentDescription, o.text).plus(o.children.flatMap { c -> listOfNotNull(c.contentDescription, c.text) })
                .joinToString(" / ")
        }.getOrNull()
    }

    /** The sidebar is open (it has focus): its labels show (only then are they text on screen). */
    private fun sidebarOpen(): Boolean {
        NativeFocus.refresh()
        return listOf("Downloads", "Live TV", "My list").all { device.findObject(By.text(it)) != null }
    }

    /** Waits until something in the page (not the sidebar, not nothing) has focus. */
    private fun awaitContentFocus(name: String, ms: Long) {
        val deadline = SystemClock.elapsedRealtime() + ms
        while (SystemClock.elapsedRealtime() < deadline) {
            if (NativeFocus.key != null && !sidebarOpen()) return
            Thread.sleep(150)
        }
        var compose = ""
        instrumentation.runOnMainSync { compose = app.ui.activeFocus().describe() }
        throw AssertionError("$name: focus must land in the page (focus: ${NativeFocus.key}, sidebar open: ${sidebarOpen()}, Compose: $compose); showing: ${onScreen()}")
    }

    @Test fun startsInHomeContentWithTheSidebarCollapsed() {
        signIn()
        ActivityScenario.launch(MainActivity::class.java).use {
            if (waitFor((By.desc("Live TV")), 30_000) == null) throw AssertionError("Home must open; showing: ${onScreen()}")
            val deadline = SystemClock.elapsedRealtime() + 6_000
            while (SystemClock.elapsedRealtime() < deadline && (NativeFocus.key == null || NativeFocus.key == NativeFocus.NO_KEY)) Thread.sleep(100)
            val key = NativeFocus.key
            if (key == null || key == NativeFocus.NO_KEY) throw AssertionError("Start-up must focus Home's content, not the sidebar (focus: $key)")
            // Collapsed: the sidebar shows icons only, so no labels such as "My list".
            assertNull("The sidebar must stay collapsed at start-up", device.findObject(By.text("My list")))
        }
    }

    @Test fun switchingToUnvisitedTabDoesNotReopenSidebar() {
        signIn()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            if (waitFor((By.desc("Live TV")), 30_000) == null) throw AssertionError("Home must open; showing: ${onScreen()}")
            Thread.sleep(1_500)
            // Enter Home content so Home's FocusMemory records a non-null key, leaving Live TV / Movies / Settings unvisited (lastKey == null).
            repeat(6) {
                if (NativeFocus.key == null || NativeFocus.key == NativeFocus.NO_KEY) {
                    device.pressDPadRight()
                    Thread.sleep(500)
                }
            }
            val homeFocus = NativeFocus.key
            if (homeFocus == null || homeFocus == NativeFocus.NO_KEY) {
                throw AssertionError("Home: Right from sidebar must enter Home content (focus: $homeFocus)")
            }
            step("Home", "Right into content ($homeFocus)")

            // Switch to unvisited Live TV (tab = 1), Movies (tab = 2), and Settings (tab = 5).
            // InitialFocus on TvSidebar must NOT re-fire; focus stays on the page and Left can later reach TvSidebar.
            for ((tab, marker) in listOf(1 to "Sort & filter", 2 to "Filter ▾", 5 to "About & diagnostics")) {
                openTab(scenario, tab = tab, ready = marker, name = "Tab$tab")
                val landed = pressUntil(8, { Thread.sleep(200) }) { k -> k != null && k != NativeFocus.NO_KEY }
                if (landed == null || landed == NativeFocus.NO_KEY || device.findObject(By.text("My list")) != null) {
                    throw AssertionError("Tab $tab: switching from content to unvisited tab must focus page and keep TvSidebar collapsed (focus=$landed; showing=${onScreen()})")
                }
                step("Tab$tab", "after switching from Home")
            }
        }
    }

    /**
     * Reported on a TV: three films and then an episode in Continue watching. The episode's card is taller (its
     * "S1 E1" and episode name lines), so Down from the first card jumped along the row to it instead of leaving
     * the row. One Down must leave Continue watching.
     */
    @Test fun downFromContinueWatchingLeavesTheRowWhenAnEpisodeIsInIt() {
        signIn()
        val now = System.currentTimeMillis()
        val films = app.catalog.movies.take(3).mapIndexed { i, m ->
            WatchEntry(
                key = "movie:${m.id}", kind = "movie", title = m.name, subtitle = m.year, image = m.poster,
                streamId = m.id.toString(), ext = m.ext, position = 600_000L, duration = 5_400_000L, updated = now - i * 1_000L,
            )
        }
        val series = app.catalog.series.first()
        val episode = WatchEntry(
            key = "episode:${series.id}:test-e1", kind = "episode", title = series.name, subtitle = "S1 E1 · Winter Is Coming",
            image = series.cover, streamId = "test-e1", ext = "mkv", seriesId = series.id,
            position = 600_000L, duration = 3_600_000L, updated = now - 10_000L,
        )
        val seeded = films + episode
        instrumentation.runOnMainSync { seeded.forEach { app.store.record(profile.id, it) } }
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                if (waitFor((By.desc("Live TV")), 30_000) == null) throw AssertionError("Home must open; showing: ${onScreen()}")
                Thread.sleep(1_500)
                val first = "cw:${films[0].key}"
                repeat(4) { device.pressDPadLeft(); Thread.sleep(150) }
                val landed = pressUntil(8, { device.pressDPadRight() }) { it == first }
                assertEquals("Right from the sidebar must reach the first Continue watching card", first, landed)
                device.pressDPadDown()
                var after: String? = null
                repeat(10) { if (after == null || after == first) { Thread.sleep(150); after = NativeFocus.key } }
                android.util.Log.i("RelayTest", "Home: Down from the first Continue watching card, focus $after")
                if (after == null || after.startsWith("cw:")) {
                    throw AssertionError("Home: one Down from the first Continue watching card must leave the row (focus: $after)")
                }
            }
        } finally {
            instrumentation.runOnMainSync { seeded.forEach { app.store.removeHistory(profile.id, it.key) } }
        }
    }

    @Test fun holdOkOnContinueWatchingOpensDialogAndStaysOpenThroughRepeatsAndRelease() {
        signIn()
        val movie = app.catalog.movies.first()
        val cwKey = "cw:movie:${movie.id}"
        val entry = WatchEntry(
            key = "movie:${movie.id}",
            kind = "movie",
            title = movie.name,
            subtitle = movie.year,
            image = movie.poster,
            streamId = movie.id.toString(),
            ext = movie.ext,
            position = 120_000L,
            duration = 5_400_000L,
            updated = System.currentTimeMillis(),
        )
        instrumentation.runOnMainSync { app.store.record(profile.id, entry) }
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                if (waitFor((By.desc("Live TV")), 30_000) == null) {
                    throw AssertionError("Home must open; showing: ${onScreen()}")
                }
                Thread.sleep(1_500)
                // Focus the seeded Continue Watching card via D-pad.
                repeat(4) { device.pressDPadLeft(); Thread.sleep(150) }
                val landed = pressUntil(8, { device.pressDPadRight() }) { it == cwKey }
                assertEquals("Right from sidebar must focus seeded Continue Watching card", cwKey, landed)

                val timeoutMs = ViewConfiguration.getLongPressTimeout().toLong()
                val downTime = SystemClock.uptimeMillis()
                instrumentation.sendKeySync(KeyEvent(downTime, downTime, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 0))
                Thread.sleep(timeoutMs + 250L)

                if (waitFor((By.text("Resume")), 3_000) == null) {
                    throw AssertionError("Long-pressing OK on Continue Watching must open options dialog; showing: ${onScreen()}")
                }

                // Remaining repeats and release of the held OK must be swallowed by LongPressGuard.
                instrumentation.sendKeySync(
                    KeyEvent(downTime, SystemClock.uptimeMillis(), KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 1),
                )
                instrumentation.sendKeySync(
                    KeyEvent(downTime, SystemClock.uptimeMillis(), KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 2),
                )
                instrumentation.sendKeySync(
                    KeyEvent(downTime, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER, 0),
                )
                Thread.sleep(500)

                assertTrue(
                    "Options dialog must remain open through repeats and release; showing: ${onScreen()}",
                    device.findObject(By.text("Resume")) != null,
                )
                assertNull("PlayerActivity must NOT launch from held OK release", PlayerActivity.current?.get())

                // Back closes dialog and restores focus to the cw:... card.
                device.pressBack()
                if (waitGone((By.text("Resume")), 5_000) != true) {
                    throw AssertionError("Back must close Continue Watching options dialog")
                }
                repeat(20) {
                    if (NativeFocus.key != cwKey) Thread.sleep(100)
                }
                assertEquals("Back from options dialog must restore focus to $cwKey", cwKey, NativeFocus.key)

                // Hold OK again, release, then send a fresh short OK to confirm "Resume" launches PlayerActivity.
                val downTime2 = SystemClock.uptimeMillis()
                instrumentation.sendKeySync(KeyEvent(downTime2, downTime2, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 0))
                Thread.sleep(timeoutMs + 250L)
                if (waitFor((By.text("Resume")), 3_000) == null) {
                    throw AssertionError("Second long-press on Continue Watching must open options dialog")
                }
                instrumentation.sendKeySync(
                    KeyEvent(downTime2, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER, 0),
                )
                Thread.sleep(300)
                device.pressDPadCenter()

                var launched = false
                repeat(40) {
                    if (PlayerActivity.current?.get() != null) launched = true
                    if (!launched) Thread.sleep(200)
                }
                assertTrue("Fresh short OK on Resume must launch PlayerActivity", launched)
                instrumentation.runOnMainSync { PlayerActivity.current?.get()?.finish() }
            }
        } finally {
            instrumentation.runOnMainSync { app.store.dismiss(profile.id, entry.key) }
        }
    }

    private fun step(name: String, key: String) = android.util.Log.i("RelayTest", "$name: after $key, focus ${NativeFocus.key}")

    /** The whole layout tree in the log (tag RelayTest), for a failure the texts alone don't explain. */
    private fun dumpTree() {
        android.util.Log.i(
            "RelayTest",
            "STATE tab=${app.ui.tab} movieSeeAll=${app.ui.movieSeeAll} seriesSeeAll=${app.ui.seriesSeeAll} liveGrid=${app.ui.liveGrid} liveCat=${app.ui.liveCat} focus=${NativeFocus.key} activeLast=${app.ui.activeFocus().lastKey} liveCh=${app.catalog.channels.size}",
        )
        val out = java.io.ByteArrayOutputStream()
        runCatching { device.dumpWindowHierarchy(out) }
        val xml = out.toString()
        val nodes = Regex("<node [^>]*>").findAll(xml).toList()
        android.util.Log.i("RelayTest", "focus probe: ${NativeFocus.key}; tree ${xml.length} chars, ${nodes.size} nodes")
        val informative = ArrayList<String>()
        val raw = ArrayList<String>()
        nodes.forEach { m ->
            val n = m.value
            fun a(k: String) = Regex("$k=\"([^\"]*)\"").find(n)?.groupValues?.get(1).orEmpty()
            val cls = a("class").substringAfterLast('.')
            val txt = a("text").take(40)
            val desc = a("content-desc").take(30)
            val foc = a("focused")
            val bnd = a("bounds")
            if (raw.size < 15) raw += "$cls pkg=${a("package")} vis=${a("visible-to-user")} foc=$foc bnd=$bnd"
            if (txt.isNotEmpty() || desc.isNotEmpty() || foc == "true") {
                informative += "$cls text='$txt' desc='$desc' foc=$foc bnd=$bnd"
            }
        }
        informative.forEach { android.util.Log.i("RelayTest", it) }
        if (informative.size < 15) raw.forEach { android.util.Log.i("RelayTest", "RAW $it") }
    }

    /** Like device.wait(Until.findObject(..)), but drops UI Automation's cached tree on every poll. */
    private fun waitFor(selector: androidx.test.uiautomator.BySelector, timeoutMs: Long): androidx.test.uiautomator.UiObject2? {
        val end = android.os.SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            NativeFocus.refresh()
            device.findObject(selector)?.let { return it }
            if (android.os.SystemClock.uptimeMillis() >= end) return null
            Thread.sleep(250)
        }
    }

    private fun waitGone(selector: androidx.test.uiautomator.BySelector, timeoutMs: Long): Boolean {
        val end = android.os.SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            NativeFocus.refresh()
            if (!device.hasObject(selector)) return true
            if (android.os.SystemClock.uptimeMillis() >= end) return false
            Thread.sleep(250)
        }
    }

    private fun onScreen(): List<String> {
        dumpTree()
        // Relay's own recent focus and navigation lines: what moved focus, and when it was lost.
        dev.relay.tv.data.AppLog.recent().filter { "/Focus" in it || "/Nav" in it }.takeLast(30)
            .forEach { android.util.Log.i("RelayTest", "app: $it") }
        return device.findObjects(By.pkg("dev.relay.tv")).mapNotNull { o -> runCatching { o.text }.getOrNull()?.takeIf(String::isNotBlank) }.take(40)
    }
}
