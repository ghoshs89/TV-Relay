package dev.relay.tv.data

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/** A guide or details request is paused only when the servers answered and failed, never when none could be reached. */
class ActionBreakerNetworkTest {
    private fun api(hosts: List<String>) = XtreamApi(OkHttpClient.Builder().connectTimeout(2, TimeUnit.SECONDS).build()) { "Relay test" }.apply {
        account = Account("Test", hosts, "demo", "demo")
    }

    private suspend fun epgFails(api: XtreamApi): Exception? = try {
        api.epg(1, full = false)
        null
    } catch (e: Exception) {
        e
    }

    @Test fun noNetworkNeverPausesTheGuide() = runBlocking {
        // Two servers on ports nothing listens on: every request fails while connecting, as with Wi-Fi down.
        val dead = (1..2).map { MockWebServer().apply { start() }.let { s -> s.url("/").toString().trimEnd('/').also { s.shutdown() } } }
        val api = api(dead)
        repeat(ActionBreaker.TRIP_AFTER + 2) {
            val e = epgFails(api)
            assertTrue("each request still tries the servers, got $e", e != null && e !is XtreamApi.ActionPausedException)
        }
        assertFalse(api.breaker.pausedUntil(api.account!!.hosts.joinToString(",") + "|demo", "get_short_epg") != null)
    }

    @Test fun serversThatAnswerWithErrorsDoPauseIt() = runBlocking {
        val servers = (1..2).map {
            MockWebServer().apply {
                dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(500)
                }
                start()
            }
        }
        try {
            val api = api(servers.map { it.url("/").toString().trimEnd('/') })
            repeat(ActionBreaker.TRIP_AFTER) { epgFails(api) }
            assertTrue(epgFails(api) is XtreamApi.ActionPausedException)
        } finally {
            servers.forEach { it.shutdown() }
        }
    }
}
