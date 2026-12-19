package dev.relay.tv.ui

import dev.relay.tv.data.Episode
import dev.relay.tv.data.UpNext
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class EpisodeCacheTest {
    private val episode = Episode("2", 1, 2, "Two", "mkv", null, null, null)

    @Test fun restoredCardLoadsTheQueueOrPlaysItsOwnEpisode() = runBlocking {
        val item = UpNext.Item(9, episode, 0)
        val first = episode.copy(id = "1", number = 1)
        val loaded = UpNext.playback(item) { sid, id ->
            assertEquals(9, sid)
            assertEquals("2", id)
            listOf(episode, first)
        }
        assertEquals(listOf(first, episode) to 1, loaded)
        assertEquals(listOf(episode) to 0, UpNext.playback(item) { _, _ -> null })
        assertEquals(listOf(episode) to 0, UpNext.playback(item) { _, _ -> listOf(first) })
    }

    @Test fun switchingProvidersRejectsLateResultsIncludingAfterSigningBackIn() {
        var provider = "a"
        val cache = EpisodeCache { provider }
        val ticket = cache.token()
        assertTrue(cache.put(ticket, 1, listOf(episode)))
        provider = "b"
        assertNull(cache.get(1))
        assertFalse(cache.put(ticket, 1, listOf(episode)))
        provider = "a"
        assertFalse(cache.put(ticket, 1, listOf(episode)))
        val next = cache.token()
        cache.clear()
        assertFalse(cache.put(next, 1, listOf(episode)))
    }

    @Test fun accessOrderEvictionAndMemoryTrimKeepRecentlyUsedLists() {
        val cache = EpisodeCache(5) { "provider" }
        for (id in 1..5) cache.put(cache.token(), id, listOf(episode))
        assertNotNull(cache.get(1))
        cache.put(cache.token(), 6, listOf(episode))
        assertNull(cache.get(2))
        cache.trim()
        assertNull(cache.get(3))
        assertNotNull(cache.get(1))
        assertNotNull(cache.get(6))
    }
}
