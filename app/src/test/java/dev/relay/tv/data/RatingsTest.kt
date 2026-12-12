package dev.relay.tv.data

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Calendar

class RatingsTest {
    @Test fun readsAlternativeAudienceNameAndScoreOnlyValues() {
        val reply = MdbList.parseItem(200, json("""{"ratings":[{"source":"popcornmeter","score":82},
            {"source":"tomatoes","value":0,"votes":12},{"source":"imdb","score":77}]}""")) as MdbList.Reply.Found
        assertEquals(82, reply.audience)
        assertEquals(0, reply.critics)
        assertEquals(7.7, reply.imdb)
    }


    @get:Rule val tmp = TemporaryFolder()

    private fun json(s: String) = Jsons.json.parseToJsonElement(s)

    // ---------- Response parsing (recorded MDBList-style replies) ----------

    @Test
    fun bothScores() {
        val r = MdbList.parseItem(200, json(
            """{"title":"Film","year":2019,"ratings":[{"source":"imdb","value":7.9},
               {"source":"tomatoes","value":93,"votes":300},{"source":"popcorn","value":88}]}""",
        ))
        assertEquals(MdbList.Reply.Found(93, 88, 7.9), r)
    }

    @Test
    fun imdbIsKeptForTitlesWithoutRottenTomatoes() {
        val r = MdbList.parseItem(200, json("""{"ratings":[{"source":"imdb","value":8.1},{"source":"tomatoes","value":null}]}"""))
        assertEquals(MdbList.Reply.Found(null, null, 8.1), r)
        assertFalse(Score(imdb = 8.1).none)
    }

    @Test
    fun olderAudienceSourceName() {
        val r = MdbList.parseItem(200, json("""{"ratings":[{"source":"tomatoesaudience","value":71}]}"""))
        assertEquals(MdbList.Reply.Found(null, 71), r)
    }

    @Test
    fun criticsOnlyNoneNullAndZero() {
        assertEquals(MdbList.Reply.Found(55, null), MdbList.parseItem(200, json("""{"ratings":[{"source":"tomatoes","value":55}]}""")))
        assertEquals(MdbList.Reply.Found(null, null), MdbList.parseItem(200, json("""{"ratings":[]}""")))
        assertEquals(MdbList.Reply.Found(null, null), MdbList.parseItem(200, json("""{"ratings":[{"source":"tomatoes","value":null}]}""")))
        assertEquals(MdbList.Reply.Found(null, null), MdbList.parseItem(200, json("""{"ratings":[{"source":"tomatoes","value":0,"votes":0}]}""")))
    }

    @Test
    fun errorsLimitsAndMissingTitles() {
        assertEquals(MdbList.Reply.LimitReached, MdbList.parseItem(429, null))
        assertEquals(MdbList.Reply.LimitReached, MdbList.parseItem(200, json("""{"response":false,"error":"API Limit Reached!"}""")))
        assertEquals(MdbList.Reply.NotFound, MdbList.parseItem(404, json("""{"detail":"x"}""")))
        assertTrue(MdbList.parseItem(200, json("""{"response":false,"error":"Invalid API key!"}""")) is MdbList.Reply.Failed)
        assertTrue(MdbList.parseItem(200, null) is MdbList.Reply.Failed)
    }

    @Test
    fun everySourceMdbListHasIsKept() {
        val r = MdbList.parseItem(200, json(
            """{"ratings":[
                {"source":"imdb","value":7.4,"score":74,"votes":1000},
                {"source":"tmdb","value":75,"score":75},
                {"source":"trakt","value":75,"score":75},
                {"source":"letterboxd","value":3.7,"score":74},
                {"source":"tomatoes","value":96,"score":96},
                {"source":"popcorn","value":90,"score":90},
                {"source":"metacritic","value":79,"score":79},
                {"source":"metacriticuser","value":8.1,"score":81},
                {"source":"rogerebert","value":3.5,"score":88},
                {"source":"myanimelist","value":8.6,"score":86}]}""",
        )) as MdbList.Reply.Found
        assertEquals(96, r.critics)
        assertEquals(90, r.audience)
        assertEquals(7.4, r.imdb!!, 0.001)
        assertEquals(
            mapOf("tmdb" to 75, "trakt" to 75, "letterboxd" to 74, "metacritic" to 79, "metacriticuser" to 81, "rogerebert" to 88, "myanimelist" to 86),
            r.others,
        )
    }

