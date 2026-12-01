package dev.relay.tv.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * What a viewer said about a title or episode: seen it, and a thumb (Netflix style). One per item,
 * per profile, kept in the store and shared between the household's screens as `mark:<profile>:<key>`.
 *
 * [watched] is null for "never said", false for "marked unwatched" (kept so another screen learns of it),
 * true for watched. [thumb] is 0 for none, otherwise the 1 to 10 value sent to MDBList: [Marks.NOT_FOR_ME],
 * [Marks.LIKE] or [Marks.LOVE]. [tmdb] is the title's TMDB id (the show's, for an episode) when it was
 * known, so the MDBList sync needs no lookup; [season] and [episode] number an episode.
 */
@Serializable
data class Mark(
    val watched: Boolean? = null,
    val thumb: Int = 0,
    val tmdb: Int? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val at: Long = 0L,
) {
    /** Nothing worth keeping beyond telling other screens it was cleared. */
    val cleared: Boolean get() = watched != true && thumb == 0
}

object Marks {
    const val NOT_FOR_ME = 3
    const val LIKE = 8
    const val LOVE = 10
    const val MAX = 4000

    fun movieKey(id: Int) = "movie:$id"
    fun seriesKey(id: Int) = "series:$id"
    fun episodeKey(episodeId: String) = "ep:$episodeId"

    fun label(thumb: Int): String = when (thumb) {
        NOT_FOR_ME -> "Not for me"
        LIKE -> "I like this"
        LOVE -> "Love this"
        else -> "Rate"
    }

    fun isWatched(m: Map<String, Mark>, key: String) = m[key]?.watched == true
    fun thumb(m: Map<String, Mark>, key: String) = m[key]?.thumb ?: 0

    /** [m] with [key] replaced; cleared marks go first when over [MAX], then the oldest. */
    fun put(m: Map<String, Mark>, key: String, mark: Mark): Map<String, Mark> {
        val next = m + (key to mark)
        if (next.size <= MAX) return next
        return next.entries.sortedWith(compareBy<Map.Entry<String, Mark>> { it.value.cleared }.thenByDescending { it.value.at })
            .take(MAX).associate { it.key to it.value }
    }

    /** Both sets, the newer mark winning where both have the item. */
    fun merge(a: Map<String, Mark>, b: Map<String, Mark>): Map<String, Mark> {
        val out = HashMap(a)
        for ((k, v) in b) if ((out[k]?.at ?: -1L) < v.at) out[k] = v
        return if (out.size <= MAX) out else out.entries
            .sortedWith(compareBy<Map.Entry<String, Mark>> { it.value.cleared }.thenByDescending { it.value.at })
            .take(MAX).associate { it.key to it.value }
    }

    /**
     * Leaning for the Recommendations: titles the viewer disliked are pushed down, liked and loved ones up.
     * 0 for no opinion.
     */
    fun taste(thumb: Int): Double = when (thumb) {
        NOT_FOR_ME -> -1.0
        LIKE -> 0.6
        LOVE -> 1.0
        else -> 0.0
    }
}

/** One change waiting to be sent to MDBList. [family] is what a later change to the same target replaces. */
@Serializable
data class MdbOp(
    /** watch, unwatch, rate or unrate. */
    val kind: String,
    val tv: Boolean,
    val tmdb: Int,
    val season: Int? = null,
    val episode: Int? = null,
    val rating: Int = 0,
    val at: Long = 0L,
) {
    val family: String get() = (if (kind == "watch" || kind == "unwatch") "w" else "r") + ":" + (if (tv) "s" else "m") + ":$tmdb:${season ?: ""}:${episode ?: ""}"
}

/**
 * What goes to MDBList (api.mdblist.com): `POST /sync/watched`, `/sync/watched/remove`, `/sync/ratings` and
 * `/sync/ratings/remove`, with titles named by TMDB id. Only ids, times and the 1 to 10 rating are sent;
 * never provider logins or links. Pure, so the request bodies can be tested.
 */
