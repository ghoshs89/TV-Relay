package dev.relay.tv.data

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.util.concurrent.TimeUnit

class ActionBreakerTest {
    private var now = 1_000_000L
    private val logged = mutableListOf<String>()
    private val breaker = ActionBreaker({ now }) { logged += it }
    private val a = "http://a,http://b|user"
    private val b = "http://c|other"

    @Test fun oneOrTwoFailuresNeverPause() {
        assertFalse(breaker.everyServerFailed(a, "get_short_epg"))
        assertFalse(breaker.everyServerFailed(a, "get_short_epg"))
        assertNull(breaker.pausedUntil(a, "get_short_epg"))
    }

    @Test fun thirdFailureInARowPausesForFiveMinutes() {
        repeat(2) { breaker.everyServerFailed(a, "get_short_epg") }
        assertTrue(breaker.everyServerFailed(a, "get_short_epg"))
        assertEquals(now + ActionBreaker.PAUSE_MS, breaker.pausedUntil(a, "get_short_epg"))
        now += ActionBreaker.PAUSE_MS - 1
        assertNotNull(breaker.pausedUntil(a, "get_short_epg"))
        now += 1
        assertNull(breaker.pausedUntil(a, "get_short_epg"))
        // After the pause one more failure is enough to pause again; an answer resets the count.
        assertTrue(breaker.everyServerFailed(a, "get_short_epg"))
    }

    @Test fun oneLineWhenAPauseStartsAndOneWhenItEnds() {
        repeat(3) { breaker.everyServerFailed(a, "get_short_epg") }
        assertEquals(1, logged.size)
        assertTrue(logged[0].startsWith("get_short_epg failed on every server"))
        breaker.pausedUntil(a, "get_short_epg") // still paused: nothing new
        assertEquals(1, logged.size)
        now += ActionBreaker.PAUSE_MS
        breaker.pausedUntil(a, "get_short_epg")
        assertEquals("get_short_epg: pause over, asking the servers again", logged[1])
        // A refresh by hand during a pause says so too; with nothing paused it says nothing.
        repeat(3) { breaker.everyServerFailed(a, "get_vod_info") }
        breaker.clear()
        assertEquals("get_vod_info: pause cleared, asking the servers again", logged.last())
        val before = logged.size
        breaker.clear()
        assertEquals(before, logged.size)
    }

    @Test fun anAnswerResetsTheCount() {
        repeat(2) { breaker.everyServerFailed(a, "get_vod_info") }
        breaker.answered(a, "get_vod_info")
        repeat(2) { assertFalse(breaker.everyServerFailed(a, "get_vod_info")) }
    }

    @Test fun anotherProviderOrActionIsNeverHeldUp() {
        repeat(3) { breaker.everyServerFailed(a, "get_short_epg") }
        assertNotNull(breaker.pausedUntil(a, "get_short_epg"))
        assertNull(breaker.pausedUntil(b, "get_short_epg"))
        assertNull(breaker.pausedUntil(a, "get_vod_info"))
    }

    @Test fun clearForgetsEveryPause() {
        repeat(3) { breaker.everyServerFailed(a, "get_short_epg") }
        breaker.clear()
        assertNull(breaker.pausedUntil(a, "get_short_epg"))
    }

    /** End to end: two servers refusing every guide request are asked three times, then not again until cleared. */
    @Test fun xtreamApiStopsAskingAfterEveryServerFailsThreeTimes() = runBlocking {
        MockWebServer().use { primary ->
            MockWebServer().use { backup ->
                val refuse = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse =
                        if (request.requestUrl?.queryParameter("action") == "get_short_epg") MockResponse().setResponseCode(500)
                        else MockResponse().setBody("[]")
                }
                primary.dispatcher = refuse
                backup.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse =
                        if (request.requestUrl?.queryParameter("action") == "get_short_epg") MockResponse().setResponseCode(403)
                        else MockResponse().setBody("[]")
                }
                val api = XtreamApi(OkHttpClient.Builder().readTimeout(10, TimeUnit.SECONDS).build()) { "Relay test" }.apply {
                    account = Account("Test", listOf(primary.url("/").toString().trimEnd('/'), backup.url("/").toString().trimEnd('/')), "demo", "demo")
                }
                val epg = mapOf("action" to "get_short_epg", "stream_id" to "1", "limit" to "2")
                repeat(ActionBreaker.TRIP_AFTER) {
                    try { api.getJson(epg); fail("must fail") } catch (_: IOException) {}
                }
                val asked = primary.requestCount + backup.requestCount
                assertEquals(2 * ActionBreaker.TRIP_AFTER, asked)
                // Paused: fails at once without asking either server.
                val e = try { api.getJson(epg); null } catch (e: IOException) { e }
                assertTrue(e?.message.orEmpty().contains("paused"))
                assertEquals(asked, primary.requestCount + backup.requestCount)
                // Other requests still go out.
                assertEquals("[]", api.getJson(mapOf("action" to "get_live_categories")).toString())
                // A refresh by hand clears the pause.
                api.clearPausedRequests()
                try { api.getJson(epg) } catch (_: IOException) {}
                assertTrue(primary.requestCount + backup.requestCount > asked + 1)
            }
        }
    }

    /** Switching from a provider whose guide requests are paused to a healthy one is never held up. */
    @Test fun aPauseNeverHoldsUpAnotherProvider() = runBlocking {
        MockWebServer().use { failing ->
            MockWebServer().use { healthy ->
                failing.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(500)
                }
                healthy.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest) = MockResponse().setBody("""{"epg_listings":[]}""")
                }
                val api = XtreamApi(OkHttpClient.Builder().readTimeout(10, TimeUnit.SECONDS).build()) { "Relay test" }
                api.account = Account("Failing", listOf(failing.url("/").toString().trimEnd('/')), "demo", "demo")
                val epg = mapOf("action" to "get_short_epg", "stream_id" to "1", "limit" to "2")
                repeat(ActionBreaker.TRIP_AFTER) { try { api.getJson(epg) } catch (_: IOException) {} }
                assertTrue(try { api.getJson(epg); false } catch (e: IOException) { e.message.orEmpty().contains("paused") })
                // Another provider: same action, asked at once and answered.
                api.account = Account("Healthy", listOf(healthy.url("/").toString().trimEnd('/')), "demo", "demo")
                assertTrue(api.getJson(epg).toString().contains("epg_listings"))
                assertEquals(1, healthy.requestCount)
                // The same servers under another user name are another provider too.
                api.account = Account("Failing", listOf(failing.url("/").toString().trimEnd('/')), "other", "demo")
                val before = failing.requestCount
                try { api.getJson(epg) } catch (_: IOException) {}
                assertEquals(before + 1, failing.requestCount)
            }
        }
    }
}
