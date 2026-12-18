package dev.relay.tv.sync

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * The sync file kept in the owner's own private GitHub repository. The token is a fine-grained one
 * limited to that repository (Contents: read and write). It is held on this device like the provider
 * password, is masked in the log, and is never built into the app.
 */
class GitHubTransport(http: OkHttpClient, private val repo: Repo, private val token: String) : SyncTransport {

    internal class ReadCache(val repository: Repo, val token: String) {
        var etag: String? = null
        var remote: Remote? = null

        fun clear() {
            etag = null
            remote = null
        }
    }

    internal var readCache: ReadCache? = null

    private val client = http.newBuilder().callTimeout(40, TimeUnit.SECONDS).build()

    private fun request(url: String): Request.Builder = Request.Builder().url(url)
        .header("Authorization", "Bearer $token")
        .header("Accept", "application/vnd.github+json")
        .header("X-GitHub-Api-Version", "2022-11-28")
        .header("User-Agent", "RelayTV-Sync")

    private fun <T> call(request: Request, handle: (okhttp3.Response) -> T): T {
        try {
            client.newCall(request).execute().use { r ->
                if (r.code == 403 || r.code == 429) {
                    val now = System.currentTimeMillis()
                    val reset = r.header("x-ratelimit-reset")?.toLongOrNull()
                        ?.takeIf { r.header("x-ratelimit-remaining") == "0" }
                        ?.let { it.coerceAtMost(Long.MAX_VALUE / 1000) * 1000 }
                    val retry = r.header("retry-after")?.toLongOrNull()
                        ?.coerceIn(0, 86_400)?.let { now + it * 1000 }
                    if (retry != null || reset != null || r.code == 429) {
                        throw TransportException(
                            Problem.Other, "GitHub rate limited sync. Relay will retry.",
                            maxOf(now + 60_000, retry ?: 0, reset ?: 0),
                        )
                    }
                }
                return handle(r)
            }
        } catch (e: TransportException) {
            throw e
        } catch (e: IOException) {
            throw TransportException(Problem.Offline, "Can't reach GitHub (${e.javaClass.simpleName}).")
        }
    }

    override fun read(): Remote? {
        val cache = readCache
        val request = request(GitHubApi.contentsUrl(repo))
        cache?.etag?.let { request.header("If-None-Match", it) }
        return call(request.get().build()) { response ->
            if (response.code == 304 && cache?.remote != null) return@call cache.remote
            val remote = GitHubApi.readResult(response.code, response.body?.string().orEmpty(), response.header("x-ratelimit-remaining"))
            if (cache != null) {
                cache.remote = remote
                cache.etag = response.header("ETag").takeIf { remote != null }
            }
            remote
        }
    }

    override fun write(bytes: ByteArray, ifVersion: String?): WriteResult {
        val body = GitHubApi.putBody(bytes, ifVersion, "Relay sync").toRequestBody("application/json".toMediaType())
        readCache?.clear()
        return call(request(GitHubApi.contentsUrl(repo)).put(body).build()) { response ->
            GitHubApi.writeResult(response.code, response.body?.string().orEmpty(), response.header("x-ratelimit-remaining"))
        }
    }

    /**
     * Checks that the repository can be reached with this token, that the token may write to it and
     * that it is private. Returns null when all is well, otherwise a sentence for the viewer.
     */
    fun check(): String? = try {
        call(request(GitHubApi.repoUrl(repo)).get().build()) { response ->
            GitHubApi.repoCheck(repo, response.code, response.body?.string().orEmpty(), response.header("x-ratelimit-remaining"))
        }
    } catch (e: TransportException) {
        e.message
    }
}
