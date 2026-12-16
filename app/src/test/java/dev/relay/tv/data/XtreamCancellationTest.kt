package dev.relay.tv.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Call
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.RecordedRequest
import java.util.concurrent.TimeUnit

class XtreamCancellationTest {
    @get:Rule val files = TemporaryFolder()

    @Test fun cancellationBeforeHeadersReleasesTheCallWithoutFailingOver() = runBlocking {
        MockWebServer().use { primary ->
            MockWebServer().use { backup ->
                // The server says when the request has arrived (a latch, not a clock): the first request is held
                // with no response, the next one answers.
                val arrived = CountDownLatch(1)
                val held = AtomicBoolean(false)
                primary.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse =
                        if (held.compareAndSet(false, true)) {
                            arrived.countDown()
                            MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
                        } else {
                            MockResponse().setBody("[]")
                        }
                }
                val client = client(primary, backup)
                val request = async(Dispatchers.IO) { client.getJson(emptyMap()) }
                // Only a guard against a hang: the latch, not this limit, decides when to cancel.
                assertTrue("the request must reach the server", withContext(Dispatchers.IO) { arrived.await(GUARD_S, TimeUnit.SECONDS) })
                request.cancelAndJoin()
                assertTrue(request.isCancelled)
                assertEquals(0, backup.requestCount)
                assertEquals("[]", withTimeout(GUARD_S * 1000) { client.getJson(emptyMap()) }.toString())
            }
        }
    }

    @Test fun cancellationDuringBodyReadKeepsTheSavedFileAndAnImmediateRetryWorks() = runBlocking {
        MockWebServer().use { primary ->
            MockWebServer().use { backup ->
                primary.enqueue(MockResponse().setBody("a".repeat(1_000_000)).throttleBody(1024, 1, TimeUnit.SECONDS))
                val client = client(primary, backup)
                val dir = files.newFolder()
                val saved = dir.resolve("channels.json").apply { writeText("previous") }
                val receivedData = CompletableDeferred<Unit>()
                val request = async {
                    client.download("get_live_streams", saved) { bytes, _ ->
                        if (bytes > 0) receivedData.complete(Unit)
                    }
                }
                // Guards against a hang only; the first bytes arriving (a signal, not a clock) decide when to cancel.
                withTimeout(GUARD_S * 1000) {
                    receivedData.await()
                    request.cancelAndJoin()
                }
                assertEquals(0, backup.requestCount)
                assertEquals("previous", saved.readText())
                assertEquals(listOf(saved), dir.listFiles()?.toList())
                primary.enqueue(MockResponse().setBody("[]"))
                withTimeout(GUARD_S * 1000) { client.download("get_live_streams", saved) }
                assertEquals("[]", saved.readText())
            }
        }
    }

    private companion object {
        /** A hang guard, far above anything a healthy run needs; never what the test waits for. */
        const val GUARD_S = 30L
    }

    private fun client(primary: MockWebServer, backup: MockWebServer, listener: EventListener = EventListener.NONE): XtreamApi {
        val http = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).eventListener(listener).build()
        return XtreamApi(http) { "Relay test" }.apply {
            account = Account("Test", listOf(primary.url("/").toString().trimEnd('/'), backup.url("/").toString().trimEnd('/')), "demo", "demo")
        }
    }
}
