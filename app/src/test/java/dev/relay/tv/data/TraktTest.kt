package dev.relay.tv.data

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TraktTest {
    private lateinit var server: MockWebServer
    private lateinit var trakt: Trakt

    @Before
    fun up() {
        server = MockWebServer()
        server.start()
        trakt = Trakt(OkHttpClient(), server.url("").toString().trimEnd('/'))
    }

    @After
    fun down() = server.shutdown()

    private fun reply(code: Int, body: String = "") = server.enqueue(MockResponse().setResponseCode(code).setBody(body))

    @Test
    fun deviceCodeIsReadAndSentWithTheAppId() = runBlocking {
        reply(200, """{"device_code":"dc1","user_code":"AB12CD34","verification_url":"https://trakt.tv/activate","expires_in":600,"interval":5}""")
        val dc = trakt.deviceCode("app-id")!!
        assertEquals("AB12CD34", dc.userCode)
        assertEquals(5, dc.interval)
        assertEquals(600, dc.expiresIn)
        val r = server.takeRequest()
        assertEquals("/oauth/device/code", r.path)
        assertEquals("2", r.getHeader("trakt-api-version"))
        assertEquals("app-id", r.getHeader("trakt-api-key"))
        assertNull(r.getHeader("Authorization"))
    }

    @Test
    fun everyDeviceTokenAnswerIsUnderstood() {
        assertEquals(Trakt.Poll.Pending, Trakt.parsePoll(400, null))
        assertEquals(Trakt.Poll.SlowDown, Trakt.parsePoll(429, null))
        assertEquals(Trakt.Poll.Invalid, Trakt.parsePoll(404, null))
        assertEquals(Trakt.Poll.Invalid, Trakt.parsePoll(409, null))
        assertEquals(Trakt.Poll.Expired, Trakt.parsePoll(410, null))
        assertEquals(Trakt.Poll.Denied, Trakt.parsePoll(418, null))
        assertEquals(Trakt.Poll.Failed(500), Trakt.parsePoll(500, null))
        // A 200 without tokens is not a sign-in.
        assertEquals(Trakt.Poll.Failed(200), Trakt.parsePoll(200, Jsons.json.parseToJsonElement("{}")))
        val done = Trakt.parsePoll(200, Jsons.json.parseToJsonElement(
            """{"access_token":"a","refresh_token":"r","created_at":1000,"expires_in":604800}""",
        ))
        assertEquals(Trakt.Poll.Done(Trakt.Tokens("a", "r", 1000, 604800)), done)
    }

    @Test
    fun theDeviceCodeFallsBackToSaneValues() {
        val dc = Trakt.parseDeviceCode(Jsons.json.parseToJsonElement("""{"device_code":"d","user_code":"u","interval":0}"""))!!
        assertEquals(Trakt.ACTIVATE, dc.verificationUrl)
        assertEquals(1, dc.interval)
        assertNull(Trakt.parseDeviceCode(Jsons.json.parseToJsonElement("""{"user_code":"u"}""")))
    }

    @Test
    fun checkingTheAppIdTellsRefusedFromOffline() = runBlocking {
        reply(200, """{"device_code":"d","user_code":"u"}""")
        assertEquals(KeyCheck.Ok, trakt.checkClient("good"))
        reply(403)
        assertEquals(KeyCheck.Rejected, trakt.checkClient("bad"))
        reply(503)
        assertEquals(KeyCheck.Unreachable, trakt.checkClient("any"))
    }

    @Test
    fun renewingSendsTheRefreshTokenAndReadsTheAnswer() = runBlocking {
        reply(200, """{"access_token":"a2","refresh_token":"r2","created_at":2000,"expires_in":86400}""")
        val ok = trakt.renew("id", "secret", "r1")
        assertEquals(Trakt.Renewal.Ok(Trakt.Tokens("a2", "r2", 2000, 86400)), ok)
        val body = Jsons.json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertEquals("refresh_token", body["grant_type"]!!.jsonPrimitive.content)
        assertEquals("r1", body["refresh_token"]!!.jsonPrimitive.content)
        assertEquals("urn:ietf:wg:oauth:2.0:oob", body["redirect_uri"]!!.jsonPrimitive.content)
        // A refresh token another screen already used is refused; a server fault is not a refusal.
        reply(401)
        assertEquals(Trakt.Renewal.Rejected, trakt.renew("id", "secret", "used"))
        reply(502)
        assertEquals(Trakt.Renewal.Failed, trakt.renew("id", "secret", "r"))
    }

    @Test
    fun scrobbleBodiesForAFilmAndAnEpisode() {
        val film = Trakt.Item(false, "Inception", "2010", tmdbId = "27205", imdbId = "tt1375666")
        val f = Trakt.scrobbleBody(film, null, null, 42.5f)
        val movie = f["movie"]!!.jsonObject
        assertEquals("27205", movie["ids"]!!.jsonObject["tmdb"]!!.jsonPrimitive.content)
        assertEquals("tt1375666", movie["ids"]!!.jsonObject["imdb"]!!.jsonPrimitive.content)
        assertEquals("2010", movie["year"]!!.jsonPrimitive.content)
        assertEquals(42.5, f["progress"]!!.jsonPrimitive.content.toDouble(), 0.001)
        assertFalse("show" in f)

        val show = Trakt.Item(true, "Dark", "2017", tmdbId = "70523")
        val e = Trakt.scrobbleBody(show, 2, 5, 150f)
        assertEquals("70523", e["show"]!!.jsonObject["ids"]!!.jsonObject["tmdb"]!!.jsonPrimitive.content)
        assertEquals("2", e["episode"]!!.jsonObject["season"]!!.jsonPrimitive.content)
        assertEquals("5", e["episode"]!!.jsonObject["number"]!!.jsonPrimitive.content)
        assertEquals(100.0, e["progress"]!!.jsonPrimitive.content.toDouble(), 0.001)
    }

    @Test
    fun scrobblingCarriesTheTokenAndTheAction() = runBlocking {
        reply(201, "{}")
        val code = trakt.scrobble("id", "tok", "stop", Trakt.Item(false, "X", tmdbId = "1"), null, null, 95f)
        assertEquals(201, code)
        val r = server.takeRequest()
        assertEquals("/scrobble/stop", r.path)
        assertEquals("Bearer tok", r.getHeader("Authorization"))
    }

    @Test
    fun watchlistAddAndRemoveUseTheirOwnAddresses() = runBlocking {
        reply(201, "{}")
        reply(200, "{}")
        val item = Trakt.Item(true, "Dark", tmdbId = "70523")
        trakt.watchlistChange("id", "tok", item, add = true)
        trakt.watchlistChange("id", "tok", item, add = false)
        assertEquals("/sync/watchlist", server.takeRequest().path)
        val removed = server.takeRequest()
        assertEquals("/sync/watchlist/remove", removed.path)
        val body = Jsons.json.parseToJsonElement(removed.body.readUtf8()).jsonObject
        assertEquals("70523", body["shows"]!!.jsonArray[0].jsonObject["ids"]!!.jsonObject["tmdb"]!!.jsonPrimitive.content)
    }

    @Test
    fun watchedHistoryWatchlistAndRecommendationsAreParsed() = runBlocking {
        reply(200, """[{"plays":2,"movie":{"title":"Heat","year":1995,"ids":{"trakt":1,"tmdb":949,"imdb":"tt0113277"}}}]""")
        reply(200, """[{"rank":1,"type":"show","show":{"title":"Bluey","year":2018,"ids":{"tmdb":82728},"certification":"TV-Y","genres":["animation","family"],"language":"en"}}]""")
        reply(200, """[{"title":"Arrival","year":2016,"ids":{"tmdb":329865}}]""")
        reply(500)
        val watched = trakt.watched("id", "tok", false)!!
        assertEquals(Trakt.Item(false, "Heat", "1995", "949", "tt0113277", "1"), watched.single())
        val wl = trakt.watchlist("id", "tok", true)!!.single()
        assertEquals("TV-Y", wl.certification)
        assertEquals(listOf("animation", "family"), wl.genres)
        assertTrue(wl.tv)
        assertEquals("329865", trakt.recommendations("id", "tok", false)!!.single().tmdbId)
        // A failed read is null, not an empty list, so cached data is kept.
        assertNull(trakt.trending("id", false))
    }

    @Test
    fun listsAndMixedListItemsKeepFilmsAndShowsOnly() {
        val lists = Trakt.parseLists(Jsons.json.parseToJsonElement(
            """[{"name":"Weekend","item_count":3,"ids":{"trakt":55,"slug":"weekend"}},{"name":"No id","ids":{}}]""",
        ))
        assertEquals(listOf(Trakt.UserList("55", "Weekend", 3)), lists)
        val items = Trakt.parseMixedItems(Jsons.json.parseToJsonElement(
            """[{"type":"movie","movie":{"title":"A","ids":{"tmdb":1}}},{"type":"person","person":{"name":"B"}},
               {"type":"episode","episode":{"title":"C"}},{"type":"show","show":{"title":"D","ids":{"tmdb":4}}}]""",
        ))
        assertEquals(listOf("A" to false, "D" to true), items.map { it.title to it.tv })
    }

    @Test
    fun theUsernameComesFromTheSettingsAnswer() = runBlocking {
        reply(200, """{"user":{"username":"sam","private":false}}""")
        assertEquals("sam", trakt.username("id", "tok"))
        assertEquals("/users/settings", server.takeRequest().path)
    }

    @Test
    fun theTraktAppIsReadFromWhatPeoplePaste() {
        val id = "a".repeat(32) + "b".repeat(32)
        assertEquals(id, KeyText.traktKey("Client ID: $id"))
        assertEquals(id, KeyText.traktKey("\"$id\""))
        assertEquals(id, KeyText.traktKey(id.take(40) + "\n" + id.drop(40)))
        // Newer IDs from developer.trakt.tv (made up here).
        val fresh = "AB1-q9Zr_Tx4LmN0pQ7sVwY2cE5hJ8kD3fG6aB"
        assertEquals(fresh, KeyText.traktKey(fresh))
        assertEquals(fresh, KeyText.traktKey("Client ID: $fresh"))
        assertEquals(fresh, KeyText.traktKey(" \"$fresh\" "))
        assertEquals(fresh, KeyText.traktKey(fresh.take(20) + "\n" + fresh.drop(20)))
    }

    @Test
    fun anAppWithoutASecretSignsInAndRenewsWithoutOne() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(400))
        trakt.pollToken("id", "", "dc")
        val poll = Jsons.json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertFalse("client_secret" in poll)
        assertEquals("dc", poll["code"]!!.jsonPrimitive.content)
        server.enqueue(MockResponse().setResponseCode(401))
        trakt.renew("id", "", "r1")
        assertFalse("client_secret" in Jsons.json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject)
        server.enqueue(MockResponse().setResponseCode(400))
        trakt.pollToken("id", "s3cret", "dc")
        assertEquals("s3cret", Jsons.json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject["client_secret"]!!.jsonPrimitive.content)
    }

    @Test
    fun thePhoneNeedsTheIdAndTakesTheSecretWhenThereIsOne() = runBlocking {
        val id = "1".repeat(64)
        val secret = "2".repeat(64)
        var asked = 0
        val ok = KeysIntake.processTrakt(KeysForm(traktId = id, traktSecret = secret)) { asked++; KeyCheck.Ok }!!
        assertEquals(id, ok.id)
        assertEquals(secret, ok.secret)
        // Apps made on developer.trakt.tv have no secret: the ID alone is enough.
        val noSecret = KeysIntake.processTrakt(KeysForm(traktId = id)) { asked++; KeyCheck.Ok }!!
        assertEquals(id, noSecret.id)
        assertEquals("", noSecret.secret)
        val noId = KeysIntake.processTrakt(KeysForm(traktSecret = secret)) { asked++; KeyCheck.Ok }!!
        assertNull(noId.id)
        val same = KeysIntake.processTrakt(KeysForm(traktId = id, traktSecret = id)) { asked++; KeyCheck.Ok }!!
        assertNull(same.id)
        assertEquals(2, asked)
        assertNull(KeysIntake.processTrakt(KeysForm(tmdb = "x")) { KeyCheck.Ok })
        val removed = KeysIntake.processTrakt(KeysForm(traktId = id, removeTrakt = true)) { KeyCheck.Ok }!!
        assertEquals("", removed.id)
        val refused = KeysIntake.processTrakt(KeysForm(traktId = id, traktSecret = secret)) { KeyCheck.Rejected }!!
        assertNull(refused.id)
    }

    @Test
    fun theTraktSecretNeverGoesIntoBackups() {
        val s = Settings(traktClientId = "id123", traktClientSecret = "secret456")
        val json = Backups.encode(BackupFile(settings = s))
        assertFalse(json.contains("secret456"))
        assertFalse(json.contains("id123"))
    }
}
