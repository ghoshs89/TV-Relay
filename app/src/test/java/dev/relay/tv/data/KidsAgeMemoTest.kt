package dev.relay.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The 1.0.177 bug: a kids row offered a film whose certificate was only in TMDB's memory cache. The cache
 * trimmed itself as the child moved across cards, and the detail page then refused the film and closed.
 */
class KidsAgeMemoTest {
    private fun info(cert: String?, genres: List<String> = listOf("Animation")) =
        Tmdb.Info(overview = null, backdrop = null, poster = null, rating = null, year = null, genres = genres, cast = emptyList(), certification = cert)

    @Test fun certificateSeenOnlyInMemoryIsKeptAfterTheCacheForgetsIt() {
        val learned = LearnedMeta()
        var cached: Tmdb.Info? = info("G")
        val first = TitleCert.read("m:1", learned) { cached }
        assertEquals("G", first.cert)
        assertTrue("a certificate found only in memory is saved with the title", first.saved)

        cached = null // TMDB's memory cache trimmed the entry
        val later = TitleCert.read("m:1", learned) { cached }
        assertEquals("G", later.cert)
        assertEquals(listOf("Animation"), later.genres)
        assertFalse(later.saved)
        assertEquals(KidsAge.minAge("Film", "Kids", certification = first.cert, genres = first.genres),
            KidsAge.minAge("Film", "Kids", certification = later.cert, genres = later.genres))
    }

    @Test fun stricterCachedCertificateWinsAndSurvivesCacheEviction() {
        val learned = LearnedMeta()
        learned.put("m:2", cert = "PG")
        assertEquals("R", TitleCert.read("m:2", learned) { info("R") }.cert)
        assertEquals("R", TitleCert.read("m:2", learned) { null }.cert)
    }

    @Test fun weakerRatingsNeverReplaceStrongerSavedEvidence() {
        for ((first, second, expected) in listOf(
            Triple("18+", "PG", "18+"), Triple("PG", "18+", "18+"),
            Triple("PG", "NR", "PG"), Triple("PG", "ZZ", "PG"),
            Triple("ZZ", "NR", "ZZ"),
        )) {
            val learned = LearnedMeta()
            learned.put("m:2", cert = first)
            learned.put("m:2", cert = second)
            val reloaded = LearnedMeta().apply { load(learned.snapshot()) }
            assertEquals(expected, TitleCert.read("m:2", reloaded) { info(second) }.cert)
        }
    }

    @Test fun noCertificateAnywhereStaysUnrated() {
        val learned = LearnedMeta()
        val f = TitleCert.read("m:3", learned) { info(null) }
        assertNull(f.cert)
        assertFalse(f.saved)
        assertNull(learned.get("m:3")?.cert)
    }

    private val movies = HashMap<Int, Movie>()
    private val series = HashMap<Int, Series>()

    @Test fun memoJudgesEachTitleOnceForTheSameInputs() {
        val memo = KidsAgeMemo()
        val approvals = setOf("t:x")
        var judged = 0
        repeat(5) { memo.get(false, 7, KidsAgeMemo.Stamp(memo.factsVersion, approvals, movies, series)) { judged++; 6 } }
        assertEquals(1, judged)
        // Films and series with the same id are separate.
        memo.get(true, 7, KidsAgeMemo.Stamp(memo.factsVersion, approvals, movies, series)) { judged++; null }
        assertEquals(2, judged)
    }

    @Test fun memoForgetsWhenApprovalsFactsOrLibraryChange() {
        val memo = KidsAgeMemo()
        var answer: Int? = 6
        var judged = 0
        fun ask(approvals: Set<String>, m: Map<Int, Movie> = movies) =
            memo.get(false, 9, KidsAgeMemo.Stamp(memo.factsVersion, approvals, m, series)) { judged++; answer }

        val approved = setOf("t:film")
        assertEquals(6, ask(approved))
        // A parent takes the approval back: the new set must be judged again, and now refuses.
        answer = null
        assertNull(ask(emptySet()))
        assertEquals(2, judged)

        answer = 3
        memo.factsChanged()
        assertEquals(3, ask(emptySet()))
        assertEquals(3, judged)

        assertEquals(3, ask(emptySet(), HashMap<Int, Movie>()))
        assertEquals(4, judged)
    }

