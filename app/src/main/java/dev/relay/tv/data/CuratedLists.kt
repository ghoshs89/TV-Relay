package dev.relay.tv.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** One title on a list from Trakt, MDBList or TMDB, before it is matched to the library. */
@Serializable
data class ListEntry(
    val tv: Boolean,
    val title: String,
    val year: String? = null,
    val tmdbId: String? = null,
    /**
     * False when the TMDB number came from a field whose meaning isn't certain (MDBList's bare `id`):
     * a library copy found by that number must then also agree on the year and share a word of the title.
     */
    val sureId: Boolean = true,
    val certification: String? = null,
    val genres: List<String> = emptyList(),
    val language: String? = null,
)

/** A list as its service gave it. [key] is stable ("trakt:watchlist", "mdb:123", "tmdb:trending"). */
@Serializable
data class SourceList(val key: String, val name: String, val entries: List<ListEntry>)

/** A list matched to the library: the best copy of each title the provider has, in the list's order. */
data class MatchedList(val key: String, val name: String, val titles: List<TitleRef>) {
    val movieIds: List<Int> get() = titles.filter { !it.tv }.map { it.id }
    val seriesIds: List<Int> get() = titles.filter { it.tv }.map { it.id }
}

/**
 * Lists from Trakt (watchlist, your lists, recommendations, trending), MDBList (your lists and imported
 * lists) and TMDB (trending, top rated, kids and family), matched to what the provider has. Pure: the
 * service hands in the answers and a matcher.
 */
object CuratedLists {
    /** Category ids for lists in Movies and Series ("__list:trakt:watchlist"). */
    const val PREFIX = "__list:"

    const val TRAKT_WATCHLIST = "trakt:watchlist"
    const val TRAKT_RECS = "trakt:recs"
    const val TRAKT_TRENDING = "trakt:trending"

    fun fromTrakt(items: List<Trakt.Item>): List<ListEntry> = items.map {
        ListEntry(it.tv, it.title, it.year, Tmdb.validTmdbId(it.tmdbId), true, it.certification, it.genres, it.language)
    }

    fun fromTmdb(recs: List<Tmdb.Rec>): List<ListEntry> = recs.filter { !it.adult }.map {
        ListEntry(it.tv, it.title, it.year, Tmdb.validTmdbId(it.id))
    }

    fun toRec(e: ListEntry): Tmdb.Rec = Tmdb.Rec(e.tmdbId.orEmpty(), e.tv, e.title, e.year?.take(4))

    // ---------- MDBList ----------

    data class MdbListInfo(val id: String, val name: String, val count: Int, val external: Boolean)

    /** `/lists/user` and `/external/lists/user`: a list of lists, or the same under "lists". */
    fun parseMdbLists(j: JsonElement?, external: Boolean): List<MdbListInfo> =
        (j.arr() ?: j.at("lists").arr()).orEmpty().mapNotNull { e ->
            val id = (e.at("id").str() ?: e.at("listid").str())?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val name = (e.at("name").str() ?: e.at("title").str())?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val count = e.at("items").int() ?: e.at("item_count").int() ?: e.at("items_count").int() ?: -1
            MdbListInfo(id, name, count, external)
        }

    /**
     * `/lists/{id}/items`: either one array, or an object with "movies" and "shows" arrays. The TMDB number
     * is taken from a field that names TMDB; a bare `id` is used only as an unsure hint.
     */
    fun parseMdbItems(j: JsonElement?): List<ListEntry> {
        val parts: List<Pair<JsonElement, Boolean?>> = when (j) {
            is JsonObject -> j.at("movies").arr().orEmpty().map { it to false } + j.at("shows").arr().orEmpty().map { it to true } +
                (j.at("items").arr() ?: j.at("results").arr()).orEmpty().map { it to null }
            else -> j.arr().orEmpty().map { it to null }
        }
        return parts.mapNotNull { (e, kind) ->
            val tv = kind ?: when (e.at("mediatype").str()?.lowercase() ?: e.at("type").str()?.lowercase()) {
                "show", "tv", "series" -> true
                "movie", "film" -> false
                else -> return@mapNotNull null
            }
            val title = e.at("title").str()?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val year = (e.at("release_year").str() ?: e.at("year").str())?.take(4)?.takeIf { it.length == 4 && it.all(Char::isDigit) }
            val named = Tmdb.validTmdbId(
                e.at("ids").at("tmdb").str() ?: e.at("ids").at("tmdbid").str() ?: e.at("tmdbid").str() ?: e.at("tmdb_id").str(),
            )
            val bare = if (named == null) Tmdb.validTmdbId(e.at("id").str()) else null
            ListEntry(tv, title, year, named ?: bare, sureId = bare == null, language = e.at("language").str())
        }
    }

    // ---------- Matching ----------

    private fun words(s: String): Set<String> =
        SearchText.norm(Tmdb.cleanTitle(s)).split(' ').filter { it.length >= 3 }.toSet()

    /** Whether a library copy found by an unsure TMDB number really is the listed title. */
    fun plausible(e: ListEntry, t: TitleRef): Boolean {
        val y1 = e.year?.take(4)?.toIntOrNull()
        val y2 = t.year?.take(4)?.toIntOrNull()
        if (y1 == null || y2 == null || kotlin.math.abs(y1 - y2) > 1) return false
        val a = words(e.title)
        return a.isEmpty() || a.any { it in words(t.name) }
    }

    /**
     * Matches each list to the library: [match] finds the copies of a title (TMDB number, then title and
     * year), [pick] chooses the copy to show (the viewer's language first). Each title appears once per list
     * and lists with nothing the provider has are left out.
     */
    fun match(
        lists: List<SourceList>,
        match: (Tmdb.Rec) -> List<TitleRef>,
        pick: (List<TitleRef>) -> TitleRef?,
        maxPerList: Int = 300,
        onMatch: (ListEntry, TitleRef) -> Unit = { _, _ -> },
    ): List<MatchedList> = lists.mapNotNull { l ->
        val seen = HashSet<String>()
        val out = ArrayList<TitleRef>()
        for (e in l.entries) {
            if (out.size >= maxPerList) break
            var hits = match(toRec(e)).filter { it.tv == e.tv }
            if (!e.sureId) hits = hits.filter { plausible(e, it) }
            val t = pick(hits) ?: continue
            onMatch(e, t)
            if (seen.add(TitleVersions.groupKey(t))) out += t
        }
        if (out.isEmpty()) null else MatchedList(l.key, l.name, out)
    }

    /** Every entry of every list, once, for one matcher pass over the library. */
    fun allRecs(lists: List<SourceList>): List<Tmdb.Rec> =
        lists.flatMap { it.entries }.map(::toRec).distinctBy { Triple(it.tv, it.id, SearchText.norm(it.title) + it.year) }
}
