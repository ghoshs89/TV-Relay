package dev.relay.tv.lists

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.relay.tv.RelayApp
import dev.relay.tv.data.AppLog
import dev.relay.tv.data.CuratedLists
import dev.relay.tv.data.KidsAge
import dev.relay.tv.data.ListEntry
import dev.relay.tv.data.MatchedList
import dev.relay.tv.data.SourceList
import dev.relay.tv.data.SyncCodec
import dev.relay.tv.data.TitleRef
import dev.relay.tv.data.TitleVersions
import dev.relay.tv.data.TmdbDiskCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import java.io.File

/**
 * Lists for Movies and Series (Categories ▾ → Lists) and Home: the profile's Trakt watchlist, Trakt's
 * recommendations and the profile's Trakt lists, Trending on Trakt, MDBList lists, and TMDB's trending,
 * top rated and kids picks. Each is matched to what the provider has, for the current profile (its age,
 * hidden categories and adult rules), off the screen thread. Answers are kept on disk for 12 hours.
 */
class CuratedListsService(private val app: RelayApp) {

    data class State(val stamp: String = "", val lists: List<MatchedList> = emptyList()) {
        fun byKey(key: String): MatchedList? = lists.firstOrNull { it.key == key }
    }

    var state by mutableStateOf(State())
        private set

    private val disk = TmdbDiskCache(File(app.cacheDir, "lists"), ttlMs = 12 * 3_600_000L, maxFiles = 100)
    private var job: Job? = null
    @Volatile private var pending: String? = null

    /** Everything the lists depend on, as one string. */
    fun stamp(): String {
        val pid = app.session.profileId.orEmpty()
        val s = app.store.settings
        val t = app.trakt
        return listOf(
            pid, t.version, t.linked(pid), t.configured, s.tmdbKey.isNotBlank(), s.ratingsKey.hashCode(),
            app.catalog.libraryVersion, app.catalog.langVersion, app.session.restrict(s), app.catalog.kidsGate() ?: -2,
            s.hiddenCats.hashCode(), app.session.langOrder(s).joinToString(","),
        ).joinToString("|")
    }

    /** Works the lists out again when [stamp] changed. Cheap to call on every recomposition. */
    fun refresh(stamp: String = stamp()) {
        if (stamp == state.stamp && job?.isActive != true) return
        if (job?.isActive == true && pending == stamp) return
        job?.cancel()
        pending = stamp
        job = app.appScope.launch {
            try {
                val next = withContext(Dispatchers.Default) { compute(stamp) } ?: return@launch
                state = next
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w("Lists", "Couldn't work out the lists", e)
            }
        }
    }

    /** Forgets what was read, so the next refresh asks the services again. */
    fun reload() {
        app.appScope.launch(Dispatchers.IO) {
            disk.clear()
            withContext(Dispatchers.Main) {
                state = State()
                refresh()
            }
        }
    }

    private suspend fun compute(stamp: String): State? {
        val pid = app.session.profileId ?: return null
        val c = app.catalog
        if (c.movies.isEmpty() && c.series.isEmpty()) return State(stamp)
        if (c.kidsGate() == KidsAge.BLOCKED) return State(stamp)
        val sources = gather(pid)
        if (sources.isEmpty()) return State(stamp)
        val s = app.store.settings
        val r = c.restrictions(app.session.restrict(s))
        val hidden = s.hiddenCats
        val langs = app.session.langRank(s)
        val allowed: (TitleRef) -> Boolean = { t ->
            r.allowsTitle(t.tv, t.id) && (if (t.tv) "series:${t.categoryId}" else "vod:${t.categoryId}") !in hidden
        }
        val match = app.suggestions.matcher(CuratedLists.allRecs(sources))
        var learned = false
        val lists = CuratedLists.match(
            sources, match,
            pick = { hits -> hits.filter(allowed).takeIf { it.isNotEmpty() }?.let { TitleVersions.collapse(it, langs).first() } },
            onMatch = { e, t -> if (learn(e, t)) learned = true },
        )
        if (learned) withContext(Dispatchers.Main) { c.commitMetaUpdates() }
        AppLog.d("Lists", "${lists.size} of ${sources.size} lists have titles your provider has")
        return State(stamp, lists)
    }

