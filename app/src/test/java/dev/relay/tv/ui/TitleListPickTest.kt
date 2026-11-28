package dev.relay.tv.ui

import dev.relay.tv.data.TitleQuery
import dev.relay.tv.data.TitleSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TitleListPickTest {
    private val recent = TitleQuery(TitleSelection.Recent, emptySet(), emptySet(), listOf("en"))
    private val action = TitleQuery(TitleSelection.Category("12"), emptySet(), emptySet(), emptyList())

    @Test
    fun theReadyListIsShownAsItIs() {
        val s = TitleListPick.of(recent, listOf(1, 2), listOf(9), action)
        assertEquals(listOf(1, 2), s.items)
        assertFalse(s.stale)
    }

    @Test
    fun aRebuildOfTheSameCategoryKeepsTheGridUsable() {
        // Only the library or the language guesses moved (background enrichment): same query.
        val s = TitleListPick.of(recent, exact = null, last = listOf(1, 2), lastQuery = recent)
        assertEquals(listOf(1, 2), s.items)
        assertFalse("the grid must stay focusable", s.stale)
    }

    @Test
    fun anotherCategoryDimsThePreviousListUntilItsOwnIsReady() {
        val s = TitleListPick.of(action, exact = null, last = listOf(1, 2), lastQuery = recent)
        assertEquals(listOf(1, 2), s.items)
        assertTrue(s.stale)
    }

    @Test
    fun nothingBeforeTheFirstList() {
        val s = TitleListPick.of<Int>(recent, exact = null, last = null, lastQuery = null)
        assertNull(s.items)
        assertFalse(s.stale)
    }
}
