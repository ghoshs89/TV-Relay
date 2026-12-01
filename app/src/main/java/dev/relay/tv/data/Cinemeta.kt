package dev.relay.tv.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * The IMDb number of a title when TMDB has none (no confident TMDB match, or no TMDB key), so Stremio-style add-ons
 * can still be asked. Uses Stremio's public metadata catalogue (Cinemeta: titles, years and IMDb numbers only)
 * through its search (`/catalog/{movie|series}/top/search={words}.json`).
 *
 * Strict on purpose: a wrong number would list another film's copies. Only a title that is exactly the same after
 * normalising and has the same year counts; with no year known, only a single exact-title answer counts.
 */
class Cinemeta(client: OkHttpClient, private val base: HttpUrl = DEFAULT_BASE) {
    private val http = client.newBuilder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS)
        .build()
    private val cache = ConcurrentHashMap<String, String>()

    suspend fun imdbId(tv: Boolean, titles: List<String>, year: String?): String? {
        val y = year?.trim()?.take(4)?.takeIf { it.length == 4 && it.all(Char::isDigit) }
        val wanted = titles.map { norm(TitleParts.parse(it).title) }.filter { it.isNotEmpty() }.distinct()
        if (wanted.isEmpty()) return null
        val type = if (tv) "series" else "movie"
        val ck = "$type|${wanted.first()}|$y"
        cache[ck]?.let { return it.ifEmpty { null } }
        for (w in wanted.take(2)) {
            val metas = search(type, w) ?: return null
            pick(metas, w, y)?.let { cache[ck] = it; return it }
        }
        cache[ck] = ""
        return null
    }

    data class Meta(val id: String, val name: String, val year: String?)

    private suspend fun search(type: String, words: String): List<Meta>? = withContext(Dispatchers.IO) {
        val url = base.newBuilder().addPathSegments("catalog/$type/top").addPathSegment("search=$words.json").build()
        try {
            http.newCall(Request.Builder().url(url).get().build()).execute().use { r ->
                if (!r.isSuccessful) return@withContext null
                val body = r.body ?: return@withContext null
                if ((body.contentLength()) > 2_000_000) return@withContext null
                parse(body.string())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        val DEFAULT_BASE = "https://v3-cinemeta.strem.io/".toHttpUrl()
        private val IMDB = Regex("tt\\d{5,10}")
        private val APOS = Regex("['’`]")
        private val NON = Regex("[^\\p{L}\\p{M}\\p{N}]+")

        /** Lower case, apostrophes dropped, everything else that isn't a letter, mark or digit a single space. */
        fun norm(t: String): String = NON.replace(APOS.replace(t.lowercase(), "").replace("&", " and "), " ").trim()

        fun parse(text: String): List<Meta> {
            val e = runCatching { Jsons.json.parseToJsonElement(text) }.getOrNull() ?: return emptyList()
            return e.at("metas").arr().orEmpty().mapNotNull { m ->
                val id = m.at("imdb_id").str() ?: m.at("id").str() ?: return@mapNotNull null
                if (!IMDB.matches(id)) return@mapNotNull null
                Meta(id, m.at("name").str().orEmpty(), (m.at("releaseInfo").str() ?: m.at("year").str())?.take(4))
            }
        }

        fun pick(metas: List<Meta>, wanted: String, year: String?): String? {
            val same = metas.filter { norm(it.name) == wanted }
            if (year != null) return same.filter { it.year == year }.map { it.id }.distinct().singleOrNull()
            return same.map { it.id }.distinct().singleOrNull()
        }
    }
}
