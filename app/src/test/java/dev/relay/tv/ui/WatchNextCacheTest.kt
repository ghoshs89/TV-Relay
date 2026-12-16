package dev.relay.tv.ui

import dev.relay.tv.data.Episode
import dev.relay.tv.data.Recommendations
import dev.relay.tv.data.TitleRef
import dev.relay.tv.data.UpNext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchNextCacheTest {
    private fun t(tv: Boolean, id: Int, cat: String = "1") = TitleRef(tv, id, "Title $id", "2020", null, cat, 7.0, 0L)

    private val library = (1..20).associate { (false to it) to t(false, it) } + (100..105).associate { (true to it) to t(true, it) }
    private val lookup: (Boolean, Int) -> TitleRef? = { tv, id -> library[tv to id] }

    private val state = Suggestions.State(
        stamp = "old",
        upNext = listOf(UpNext.Item(100, Episode("e8", 1, 8, "Episode 8", "mkv", null, null, 2600), 1234L)),
        rows = Recommendations.Rows(
            forYou = listOf(Recommendations.Pick(t(false, 1), "Because you like drama", 2.0), Recommendations.Pick(t(false, 2), "New", 1.5)),
            because = listOf(Recommendations.Seed(t(true, 101), 1.0, 99L) to listOf(Recommendations.Pick(t(false, 3), "Similar", 1.0))),
        ),
        kidsByAge = mapOf("7" to listOf(t(false, 4))),
    )

    @Test fun rowsComeBackAsTheyWereWithTheNewStamp() {
        val text = WatchNextCache.encode(state, P)
        assertNotNull(text)
        text!!
        val back = WatchNextCache.decode(text, P, "new", lookup, allowed = { true }, seriesExists = { it in 100..105 })!!
        assertEquals("new", back.stamp)
        assertEquals(listOf(1, 2), back.rows.forYou.map { it.title.id })
        assertEquals("Because you like drama", back.rows.forYou[0].reason)
        assertEquals(101, back.rows.because.single().first.title.id)
        assertEquals(listOf(3), back.rows.because.single().second.map { it.title.id })
        assertEquals("e8", back.upNext.single().episode.id)
        assertEquals(1234L, back.upNext.single().after)
        assertEquals(listOf(4), back.kidsByAge.getValue("7").map { it.id })
    }

    @Test fun titlesTheLibraryDroppedOrTheProfileMayNotSeeAreLeftOut() {
        val text = WatchNextCache.encode(state, P)!!
        val noTitle2 = WatchNextCache.decode(text, P, "new", { tv, id -> if (!tv && id == 2) null else lookup(tv, id) }, { true }, { true })!!
        assertEquals(listOf(1), noTitle2.rows.forYou.map { it.title.id })
        // The seed of the "Because you watched" row is restricted now: the whole row goes.
        val noSeed = WatchNextCache.decode(text, P, "new", lookup, allowed = { !(it.tv && it.id == 101) }, seriesExists = { true })!!
        assertTrue(noSeed.rows.because.isEmpty())
        // A series the provider removed takes its Up next card with it.
        val noSeries = WatchNextCache.decode(text, P, "new", lookup, { true }, seriesExists = { false })!!
        assertTrue(noSeries.upNext.isEmpty())
    }

    @Test fun nothingIsSavedOrShownWhenThereAreNoRows() {
        assertNull(WatchNextCache.encode(Suggestions.State("s"), P))
        val text = WatchNextCache.encode(state, P)!!
        assertNull(WatchNextCache.decode(text, P, "new", { _, _ -> null }, { true }, { false }))
    }

    @Test fun unreadableTextGivesNothing() {
        assertNull(WatchNextCache.decode("not json", P, "new", lookup, { true }, { true }))
    }

    @Test
    fun rowsSavedForAnotherProviderAreNeverRead() {
        val text = WatchNextCache.encode(state, P)!!
        val other = WatchNextCache.providerKey(listOf("http://other.example:8080"), "viewer")
        assertNull("ids from one provider mean other titles on another", WatchNextCache.decode(text, other, "new", lookup, { true }, { true }))
        assertNull("no account, nothing to match", WatchNextCache.decode(text, "", "new", lookup, { true }, { true }))
        // A save from before providers were recorded is dropped too; the rows are worked out again in seconds.
        val old = text.replace("\"provider\":\"$P\",", "")
        assertTrue(old != text)
        assertNull(WatchNextCache.decode(old, P, "new", lookup, { true }, { true }))
    }

    @Test
    fun theProviderKeyIgnoresServerOrderAndSpellingButNotTheAccount() {
        val a = WatchNextCache.providerKey(listOf("http://a.example:80", "http://b.example:80"), "viewer")
        assertEquals(a, WatchNextCache.providerKey(listOf("HTTP://B.example:80/", " http://a.example:80"), "viewer"))
        assertTrue(a != WatchNextCache.providerKey(listOf("http://a.example:80", "http://b.example:80"), "someone-else"))
        assertTrue(a != WatchNextCache.providerKey(listOf("http://c.example:80"), "viewer"))
        assertEquals("", WatchNextCache.providerKey(null, null))
        assertTrue("no server name in the key", "example" !in a)
    }

    private companion object {
        val P = WatchNextCache.providerKey(listOf("http://demo.example:8080"), "viewer")
    }
}
