package dev.relay.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UpNextTest {
    private fun ep(id: String, s: Int, n: Int) = Episode(id, s, n, "Ep $n", "mkv", null, null, null)
    private val show = listOf(ep("a", 1, 1), ep("b", 1, 2), ep("c", 2, 1), ep("x", 0, 1))
    private fun h(key: String, series: Int, pos: Long, updated: Long) =
        WatchEntry(key, "episode", "Show", streamId = key.removePrefix("ep:"), ext = "mkv", seriesId = series, position = pos, duration = 1000_000, updated = updated)

    @Test fun combinedRowAdvancesDespiteOlderUnfinishedEpisode() {
        val history = listOf(h("ep:a", 7, 100_000, 10), h("ep:b", 7, 990_000, 20))
        val next = UpNext.build(history, { show }, emptyMap()).single()
        assertEquals("c", next.episode.id)
        val card = ContinueItem(h("ep:c", 7, 0, 0), next)
        assertEquals(listOf(card), ContinueItem.build(history, listOf(card), emptyMap()))
        assertTrue(ContinueItem.build(history, listOf(card), mapOf(card.dismissal to 21L)).isEmpty())
        val resumed = h("ep:c", 7, 120_000, 25)
        assertEquals(listOf(ContinueItem(resumed)), ContinueItem.build(history + resumed, listOf(card), emptyMap()))
        assertTrue(ContinueItem.build(history + resumed, emptyList(), mapOf("continue:series:7" to 26L)).isEmpty())
    }

    @Test fun aCheckpointFromBeforeRemovalDoesNotBringTheCardBack() {
        val checkpoint = h("ep:a", 7, 140_000, 40).copy(playbackStartedAt = 10)
        val dismissal = mapOf("continue:series:7" to 20L)
        assertTrue(ContinueItem.build(listOf(checkpoint), emptyList(), dismissal).isEmpty())
        val replay = checkpoint.copy(playbackStartedAt = 30)
        assertEquals(listOf(ContinueItem(replay)), ContinueItem.build(listOf(replay), emptyList(), dismissal))
    }

    /** Seven episodes finished, then autoplay opened the eighth and the viewer left after 4 s. */
    @Test fun anEpisodeJustStartedAfterAFinishedOneStaysInContinueWatching() {
        val eps = (1..8).map { ep("e$it", 1, it) }
        val history = (1..7).map { h("ep:e$it", 9, 1000_000, it * 10L) } + h("ep:e8", 9, 4_000, 75)
        // Newest first, as the store keeps it.
        val newestFirst = history.reversed()
        val row = ContinueItem.build(newestFirst, emptyList(), emptyMap())
        assertEquals(listOf("ep:e8"), row.map { it.entry.key })
        // Up next has nothing to add (the episode is already offered), so the rows never repeat each other.
        val next = UpNext.build(newestFirst, { eps }, emptyMap())
        assertTrue(next.isEmpty())
        assertEquals(listOf("ep:e8"), ContinueItem.build(newestFirst, next.map { ContinueItem(h("ep:${it.episode.id}", 9, 0, 0), it) }, emptyMap()).map { it.entry.key })
        // Removing it from the row keeps it away until it is played again.
        assertTrue(ContinueItem.build(newestFirst, emptyList(), mapOf("continue:series:9" to 76L)).isEmpty())
    }

    /** History entries as Relay writes them, with the "S1 E8 · …" label. */
    private fun he(n: Int, pos: Long, updated: Long) =
        h("ep:e$n", 9, pos, updated).copy(subtitle = "S1 E$n · Episode $n")

    @Test fun autoplayIntoTheNextEpisodeIsOfferedWhateverTheGap() {
        val finished = (1..7).map { he(it, 1000_000, it * 60_000L) }
        // Autoplay, seconds after the finish.
        assertEquals(setOf("ep:e8"), ContinueItem.startedAfterFinished(finished + he(8, 4_000, 7 * 60_000L + 5_000)))
        // The next episode opened two hours later is still where the series stands.
        assertEquals(setOf("ep:e8"), ContinueItem.startedAfterFinished(finished + he(8, 4_000, 7 * 60_000L + 2 * 3_600_000L)))
    }

    @Test fun onlyTheVeryNextEpisodeCounts() {
        val finished = (1..7).map { he(it, 1000_000, it * 60_000L) }
        // Jumping ahead to E10 for a few seconds is not autoplay.
        assertTrue(ContinueItem.startedAfterFinished(finished + he(10, 4_000, 7 * 60_000L + 5_000)).isEmpty())
        // After a finale, the first episode of the next season is next.
        val finale = h("ep:f", 9, 1000_000, 1_000L).copy(subtitle = "S1 E10 · Finale")
        val premiere = h("ep:p", 9, 4_000, 2_000L).copy(subtitle = "S2 E1 · Premiere")
        assertEquals(setOf("ep:p"), ContinueItem.startedAfterFinished(listOf(finale, premiere)))
    }

    @Test fun aQuickLookAtAnEarlierEpisodeNeverTakesOver() {
        val finished = (1..7).map { he(it, 1000_000, it * 60_000L) }
        // E2 opened a minute after finishing E7, then left: not offered, and the row keeps no card for it.
        val peek = finished + he(2, 4_000, 7 * 60_000L + 60_000L)
        assertTrue(ContinueItem.startedAfterFinished(peek).isEmpty())
        assertTrue(ContinueItem.build(peek.reversed(), emptyList(), emptyMap()).none { it.entry.key == "ep:e2" })
    }

    @Test fun withoutEpisodeNumbersOnlyAQuickStartCounts() {
        val finished = h("ep:a", 9, 1000_000, 1_000_000L)
        // Ten minutes is the limit.
        assertEquals(setOf("ep:b"), ContinueItem.startedAfterFinished(listOf(finished, h("ep:b", 9, 4_000, 1_000_000L + ContinueItem.AUTOPLAY_WINDOW_MS))))
        // A two-hour gap without episode numbers is a different evening, not autoplay.
        assertTrue(ContinueItem.startedAfterFinished(listOf(finished, h("ep:b", 9, 4_000, 1_000_000L + 2 * 3_600_000L))).isEmpty())
    }

    @Test fun aBriefLookAtAnEpisodeWithNothingFinishedBeforeItIsNotOffered() {
        val history = listOf(h("ep:b", 9, 4_000, 20), h("ep:a", 9, 200_000, 10))
        assertEquals(listOf("ep:a"), ContinueItem.build(history, emptyList(), emptyMap()).map { it.entry.key })
        assertTrue(ContinueItem.build(listOf(h("ep:a", 9, 4_000, 10)), emptyList(), emptyMap()).isEmpty())
    }

    @Test fun remainingTime() {
        assertEquals("1h 34m left", ContinueItem.remaining(6_000_000, 360_000))
        assertEquals("22m left", ContinueItem.remaining(1_380_000, 60_000))
        assertEquals("<1m left", ContinueItem.remaining(50_000, 20_000))
        assertEquals(null, ContinueItem.remaining(0, 0))
        assertEquals(null, ContinueItem.remaining(100, 101))
    }

    @Test
    fun theEpisodeAfterAFinishedOneIsUpNext() {
        val r = UpNext.build(listOf(h("ep:a", 7, 990_000, 100)), { show }, emptyMap())
        assertEquals(listOf("b"), r.map { it.episode.id })
    }

    @Test
    fun theNextSeasonFollowsTheLastEpisodeAndSpecialsComeLast() {
        val r = UpNext.build(listOf(h("ep:b", 7, 990_000, 100)), { show }, emptyMap())
        assertEquals("c", r.single().episode.id)
        assertTrue(UpNext.build(listOf(h("ep:c", 7, 990_000, 100)), { show }, emptyMap()).single().episode.id == "x")
    }

    @Test
    fun anEpisodeInProgressIsContinueWatchingNotUpNext() {
        val r = UpNext.build(listOf(h("ep:a", 7, 990_000, 100), h("ep:b", 7, 200_000, 200)), { show }, emptyMap())
        assertTrue(r.isEmpty())
    }

    @Test
    fun alreadyWatchedEpisodesAreSkipped() {
        val r = UpNext.build(listOf(h("ep:a", 7, 990_000, 200), h("ep:b", 7, 999_000, 50)), { show }, emptyMap())
        assertEquals("c", r.single().episode.id)
    }

    @Test
    fun aDismissedSeriesReturnsOnceItIsPlayedAgain() {
        val hist = listOf(h("ep:a", 7, 990_000, 100))
        assertTrue(UpNext.build(hist, { show }, mapOf(Dismissals.upNext(7) to 150L)).isEmpty())
        val later = listOf(h("ep:a", 7, 990_000, 300))
        assertEquals(1, UpNext.build(later, { show }, mapOf(Dismissals.upNext(7) to 150L)).size)
    }

    @Test
    fun unknownEpisodesAndHiddenSeriesGiveNothing() {
        val hist = listOf(h("ep:a", 7, 990_000, 100))
        assertTrue(UpNext.build(hist, { null }, emptyMap()).isEmpty())
        assertTrue(UpNext.build(hist, { show }, emptyMap(), allowed = { false }).isEmpty())
        assertTrue(UpNext.build(listOf(h("ep:c", 7, 990_000, 1), h("ep:x", 7, 990_000, 2)), { show }, emptyMap()).isEmpty())
    }

    @Test
    fun seriesToLoadAreTheRecentFinishedOnes() {
        val hist = listOf(h("ep:a", 1, 990_000, 300), h("ep:a", 2, 10_000, 400), h("ep:b", 3, 990_000, 100))
        assertEquals(listOf(1, 3), UpNext.seriesToLoad(hist))
        val dismissed = mapOf(Dismissals.upNext(1) to 350L)
        assertEquals(listOf(3), UpNext.seriesToLoad(hist, max = 1, dismissed = dismissed))
        assertEquals(listOf(1), UpNext.seriesToLoad(hist, max = 2, allowed = { it != 3 }))
    }
}
