package dev.relay.tv.sources

import dev.relay.tv.data.TorBoxClient
import dev.relay.tv.data.TorBoxClient.Failure
import dev.relay.tv.data.TorBoxClient.Result
import kotlinx.coroutines.runBlocking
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

/** Response shapes from TorBox's OpenAPI spec (api.torbox.app/openapi.json, 30 Nov 2026); no real keys. */
class TorBoxClientTest {
    private lateinit var server: MockWebServer
    private lateinit var tb: TorBoxClient
    private val key = "test-key-0000"

    @Before fun start() {
        server = MockWebServer().also { it.start() }
        tb = TorBoxClient(OkHttpClient(), server.url("/"))
    }

    @After fun stop() = server.shutdown()

    private fun ok(data: String) = MockResponse().setBody("""{"success":true,"error":null,"detail":"ok","data":$data}""")

    @Test fun accountReadsPlanAndSendsBearer() = runBlocking {
        server.enqueue(ok("""{"id":1,"plan":2,"email":"user@example.com"}"""))
        val r = tb.account(key) as Result.Ok
        assertEquals("Pro", r.value.planName)
        assertTrue(r.value.canTranscode)
        val req = server.takeRequest()
        assertEquals("/v1/api/user/me", req.path)
        assertEquals("Bearer $key", req.getHeader("Authorization"))
    }

    @Test fun emptyCollectionsAreValidForCacheAndSearch() = runBlocking {
        for (body in listOf("""{"success":true,"data":null}""", """{"success":true}""", """{"success":true,"data":[]}""")) {
            server.enqueue(MockResponse().setBody(body))
            assertTrue((tb.checkCached(key, listOf("a".repeat(40))) as Result.Ok).value.isEmpty())
            server.enqueue(MockResponse().setBody(body))
            assertTrue((tb.searchMine(key, "Film") as Result.Ok).value.isEmpty())
        }
    }

    @Test fun missingPlanDefaultsToFreeAndFileListMayStillBePending() = runBlocking {
        server.enqueue(ok("{}"))
        assertEquals(0, (tb.account(key) as Result.Ok).value.plan)
        for (data in listOf("null", "{}", """{"files":null}""", """{"files":[]}""")) {
            server.enqueue(ok(data))
            assertTrue((tb.files(key, 7) as Result.Ok).value.isEmpty())
        }
    }

    @Test fun linksAndTorrentIdsRequireUsableValues() = runBlocking {
        for (data in listOf("null", "{}", "\"\"", "\"   \"", "\"invalid\"", "\"ftp://cdn.example/file\"")) {
            server.enqueue(ok(data))
            val result = tb.link(key, 7, 1) as Result.Err
            assertEquals("BAD_RESPONSE", (result.failure as Failure.Refused).code)
        }
        for (data in listOf("null", "{}", """{"torrent_id":0}""", """{"queued_id":-1}""", """{"torrent_id":1.5}""")) {
            server.enqueue(ok(data))
            val result = tb.add(key, "b".repeat(40), false) as Result.Err
            assertEquals("BAD_RESPONSE", (result.failure as Failure.Refused).code)
        }
    }

