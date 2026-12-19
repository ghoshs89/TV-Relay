package dev.relay.tv.sources

import dev.relay.tv.data.AddonClient
import dev.relay.tv.data.Cinemeta
import dev.relay.tv.data.Download
import dev.relay.tv.data.MediaTraits
import dev.relay.tv.data.SavedSource
import dev.relay.tv.data.Source
import dev.relay.tv.data.SourcesLookup
import dev.relay.tv.data.TorBoxClient
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * A chosen or matched copy whose service is only briefly unavailable must come back as a temporary failure (the
 * download waits and tries again), never as "not found" (which fails a chosen copy and swaps a season's match).
 */
class TransientResolveTest {
    private lateinit var server: MockWebServer
    @Volatile private var torbox: (String) -> MockResponse = { MockResponse().setResponseCode(404) }

    private fun ok(data: String) = MockResponse().setBody("""{"success":true,"error":null,"detail":"ok","data":$data}""")

    @Before fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = torbox(request.path!!)
        }
        server.start()
    }

    @After fun stop() = server.shutdown()

    private val iptv = Source("iptv:m:1", Source.Origin.IPTV, "IPTV", Source.Kind.Iptv("1"), MediaTraits(height = 1080), Source.Readiness.IPTV, "Film")
    private val q = SourcesLookup.Query(tv = false, title = "Film", year = "1994", imdbId = "tt0111161", iptv = iptv)
    private val mine = SavedSource(kind = "torbox_file", torrentId = 9, fileId = 1, downloadType = "torrent")

    private fun lookup(cinemeta: Cinemeta? = null) =
        SourcesLookup(TorBoxClient(OkHttpClient(), server.url("/")), AddonClient(OkHttpClient()), cinemeta)

    @Test fun torBoxDownIsTemporaryForASavedCopy() = runBlocking {
        torbox = { MockResponse().setResponseCode(503) }
        val r = lookup().resolveSavedSourceOutcome(mine, q, "key", emptyList())
        assertTrue("503 from TorBox is a temporary failure, got $r", r is SourcesLookup.ResolveOutcome.TemporaryFailure)
    }

    @Test fun torBoxUnreachableIsTemporaryForASavedCopy() = runBlocking {
        // A port nothing listens on: the connection is refused, as when TorBox or the network is down.
        val dead = MockWebServer().apply { start() }
        val deadUrl = dead.url("/")
        dead.shutdown()
        val r = SourcesLookup(TorBoxClient(OkHttpClient(), deadUrl), AddonClient(OkHttpClient()))
            .resolveSavedSourceOutcome(mine, q, "key", emptyList())
        assertTrue("an unreachable TorBox is a temporary failure, got $r", r is SourcesLookup.ResolveOutcome.TemporaryFailure)
    }

    @Test fun aCopyTorBoxNoLongerHasIsNotFound() = runBlocking {
        torbox = { MockResponse().setResponseCode(400).setBody("""{"success":false,"error":"DOWNLOAD_NOT_CACHED","detail":"gone"}""") }
        val r = lookup().resolveSavedSourceOutcome(mine, q, "key", emptyList())
        assertTrue("a copy that is no longer cached is gone, got $r", r is SourcesLookup.ResolveOutcome.NotFound)
    }

    @Test fun aWorkingTorBoxResolves() = runBlocking {
        torbox = { p -> if (p.startsWith("/v1/api/torrents/requestdl")) ok("\"https://cdn.example/one-time/x.mkv\"") else MockResponse().setResponseCode(404) }
        val r = lookup().resolveSavedSourceOutcome(mine, q, "key", emptyList())
        assertTrue(r is SourcesLookup.ResolveOutcome.Found)
    }

    @Test fun aServerErrorWithAJsonErrorCodeIsStillTemporary() = runBlocking {
        torbox = { MockResponse().setResponseCode(503).setBody("""{"success":false,"error":"DATABASE_ERROR","detail":"try later"}""") }
        val r = lookup().resolveSavedSourceOutcome(mine, q, "key", emptyList())
        assertTrue("503 with an error code in the body is temporary, got $r", r is SourcesLookup.ResolveOutcome.TemporaryFailure)
    }

    @Test fun aServerErrorSayingNotCachedIsStillTemporary() = runBlocking {
        // "Not cached" only counts when TorBox answered normally; on a 503 it may be a symptom of the outage.
        torbox = { MockResponse().setResponseCode(503).setBody("""{"success":false,"error":"DOWNLOAD_NOT_CACHED","detail":"unavailable"}""") }
        val r = lookup().resolveSavedSourceOutcome(mine, q, "key", emptyList())
        assertTrue("503 carrying DOWNLOAD_NOT_CACHED is temporary, got $r", r is SourcesLookup.ResolveOutcome.TemporaryFailure)
    }

    @Test fun aTimeoutAnswerIsTemporary() = runBlocking {
        torbox = { MockResponse().setResponseCode(408).setBody("""{"success":false,"error":"REQUEST_TIMEOUT","detail":"slow"}""") }
        val r = lookup().resolveSavedSourceOutcome(mine, q, "key", emptyList())
        assertTrue("408 is temporary, got $r", r is SourcesLookup.ResolveOutcome.TemporaryFailure)
    }

    @Test fun aUsedUpMonthlyQuotaIsNotTemporary() = runBlocking {
        torbox = { MockResponse().setResponseCode(429).setBody("""{"success":false,"error":"MONTHLY_LIMIT","detail":"limit"}""") }
        val r = lookup().resolveSavedSourceOutcome(mine, q, "key", emptyList())
        assertTrue("a used-up quota stays until the viewer acts, got $r", r is SourcesLookup.ResolveOutcome.NotFound)
        torbox = { MockResponse().setResponseCode(429).setBody("""{"success":false,"error":"ACTIVE_LIMIT","detail":"busy"}""") }
        val busy = lookup().resolveSavedSourceOutcome(mine, q, "key", emptyList())
        assertTrue("all downloads busy passes by itself, got $busy", busy is SourcesLookup.ResolveOutcome.TemporaryFailure)
    }

    @Test fun torBoxFailureKinds() {
        assertTrue(SourcesLookup.isTransient(TorBoxClient.Failure.Unreachable))
        assertTrue(SourcesLookup.isTransient(TorBoxClient.Failure.RateLimited(30)))
        assertTrue(SourcesLookup.isTransient(TorBoxClient.Failure.Refused("HTTP 502", "")))
        assertTrue(SourcesLookup.isTransient(TorBoxClient.Failure.Refused("DOWNLOAD_SERVER_OFFLINE", "")))
        assertFalse(SourcesLookup.isTransient(TorBoxClient.Failure.NotCached))
        assertFalse(SourcesLookup.isTransient(TorBoxClient.Failure.BadKey))
        assertFalse(SourcesLookup.isTransient(TorBoxClient.Failure.Refused("MONTHLY_LIMIT", "")))
        assertFalse(SourcesLookup.isTransient(TorBoxClient.Failure.Refused("HTTP 404", "")))
        assertTrue(SourcesLookup.isTransient(TorBoxClient.Failure.Refused("UNKNOWN_ERROR", "", 502)))
        assertTrue(SourcesLookup.isTransient(TorBoxClient.Failure.Refused("REQUEST_TIMEOUT", "", 408)))
        assertFalse(SourcesLookup.isTransient(TorBoxClient.Failure.Refused("DAILY_BANDWIDTH_LIMIT_EXCEEDED", "", 429)))
        assertFalse(SourcesLookup.isTransient(TorBoxClient.Failure.Refused("DOWNLOAD_TOO_LARGE", "", 400)))
    }

    @Test fun anImdbLookupThatTimesOutIsTemporaryNotNotFound() = runBlocking {
        val cine = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
            }
            start()
        }
        try {
            val addon = server.url("/addon").toString().trimEnd('/')
            val prev = SavedSource(kind = "addon", addonId = AddonClient.addonIdentity(addon), bingeGroup = "release")
            val noImdb = q.copy(tv = true, imdbId = null, season = 1, episode = 2)
            val r = lookup(Cinemeta(OkHttpClient(), cine.url("/"))).resolveBingeNextOutcome(prev, noImdb, "", listOf(addon))
            assertTrue("a Cinemeta timeout must not swap the season's match, got $r", r is SourcesLookup.ResolveOutcome.TemporaryFailure)
        } finally {
            cine.shutdown()
        }
    }

    @Test fun providerExtensionPrefersTheLibraryOverTheChosenFile() {
        val legacy = Download(key = "ep:1", kind = "episode", title = "Show", streamId = "1", ext = "mkv")
        assertEquals("mp4", legacy.providerExtOr("mp4"))
        assertEquals("mp4", legacy.providerExtOr(".mp4"))
        assertEquals("mkv", legacy.providerExtOr(null))
        assertEquals("ts", legacy.copy(providerExt = "ts").providerExtOr("mp4"))
    }

    @Test fun pendingFileListKeepsTheSavedTorrentRetryable() = runBlocking {
        val saved = SavedSource(kind = "torbox_hash", infoHash = "b".repeat(40))
        for (files in listOf("null", "[]")) {
            torbox = { path ->
                when {
                    path.startsWith("/v1/api/torrents/createtorrent") -> ok("""{"torrent_id":7}""")
                    path.startsWith("/v1/api/torrents/mylist") -> ok("""{"files":$files}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val result = lookup().resolveSavedSourceOutcome(saved, q, "key", emptyList())
            assertTrue(result is SourcesLookup.ResolveOutcome.TemporaryFailure)
        }
    }

    @Test fun malformedSuccessfulLinksStayRetryable() = runBlocking {
        for (body in listOf("", "{}", "not json", """{"success":true,"data":" "}""", """{"data":null}""", """{"data":"bad"}""")) {
            torbox = { MockResponse().setBody(body) }
            assertTrue(body, lookup().resolveSavedSourceOutcome(mine, q, "key", emptyList()) is SourcesLookup.ResolveOutcome.TemporaryFailure)
        }
    }

    @Test fun cinemetaFailureDoesNotDiscardSeasonMatchOrCacheAMiss() = runBlocking {
        val addon = server.url("/addon").toString().trimEnd('/')
        val prev = SavedSource(kind = "addon", addonId = AddonClient.addonIdentity(addon), bingeGroup = "release")
        val l = lookup(Cinemeta(OkHttpClient(), server.url("/")))
        suspend fun resolve() = l.resolveBingeNextOutcome(prev, q.copy(tv = true, imdbId = null), "", listOf(addon))
        torbox = { MockResponse().setResponseCode(503) }
        assertTrue(resolve() is SourcesLookup.ResolveOutcome.TemporaryFailure)
        torbox = { MockResponse().setBody("""{"metas":[]}""") }
        assertTrue(resolve() is SourcesLookup.ResolveOutcome.NotFound)
    }
}
