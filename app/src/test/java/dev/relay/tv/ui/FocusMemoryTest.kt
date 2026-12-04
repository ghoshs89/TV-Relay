package dev.relay.tv.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class FocusMemoryTest {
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
        val prevProbe = FocusProbe.lastKey
        try {
            FocusProbe.lastKey = "tb:filters"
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
            assertEquals("tb:filters", FocusProbe.lastKey)

            memory.unregister("mv:recent:1", unattached)
            assertFalse(memory.restoreOrFirst())
            assertEquals("tb:filters", FocusProbe.lastKey)
        } finally {
            FocusProbe.lastKey = prevProbe
        }
    }

    @Test
    fun consumeRestoreIsOneShotPerTickAndFocusFirstMatchingIsSafe() {
        val prevProbe = FocusProbe.lastKey
        try {
            FocusProbe.lastKey = "tb:filters"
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
            assertEquals("tb:filters", FocusProbe.lastKey)
        } finally {
            FocusProbe.lastKey = prevProbe
        }
    }
}
