package dev.relay.tv.sources

import dev.relay.tv.data.StremioImport
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class StremioImportTest {
    private lateinit var server: MockWebServer
    private val calls = mutableListOf<String>()

    private val collectionJson = """{
      "result": {
        "addons": [
          {
            "transportUrl": "https://v3-cinemeta.strem.io/manifest.json",
            "manifest": {"id": "com.linvo.cinemeta", "name": "Cinemeta", "resources": ["catalog", "meta"], "types": ["movie", "series"]}
          },
          {
            "transportUrl": "https://opensubtitles-v3.strem.io/manifest.json",
            "manifest": {"id": "org.stremio.opensubtitlesv3", "name": "OpenSubtitles v3", "resources": ["subtitles"], "types": ["movie", "series"]}
          },
          {
            "transportUrl": "https://aiostreams.elfhosted.com/stremio/abc123def456/manifest.json",
            "manifest": {"id": "aiostreams.viren070.com", "name": "AIOStreams | Duck", "resources": ["stream"], "types": ["movie", "series"]}
          },
          {
            "transportUrl": "stremio://torrentio.strem.fun/torbox=secret123/manifest.json",
            "manifest": {"id": "com.stremio.torrentio.addon", "name": "Torrentio", "resources": [{"name": "stream", "types": ["movie", "series"]}], "types": ["movie", "series"]}
          }
        ]
      }
    }"""

    @Before fun start() {
        server = MockWebServer()
        calls.clear()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                val body = request.body.readUtf8()
                synchronized(calls) { calls += path }
                return when (path) {
                    "/api/login" -> {
                        if (body.contains("good@example.com") && body.contains("secret-pw")) {
                            MockResponse().setBody("""{"result":{"authKey":"temp-auth-key-999"}}""")
                        } else {
                            MockResponse().setBody("""{"error":{"code":1,"message":"Invalid email or password"}}""")
                        }
                    }
                    "/api/addonCollectionGet" -> {
                        if (body.contains("temp-auth-key-999") || body.contains("browser-auth-key")) {
                            MockResponse().setBody(collectionJson)
                        } else {
                            MockResponse().setBody("""{"error":{"code":2,"message":"Invalid authKey"}}""")
                        }
                    }
                    "/api/logout" -> MockResponse().setBody("""{"result":{"success":true}}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }

    @After fun stop() = server.shutdown()

    @Test fun loginImportsStreamAndSubtitleAddonsAndLogsOutImmediately() = runBlocking {
        val importer = StremioImport(OkHttpClient(), server.url("/"))
        val res = importer.importWithLogin("good@example.com", "secret-pw") as StremioImport.ImportResult.Ok
        assertEquals(3, res.addons.size)
        assertEquals(1, res.skippedCount)
        assertEquals("https://opensubtitles-v3.strem.io", res.addons[0].baseUrl)
        assertEquals("OpenSubtitles v3", res.addons[0].name)
        assertEquals("https://aiostreams.elfhosted.com/stremio/abc123def456", res.addons[1].baseUrl)
        assertEquals("AIOStreams | Duck", res.addons[1].name)
        assertEquals("https://torrentio.strem.fun/torbox=secret123", res.addons[2].baseUrl)
        assertEquals(listOf("/api/login", "/api/addonCollectionGet", "/api/logout"), calls)
    }

    @Test fun authKeyImportDoesNotLogOutUsersBrowserSession() = runBlocking {
        val importer = StremioImport(OkHttpClient(), server.url("/"))
        val res = importer.importWithAuthKey("\"browser-auth-key\"") as StremioImport.ImportResult.Ok
        assertEquals(3, res.addons.size)
        assertFalse("/api/logout" in calls)
    }

    @Test fun badLoginReturnsFriendlyError() = runBlocking {
        val importer = StremioImport(OkHttpClient(), server.url("/"))
        val res = importer.importWithLogin("bad@example.com", "wrong") as StremioImport.ImportResult.Failed
        assertTrue(res.message.contains("Invalid email or password"))
        assertFalse("/api/logout" in calls)
    }

    @Test fun cancellationDuringCollectionStillLogsOutWithMaskedKey() = runBlocking {
        val slowServer = MockWebServer()
        val seen = java.util.Collections.synchronizedList(mutableListOf<String>())
        slowServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += request.path.orEmpty()
                return when (request.path) {
                    "/api/login" -> MockResponse().setBody("""{"result":{"authKey":"stremio-secret-key-999"}}""")
                    "/api/addonCollectionGet" -> MockResponse().setBody("""{"result":{"addons":[]}}""").setBodyDelay(500, java.util.concurrent.TimeUnit.MILLISECONDS)
                    "/api/logout" -> {
                        assertTrue("stremio-secret-key-999" in StremioImport.inFlight)
                        MockResponse().setBody("""{"result":{"success":true}}""")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        slowServer.start()
        try {
            val importer = StremioImport(OkHttpClient(), slowServer.url("/"))
            val job = launch(kotlinx.coroutines.Dispatchers.Default) {
                importer.importWithLogin("good@example.com", "secret-pw")
            }
            kotlinx.coroutines.delay(150)
            job.cancel()
            job.join()
            assertEquals(listOf("/api/login", "/api/addonCollectionGet", "/api/logout"), seen)
            assertFalse("stremio-secret-key-999" in StremioImport.inFlight)
        } finally {
            slowServer.shutdown()
        }
    }
}
