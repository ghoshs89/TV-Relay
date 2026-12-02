package dev.relay.tv.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * Sends the viewer's watched marks and thumbs to their MDBList account, using the MDBList key from Settings
 * (the same one the ratings use). Each call counts against the daily request budget shared with the ratings.
 * Nothing leaves this screen except TMDB ids, times and the 1 to 10 rating.
 */
class MdbSync(client: OkHttpClient, private val cache: RatingsCache, private val clock: () -> Long = { System.currentTimeMillis() }) {
    private val http = client.newBuilder().callTimeout(20, TimeUnit.SECONDS).build()
    var base = MdbList.BASE

    sealed interface Result {
        /** Everything sent; the sent ops can be dropped. */
        data object Sent : Result
        /** Some calls failed; keep the ops that were not sent. */
        data class Partial(val sent: Set<MdbOp>) : Result
        /** The key was refused or the daily budget is used: nothing to retry until it changes. */
        data class Stopped(val reason: String, val sent: Set<MdbOp> = emptySet()) : Result
        data object Nothing : Result
    }

    /** Sends [ops] (newest per target); the result says which were delivered. */
    suspend fun send(
        apiKey: String,
        ops: List<MdbOp>,
        start: (Call, Callback) -> Boolean = { call, callback -> call.enqueue(callback); true },
    ): Result = withContext(Dispatchers.IO) {
        if (apiKey.isBlank() || ops.isEmpty()) return@withContext Result.Nothing
        val sent = LinkedHashSet<MdbOp>()
        var failed = false
        val calls = listOf(
            Triple("sync/watched", true, true), Triple("sync/watched/remove", true, false),
            Triple("sync/ratings", false, true), Triple("sync/ratings/remove", false, false),
        )
        for ((path, watched, adding) in calls) {
            for (batch in MdbSyncBody.batches(MdbSyncBody.pick(ops, watched, adding), watched, adding)) {
                if (!cache.spend()) return@withContext if (sent.isEmpty()) Result.Stopped("daily request budget used") else Result.Partial(sent)
                try {
                    val code = post("$base/$path?apikey=$apiKey", batch.body, start)
                        ?: return@withContext Result.Stopped("Sharing was changed", sent)
                    when {
                        // Only what this request carried is done; a later request that fails leaves its own changes waiting.
                        code in 200..299 -> sent += batch.ops
                        code == 401 || code == 403 -> return@withContext Result.Stopped("MDBList refused the key", sent)
                        code == 429 -> {
                            cache.pauseToday()
                            return@withContext if (sent.isEmpty()) Result.Stopped("MDBList limit reached") else Result.Partial(sent)
                        }
                        else -> {
                            AppLog.w("MdbSync", "$path answered HTTP $code")
                            failed = true
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLog.w("MdbSync", "$path could not be reached: ${e.javaClass.simpleName}")
                    failed = true
                }
            }
        }
        if (failed) Result.Partial(sent) else Result.Sent
    }

    private suspend fun post(url: String, body: JsonObject, start: (Call, Callback) -> Boolean): Int? {
        val req = Request.Builder().url(url).header("Accept", "application/json")
            .post(Jsons.json.encodeToString(JsonObject.serializer(), body).toRequestBody("application/json".toMediaType())).build()
        val call = http.newCall(req)
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            val accepted = start(call, object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(e)
                }
                override fun onResponse(call: Call, response: Response) {
                    response.use { continuation.resume(it.code) }
                }
            })
            if (!accepted) continuation.resume(null)
        }
    }
}
