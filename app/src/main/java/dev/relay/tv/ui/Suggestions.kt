package dev.relay.tv.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.relay.tv.RelayApp
import dev.relay.tv.data.AppLog
import dev.relay.tv.data.ContentKinds
import dev.relay.tv.data.CuratedLists
import dev.relay.tv.data.Episode
import dev.relay.tv.data.FavItem
import dev.relay.tv.data.KidsAge
import dev.relay.tv.data.LangRank
import dev.relay.tv.data.Marks
import dev.relay.tv.data.Recommendations
import dev.relay.tv.data.SearchText
import dev.relay.tv.data.TitleRef
import dev.relay.tv.data.TitleVersions
import dev.relay.tv.data.Tmdb
import dev.relay.tv.data.UpNext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Watch next for the profile on screen: Up next, Recommended for you and "Because you watched" rows,
 * plus Kids age-band rows and clickable cast filmographies. Worked out off the screen thread from the
 * library, the profile's history and (with a key) TMDB, and kept until any of those change. With an
 * MDBList key, well reviewed titles move up a little.
 */
class Suggestions(private val app: RelayApp) {

    data class State(
        val stamp: String = "",
        val upNext: List<UpNext.Item> = emptyList(),
        val rows: Recommendations.Rows = Recommendations.Rows.EMPTY,
        val kidsByAge: Map<String, List<TitleRef>> = emptyMap(),
        val addonRails: List<dev.relay.tv.data.ExternalRail> = emptyList(),
    )

    data class PersonMatches(
        val credits: Tmdb.PersonCredits?,
        val movies: List<TitleRef>,
        val series: List<TitleRef>,
        val hasTmdbKey: Boolean,
    )

    var state by mutableStateOf(State())
        private set

    /**
     * The last rows worked out for each profile (this session's, or saved from the last). Home shows them while
     * the current ones are being worked out again (a new history entry, a library update, a start), so rows
     * never vanish and come back, pushing the rows under them down. Main thread.
     */
    private var lastGood by mutableStateOf<Map<String, State>>(emptyMap())
    private val restoreTried = HashSet<String>()
    private var providerMemo: Pair<dev.relay.tv.data.Account?, String>? = null

    /** The signed-in provider, as [WatchNextCache.providerKey]; worked out again only when the account changes. */
    @Synchronized private fun provider(): String {
        val acc = app.api.account
        providerMemo?.let { (a, k) -> if (a === acc) return k }
        return WatchNextCache.providerKey(acc?.hosts, acc?.username).also { providerMemo = acc to it }
    }

    /**
     * Where a profile's last rows are kept in memory: per provider as well as per profile, so after signing in to
     * another provider the old provider's rows (ids that mean other titles there) are never shown.
     */
    private fun slot(pid: String) = provider() + "|" + pid
    private var staleMemo: Triple<State, String, State>? = null

    /**
     * What Home shows for [stamp]: the rows for it once worked out, else this profile's last rows with what it
     * may no longer see, has watched since or said "Not interested" to taken out. Null when there are none yet.
     */
    fun shown(stamp: String): State? {
        val current = state
        if (current.stamp == stamp) return current
        val pid = app.session.profileId
        val last = lastGood[slot(pid)] ?: return null
        staleMemo?.let { (from, at, out) -> if (from === last && at == stamp) return out }
        val s = app.store.settings
        val filter = filterFor(pid, app.session.restrict(s), s.hiddenCats)
        fun keep(p: Recommendations.Pick) = filter.ok(p.title)
        val allowAddon = app.session.profile?.kids == false
        val out = last.copy(
            rows = Recommendations.Rows(
                last.rows.forYou.filter(::keep),
                last.rows.because.map { (seed, picks) -> seed to picks.filter(::keep) }.filter { it.second.isNotEmpty() },
            ),
            kidsByAge = last.kidsByAge.mapValues { (_, list) -> list.filter { filter.ok(it) } }.filterValues { it.isNotEmpty() },
            addonRails = if (!allowAddon) emptyList() else last.addonRails.mapNotNull { r ->
                val kept = r.items.filter { filter.ok(it) }
                if (kept.isEmpty()) null else r.copy(items = kept)
            },
        )
        staleMemo = Triple(last, stamp, out)
        return out
    }