    @Test fun answerWorkedOutUnderOldInputsIsNotKept() {
        val memo = KidsAgeMemo()
        val old = setOf("t:a")
        val new = setOf("t:b")
        // While the old answer is worked out, another caller arrives with new approvals.
        val first = memo.get(false, 1, KidsAgeMemo.Stamp(memo.factsVersion, old, movies, series)) {
            memo.get(false, 2, KidsAgeMemo.Stamp(memo.factsVersion, new, movies, series)) { null }
            6
        }
        assertEquals(6, first)
        var judged = 0
        val again = memo.get(false, 1, KidsAgeMemo.Stamp(memo.factsVersion, new, movies, series)) { judged++; null }
        assertNull("the old answer must not be reused under the new approvals", again)
        assertEquals(1, judged)
    }

    @Test fun inFlightJudgmentAndCacheHitsStayWithTheirOwnApprovals() {
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            val approved = setOf("t:title")
            val denied = emptySet<String>()
            for ((first, second) in listOf(approved to denied, denied to approved)) {
                val memo = KidsAgeMemo()
                val started = java.util.concurrent.CountDownLatch(1)
                val resume = java.util.concurrent.CountDownLatch(1)
                fun stamp(approvals: Set<String>) = KidsAgeMemo.Stamp(memo.factsVersion, approvals, movies, series)
                fun age(approvals: Set<String>): Int? = if ("t:title" in approvals) 0 else null

                val inFlight = executor.submit<Int?> {
                    memo.get(false, 1, stamp(first)) { captured ->
                        started.countDown()
                        check(resume.await(5, java.util.concurrent.TimeUnit.SECONDS))
                        age(captured.approvals)
                    }
                }
                assertTrue(started.await(5, java.util.concurrent.TimeUnit.SECONDS))
                assertEquals(age(second), memo.get(false, 1, stamp(second)) { age(it.approvals) })
                assertEquals(age(second), memo.get(false, 1, stamp(second)) { error("expected cache hit") })
                resume.countDown()
                assertEquals(age(first), inFlight.get(5, java.util.concurrent.TimeUnit.SECONDS))
                assertEquals(age(second), memo.get(false, 1, stamp(second)) { error("old answer overwrote cache") })
            }
        } finally {
            executor.shutdownNow()
        }
    }

    @Test fun kidsChannelKeysFromTheIndexMatchTheNameRule() {
        for (name in listOf("Nick Jr HD", "UK: Cartoon Network", "Disney Junior FHD", "BabyTV")) {
            assertEquals(KidsChannels.keysOf(name, "k1"), KidsChannels.keysFrom("k1", ChannelKeys.sortKey(name)))
            assertEquals(KidsChannels.keysOf(name, null), KidsChannels.keysFrom(null, ChannelKeys.sortKey(name)))
        }
    }

    @Test fun refusalReasonsNameTheCause() {
        val cats = mapOf(1 to "kids", 2 to "adult", 3 to "kids", 4 to "kids")
        val ages = mapOf(1 to 0, 3 to 13)
        fun r(age: Int?) = Restrictions(
            restrict = true, adultCats = setOf("adult"),
            channelCat = { null }, movieCat = { cats[it] }, seriesCat = { null },
            kidsAge = age, titleAge = { _, id -> ages[id] },
        )
        assertNull(r(8).whyNot(false, 1))
        assertEquals("adult category", r(8).whyNot(false, 2))
        assertEquals("suits 13 and up", r(8).whyNot(false, 3))
        assertEquals("no age rating, and not approved by a parent", r(8).whyNot(false, 4))
        assertEquals("not in the library any more", r(8).whyNot(false, 99))
        assertEquals("no year of birth set for this profile", r(KidsAge.BLOCKED).whyNot(false, 1))
        // whyNot agrees with allowsTitle.
        for (id in listOf(1, 2, 3, 4, 99)) assertEquals(r(8).allowsTitle(false, id), r(8).whyNot(false, id) == null)
    }
}