    /**
     * Trakt's certification, genres and language for a title that has none learned yet; TMDB's, when it
     * comes, takes over. True when something was recorded.
     */
    private fun learn(e: ListEntry, t: TitleRef): Boolean {
        if (e.certification == null && e.genres.isEmpty() && e.language == null) return false
        val key = (if (t.tv) "s:" else "m:") + t.id
        if (app.catalog.learnedMetaOf(key) != null) return false
        app.catalog.learnTitleMeta(key, e.language, cert = e.certification, genres = e.genres, deferNotify = true)
        return true
    }

    private suspend fun gather(pid: String): List<SourceList> = coroutineScope {
        val t = app.trakt
        val s = app.store.settings
        val parts = ArrayList<Deferred<List<SourceList>>>()
        if (t.linked(pid)) {
            parts += async { one(CuratedLists.TRAKT_WATCHLIST, "Your Trakt watchlist", CuratedLists.fromTrakt(t.watchlist(pid))) }
            parts += async {
                one(CuratedLists.TRAKT_RECS, "Recommended by Trakt", CuratedLists.fromTrakt(t.recommendations(pid, false) + t.recommendations(pid, true)))
            }
            parts += async { t.lists(pid).map { (l, items) -> SourceList("trakt:list:${l.id}", "Trakt list: ${l.name}", CuratedLists.fromTrakt(items)) } }
        }
        if (t.configured) {
            parts += async { one(CuratedLists.TRAKT_TRENDING, "Trending on Trakt", CuratedLists.fromTrakt(t.trending(false) + t.trending(true))) }
        }
        if (s.ratingsKey.isNotBlank()) parts += async { mdbLists(s.ratingsKey) }
        if (s.tmdbKey.isNotBlank()) parts += async { tmdbLists(s.tmdbKey) }
        parts.awaitAll().flatten().filter { it.entries.isNotEmpty() }
    }

    private fun one(key: String, name: String, entries: List<ListEntry>) = listOf(SourceList(key, name, entries))

    private val listsSer = ListSerializer(SourceList.serializer())

    /** The viewer's MDBList lists (own and imported), at most five, using the shared daily request budget. */
    private suspend fun mdbLists(key: String): List<SourceList> {
        val diskKey = "mdb:" + SyncCodec.sha(key).take(12)
        disk.read(diskKey, listsSer)?.let { return it }
        val own = app.ratings.userLists(key, external = false)
        val imported = app.ratings.userLists(key, external = true)
        if (own == null && imported == null) return emptyList()
        val infos = (own.orEmpty() + imported.orEmpty()).filter { it.count != 0 }.distinctBy { it.external to it.id }.take(5)
        val lists = infos.mapNotNull { i ->
            app.ratings.listItems(key, i)?.let { SourceList("mdb:${if (i.external) "x" else ""}${i.id}", "MDBList: ${i.name}", it) }
        }
        if (lists.size == infos.size) disk.write(diskKey, lists, listsSer)
        return lists
    }

    /** TMDB's trending this week, top rated, and kids and family picks (two pages each of films and series). */
    private suspend fun tmdbLists(key: String): List<SourceList> = coroutineScope {
        disk.read("tmdb:lists", listsSer)?.let { return@coroutineScope it }
        val tmdb = app.tmdb
        suspend fun pages(path: String, tv: Boolean, params: Map<String, String> = emptyMap(), n: Int = 2) =
            (1..n).map { p -> async { tmdb.browse(key, path, tv, params, p) } }.awaitAll()
        val kidsMovies = mapOf(
            "with_genres" to "10751", "certification_country" to "US", "certification.lte" to "PG",
            "sort_by" to "popularity.desc", "vote_count.gte" to "50",
        )
        val kidsTv = mapOf("with_genres" to "10762", "sort_by" to "popularity.desc", "vote_count.gte" to "20")
        val trending = pages("trending/movie/week", false, n = 1) + pages("trending/tv/week", true, n = 1)
        val top = pages("movie/top_rated", false) + pages("tv/top_rated", true)
        val kids = pages("discover/movie", false, kidsMovies) + pages("discover/tv", true, kidsTv)
        val all = trending + top + kids
        if (all.all { it == null }) return@coroutineScope emptyList()
        fun list(k: String, name: String, answers: List<List<dev.relay.tv.data.Tmdb.Rec>?>) =
            SourceList(k, name, CuratedLists.fromTmdb(answers.filterNotNull().flatten()))
        val lists = listOf(
            list("tmdb:trending", "Trending this week (TMDB)", trending),
            list("tmdb:top", "Top rated (TMDB)", top),
            list("tmdb:kids", "Kids and family (TMDB)", kids),
        )
        if (all.none { it == null }) disk.write("tmdb:lists", lists, listsSer)
        lists
    }
}
