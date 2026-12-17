package dev.relay.tv.ui

import dev.relay.tv.data.TitleSort
import org.junit.Assert.assertEquals
import org.junit.Test

class BrowseStateSnapshotTest {
    @Test
    fun roundTripRestoresBrowseFiltersAndClearsPrivateSearchQueries() {
        val source = UiState().apply {
            tab = Tabs.SERIES
            query = "secret query"
            liveFind = "news"
            liveCat = "cat-live"
            liveGrid = true
            liveCountry = "US"
            liveKind = "Sports"
            liveFilters = setOf("HD", "4K")
            guideChannelId = 42
            guideTimeOrigin = 1_700_000_000L
            guideAnchorMinutes.floatValue = 15.5f
            movieCat = "cat-m"
            movieSeeAll = true
            movieSeeAllTitle = "Action"
            movieLangFilter = "bn"
            movieKindFilter = "Drama"
            movieDubbedFilter = true
            movieSort = TitleSort.RATING
            movieAgeBand = 5 to 8
            movieSeeAllFocus.lastKey = "m:99"
            seriesCat = "cat-s"
            seriesSeeAll = true
            seriesSeeAllTitle = "Sci-Fi"
            seriesLangFilter = "en"
            seriesKindFilter = "Thriller"
            seriesDubbedFilter = false
            seriesSort = TitleSort.YEAR
            seriesAgeBand = 9 to 12
            seriesSeeAllFocus.lastKey = "s:77"
            tabFocus(Tabs.MOVIES).lastKey = "mov:1"
            tabFocus(Tabs.SERIES).lastKey = "ser:2"
        }

        val snapshot = source.toBrowseSnapshot()
        val restored = UiState().apply {
            query = "stale"
            liveFind = "stale-live"
            applyBrowseSnapshot(snapshot)
        }

        assertEquals(Tabs.SERIES, restored.tab)
        assertEquals("", restored.query)
        assertEquals("", restored.liveFind)
        assertEquals("cat-live", restored.liveCat)
        assertEquals(true, restored.liveGrid)
        assertEquals("US", restored.liveCountry)
        assertEquals("Sports", restored.liveKind)
        assertEquals(setOf("HD", "4K"), restored.liveFilters)
        assertEquals(42, restored.guideChannelId)
        assertEquals(1_700_000_000L, restored.guideTimeOrigin)
        assertEquals(15.5f, restored.guideAnchorMinutes.floatValue)
        assertEquals("cat-m", restored.movieCat)
        assertEquals(true, restored.movieSeeAll)
        assertEquals("Action", restored.movieSeeAllTitle)
        assertEquals("bn", restored.movieLangFilter)
        assertEquals("Drama", restored.movieKindFilter)
        assertEquals(true, restored.movieDubbedFilter)
        assertEquals(TitleSort.RATING, restored.movieSort)
        assertEquals(5 to 8, restored.movieAgeBand)
        assertEquals("m:99", restored.movieSeeAllFocus.lastKey)
        assertEquals("cat-s", restored.seriesCat)
        assertEquals(true, restored.seriesSeeAll)
        assertEquals("Sci-Fi", restored.seriesSeeAllTitle)
        assertEquals("en", restored.seriesLangFilter)
        assertEquals("Thriller", restored.seriesKindFilter)
        assertEquals(false, restored.seriesDubbedFilter)
        assertEquals(TitleSort.YEAR, restored.seriesSort)
        assertEquals(9 to 12, restored.seriesAgeBand)
        assertEquals("s:77", restored.seriesSeeAllFocus.lastKey)
        assertEquals("mov:1", restored.tabFocus(Tabs.MOVIES).lastKey)
        assertEquals("ser:2", restored.tabFocus(Tabs.SERIES).lastKey)
    }
}