    @Test
    fun sourcesAreReadInTheirOwnRangeOrAsPercentages() {
        val r = MdbList.parseItem(200, json(
            """{"ratings":[{"source":"letterboxd","value":74},{"source":"metacriticuser","value":81},
               {"source":"rogerebert","value":null,"score":75},{"source":"trakt","value":0},{"source":"unknownsite","value":50}]}""",
        )) as MdbList.Reply.Found
        assertEquals(mapOf("letterboxd" to 74, "metacriticuser" to 81, "rogerebert" to 75), r.others)
    }

    @Test
    fun scoresShowInTheOrderTheRowIsDrawnAndInTheSourcesOwnStyle() {
        val s = Score(96, 90, 0L, 2024, 7.4, mapOf("tmdb" to 75, "letterboxd" to 74, "metacritic" to 79, "trakt" to 75), )
        assertEquals(
            listOf(RatingSource.Imdb, RatingSource.Tmdb, RatingSource.Trakt, RatingSource.Letterboxd, RatingSource.Tomatoes, RatingSource.Popcorn, RatingSource.Metacritic),
            s.shown.map { it.first },
        )
        val text = s.shown.associate { (src, pct) -> src to src.text(pct) }
        assertEquals("7.4", text[RatingSource.Imdb])
        assertEquals("75%", text[RatingSource.Tmdb])
        assertEquals("3.7", text[RatingSource.Letterboxd])
        assertEquals("96%", text[RatingSource.Tomatoes])
        assertEquals("90%", text[RatingSource.Popcorn])
        assertEquals("79", text[RatingSource.Metacritic])
    }