    private fun cacheFile(pid: String) =
        java.io.File(java.io.File(app.filesDir, "watchnext"), pid.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json")

    /** Keeps [next] as [pid]'s last rows, in memory and on disk (removed when there are none). */
    private fun keepLastGood(pid: String, next: State) {
        lastGood = lastGood + (slot(pid) to next)
        val account = provider()
        // One writer, in order, newest wins: two quick saves no longer share one ".tmp" file, and an older save
        // can't land after a newer one and bring back stale rows on the next start.
        cacheWriter.submitLazy(cacheFile(pid)) { WatchNextCache.encode(next, account) }
    }

    private val cacheWriter = dev.relay.tv.data.LatestFileWriter { e -> AppLog.w("Suggestions", "Couldn't save Watch next rows", e) }

    /** At start: this profile's rows from last time, once the library they point into is loaded. */
    private fun restoreLastGood(pid: String, stamp: String) {
        val key = slot(pid)
        if (key in lastGood || key in restoreTried) return
        if (app.catalog.movies.isEmpty() && app.catalog.series.isEmpty()) return
        restoreTried += key
        val provider = provider()
        val generation = providerGeneration()
        val file = cacheFile(pid)
        app.appScope.launch {
            val text = withContext(Dispatchers.IO) { runCatching { file.takeIf { it.exists() }?.readText() }.getOrNull() } ?: return@launch
            // Still the same profile on the same provider, and nothing newer worked out meanwhile.
            if (generation != providerGeneration() || key in lastGood || app.session.profileId != pid || provider() != provider) return@launch
            val s = app.store.settings
            val restrictions = app.catalog.restrictions(app.session.restrict(s))
            val restored = WatchNextCache.decode(
                text, provider, stamp, ::ref,
                allowed = { t -> restrictions.allowsTitle(t.tv, t.id) },
                seriesExists = { app.catalog.seriesById.containsKey(it) },
            ) ?: return@launch
            lastGood = lastGood + (key to restored)
            AppLog.d("Suggestions", "Watch next rows from last time shown while they're worked out again")
        }
    }

    private var job: Job? = null
    private var addonJob: Job? = null

    private val episodes = EpisodeCache { provider() }
    private val episodeGate = Semaphore(2)

    internal fun providerGeneration() = episodes.token()

    fun clearProvider() {
        episodes.clear()
        job?.cancel()
        addonJob?.cancel()
        pendingBuild = null
        restoreTried.clear()
        lastGood = emptyMap()
        staleMemo = null
        state = State()
    }

    fun trimEpisodes() = episodes.trim()
    fun episodesOf(seriesId: Int) = episodes.get(seriesId)

    internal fun rememberEpisodes(ticket: Long, id: Int, list: List<Episode>) = episodes.put(ticket, id, list)

    suspend fun loadEpisodesFor(id: Int, required: String? = null, fresh: Boolean = false): List<Episode>? {
        val ticket = providerGeneration()
        fun cached() = episodes.get(id, fresh)?.takeIf { list -> required == null || list.any { it.id == required } }
        return cached() ?: try {
            withTimeoutOrNull(8_000) {
                episodeGate.withPermit {
                    if (ticket != providerGeneration()) return@withPermit null
                    cached() ?: app.api.seriesInfo(id).seasons.values.flatten().takeIf { rememberEpisodes(ticket, id, it) }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            AppLog.d("Suggestions", "Episodes for series $id not loaded: ${e.message}")
            null
        }
    }

    /** A library title as the rules see it. */
    fun ref(tv: Boolean, id: Int): TitleRef? {
        val c = app.catalog
        return if (tv) c.seriesById[id]?.let { TitleRef.of(it, c.seriesLang(it.id), c.seriesCatKindOf(it.categoryId)) }
        else c.movieById[id]?.let { TitleRef.of(it, c.movieLang(it.id), c.vodCatKindOf(it.categoryId)) }
    }

    /** What the profile may see: adult category rules, hidden categories, and Kids age rating when on a kids profile. */
    private fun allowed(
        restrict: Boolean,
        hidden: Set<String>,
    ): (TitleRef) -> Boolean {
        // The same check as browsing and playback: adult categories and, on a kids profile, the child's age.
        val r = app.catalog.restrictions(restrict)
        return { t ->
            r.allowsTitle(t.tv, t.id) &&
                (if (t.tv) "series:${t.categoryId}" else "vod:${t.categoryId}") !in hidden
        }
    }

    private fun filterFor(
        pid: String,
        restrict: Boolean,
        hidden: Set<String>,
    ): Recommendations.Filter {
        val history = app.store.history(pid)
        return Recommendations.Filter(Recommendations.seen(history, ::ref), app.store.dismissed(pid), allowed(restrict, hidden))
    }

    /**
     * Works the rows out again when [stamp] (profile, history, favourites, dismissals, library, key) has
     * changed since the last time. Cheap to call on every recomposition of Home.
     */
    fun refresh(stamp: String) {
        if (stamp == state.stamp && job?.isActive != true) return
        if (job?.isActive == true && pendingStamp == stamp) return
        val pid = app.session.profileId
        restoreLastGood(pid, stamp)
        job?.cancel()
        addonJob?.cancel()
        pendingStamp = stamp
        val generation = providerGeneration()
        val build = ProfileRowBuild(pid)
        pendingBuild = build
        job = app.appScope.launch {
            try {
                val next = withContext(Dispatchers.Default) { compute(stamp, pid) } ?: return@launch
                if (generation == providerGeneration() && build.canPublish(app.session.profileId, pendingBuild) &&
                    stamp == Companion.stamp(app, app.store.favs(pid))) {
                    val isAdult = app.session.profile?.kids == false && app.catalog.kidsGate() == null
                    val carried = if (isAdult) lastGood[slot(pid)]?.addonRails.orEmpty() else emptyList()
                    val initial = if (carried.isEmpty()) next else next.copy(addonRails = carried)
                    state = initial
                    keepLastGood(pid, initial)
                    if (isAdult) {
                        launchAddonRails(stamp, pid, generation, build)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w("Suggestions", "Couldn't work out Watch next", e)
            }
        }
    }

    private fun launchAddonRails(stamp: String, pid: String, generation: Long, build: ProfileRowBuild) {
        val s = app.store.settings
        val metas = app.store.addonMeta()
        val hasCatalogAddons = s.addonUrls.any { base ->
            val id = dev.relay.tv.data.AddonClient.addonIdentity(base)
            id !in s.disabledAddonIds && metas[id]?.let { m ->
                !m.configurationRequired && "catalog" in m.resources && m.catalogs.any { !it.requiresSearch }
            } == true
        }
        if (!hasCatalogAddons) {
            if (state.addonRails.isNotEmpty()) {
                val cleared = state.copy(addonRails = emptyList())
                state = cleared
                keepLastGood(pid, cleared)
            }
            return
        }
        val restrict = app.session.restrict(s)
        val langs = app.session.langRank(s)
        val dismissed = app.store.dismissed(pid)
        val allowTitle = allowed(restrict, s.hiddenCats)
        val c = app.catalog
        val movies = c.movies
        val series = c.series
        val imdbToTmdb = app.tmdb.cachedImdbToTmdb()
        addonJob = app.appScope.launch {
            try {
                val rails = app.addonCatalogs.loadRails(
                    addonUrls = s.addonUrls,
                    disabledAddonIds = s.disabledAddonIds,
                    addonMetas = metas,
                    movies = movies,
                    series = series,
                    movieRef = { m -> TitleRef.of(m, c.movieLang(m.id), c.vodCatKindOf(m.categoryId)) },
                    seriesRef = { sr -> TitleRef.of(sr, c.seriesLang(sr.id), c.seriesCatKindOf(sr.categoryId)) },
                    imdbToTmdb = imdbToTmdb,
                    allowed = allowTitle,
                    dismissed = dismissed,
                    langs = langs,
                )
                if (generation == providerGeneration() &&
                    build.canPublish(app.session.profileId, pendingBuild) &&
                    app.session.profile?.kids == false &&
                    stamp == Companion.stamp(app, app.store.favs(pid))
                ) {
                    val updated = state.copy(addonRails = rails)
                    state = updated
                    lastGood = lastGood + (slot(pid) to updated)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.d("Suggestions", "Add-on catalog rails skipped: ${e.message}")
            }
        }
    }

    @Volatile private var pendingStamp: String? = null
    private var pendingBuild: ProfileRowBuild? = null

    private suspend fun compute(stamp: String, pid: String): State? {
        if (app.catalog.movies.isEmpty() && app.catalog.series.isEmpty()) return State(stamp)
        val kidsAge = app.catalog.kidsGate()
        // A kids profile without a year of birth sees nothing until a parent sets it.
        if (kidsAge == KidsAge.BLOCKED) return State(stamp)
        val kidsOnly = kidsAge != null
        val kidsMaxAge = kidsAge ?: KidsAge.MAX_KID_AGE
        val s = app.store.settings
        val restrict = app.session.restrict(s)
        val langs = app.session.langRank(s)
        val history = app.store.history(pid)
        val favs = app.store.favs(pid).filter { it.kind != "live" }
        val dismissed = app.store.dismissed(pid)
        val allowedTitle = allowed(restrict, s.hiddenCats)

        // Up next: fetch episode lists for recently finished eligible series that are missing or older than 12 hours.
        val allowSeriesId: (Int) -> Boolean = { sid -> ref(true, sid)?.let(allowedTitle) ?: false }
        loadEpisodes(UpNext.seriesToLoad(history, dismissed = dismissed, allowed = allowSeriesId))
        val upNext = UpNext.build(
            history, ::episodesOf, dismissed,
            allowed = allowSeriesId,
        )

        val seeds = Recommendations.seeds(history, favs, ::ref, allowed = allowedTitle)
        val filter = filterFor(pid, restrict, s.hiddenCats)
        val key = s.tmdbKey
        val kidsPool = if (kidsOnly) kidsCandidates(allowedTitle) else emptyList()
        val baseRows = if (key.isNotBlank() && seeds.isNotEmpty()) {
            val recs = coroutineScope {
                seeds.map { seed ->
                    async {
                        val id = Tmdb.validTmdbId(seed.title.tmdbId)
                            ?: app.tmdb.lookup(key, seed.title.tv, null, seed.title.name, seed.title.year)?.id
                        val list = id?.let { app.tmdb.recommendations(key, seed.title.tv, it) }.orEmpty()
                        val safe = if (kidsOnly) list.filter { KidsAge.isTmdbRecAllowedForKids(it) } else list
                        TitleVersions.groupKey(seed.title) to safe
                    }
                }.awaitAll().toMap()
            }
            val match = matcher(recs.values.flatten())
            val fromTmdb = Recommendations.fromTmdb(seeds, recs, match, filter, langs)
            val served = fromTmdb.because.map { TitleVersions.groupKey(it.first.title) }.toSet()
            val underServed = seeds.filter { TitleVersions.groupKey(it.title) !in served }
            if (fromTmdb.forYou.size >= 6 && underServed.isEmpty()) fromTmdb
            else merge(fromTmdb, local(if (fromTmdb.forYou.size < 6) seeds else underServed, filter, langs, kidsPool))
        } else {
            local(seeds, filter, langs, kidsPool)
        }
        // Thumbs: titles the viewer said "Not for me" sink, liked and loved ones rise (see Marks.taste).
        val marks = app.store.marks(pid)
        val boost: (TitleRef) -> Double = { t ->
            val rating = if (s.ratingsKey.isBlank()) 0.0 else
                app.ratings.cache.get((if (t.tv) "s:" else "m:") + t.id)?.let { Recommendations.ratingBoost(it.critics, it.imdb) } ?: 0.0
            val thumb = marks[if (t.tv) Marks.seriesKey(t.id) else Marks.movieKey(t.id)]?.thumb ?: 0
            rating + 0.5 * Marks.taste(thumb)
        }
        val rows = Recommendations.boosted(baseRows, boost)
        val kidsByAge = if (kidsOnly) buildKidsByAge(kidsPool, langs, kidsMaxAge) else emptyMap()
        return State(stamp, upNext, rows, kidsByAge)
    }

    private fun local(
        seeds: List<Recommendations.Seed>,
        filter: Recommendations.Filter,
        langs: LangRank,
        extraPool: List<TitleRef>,
    ): Recommendations.Rows =
        Recommendations.local(seeds, (extraPool + pool(seeds)).distinctBy { it.key }, filter, langs, System.currentTimeMillis())

    /** Gather kids-eligible candidates across kids/family categories (not capped by overall top-1500). */
    private fun kidsCandidates(allow: (TitleRef) -> Boolean): List<TitleRef> {
        val c = app.catalog
        val out = ArrayList<TitleRef>(800)
        for (cat in c.vodCats) {
            if (cat.adult) continue
            val k = ContentKinds.ofTitleCategory(cat.name)
            if (k == ContentKinds.KIDS || KidsAge.categoryCues(cat.name).forChildren) {
                for (m in c.moviesByCat[cat.id].orEmpty().take(250)) {
                    val ref = TitleRef.of(m, c.movieLang(m.id), c.vodCatKindOf(m.categoryId))
                    if (allow(ref)) out += ref
                }
            }
        }
        for (cat in c.seriesCats) {
            if (cat.adult) continue
            val k = ContentKinds.ofTitleCategory(cat.name)
            if (k == ContentKinds.KIDS || KidsAge.categoryCues(cat.name).forChildren) {
                for (sr in c.seriesByCat[cat.id].orEmpty().take(250)) {
                    val ref = TitleRef.of(sr, c.seriesLang(sr.id), c.seriesCatKindOf(sr.categoryId))
                    if (allow(ref)) out += ref
                }
            }
        }
        for (m in c.moviesByAdded.take(600)) {
            val ref = TitleRef.of(m, c.movieLang(m.id), c.vodCatKindOf(m.categoryId))
            if (allow(ref)) out += ref
        }
        for (sr in c.seriesByAdded.take(400)) {
            val ref = TitleRef.of(sr, c.seriesLang(sr.id), c.seriesCatKindOf(sr.categoryId))
            if (allow(ref)) out += ref
        }
        return out.distinctBy { it.key }
    }

    private fun buildKidsByAge(
        kidsPool: List<TitleRef>,
        langs: LangRank,
        maxAge: Int,
    ): Map<String, List<TitleRef>> {
        val collapsed = TitleVersions.collapse(kidsPool, langs)
        val buckets = LinkedHashMap<String, MutableList<TitleRef>>()
        // The child's own age band first, then the younger ones.
        KidsAge.groupsFor(maxAge).forEach { buckets[it.id] = ArrayList() }
        for (t in collapsed) {
            val age = app.catalog.titleMinAge(t.tv, t.id) ?: continue
            if (age > maxAge) continue
            buckets[KidsAge.groupOf(age)?.id ?: continue]?.add(t)
        }
        val out = LinkedHashMap<String, List<TitleRef>>()
        for ((band, items) in buckets) {
            if (items.isNotEmpty()) {
                out[band] = items
                    .sortedWith(compareBy<TitleRef> { langs.rank(it.lang) }.thenByDescending { it.rating }.thenByDescending { it.added })
                    .take(Recommendations.ROW)
            }
        }
        return out
    }

    /** TMDB's rows first, topped up and sorted by seed recency/score from the library's own ranking. */
    private fun merge(a: Recommendations.Rows, b: Recommendations.Rows): Recommendations.Rows {
        val forYou = (a.forYou + b.forYou)
            .distinctBy { TitleVersions.groupKey(it.title) }
            .sortedWith(compareByDescending<Recommendations.Pick> { it.score }.thenBy { it.title.name })
            .take(Recommendations.ROW)
        val because = (a.because + b.because)
            .distinctBy { TitleVersions.groupKey(it.first.title) }
            .sortedByDescending { it.first.weight }
            .take(2)
        return Recommendations.Rows(forYou, because)
    }

    /**
     * The titles the library ranking looks at: recently added and top rated films and series, plus the
     * seeds' own categories and same-language-family titles across categories. Bounded so large libraries stay fast.
     */
    private fun pool(seeds: List<Recommendations.Seed>): List<TitleRef> {
        val c = app.catalog
        val out = ArrayList<TitleRef>(7000)
        fun m(list: List<dev.relay.tv.data.Movie>) = list.forEach { out += TitleRef.of(it, c.movieLang(it.id), c.vodCatKindOf(it.categoryId)) }
        fun s(list: List<dev.relay.tv.data.Series>) = list.forEach { out += TitleRef.of(it, c.seriesLang(it.id), c.seriesCatKindOf(it.categoryId)) }
        m(c.moviesByAdded.take(1500)); m(c.moviesByRating.take(1500))
        s(c.seriesByAdded.take(800)); s(c.seriesByRating.take(800))
        for (seed in seeds) {
            if (seed.title.tv) s(c.seriesByCat[seed.title.categoryId].orEmpty().take(400))
            else m(c.moviesByCat[seed.title.categoryId].orEmpty().take(400))
        }
        val seedLangs = seeds.mapNotNull { it.title.lang }.distinct()
        for (lang in seedLangs) {
            if (seeds.any { !it.title.tv && it.title.lang == lang }) {
                m(c.moviesByAdded.asSequence().filter { Recommendations.sameLangFamily(lang, c.movieLang(it.id)) }.take(200).toList())
                m(c.moviesByRating.asSequence().filter { Recommendations.sameLangFamily(lang, c.movieLang(it.id)) }.take(200).toList())
            }
            if (seeds.any { it.title.tv && it.title.lang == lang }) {
                s(c.seriesByAdded.asSequence().filter { Recommendations.sameLangFamily(lang, c.seriesLang(it.id)) }.take(150).toList())
                s(c.seriesByRating.asSequence().filter { Recommendations.sameLangFamily(lang, c.seriesLang(it.id)) }.take(150).toList())
            }
        }
        return out.distinctBy { it.key }
    }

    /**
     * Finds the library's copies of TMDB titles: by TMDB id and by cleaned title + year. Scans the
     * library directly with an anchor-word filter (longest word of each wanted title) so it never
     * allocates the Search index or runs O(library * recs) substring loops.
     */
    fun matcher(recs: List<Tmdb.Rec>): (Tmdb.Rec) -> List<TitleRef> {
        if (recs.isEmpty()) return { emptyList() }
        val c = app.catalog
        val byId = HashMap<String, MutableList<TitleRef>>()
        val byName = HashMap<String, MutableList<TitleRef>>()

        fun scan(tv: Boolean, kindRecs: List<Tmdb.Rec>) {
            if (kindRecs.isEmpty()) return
            val prefix = if (tv) "s" else "m"
            val wantIds = kindRecs.mapNotNull { Tmdb.validTmdbId(it.id) }.toHashSet()
            val wantNames = HashSet<String>(kindRecs.size * 2)
            val anchors = HashSet<String>(kindRecs.size * 2)
            for (r in kindRecs) {
                val clean = SearchText.norm(Tmdb.cleanTitle(r.title))
                if (clean.length < 3) continue
                wantNames += clean
                val anchor = clean.split(' ').maxByOrNull { it.length } ?: continue
                if (anchor.length >= 2) anchors += anchor
            }
            val minLen = anchors.minOfOrNull { it.length } ?: 0
            val maxLen = anchors.maxOfOrNull { it.length } ?: 0
            val buf = StringBuilder(32)
            if (tv) {
                for (item in c.series) {
                    val tmdb = Tmdb.validTmdbId(item.tmdbId)
                    if (tmdb != null && tmdb in wantIds) {
                        ref(true, item.id)?.let { byId.getOrPut("$prefix:$tmdb") { ArrayList() }.add(it) }
                        continue
                    }
                    if (!SearchText.containsAnyWord(item.name, anchors, minLen, maxLen, buf)) continue
                    val clean = SearchText.norm(Tmdb.cleanTitle(item.name))
                    if (clean in wantNames) ref(true, item.id)?.let { byName.getOrPut("$prefix:$clean") { ArrayList() }.add(it) }
                }
            } else {
                for (item in c.movies) {
                    val tmdb = Tmdb.validTmdbId(item.tmdbId)
                    if (tmdb != null && tmdb in wantIds) {
                        ref(false, item.id)?.let { byId.getOrPut("$prefix:$tmdb") { ArrayList() }.add(it) }
                        continue
                    }
                    if (!SearchText.containsAnyWord(item.name, anchors, minLen, maxLen, buf)) continue
                    val clean = SearchText.norm(Tmdb.cleanTitle(item.name))
                    if (clean in wantNames) ref(false, item.id)?.let { byName.getOrPut("$prefix:$clean") { ArrayList() }.add(it) }
                }
            }
        }
        scan(false, recs.filter { !it.tv })
        scan(true, recs.filter { it.tv })
        return { rec ->
            val k = if (rec.tv) "s" else "m"
            val idHits = byId["$k:${rec.id}"].orEmpty()
            val nameHits = byName["$k:${SearchText.norm(Tmdb.cleanTitle(rec.title))}"].orEmpty()
                .filter { t -> rec.year == null || t.year == null || t.year.take(4) == rec.year }
            when {
                nameHits.isEmpty() -> idHits
                idHits.isEmpty() -> nameHits
                else -> (idHits + nameHits).distinctBy { it.id }
            }
        }
    }

    private suspend fun loadEpisodes(series: List<Int>) = coroutineScope {
        series.map { sid -> async { loadEpisodesFor(sid, fresh = true) } }.awaitAll()
    }

    /** "More like this" for an open film or series. */
    suspend fun moreLikeThis(title: TitleRef): List<TitleRef> = withContext(Dispatchers.Default) {
        val pid = app.session.profileId ?: return@withContext emptyList()
        val profile = app.session.profile
        val kidsOnly = profile?.kids == true
        val s = app.store.settings
        val restrict = app.session.restrict(s)
        val filter = filterFor(pid, restrict, s.hiddenCats)
        val key = s.tmdbKey
        val tmdb = if (key.isBlank()) null else {
            val id = Tmdb.validTmdbId(title.tmdbId)
                ?: app.tmdb.lookup(key, title.tv, null, title.name, title.year)?.id
            val recs = id?.let { app.tmdb.recommendations(key, title.tv, it) }
            if (kidsOnly && recs != null) recs.filter { KidsAge.isTmdbRecAllowedForKids(it) } else recs
        }
        val match = matcher(tmdb.orEmpty())
        val c = app.catalog
        val candidates = if (title.tv) {
            val langPool = if (title.lang == null) emptyList()
            else c.seriesByAdded.asSequence().filter { Recommendations.sameLangFamily(title.lang, c.seriesLang(it.id)) }.take(200).mapNotNull { ref(true, it.id) }.toList() +
                c.seriesByRating.asSequence().filter { Recommendations.sameLangFamily(title.lang, c.seriesLang(it.id)) }.take(200).mapNotNull { ref(true, it.id) }.toList()
            (c.seriesByCat[title.categoryId].orEmpty().take(300).mapNotNull { ref(true, it.id) } +
                langPool +
                c.seriesByRating.take(400).mapNotNull { ref(true, it.id) }).distinctBy { it.key }
        } else {
            val langPool = if (title.lang == null) emptyList()
            else c.moviesByAdded.asSequence().filter { Recommendations.sameLangFamily(title.lang, c.movieLang(it.id)) }.take(200).mapNotNull { ref(false, it.id) }.toList() +
                c.moviesByRating.asSequence().filter { Recommendations.sameLangFamily(title.lang, c.movieLang(it.id)) }.take(200).mapNotNull { ref(false, it.id) }.toList()
            (c.moviesByCat[title.categoryId].orEmpty().take(300).mapNotNull { ref(false, it.id) } +
                langPool +
                c.moviesByRating.take(400).mapNotNull { ref(false, it.id) }).distinctBy { it.key }
        }
        val pool = if (kidsOnly) (candidates + kidsCandidates(allowed(restrict, s.hiddenCats))).distinctBy { it.key } else candidates
        Recommendations.moreLikeThis(title, tmdb, match, pool, filter, app.session.langRank(s))
    }

    /** Movies and series in the library featuring [person], using TMDB person credits or cached TMDB metadata. */
    suspend fun titlesForPerson(person: Tmdb.Person): PersonMatches = withContext(Dispatchers.Default) {
        val s = app.store.settings
        val profile = app.session.profile
        val kidsOnly = profile?.kids == true
        val restrict = app.session.restrict(s)
        val langs = app.session.langRank(s)
        val allow = allowed(restrict, s.hiddenCats)
        val hasKey = s.tmdbKey.isNotBlank()
        if (hasKey) {
            val credits = app.tmdb.personCredits(s.tmdbKey, person.id, person.name)
            if (credits != null) {
                val safe = if (kidsOnly) credits.credits.filter { KidsAge.isTmdbRecAllowedForKids(it) } else credits.credits
                val match = matcher(safe)
                val seenM = HashSet<String>()
                val seenS = HashSet<String>()
                val movies = ArrayList<TitleRef>()
                val series = ArrayList<TitleRef>()
                for (rec in safe) {
                    val hits = match(rec).filter { it.tv == rec.tv && allow(it) }
                    if (hits.isEmpty()) continue
                    val pick = TitleVersions.collapse(hits, langs).firstOrNull() ?: continue
                    val gk = TitleVersions.groupKey(pick)
                    if (rec.tv) {
                        if (seenS.add(gk)) series += pick
                    } else {
                        if (seenM.add(gk)) movies += pick
                    }
                }
                return@withContext PersonMatches(credits, movies, series, hasTmdbKey = true)
            }
        }
        // Fallback without a TMDB key: scan RAM-cached TMDB entries for cast matches.
        val c = app.catalog
        val mHits = ArrayList<TitleRef>()
        for (m in c.movies) {
            val info = app.tmdb.cached(false, m.tmdbId, m.name, m.year) ?: continue
            if (info.people.any { it.name.equals(person.name, true) }) {
                val r = TitleRef.of(m, c.movieLang(m.id), c.vodCatKindOf(m.categoryId))
                if (allow(r)) mHits += r
            }
        }
        val sHits = ArrayList<TitleRef>()
        for (sr in c.series) {
            val info = app.tmdb.cached(true, sr.tmdbId, sr.name, sr.year) ?: continue
            if (info.people.any { it.name.equals(person.name, true) }) {
                val r = TitleRef.of(sr, c.seriesLang(sr.id), c.seriesCatKindOf(sr.categoryId))
                if (allow(r)) sHits += r
            }
        }
        PersonMatches(
            credits = null,
            movies = TitleVersions.collapse(mHits, langs).sortedByDescending { it.rating },
            series = TitleVersions.collapse(sHits, langs).sortedByDescending { it.rating },
            hasTmdbKey = hasKey,
        )
    }

    /** Hides [t] (every copy) from this profile's recommendations. */
    fun notInterested(t: TitleRef) {
        val pid = app.session.profileId ?: return
        app.store.dismiss(pid, dev.relay.tv.data.Dismissals.notInterested(TitleVersions.groupKey(t)))
    }

    /** Removes a series from this profile's Up next until it is played again. */
    fun hideUpNext(seriesId: Int) {
        val pid = app.session.profileId ?: return
        app.store.dismiss(pid, dev.relay.tv.data.Dismissals.upNext(seriesId))
    }

    companion object {
        /** Everything the rows depend on, as one string. */
        fun stamp(app: RelayApp, favs: List<FavItem>): String {
            val pid = app.session.profileId.orEmpty()
            val profile = app.session.profile
            val s = app.store.settings
            val histList = app.store.history(pid)
            val hist = histList.firstOrNull()?.let { "${it.key}@${it.updated}/${it.position}" }.orEmpty()
            val disMap = app.store.dismissed(pid)
            val dis = "${disMap.size}:${disMap.values.maxOrNull() ?: 0L}"
            val marksMap = app.store.marks(pid)
            val marks = "${marksMap.size}:${marksMap.values.maxOfOrNull { it.at } ?: 0L}"
            val metas = app.store.addonMeta()
            val catalogSig = s.addonUrls.mapNotNull { base ->
                val id = dev.relay.tv.data.AddonClient.addonIdentity(base)
                if (id in s.disabledAddonIds) return@mapNotNull null
                val m = metas[id] ?: return@mapNotNull null
                if ("catalog" !in m.resources || m.catalogs.isEmpty()) null else "$id:${m.catalogs.size}:${m.lastOkAt}"
            }.joinToString(",")
            return listOf(
                pid, app.suggestions.providerGeneration(), hist, histList.size, favs.size, favs.firstOrNull()?.at ?: 0L, dis, marks,
                app.catalog.libraryVersion, app.catalog.langVersion,
                s.tmdbKey.hashCode(), app.session.restrict(s),
                profile?.kids ?: false, app.catalog.kidsGate() ?: -2,
                profile?.kidsApproved.orEmpty().sorted(),
                s.hiddenCats.hashCode(), app.session.langOrder(s).joinToString(","),
                // MDBList scores nudge the order.
                s.ratingsKey.isNotBlank(),
                catalogSig,
            ).joinToString("|")
        }
    }
}