    @Test fun errorsMapToFailures() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"success":false,"error":"BAD_TOKEN","detail":"Bad token","data":null}"""))
        assertEquals(Result.Err(Failure.BadKey), tb.account(key))
        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "42").setBody("""{"success":false,"error":"RATE_LIMIT_EXCEEDED","detail":"60/hour","data":null}"""))
        assertEquals(Result.Err(Failure.RateLimited(42)), tb.add(key, "b".repeat(40), allowUncached = true))
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"success":false,"error":"DOWNLOAD_NOT_CACHED","detail":"Not cached","data":null}"""))
        assertEquals(Result.Err(Failure.NotCached), tb.add(key, "b".repeat(40), allowUncached = false))
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"success":false,"error":"ACTIVE_LIMIT","detail":"Too many active downloads","data":null}"""))
        val refused = tb.add(key, "b".repeat(40), allowUncached = true) as Result.Err
        assertEquals("ACTIVE_LIMIT", (refused.failure as Failure.Refused).code)
    }

    @Test fun cachedCheckPostsHashesAndReadsFiles() = runBlocking {
        val h = "c".repeat(40)
        server.enqueue(ok("""{"$h":{"name":"Film.2019.2160p","size":20000000000,"hash":"$h","files":[
            {"id":0,"name":"Film/sample.mkv","short_name":"sample.mkv","size":50000000,"mimetype":"video/x-matroska"},
            {"id":1,"name":"Film/Film.2019.2160p.mkv","short_name":"Film.2019.2160p.mkv","size":19900000000,"mimetype":"video/x-matroska"},
            {"id":2,"name":"Film/info.nfo","short_name":"info.nfo","size":1000,"mimetype":"text/plain"}]}}"""))
        val r = tb.checkCached(key, listOf(h, "d".repeat(40))) as Result.Ok
        assertEquals(setOf(h), r.value.keys)
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertTrue(req.path!!.startsWith("/v1/api/torrents/checkcached?format=object&list_files=true"))
        assertTrue(req.body.readUtf8().contains("\"hashes\""))
        assertEquals(1L, TorBoxClient.pickFile(r.value.getValue(h).files, null, null, null)!!.id)
    }

    @Test fun linkPutsTheKeyInTokenAndNeverRedirects() = runBlocking {
        server.enqueue(ok("\"https://cdn.example/abc.mkv\""))
        val r = tb.link(key, 7, 1) as Result.Ok
        assertEquals("https://cdn.example/abc.mkv", r.value)
        val req = server.takeRequest()
        assertEquals(key, req.requestUrl!!.queryParameter("token"))
        assertEquals("false", req.requestUrl!!.queryParameter("redirect"))
        assertNull(req.getHeader("Authorization"))
    }

    @Test fun episodeFileIsPickedBySeasonAndEpisode() {
        val files = listOf(
            TorBoxClient.TbFile(1, "Show.S01E01.1080p.mkv", 1_000, null),
            TorBoxClient.TbFile(2, "Show.S01E02.1080p.mkv", 900, null),
            TorBoxClient.TbFile(3, "Show.1x03.1080p.mkv", 950, null),
        )
        assertEquals(2L, TorBoxClient.pickFile(files, null, 1, 2)!!.id)
        assertEquals(3L, TorBoxClient.pickFile(files, null, 1, 3)!!.id)
        assertNull(TorBoxClient.pickFile(files, null, 2, 1))
        assertEquals(1L, TorBoxClient.pickFile(files, "Show.S01E01.1080p.mkv", 1, 2)!!.id)
    }

    @Test fun deviceSignInGivesTheKeyOnceApproved() = runBlocking {
        server.enqueue(ok("""{"device_code":"dc","code":"123456","interval":5,"expires_in":600,
            "verification_url":"https://torbox.app/oauth/device?app=Relay","verification_url_complete":"https://torbox.app/oauth/device?app=Relay&code=123456",
            "friendly_verification_url":"https://tor.box/link"}"""))
        val start = (tb.deviceStart() as Result.Ok).value
        assertEquals("123456", start.code)
        assertTrue(start.verificationUrl.endsWith("code=123456"))
        assertEquals("app=Relay", server.takeRequest().requestUrl!!.query)
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"success":false,"error":"PENDING","detail":"Waiting","data":null}"""))
        assertEquals(Result.Ok(null), tb.deviceToken("dc"))
        server.enqueue(ok("""{"access_token":"new-key","token_type":"Bearer"}"""))
        assertEquals(Result.Ok("new-key"), tb.deviceToken("dc"))
        assertFalse(start.intervalSec < 2)
    }

    @Test fun nonJsonHttp200IsRejectedAsBadResponse() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("<html>Captive Portal</html>"))
        val res = tb.deviceStart()
        assertTrue(res is Result.Err && res.failure is TorBoxClient.Failure.Refused)
    }
}
