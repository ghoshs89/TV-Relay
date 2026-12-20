package dev.relay.tv.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class FocusMemoryTest {
    @Test
    fun movingPosterCannotTriggerOffscreenRecovery() {
        val memory = FocusMemory()
        val key = "rec:movie:45"
        memory.register(key, androidx.compose.ui.focus.FocusRequester(), visible = { false })
        memory.onFocusChanged(key, true)
        memory.movingCard = key
        assertFalse(memory.focusedOffScreen())
        memory.movingCard = null
        assertEquals(true, memory.focusedOffScreen())
        memory.onFocusChanged("rec:movie:46", true)
        memory.onFocusChanged(key, false)
        assertEquals("rec:movie:46", memory.currentFocusKey)
    }

    @Test
    fun newerNavigationCancelsPendingRevealImmediately() = kotlinx.coroutines.runBlocking {
        val input = NavigationInput.version
        val memory = FocusMemory()
        memory.lastKey = "rec:movie:1"
        var attempts = 0
        memory.revealCard["rec:movie:1"] = {
            attempts++
            NavigationInput.onKeyDown()
            kotlinx.coroutines.yield()
            error("stale reveal")
        }
        memory.revealRemembered("rec:movie:1", input)
        memory.revealRemembered("rec:movie:1", input)
        assertEquals(1, attempts)
    }

    @Test
    fun offscreenCollectorSurvivesInterruptedReveal() = runTest {
        val started = CompletableDeferred<Unit>()
        val returned = CompletableDeferred<Unit>()
        val completed = mutableListOf<Int>()
        val collector = launch {
            flow {
                emit(1)
                returned.await()
                emit(2)
            }.collectLatest { attempt ->
                NavigationInput.whileCurrent(NavigationInput.version) {
                    if (attempt == 1) {
                        started.complete(Unit)
                        awaitCancellation()
                    }
                    completed += attempt
                }
                returned.complete(Unit)
            }
        }
        started.await()
        NavigationInput.onKeyDown()
        collector.join()
        assertEquals(listOf(2), completed)
    }

    @Test
    fun disposingScreenStillCancelsRevealCaller() = runTest {
        val started = CompletableDeferred<Unit>()
        var continued = false
        val caller = launch {
            NavigationInput.whileCurrent(NavigationInput.version) {
                started.complete(Unit)
                awaitCancellation()
            }
            continued = true
        }
        started.await()
        caller.cancel()
        caller.join()
        assertFalse(continued)
    }

    @Test
    fun tabFocusIsolatesMemoryPerTab() {
        val ui = UiState()
        val live = ui.tabFocus(Tabs.LIVE)
        val movies = ui.tabFocus(Tabs.MOVIES)
        assertNotSame(live, movies)
        assertSame(live, ui.tabFocus(Tabs.LIVE))

        live.lastKey = "ch:42"
        movies.lastKey = "mv:row1:99"
        assertEquals("ch:42", ui.tabFocus(Tabs.LIVE).lastKey)
        assertEquals("mv:row1:99", ui.tabFocus(Tabs.MOVIES).lastKey)
    }

    @Test
    fun activeFocusSwitchesBetweenRowsAndSeeAllWithoutClobbering() {
        val ui = UiState()
        ui.tab = Tabs.MOVIES
        ui.tabFocus(Tabs.MOVIES).lastKey = "mv:recent:7"
        assertSame(ui.tabFocus(Tabs.MOVIES), ui.activeFocus())
        assertEquals("mv:recent:7", ui.activeFocus().lastKey)

        ui.movieSeeAll = true
        assertSame(ui.movieSeeAllFocus, ui.activeFocus())
        assertNull(ui.activeFocus().lastKey)
        ui.movieSeeAllFocus.lastKey = "mv:55"

        ui.movieSeeAll = false
        assertSame(ui.tabFocus(Tabs.MOVIES), ui.activeFocus())
        assertEquals("mv:recent:7", ui.activeFocus().lastKey)
    }

    @Test
    fun fallbackPrefixAndRestoreAreSafeWhenEmptyOrUnattached() {
        run {
            val memory = FocusMemory()
            assertNull(memory.fallbackPrefix)
            assertFalse(memory.restore())
            assertFalse(memory.restoreFallbackPrefix())
            assertFalse(memory.restoreOrFirst())

            val unattached = androidx.compose.ui.focus.FocusRequester()
            memory.register("mv:recent:1", unattached)
            memory.lastKey = "mv:recent:1"
            memory.fallbackPrefix = "mv:recent:"
            assertFalse(memory.restore())
            assertFalse(memory.restoreFallbackPrefix())
            assertFalse(memory.restoreOrFirst())
            assertEquals("mv:recent:", memory.fallbackPrefix)

            memory.unregister("mv:recent:1", unattached)
            assertFalse(memory.restoreOrFirst())
        }
    }

    @Test
    fun consumeRestoreIsOneShotPerTickAndFocusFirstMatchingIsSafe() {
        run {
            val memory = FocusMemory()
            assertFalse(memory.consumeRestore())

            memory.restoreTick++
            org.junit.Assert.assertTrue(memory.consumeRestore())
            assertFalse(memory.consumeRestore())

            memory.restoreTick++
            org.junit.Assert.assertTrue(memory.consumeRestore())
            assertFalse(memory.consumeRestore())

            val unattached = androidx.compose.ui.focus.FocusRequester()
            memory.register("mv:recent:1", unattached)
            assertFalse(memory.focusFirstMatching { it.startsWith("mv:recent:") })
        }
    }
}