object MdbSyncBody {
    private val iso = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
    }

    fun time(ms: Long): String = iso.get()!!.format(Date(ms))

    /** The ops that go to one endpoint: [adding] is watch or rate, otherwise unwatch or unrate. */
    fun pick(ops: List<MdbOp>, watched: Boolean, adding: Boolean): List<MdbOp> = ops.filter { o ->
        val isWatch = o.kind == "watch" || o.kind == "unwatch"
        isWatch == watched && (o.kind == "watch" || o.kind == "rate") == adding
    }

    /** Request bodies for [ops] (all of one endpoint's kind); a request holds at most 200 shows. */
    fun bodies(ops: List<MdbOp>, watched: Boolean, adding: Boolean): List<JsonObject> {
        if (ops.isEmpty()) return emptyList()
        fun ids(tmdb: Int) = JsonObject(mapOf("tmdb" to JsonPrimitive(tmdb)))
        fun stamp(o: MdbOp): Map<String, JsonElement> = when {
            !adding -> emptyMap()
            watched -> mapOf("watched_at" to JsonPrimitive(time(o.at)))
            else -> mapOf("rating" to JsonPrimitive(o.rating), "rated_at" to JsonPrimitive(time(o.at)))
        }
        val movies = ops.filter { !it.tv }.map { o -> JsonObject(mapOf("ids" to ids(o.tmdb)) + stamp(o)) }
        val shows = ops.filter { it.tv }.groupBy { it.tmdb }.map { (tmdb, list) ->
            val whole = list.filter { it.season == null && it.episode == null }
            val seasons = list.filter { it.season != null }.groupBy { it.season!! }.map { (n, inSeason) ->
                val seasonOnly = inSeason.firstOrNull { it.episode == null }
                val episodes = inSeason.filter { it.episode != null }.map { e -> JsonObject(mapOf("number" to JsonPrimitive(e.episode!!)) + stamp(e)) }
                val fields = LinkedHashMap<String, JsonElement>()
                fields["number"] = JsonPrimitive(n)
                if (seasonOnly != null) fields.putAll(stamp(seasonOnly))
                if (episodes.isNotEmpty()) fields["episodes"] = JsonArray(episodes)
                JsonObject(fields)
            }
            val fields = LinkedHashMap<String, JsonElement>()
            fields["ids"] = ids(tmdb)
            // A show's own entry is written without seasons: with seasons, MDBList rates only what they list.
            if (seasons.isEmpty() && whole.isNotEmpty()) fields.putAll(stamp(whole.first()))
            if (seasons.isNotEmpty()) fields["seasons"] = JsonArray(seasons)
            JsonObject(fields)
        }
        val showChunks = shows.chunked(200).ifEmpty { listOf(emptyList()) }
        return showChunks.mapIndexedNotNull { i, chunk ->
            val fields = LinkedHashMap<String, JsonElement>()
            if (i == 0 && movies.isNotEmpty()) fields["movies"] = JsonArray(movies)
            if (chunk.isNotEmpty()) fields["shows"] = JsonArray(chunk)
            if (fields.isEmpty()) null else JsonObject(fields)
        }
    }

    /** A whole show's own rating or watched mark, and a season's, are separate ops from an episode's. */
    fun ratingOf(thumb: Int): Int = when (thumb) {
        Marks.NOT_FOR_ME, Marks.LIKE, Marks.LOVE -> thumb
        else -> 0
    }
}

/** Which profile's marks go to MDBList. */
object MdbProfile {
    /** The profile id, or null when none syncs: sync is off, no profile fits, or the choice is a kids profile. */
    fun pick(profiles: List<Profile>, setting: String): String? = when (setting) {
        "off" -> null
        "" -> profiles.firstOrNull { !it.kids }?.id
        else -> profiles.firstOrNull { it.id == setting && !it.kids }?.id
    }
}
