package dev.relay.tv.data

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarksTest {
    private val at = 1_760_000_000_000L // 2025-10-09T08:53:20Z

    // ---------- Marks ----------

    @Test
    fun theNewerMarkWinsWhenScreensDisagree() {
        val a = mapOf("movie:1" to Mark(watched = true, at = 100), "movie:2" to Mark(thumb = Marks.LIKE, at = 50))
        val b = mapOf("movie:1" to Mark(watched = false, at = 200), "movie:3" to Mark(thumb = Marks.LOVE, at = 10))
        val m = Marks.merge(a, b)
        assertEquals(false, m["movie:1"]!!.watched)
        assertEquals(Marks.LIKE, m["movie:2"]!!.thumb)
        assertEquals(Marks.LOVE, m["movie:3"]!!.thumb)
        assertEquals(Marks.merge(a, b), Marks.merge(b, a))
    }

    @Test
    fun theThumbsMeanThreeEightAndTen() {
        assertEquals(3, Marks.NOT_FOR_ME)
        assertEquals(8, Marks.LIKE)
        assertEquals(10, Marks.LOVE)
        assertEquals("Not for me", Marks.label(3))
        assertEquals("I like this", Marks.label(8))
        assertEquals("Love this", Marks.label(10))
        assertTrue(Marks.taste(Marks.NOT_FOR_ME) < 0 && Marks.taste(Marks.LIKE) > 0 && Marks.taste(Marks.LOVE) > Marks.taste(Marks.LIKE))
    }

    @Test
    fun aFullStoreDropsClearedMarksBeforeRealOnes() {
        var m: Map<String, Mark> = emptyMap()
        repeat(Marks.MAX) { i -> m = Marks.put(m, "movie:$i", Mark(thumb = Marks.LIKE, at = 1000L + i)) }
        m = Marks.put(m, "old", Mark(watched = false, at = 1))
        m = Marks.put(m, "new", Mark(watched = true, at = 99_999))
        assertEquals(Marks.MAX, m.size)
        assertFalse("old" in m)
        assertTrue("new" in m && "movie:1" in m)
        assertFalse("movie:0" in m)
    }

    @Test
    fun onlyAGrownUpProfileSyncsToMdbList() {
        val adult = Profile("a", "Ana")
        val kid = Profile("k", "Kit", kids = true)
        val second = Profile("b", "Ben")
        assertEquals("a", MdbProfile.pick(listOf(kid, adult, second), ""))
        assertEquals("b", MdbProfile.pick(listOf(adult, second), "b"))
        assertNull(MdbProfile.pick(listOf(adult, kid), "k"))
        assertNull(MdbProfile.pick(listOf(adult), "off"))
        assertNull(MdbProfile.pick(listOf(kid), ""))
        assertNull(MdbProfile.pick(listOf(adult), "gone"))
    }

    // ---------- Sync between screens ----------

    @Test
    fun marksTravelAsOneItemEach() {
        val p = Profile("a", "Ana")
        val data = SyncData(profiles = listOf(p), marks = mapOf("a" to mapOf("movie:7" to Mark(watched = true, thumb = 8, tmdb = 603, at = at))))
        val recs = SyncCodec.toRecords(data, "tv1", "2026-01-01", at)
        assertTrue("mark:a:movie:7" in recs)
        val back = SyncCodec.fromRecords(
            recs.mapValues { (_, v) -> SyncRec(at, "tv1", v) }, SyncData(profiles = listOf(p)), "tv2", "2026-01-01",
        )
        assertEquals(Mark(watched = true, thumb = 8, tmdb = 603, at = at), back.marks["a"]!!["movie:7"])
    }

    // ---------- What MDBList is sent ----------

    private fun one(ops: List<MdbOp>, watched: Boolean, adding: Boolean) = MdbSyncBody.batches(MdbSyncBody.pick(ops, watched, adding), watched, adding).single().body

    @Test
    fun aFilmWatchedIsSentByTmdbIdWithATime() {
        val b = one(listOf(MdbOp("watch", false, 603, at = at)), watched = true, adding = true)
        val movie = b["movies"]!!.jsonArray.single().jsonObject
        assertEquals(603, movie["ids"]!!.jsonObject["tmdb"]!!.jsonPrimitive.int)
        assertEquals("2025-10-09T08:53:20Z", movie["watched_at"]!!.jsonPrimitive.content)
        assertNull(b["shows"])
    }

    @Test
    fun ratingsAreThreeEightOrTenAndRemovingOneSendsNoRating() {
        for (v in listOf(Marks.NOT_FOR_ME, Marks.LIKE, Marks.LOVE)) {
            val movie = one(listOf(MdbOp("rate", false, 1, rating = v, at = at)), watched = false, adding = true)["movies"]!!.jsonArray.single().jsonObject
            assertEquals(v, movie["rating"]!!.jsonPrimitive.int)
            assertTrue("rated_at" in movie)
        }
        val gone = one(listOf(MdbOp("unrate", false, 1, at = at)), watched = false, adding = false)["movies"]!!.jsonArray.single().jsonObject
        assertEquals(setOf("ids"), gone.keys)
    }

    @Test
    fun aWholeShowASeasonAndEpisodesAreNestedTheWayMdbListReadsThem() {
        val ops = listOf(
            MdbOp("watch", true, 1396, at = at), // the whole show
            MdbOp("watch", true, 2316, season = 2, at = at), // one season
            MdbOp("watch", true, 2316, season = 1, episode = 3, at = at), // one episode
            MdbOp("watch", true, 2316, season = 1, episode = 4, at = at),
        )
        val shows = one(ops, watched = true, adding = true)["shows"]!!.jsonArray.map { it.jsonObject }
        val whole = shows.single { it["ids"]!!.jsonObject["tmdb"]!!.jsonPrimitive.int == 1396 }
        assertNull(whole["seasons"])
        assertTrue("watched_at" in whole)
        val other = shows.single { it["ids"]!!.jsonObject["tmdb"]!!.jsonPrimitive.int == 2316 }
        val seasons = other["seasons"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf(1, 2), seasons.map { it["number"]!!.jsonPrimitive.int }.sorted())
        val s1 = seasons.single { it["number"]!!.jsonPrimitive.int == 1 }
        assertEquals(listOf(3, 4), s1["episodes"]!!.jsonArray.map { it.jsonObject["number"]!!.jsonPrimitive.int })
        assertTrue("watched_at" in seasons.single { it["number"]!!.jsonPrimitive.int == 2 })
    }

    @Test
    fun aShowsOwnRatingIsWrittenWithoutSeasonsOrMdbListIgnoresIt() {
        val ops = listOf(MdbOp("rate", true, 1396, rating = 8, at = at))
        val show = one(ops, watched = false, adding = true)["shows"]!!.jsonArray.single().jsonObject
        assertEquals(8, show["rating"]!!.jsonPrimitive.int)
        assertNull(show["seasons"])
    }

    @Test
    fun aNewerChangeToTheSameTargetReplacesTheOlderOne() {
        val watch = MdbOp("watch", false, 5, at = 1)
        val unwatch = MdbOp("unwatch", false, 5, at = 2)
        assertEquals(watch.family, unwatch.family)
        assertTrue(MdbOp("rate", false, 5, rating = 8).family != watch.family)
    }

    @Test
    fun moreThanTwoHundredShowsGoInSeparateRequests() {
        val ops = (1..450).map { MdbOp("watch", true, it, at = at) }
        val bodies = MdbSyncBody.batches(ops, watched = true, adding = true)
        assertEquals(listOf(200, 200, 50), bodies.map { it.body["shows"]!!.jsonArray.size })
        assertEquals(450, bodies.sumOf { it.ops.size })
    }

    @Test
    fun moreThanTwoHundredFilmsGoInSeparateRequestsToo() {
        val ops = (1..450).map { MdbOp("watch", false, it, at = at) }
        val batches = MdbSyncBody.batches(ops, watched = true, adding = true)
        assertEquals(listOf(200, 200, 50), batches.map { it.body["movies"]!!.jsonArray.size })
        assertEquals(ops.toSet(), batches.flatMap { it.ops }.toSet())
    }

    @Test
    fun aShowMarkedAsAWholeAndByEpisodeKeepsBothInSeparateRequests() {
        val whole = MdbOp("watch", true, 77, at = at)
        val episode = MdbOp("watch", true, 77, season = 1, episode = 2, at = at)
        val batches = MdbSyncBody.batches(listOf(whole, episode), watched = true, adding = true)
        assertEquals(2, batches.size)
        assertEquals(listOf(episode), batches[0].ops)
        assertTrue("seasons" in batches[0].body["shows"]!!.jsonArray.single().jsonObject)
        assertEquals(listOf(whole), batches[1].ops)
        val second = batches[1].body["shows"]!!.jsonArray.single().jsonObject
        assertNull(second["seasons"])
        assertTrue("watched_at" in second)
    }

    @Test
    fun aLaterRequestThatFailsLeavesOnlyItsOwnChangesWaiting() {
        val srv = server(200, 500)
        try {
            val sync = MdbSync(OkHttpClient(), RatingsCache(null, { at })).apply { base = srv.url("/").toString().trimEnd('/') }
            val ops = (1..250).map { MdbOp("watch", false, it, at = at) }
            val r = runBlocking { sync.send("K", ops) } as MdbSync.Result.Partial
            // 250 films are two requests: the first 200 went through, the other 50 are still waiting.
            assertEquals(ops.take(200).toSet(), r.sent)
        } finally {
            srv.shutdown()
        }
    }

    // ---------- Sending, against a local server ----------

    private fun server(vararg codes: Int): MockWebServer = MockWebServer().apply {
        for (c in codes) enqueue(MockResponse().setResponseCode(c).setBody("{}"))
        start()
    }

    @Test
    fun changesGoToTheRightEndpointsWithTheKeyInTheQuery() {
        val srv = server(200, 200)
        try {
            val sync = MdbSync(OkHttpClient(), RatingsCache(null, { at })).apply { base = srv.url("/").toString().trimEnd('/') }
            val r = runBlocking {
                sync.send("KEY123", listOf(MdbOp("watch", false, 603, at = at), MdbOp("rate", false, 603, rating = 10, at = at)))
            }
            assertEquals(MdbSync.Result.Sent, r)
            val first = srv.takeRequest()
            val second = srv.takeRequest()
            assertEquals("/sync/watched?apikey=KEY123", first.path)
            assertEquals("/sync/ratings?apikey=KEY123", second.path)
            assertTrue(first.body.readUtf8().contains("\"tmdb\":603"))
            assertTrue(second.body.readUtf8().contains("\"rating\":10"))
        } finally {
            srv.shutdown()
        }
    }

    @Test
    fun aFailedCallKeepsItsChangesForLater() {
        val srv = server(500, 200)
        try {
            val sync = MdbSync(OkHttpClient(), RatingsCache(null, { at })).apply { base = srv.url("/").toString().trimEnd('/') }
            val watch = MdbOp("watch", false, 1, at = at)
            val rate = MdbOp("rate", false, 1, rating = 8, at = at)
            val r = runBlocking { sync.send("K", listOf(watch, rate)) }
            assertEquals(MdbSync.Result.Partial(setOf(rate)), r)
        } finally {
            srv.shutdown()
        }
    }

    @Test
    fun consentIsCheckedForEachBatch() = runBlocking {
        val sync = MdbSync(OkHttpClient(), RatingsCache(null, { at }))
        val watch = MdbOp("watch", false, 1, at = at)
        val rate = MdbOp("rate", false, 1, rating = 8, at = at)
        var checks = 0
        val result = sync.send("demo", listOf(watch, rate)) { call, callback ->
            if (++checks > 1) false
            else {
                callback.onResponse(call, okhttp3.Response.Builder()
                    .request(call.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200).message("OK").body(ByteArray(0).toResponseBody()).build())
                true
            }
        }
        assertEquals(2, checks)
        assertEquals(MdbSync.Result.Stopped("Sharing was changed", setOf(watch)), result)
    }

    @Test
    fun aRefusedKeyOrAUsedUpBudgetStopsWithoutRetrying() {
        val srv = server(401)
        try {
            val sync = MdbSync(OkHttpClient(), RatingsCache(null, { at })).apply { base = srv.url("/").toString().trimEnd('/') }
            assertTrue(runBlocking { sync.send("bad", listOf(MdbOp("watch", false, 1, at = at))) } is MdbSync.Result.Stopped)
        } finally {
            srv.shutdown()
        }
        val used = RatingsCache(null, { at }).also { c -> repeat(RatingsCache.DAILY_LIMIT) { c.spend() } }
        assertTrue(runBlocking { MdbSync(OkHttpClient(), used).send("k", listOf(MdbOp("watch", false, 1, at = at))) } is MdbSync.Result.Stopped)
        assertEquals(MdbSync.Result.Nothing, runBlocking { MdbSync(OkHttpClient(), used).send("", listOf(MdbOp("watch", false, 1))) })
    }

    @Test
    fun seasonAndEpisodeUnwatchAreSplitIntoSeparateBatches() {
        val ops = listOf(
            MdbOp("unwatch", true, 2316, season = 1, episode = 2, at = at),
            MdbOp("unwatch", true, 2316, season = 1, at = at + 1),
        )
        val batches = MdbSyncBody.batches(MdbSyncBody.pick(ops, watched = true, adding = false), watched = true, adding = false)
        assertEquals(2, batches.size)
        val epSeason = batches[0].body["shows"]!!.jsonArray.single().jsonObject["seasons"]!!.jsonArray.single().jsonObject
        assertEquals(1, epSeason["number"]!!.jsonPrimitive.int)
        assertTrue("episodes" in epSeason)
        val wholeSeason = batches[1].body["shows"]!!.jsonArray.single().jsonObject["seasons"]!!.jsonArray.single().jsonObject
        assertEquals(1, wholeSeason["number"]!!.jsonPrimitive.int)
        assertFalse("episodes" in wholeSeason)
    }

    @Suppress("unused")
    private val keepImports = listOf(JsonArray::class, JsonObject::class, JsonPrimitive::class)
}
