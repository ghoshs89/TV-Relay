package dev.relay.tv.data

import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class NuvioImportTest {
    private lateinit var server: MockWebServer
    private lateinit var client: NuvioImport

    @Before
    fun setUp() {
        NuvioImport.inFlight.clear()
        server = MockWebServer()
        server.start()
        client = NuvioImport(OkHttpClient(), base = server.url("/"), publishableKey = "pk_test_123")
    }

    @After
    fun tearDown() {
        NuvioImport.inFlight.clear()
        server.shutdown()
    }

    @Test
    fun singleProfileImportsEnabledAddonsAndLogsOutLocally() = runBlocking {
        val requests = mutableListOf<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += "${request.method} ${request.path}"
                return when {
                    request.path?.startsWith("/auth/v1/token") == true ->
                        MockResponse().setBody("""{"access_token":"tok_abc_123"}""")
                    request.path == "/rest/v1/rpc/sync_pull_profiles" ->
                        MockResponse().setBody("""[{"profile_index":1,"name":"Main","uses_primary_addons":false,"pin_enabled":false}]""")
                    request.path?.startsWith("/rest/v1/addons") == true ->
                        MockResponse().setBody(
                            """[
                                {"url":"https://aio.example.com/manifest.json","name":"AIOStreams","enabled":true,"sort_order":0},
                                {"url":"https://disabled.example.com/manifest.json","name":"Disabled","enabled":false,"sort_order":1},
                                {"url":"https://aio.example.com/manifest.json","name":"Duplicate","enabled":true,"sort_order":2}
                            ]""",
                        )
                    request.path == "/auth/v1/logout?scope=local" -> MockResponse().setResponseCode(204)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val res = client.startImport("user@example.com", "secret123")
        assertTrue(res is NuvioImport.ImportResult.Ok)
        val ok = res as NuvioImport.ImportResult.Ok
        assertEquals(1, ok.addons.size)
        assertEquals("AIOStreams", ok.addons[0].name)
        assertEquals("https://aio.example.com", ok.addons[0].baseUrl)
        assertEquals(1, ok.skippedCount)
        assertTrue(requests.any { it == "POST /auth/v1/logout?scope=local" })
        assertTrue(NuvioImport.inFlight.isEmpty())
    }

    @Test
    fun lockedProfilesAreSkippedIncludingSecondarySharingLockedPrimary() = runBlocking {
        val requests = mutableListOf<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += "${request.method} ${request.path}"
                return when {
                    request.path?.startsWith("/auth/v1/token") == true ->
                        MockResponse().setBody("""{"access_token":"tok_locked_123"}""")
                    request.path == "/rest/v1/rpc/sync_pull_profiles" ->
                        MockResponse().setBody(
                            """[
                                {"profile_index":1,"name":"Parent","uses_primary_addons":false,"pin_enabled":true},
                                {"profile_index":2,"name":"Kid","uses_primary_addons":true,"pin_enabled":false}
                            ]""",
                        )
                    request.path == "/auth/v1/logout?scope=local" -> MockResponse().setResponseCode(204)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val res = client.startImport("user@example.com", "secret123")
        assertTrue(res is NuvioImport.ImportResult.Failed)
        assertTrue((res as NuvioImport.ImportResult.Failed).message.contains("PIN-locked"))
        assertTrue(requests.any { it == "POST /auth/v1/logout?scope=local" })
        assertTrue(NuvioImport.inFlight.isEmpty())
    }

    @Test
    fun multiProfileReturnsPendingSessionAndClearsSecretsOnCancelEvenIfLogoutFails() = runBlocking {
        val requests = mutableListOf<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += "${request.method} ${request.path}"
                return when {
                    request.path?.startsWith("/auth/v1/token") == true ->
                        MockResponse().setBody("""{"access_token":"tok_multi_999"}""")
                    request.path == "/rest/v1/rpc/sync_pull_profiles" ->
                        MockResponse().setBody(
                            """[
                                {"profile_index":1,"name":"Main","uses_primary_addons":false,"pin_enabled":false},
                                {"profile_index":2,"name":"Partner","uses_primary_addons":false,"pin_enabled":false},
                                {"profile_index":3,"name":"Locked","uses_primary_addons":false,"pin_enabled":true}
                            ]""",
                        )
                    request.path == "/auth/v1/logout?scope=local" -> MockResponse().setResponseCode(500)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val res = client.startImport("user@example.com", "secret123")
        assertTrue(res is NuvioImport.ImportResult.PickProfile)
        val session = (res as NuvioImport.ImportResult.PickProfile).session
        assertEquals(2, session.profiles.size)
        assertEquals(1, session.skippedLockedCount)
        // Token remains masked in-flight while picker is open
        assertTrue("tok_multi_999" in NuvioImport.inFlight)

        client.closeSession(session)
        assertTrue(requests.any { it == "POST /auth/v1/logout?scope=local" })
        assertTrue(NuvioImport.inFlight.isEmpty())
    }

    @Test
    fun discoveryFailureOrUnverifiedOwnerNeverReadsAddons() = runBlocking {
        val cases = listOf(MockResponse().setResponseCode(503), MockResponse().setBody("{}"),
            MockResponse().setBody("""[{"profile_index":1,"uses_primary_addons":false}]"""),
            MockResponse().setBody("""[{"profile_index":2,"uses_primary_addons":true,"pin_enabled":false}]"""))
        for (profiles in cases) {
            server.enqueue(MockResponse().setBody("""{"access_token":"test_discovery"}"""))
            server.enqueue(profiles)
            server.enqueue(MockResponse().setResponseCode(204))
            assertTrue(client.startImport("user@example.com", "secret") is NuvioImport.ImportResult.Failed)
            assertEquals("/auth/v1/token?grant_type=password", server.takeRequest().path)
            assertEquals("/rest/v1/rpc/sync_pull_profiles", server.takeRequest().path)
            assertEquals("/auth/v1/logout?scope=local", server.takeRequest().path)
            assertTrue(NuvioImport.inFlight.isEmpty())
        }
    }

    @Test
    fun cancellationDuringAddonReadStillAttemptsLocalLogout() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"access_token":"test_cancel"}"""))
        server.enqueue(MockResponse().setBody("""[{"profile_index":1,"pin_enabled":true,"uses_primary_addons":false},
            {"profile_index":2,"pin_enabled":false,"uses_primary_addons":false}]"""))
        server.enqueue(MockResponse().setBody("[]").setBodyDelay(500, java.util.concurrent.TimeUnit.MILLISECONDS))
        server.enqueue(MockResponse().setResponseCode(503))
        val job = launch(kotlinx.coroutines.Dispatchers.Default) { client.startImport("user@example.com", "secret") }
        repeat(2) { checkNotNull(server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS)) }
        val read = checkNotNull(server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals("eq.2", read.requestUrl?.queryParameter("profile_id"))
        job.cancel()
        job.join()
        assertEquals("/auth/v1/logout?scope=local", server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS)?.path)
        assertEquals(4, server.requestCount)
        assertTrue(NuvioImport.inFlight.isEmpty())
    }

    @Test
    fun badCredentialsDoNotLeakRawHeadersOrBodies() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(400).setBody("""{"error":"invalid_grant","error_description":"Invalid login credentials"}""")
        }

        val res = client.startImport("user@example.com", "wrong")
        assertTrue(res is NuvioImport.ImportResult.Failed)
        val msg = (res as NuvioImport.ImportResult.Failed).message
        assertEquals("Nuvio didn't accept that email or password.", msg)
        assertTrue(NuvioImport.inFlight.isEmpty())
    }

    @Test
    fun parseAddonsSkipsMetadataByIdOrNameAndKeepsStreamAndSubtitleAddons() {
        val entries = (1..12).map { i ->
            JsonObject(
                mapOf(
                    "addon_id" to JsonPrimitive(if (i == 1) "com.linvo.cinemeta" else "custom.$i"),
                    "name" to JsonPrimitive(if (i == 2) "OpenSubtitles v3" else "Addon $i"),
                    "url" to JsonPrimitive("https://addon$i.example/stremio/manifest.json"),
                    "enabled" to JsonPrimitive(true),
                ),
            )
        }
        val ok = NuvioImport.parseAddons(entries)
        assertEquals(1, ok.skippedCount)
        assertEquals(11, ok.addons.size)
        assertEquals("OpenSubtitles v3", ok.addons.first().name)
        assertEquals("https://addon12.example/stremio", ok.addons.last().baseUrl)
    }
}
