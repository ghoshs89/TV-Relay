package dev.relay.tv.sync

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubTransportTest {
    private val repo = Repo("household", "sync")

    @Test fun anUnchangedFileReusesThePreviousEncryptedPayload() {
        val requests = mutableListOf<String?>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request.header("If-None-Match")
            val unchanged = requests.size == 2
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(if (unchanged) 304 else 200).message("response").header("ETag", "\"version\"")
                .body((if (unchanged) "" else """{"sha":"abc","content":"YWJj"}""").toResponseBody())
                .build()
        }.build()
        val transport = GitHubTransport(client, repo, "test").apply {
            readCache = GitHubTransport.ReadCache(repo, "test")
        }
        assertArrayEquals("abc".toByteArray(), transport.read()!!.bytes)
        assertEquals("abc", transport.read()!!.version)
        assertEquals(listOf(null, "\"version\""), requests)
    }

    @Test fun throttlingCarriesTheServerRetryTime() {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(429).message("rate limited").header("Retry-After", "120")
                .body("".toResponseBody()).build()
        }.build()
        val before = System.currentTimeMillis()
        val error = assertThrows(TransportException::class.java) { GitHubTransport(client, repo, "test").read() }
        assertTrue(error.retryAt >= before + 120_000)
    }
}