    @Test
    fun scoresAreWrittenWithAPointWhateverTheDevicesLanguageIs() {
        val before = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.GERMANY)
            assertEquals("7.4", RatingSource.Imdb.text(74))
            assertEquals("3.7", RatingSource.Letterboxd.text(74))
            assertEquals("3.5", RatingSource.RogerEbert.text(88))
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("bn-BD"))
            assertEquals("7.4", RatingSource.Imdb.text(74))
            assertEquals("96%", RatingSource.Tomatoes.text(96))
        } finally {
            java.util.Locale.setDefault(before)
        }
    }

    @Test
    fun scoresSavedByAnOlderVersionLoadAndAreFetchedAgainOnce() {
        val f = tmp.newFile("old-ratings.json")
        f.writeText("""{"entries":{"m:1":{"critics":93,"audience":88,"fetched":$now,"year":2001,"imdb":7.9}},"day":0,"used":0}""")
        val c = RatingsCache(f, { now })
        val old = c.get("m:1")!!
        assertEquals(93, old.critics)
        assertNull(old.others)
        assertFalse(c.isFresh(old))
        c.put("m:1", old.copy(others = emptyMap()))
        assertTrue(c.isFresh(c.get("m:1")!!))
    }

    // ---------- Matching by title and year ----------

    @Test
    fun oneCandidateWithTheRightYearMatches() {
        val root = json("""{"search":[{"title":"Dune","year":2021,"ids":{"tmdb":438631}},{"title":"Dune","year":1984,"ids":{"tmdb":841}}]}""")
        assertEquals("438631", MdbList.pickSearch(root, "Dune", 2021))
        assertEquals("841", MdbList.pickSearch(root, "Dune", 1984))
    }

    @Test
    fun aRemakeWithAnotherYearOrTwoCandidatesIsRejected() {
        val root = json("""{"search":[{"title":"Dune","year":2021,"ids":{"tmdb":438631}},{"title":"Dune","year":1984,"ids":{"tmdb":841}}]}""")
        assertNull(MdbList.pickSearch(root, "Dune", 2000))
        assertNull(MdbList.pickSearch(root, "Dune", null))
        val close = json("""{"search":[{"title":"A","year":2020,"ids":{"tmdb":1}},{"title":"A","year":2021,"ids":{"tmdb":2}}]}""")
        assertNull(MdbList.pickSearch(close, "A", 2020))
    }

    // ---------- Cache and request budget ----------

    private var now = Calendar.getInstance().apply { set(2026, Calendar.MARCH, 10, 12, 0) }.timeInMillis
    private val day = RatingsCache.DAY

    @Test
    fun recentReleasesRefreshAfterADayOlderAfterAWeekMissingAfterThree() {
        val c = RatingsCache(null, { now })
        val recent = Score(90, 80, fetched = now, year = 2026, others = emptyMap())
        val older = Score(90, 80, fetched = now, year = 2001, others = emptyMap())
        val none = Score(fetched = now, year = 2001, others = emptyMap())
        now += day - 1
        assertTrue(c.isFresh(recent))
        now += 1
        assertFalse(c.isFresh(recent))
        assertTrue(c.isFresh(older))
        assertTrue(c.isFresh(none))
        now += 2 * day
        assertFalse(c.isFresh(none))
        assertTrue(c.isFresh(older))
        now += 4 * day
        assertFalse(c.isFresh(older))
    }

    @Test
    fun lookupsStopAtTheDailyBudgetAndResumeTomorrow() {
        val c = RatingsCache(null, { now })
        repeat(RatingsCache.DAILY_LIMIT) { assertTrue(c.spend()) }
        assertFalse(c.spend())
        now += day
        assertTrue(c.spend())
    }

    @Test
    fun aLimitReplyPausesUntilTomorrow() {
        val c = RatingsCache(null, { now })
        assertTrue(c.spend())
        c.pauseToday()
        assertFalse(c.spend())
        now += day
        assertTrue(c.spend())
    }

    @Test
    fun savedScoresSurviveARestartAndTheCacheIsCapped() {
        val f = tmp.newFile("ratings.json")
        val c = RatingsCache(f, { now }, maxEntries = 20)
        repeat(30) { i -> c.put("m:$i", Score(50, 50, fetched = now + i)) }
        val again = RatingsCache(f, { now }, maxEntries = 20)
        assertNull(again.get("m:0"))
        assertNull(again.get("m:9"))
        assertEquals(50, again.get("m:10")!!.critics)
        assertEquals(50, again.get("m:29")!!.critics)
    }

    // ---------- End to end against a local server ----------

    @Test
    fun lookupUsesTheTmdbIdSavesTheScoreAndKeepsTheKeyOutOfLogs() = runBlocking {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = when {
                request.path!!.startsWith("/tmdb/movie/603") ->
                    MockResponse().setBody("""{"ratings":[{"source":"tomatoes","value":83},{"source":"popcorn","value":85}]}""")
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val r = Ratings(OkHttpClient(), tmp.newFile("r.json"), { now })
            r.base = server.url("").toString().trimEnd('/')
            val s = r.lookup("SECRETKEY123", "m:1", tv = false, tmdbId = "603", title = "The Matrix", year = "1999")
            assertEquals(83, s?.critics)
            assertEquals(85, s?.audience)
            // Second call is served from the cache.
            r.lookup("SECRETKEY123", "m:1", false, "603", "The Matrix", "1999")
            assertEquals(1, server.requestCount)
            assertEquals(83, r.saved("m:1")?.critics)
        } finally {
            server.shutdown()
        }
        AppLog.secrets = { listOf("SECRETKEY123") }
        val line = AppLog.redact("GET https://api.mdblist.com/tmdb/movie/603?apikey=SECRETKEY123 failed")
        assertFalse(line.contains("SECRETKEY123"))
        val other = AppLog.redact("GET /x?apikey=abcdefg")
        assertFalse(other.contains("abcdefg"))
    }

    // ---------- Posters redraw one at a time ----------

    @Test
    fun aSavedScoreChangesOnlyThatTitlesCounter() {
        val ratings = Ratings(OkHttpClient(), null)
        ratings.saved("m:1")
        ratings.saved("m:2")
        val one = ratings.versionOf("m:1")
        val two = ratings.versionOf("m:2")
        val before = one.intValue to two.intValue
        ratings.keep("m:1", Score(critics = 90))
        assertEquals(before.first + 1, one.intValue)
        assertEquals(before.second, two.intValue)
        assertEquals(90, ratings.saved("m:1")?.critics)
    }

    @Test
    fun aScoreForATitleNobodyDrewNeedsNoCounter() {
        val ratings = Ratings(OkHttpClient(), null)
        ratings.keep("s:9", Score(critics = 70))
        assertEquals(70, ratings.saved("s:9")?.critics)
        assertEquals(0, ratings.versionOf("s:9").intValue)
    }
}
