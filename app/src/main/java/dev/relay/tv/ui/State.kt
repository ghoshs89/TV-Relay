package dev.relay.tv.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.toRoute
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import dev.relay.tv.data.Movie
import dev.relay.tv.data.Profile
import dev.relay.tv.data.ProfileSwitchLock
import dev.relay.tv.data.Store
import dev.relay.tv.data.Series
import dev.relay.tv.data.Settings
import dev.relay.tv.data.TitleSort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

class Session {
    var profile by mutableStateOf<Profile?>(null)
    var autoPickDone = false

    // Once per app start.
    var expiryChecked = false
    var autoStartDone = false
    var setupOffered = false
    var crashChecked = false
    val profileId: String get() = profile?.id ?: "default"
    fun profileSwitchLock(store: Store): ProfileSwitchLock? {
        val selectedId = profile?.id ?: store.lastProfileId
        val selected = store.profiles.firstOrNull { it.id == selectedId }
        return ProfileSwitchLock.forProfile(selected, store.parentPin)
    }

    fun restrict(settings: Settings): Boolean = profile?.kids == true || settings.hideAdult

    /** This profile's language order, or the household default. */
    fun langOrder(settings: Settings): List<String> = profile?.langOrder ?: settings.langOrder

    /** Languages with their own Home rows ("New in Hindi"...). */
    fun langFeatured(settings: Settings): List<String> = profile?.langFeatured ?: settings.langFeatured

    fun langRank(settings: Settings): dev.relay.tv.data.LangRank = dev.relay.tv.data.LangRank(langOrder(settings))
}

internal data class BrowseGridKey(
    val destination: Int,
    val category: String,
    val language: String?,
    val genre: String?,
    val dubbed: Boolean,
    val ageBand: Pair<Int, Int>?,
    val sort: TitleSort,
)

internal data class BrowseStateSnapshot(
    val tab: Int,
    val liveCat: String,
    val liveGrid: Boolean,
    val liveCountry: String?,
    val liveKind: String?,
    val liveFilters: Set<String>,
    val guideChannelId: Int?,
    val guideTimeOrigin: Long?,
    val guideAnchorMinutes: Float,
    val movieCat: String,
    val movieSeeAll: Boolean,
    val movieSeeAllTitle: String,
    val movieLangFilter: String?,
    val movieKindFilter: String?,
    val movieDubbedFilter: Boolean,
    val movieSort: TitleSort,
    val movieAgeBand: Pair<Int, Int>?,
    val movieSeeAllFocusKey: String?,
    val seriesCat: String,
    val seriesSeeAll: Boolean,
    val seriesSeeAllTitle: String,
    val seriesLangFilter: String?,
    val seriesKindFilter: String?,
    val seriesDubbedFilter: Boolean,
    val seriesSort: TitleSort,
    val seriesAgeBand: Pair<Int, Int>?,
    val seriesSeeAllFocusKey: String?,
    val tabFocusKeys: Map<Int, String>,
)

/** Browsing state for the active profile. */
class UiState {
    var tab by mutableIntStateOf(0)
    /** TV: focus has been put into Home's content once (start-up opens there, not on the sidebar). */
    var startFocusDone = false
    var liveCat by mutableStateOf(ALL)
    var movieCat by mutableStateOf(RECENT)
    var seriesCat by mutableStateOf(RECENT)
    var query by mutableStateOf("")

    // Live TV browsing
    var liveRestored = false
    var liveCountry by mutableStateOf<String?>(null)
    var liveFilters by mutableStateOf(emptySet<String>())
    var liveKind by mutableStateOf<String?>(null)
    var liveFind by mutableStateOf("")
    var liveGrid by mutableStateOf(false)

    // Movies and Series quick filters
    var movieLangFilter by mutableStateOf<String?>(null)
    var movieKindFilter by mutableStateOf<String?>(null)
    var movieDubbedFilter by mutableStateOf(false)
    var movieSort by mutableStateOf(dev.relay.tv.data.TitleSort.DEFAULT)
    var seriesLangFilter by mutableStateOf<String?>(null)
    var seriesKindFilter by mutableStateOf<String?>(null)
    var seriesDubbedFilter by mutableStateOf(false)
    var seriesSort by mutableStateOf(dev.relay.tv.data.TitleSort.DEFAULT)

    val liveCatList = LazyListState()
    val liveChList = LazyListState()
    val guideList = LazyListState()
    var guideAgendaList by mutableStateOf(LazyListState())
    var guideChannelId by mutableStateOf<Int?>(null)
    var guideTimeOrigin: Long? = null
    val guideAnchorMinutes = androidx.compose.runtime.mutableFloatStateOf(0f)

    /** The last Live TV list that was built; shown again at once when the tab is reopened. */
    var liveResult by mutableStateOf<dev.relay.tv.data.LiveResult?>(null)

    /** Recently built Movies and Series lists, so going back to a category is instant. */
    val movieLists = dev.relay.tv.data.TitleListCache<dev.relay.tv.data.Movie>()
    val seriesLists = dev.relay.tv.data.TitleListCache<dev.relay.tv.data.Series>()
    val movieCatList = LazyListState()

    // Movies and Series pages: rows first; "See all" (or Browse ▾) opens one list as a grid.
    var movieSeeAll by mutableStateOf(false)
    var seriesSeeAll by mutableStateOf(false)
    var movieSeeAllTitle by mutableStateOf("")
    /** Kids profiles: the age group a "See all" was opened from (from, to), or null. */
    var movieAgeBand by mutableStateOf<Pair<Int, Int>?>(null)
    var seriesAgeBand by mutableStateOf<Pair<Int, Int>?>(null)
    var seriesSeeAllTitle by mutableStateOf("")
    val movieRows = LazyListState()
    val seriesRows = LazyListState()
    /** The rows last worked out for each page, with what they were worked out from. Main thread only. */
    val browseHeads = HashMap<String, Pair<Any, List<Pair<dev.relay.tv.data.BrowseRow, List<Any?>>>>>()
    val seriesCatList = LazyListState()
    private val browseGrids = androidx.collection.LruCache<BrowseGridKey, LazyGridState>(32)
    private val browseRails = androidx.collection.LruCache<String, LazyListState>(96)

    internal fun gridState(key: BrowseGridKey): LazyGridState =
        browseGrids[key] ?: LazyGridState().also { browseGrids.put(key, it) }

    fun railState(key: String): LazyListState =
        browseRails[key] ?: LazyListState().also { browseRails.put(key, it) }

    var featuredKey: String? = null
    val homeList = LazyListState()
    val searchList = LazyListState()

    /** "New in <language>" rows on Home: what each was built from, and the row. Main thread only. */
    val homeLangRows = HashMap<String, Pair<List<Any>, List<HomeTitle>>>()
    /** Home's Recently added and Top rated rows, worked out off the screen thread (see rememberLibraryRow). */
    val homeLibraryRows = HashMap<String, Pair<List<Any?>, List<Any?>>>()

    val focus = FocusMemory()
    private val tabFocusMap = HashMap<Int, FocusMemory>()
    val movieSeeAllFocus = FocusMemory()
    val seriesSeeAllFocus = FocusMemory()

    fun tabFocus(tab: Int): FocusMemory = tabFocusMap.getOrPut(tab) { FocusMemory() }

    fun activeFocus(): FocusMemory = when {
        tab == Tabs.MOVIES && movieSeeAll -> movieSeeAllFocus
        tab == Tabs.SERIES && seriesSeeAll -> seriesSeeAllFocus
        else -> tabFocus(tab)
    }

    internal fun toBrowseSnapshot(): BrowseStateSnapshot = BrowseStateSnapshot(
        tab = tab,
        liveCat = liveCat,
        liveGrid = liveGrid,
        liveCountry = liveCountry,
        liveKind = liveKind,
        liveFilters = liveFilters,
        guideChannelId = guideChannelId,
        guideTimeOrigin = guideTimeOrigin,
        guideAnchorMinutes = guideAnchorMinutes.floatValue,
        movieCat = movieCat,
        movieSeeAll = movieSeeAll,
        movieSeeAllTitle = movieSeeAllTitle,
        movieLangFilter = movieLangFilter,
        movieKindFilter = movieKindFilter,
        movieDubbedFilter = movieDubbedFilter,
        movieSort = movieSort,
        movieAgeBand = movieAgeBand,
        movieSeeAllFocusKey = movieSeeAllFocus.lastKey,
        seriesCat = seriesCat,
        seriesSeeAll = seriesSeeAll,
        seriesSeeAllTitle = seriesSeeAllTitle,
        seriesLangFilter = seriesLangFilter,
        seriesKindFilter = seriesKindFilter,
        seriesDubbedFilter = seriesDubbedFilter,
        seriesSort = seriesSort,
        seriesAgeBand = seriesAgeBand,
        seriesSeeAllFocusKey = seriesSeeAllFocus.lastKey,
        tabFocusKeys = (Tabs.HOME..Tabs.DOWNLOADS).mapNotNull { dest ->
            tabFocusMap[dest]?.lastKey?.let { dest to it }
        }.toMap(),
    )

    internal fun applyBrowseSnapshot(snapshot: BrowseStateSnapshot) {
        tab = snapshot.tab.takeIf { it in Tabs.HOME..Tabs.DOWNLOADS } ?: Tabs.HOME
        liveCat = snapshot.liveCat
        liveGrid = snapshot.liveGrid
        liveCountry = snapshot.liveCountry
        liveKind = snapshot.liveKind
        liveFilters = snapshot.liveFilters
        guideChannelId = snapshot.guideChannelId
        guideTimeOrigin = snapshot.guideTimeOrigin
        guideAnchorMinutes.floatValue = snapshot.guideAnchorMinutes
        movieCat = snapshot.movieCat
        movieSeeAll = snapshot.movieSeeAll
        movieSeeAllTitle = snapshot.movieSeeAllTitle
        movieLangFilter = snapshot.movieLangFilter
        movieKindFilter = snapshot.movieKindFilter
        movieDubbedFilter = snapshot.movieDubbedFilter
        movieSort = snapshot.movieSort
        movieAgeBand = snapshot.movieAgeBand
        movieSeeAllFocus.lastKey = snapshot.movieSeeAllFocusKey
        seriesCat = snapshot.seriesCat
        seriesSeeAll = snapshot.seriesSeeAll
        seriesSeeAllTitle = snapshot.seriesSeeAllTitle
        seriesLangFilter = snapshot.seriesLangFilter
        seriesKindFilter = snapshot.seriesKindFilter
        seriesDubbedFilter = snapshot.seriesDubbedFilter
        seriesSort = snapshot.seriesSort
        seriesAgeBand = snapshot.seriesAgeBand
        seriesSeeAllFocus.lastKey = snapshot.seriesSeeAllFocusKey
        // Never leave private search terms behind on shared TVs across process death.
        query = ""
        liveFind = ""
        for (destination in Tabs.HOME..Tabs.DOWNLOADS) {
            tabFocus(destination).lastKey = snapshot.tabFocusKeys[destination]
        }
    }

    internal fun saveBrowseState(): android.os.Bundle = android.os.Bundle().apply {
        val snap = toBrowseSnapshot()
        putInt("tab", snap.tab)
        putString("liveCategory", snap.liveCat)
        putBoolean("guide", snap.liveGrid)
        snap.liveCountry?.let { putString("liveCountry", it) }
        snap.liveKind?.let { putString("liveKind", it) }
        if (snap.liveFilters.isNotEmpty()) putStringArrayList("liveFilters", ArrayList(snap.liveFilters))
        snap.guideChannelId?.let { putInt("guideChannel", it) }
        snap.guideTimeOrigin?.let { putLong("guideOrigin", it) }
        putFloat("guideOffset", snap.guideAnchorMinutes)
        putString("movieCategory", snap.movieCat)
        putBoolean("movieSeeAll", snap.movieSeeAll)
        putString("movieSeeAllTitle", snap.movieSeeAllTitle)
        snap.movieLangFilter?.let { putString("movieLangFilter", it) }
        snap.movieKindFilter?.let { putString("movieKindFilter", it) }
        putBoolean("movieDubbedFilter", snap.movieDubbedFilter)
        putString("movieSort", snap.movieSort.name)
        snap.movieAgeBand?.let { putIntArray("movieAgeBand", intArrayOf(it.first, it.second)) }
        snap.movieSeeAllFocusKey?.let { putString("focus:movieSeeAll", it) }
        putString("seriesCategory", snap.seriesCat)
        putBoolean("seriesSeeAll", snap.seriesSeeAll)
        putString("seriesSeeAllTitle", snap.seriesSeeAllTitle)
        snap.seriesLangFilter?.let { putString("seriesLangFilter", it) }
        snap.seriesKindFilter?.let { putString("seriesKindFilter", it) }
        putBoolean("seriesDubbedFilter", snap.seriesDubbedFilter)
        putString("seriesSort", snap.seriesSort.name)
        snap.seriesAgeBand?.let { putIntArray("seriesAgeBand", intArrayOf(it.first, it.second)) }
        snap.seriesSeeAllFocusKey?.let { putString("focus:seriesSeeAll", it) }
        for ((name, list) in savedLists()) {
            putIntArray(name, intArrayOf(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset))
        }
        for ((destination, key) in snap.tabFocusKeys) {
            putString("focus:$destination", key)
        }
    }

    internal fun restoreBrowseState(state: android.os.Bundle) {
        val focusKeys = (Tabs.HOME..Tabs.DOWNLOADS).mapNotNull { destination ->
            state.getString("focus:$destination")?.let { destination to it }
        }.toMap()
        applyBrowseSnapshot(
            BrowseStateSnapshot(
                tab = state.getInt("tab").takeIf { it in Tabs.HOME..Tabs.DOWNLOADS } ?: Tabs.HOME,
                liveCat = state.getString("liveCategory") ?: ALL,
                liveGrid = state.getBoolean("guide"),
                liveCountry = state.getString("liveCountry"),
                liveKind = state.getString("liveKind"),
                liveFilters = state.getStringArrayList("liveFilters")?.toSet().orEmpty(),
                guideChannelId = state.getInt("guideChannel").takeIf { state.containsKey("guideChannel") },
                guideTimeOrigin = state.getLong("guideOrigin").takeIf { state.containsKey("guideOrigin") },
                guideAnchorMinutes = state.getFloat("guideOffset"),
                movieCat = state.getString("movieCategory") ?: RECENT,
                movieSeeAll = state.getBoolean("movieSeeAll"),
                movieSeeAllTitle = state.getString("movieSeeAllTitle") ?: "",
                movieLangFilter = state.getString("movieLangFilter"),
                movieKindFilter = state.getString("movieKindFilter"),
                movieDubbedFilter = state.getBoolean("movieDubbedFilter"),
                movieSort = state.getString("movieSort")?.let { runCatching { TitleSort.valueOf(it) }.getOrNull() } ?: TitleSort.DEFAULT,
                movieAgeBand = state.getIntArray("movieAgeBand")?.takeIf { it.size == 2 }?.let { it[0] to it[1] },
                movieSeeAllFocusKey = state.getString("focus:movieSeeAll"),
                seriesCat = state.getString("seriesCategory") ?: RECENT,
                seriesSeeAll = state.getBoolean("seriesSeeAll"),
                seriesSeeAllTitle = state.getString("seriesSeeAllTitle") ?: "",
                seriesLangFilter = state.getString("seriesLangFilter"),
                seriesKindFilter = state.getString("seriesKindFilter"),
                seriesDubbedFilter = state.getBoolean("seriesDubbedFilter"),
                seriesSort = state.getString("seriesSort")?.let { runCatching { TitleSort.valueOf(it) }.getOrNull() } ?: TitleSort.DEFAULT,
                seriesAgeBand = state.getIntArray("seriesAgeBand")?.takeIf { it.size == 2 }?.let { it[0] to it[1] },
                seriesSeeAllFocusKey = state.getString("focus:seriesSeeAll"),
                tabFocusKeys = focusKeys,
            ),
        )
        // The fresh UI state has no measured items yet. Apply a saved offset on its first layout.
        for ((name, list) in savedLists()) {
            state.getIntArray(name)?.takeIf { it.size == 2 && it[0] >= 0 && it[1] >= 0 }?.let {
                list.requestScrollToItem(it[0], it[1])
            }
        }
    }

    private fun savedLists(): Map<String, LazyListState> = mapOf(
        "homeList" to homeList,
        "liveList" to liveChList,
        "guideList" to guideList,
        "agendaList" to guideAgendaList,
        "moviesList" to movieRows,
        "seriesList" to seriesRows,
    )

    companion object {
        const val ALL = "__all"
        const val FAV = "__fav"
        const val RECENT = "__recent"
        const val TOP = "__top"
        const val HISTORY = "__history"
        /** Kids profiles: titles watched before and favourites ("Watch again"). */
        const val AGAIN = "__again"
    }
}

/**
 * Where focus was on one screen. Each screen in the navigation stack has its own, so a detail
 * page's buttons can't overwrite the position Home returns to.
 */
internal object NavigationInput {
    var version by mutableIntStateOf(0)
        private set

    private val pending = mutableSetOf<Job>()

    suspend fun whileCurrent(input: Int, block: suspend () -> Unit) {
        if (input != version) return
        try {
            coroutineScope {
                val job = checkNotNull(coroutineContext[Job])
                pending += job
                try { block() } finally { pending -= job }
            }
        } catch (e: CancellationException) {
            // A direction key abandons this reveal. A disposed screen must still stop collecting.
            if (!currentCoroutineContext().isActive) throw e
        }
    }

    fun onKeyDown() {
        version++
        pending.toList().forEach { it.cancel() }
    }
}

class FocusMemory {
    var lastKey: String? = null
    var fallbackPrefix: String? = null
    var restoreTick by mutableIntStateOf(0)
    internal var restoreKey: String? = null
        private set
    private val targetRows = mutableMapOf<String, Any>()
    internal var restoreRows: List<Any> = emptyList()
        private set
    internal var prepareRestore: (suspend (String) -> Unit)? = null
    internal fun scheduleRestoreNearestRow(row: String, rows: List<String>, includeCurrent: Boolean = false) {
        val index = rows.indexOf(row)
        scheduleRestore(null, null)
        restoreRows = if (index < 0) rows else rows.drop(if (includeCurrent) index else index + 1) + rows.take(index).asReversed()
    }

    internal fun restoreNearestRow(): Boolean = restoreRows.any { row ->
        focusFirstMatching { targetRows[it] == row }
    }

    internal var onRestoreMissing: (() -> Unit)? = null
    internal fun scheduleRestore(key: String? = lastKey, fallback: String? = fallbackPrefix) {
        restoreRows = emptyList()
        restoreKey = key
        fallbackPrefix = fallback
        restoreTick++
    }
    internal var activeRestoreTick by mutableIntStateOf(0)
    private var handledTick = 0
    private var departureKey: String? = null

    internal fun rememberDeparture(key: String) {
        if (hasTarget(key)) departureKey = key
    }

    internal fun restoreDeparture() {
        val key = departureKey
        departureKey = null
        scheduleRestore(key ?: lastKey)
    }

    internal fun clearDeparture() {
        departureKey = null
    }
    private var focusedKey: String? by mutableStateOf(null)
    internal val revealCard = mutableMapOf<String, suspend () -> Unit>()
    internal var movingCard by mutableStateOf<String?>(null)
    internal suspend fun revealRemembered(key: String, input: Int) {
        NavigationInput.whileCurrent(input) {
            if (key == lastKey && activeRestoreTick == 0) revealCard[key]?.invoke()
        }
    }
    internal val currentFocusKey: String? get() = focusedKey
    internal var lastRow: Any? = null
        private set

    internal fun onFocusChanged(key: String, focused: Boolean) {
        if (focused) {
            focusedKey = key
            lastKey = key
            lastRow = targetRows[key]
        } else if (focusedKey == key) {
            focusedKey = null
        }
    }

    private fun request(key: String, requester: FocusRequester): Boolean {
        // A card scrolled out of sight (its list's position wasn't kept) would take focus where nobody sees it.
        if (visibility[key]?.invoke() == false) return false
        runCatching { requester.requestFocus() }
        return focusedKey == key
    }

    /** The focused control was pushed out of sight (rows added above it while it kept focus). */
    internal fun focusedOffScreen(): Boolean = focusedKey?.let {
        it != movingCard && visibility[it]?.invoke() == false
    } ?: false

    /** For the log: the focused key, whether it is on screen, and how many controls are registered. */
    fun describe(): String {
        val k = focusedKey ?: return "nothing (last ${lastKey ?: "none"}, ${requesters.size} controls)"
        val seen = visibility[k]?.invoke()
        return "$k (${if (seen == false) "off screen" else "on screen"}, ${requesters.size} controls)"
    }

    // Whether each registered item is mostly on screen right now (set by Focusable from its layout).
    private val visibility = HashMap<String, () -> Boolean>()

    // Items on screen that have a key, by key, in composition order. Main thread only.
    private val requesters = LinkedHashMap<String, FocusRequester>()
    internal val hasFocus: Boolean get() = focusedKey != null

    internal var registrationVersion by mutableIntStateOf(0)
        private set

    internal fun hasTarget(key: String): Boolean = requesters.containsKey(key)

    internal fun hasRegisteredTarget(key: String): Boolean {
        registrationVersion
        return hasTarget(key)
    }

    internal fun hasAnyTarget(): Boolean = requesters.isNotEmpty()

    fun register(key: String, requester: FocusRequester, row: Any? = null, visible: (() -> Boolean)? = null) {
        requesters[key] = requester
        if (visible != null) visibility[key] = visible else visibility.remove(key)
        if (row != null) targetRows[key] = row else targetRows.remove(key)
        registrationVersion++
    }

    fun unregister(key: String, requester: FocusRequester) {
        if (requesters[key] === requester) {
            requesters.remove(key)
            targetRows.remove(key)
            visibility.remove(key)
            if (focusedKey == key) focusedKey = null
            registrationVersion++
        }
    }

    /** Claims a pending restore once so remounting [FocusRestorer] (e.g. on tab switch) won't re-run it. */
    fun consumeRestore(): Boolean {
        val t = restoreTick
        if (t == 0 || t == handledTick) return false
        handledTick = t
        return true
    }

    /** Asks the remembered item to take focus. False when it isn't on screen (yet). */
    fun restore(target: String? = lastKey): Boolean {
        val key = target ?: return false
        val requester = requesters[key] ?: return false
        if (request(key, requester)) {
            restoreKey = null
            fallbackPrefix = null
            return true
        }
        return false
    }

    /** Focuses the first registered item whose key matches [predicate]. */
    fun focusFirstMatching(predicate: (String) -> Boolean): Boolean {
        for ((key, requester) in requesters) {
            if (predicate(key) && request(key, requester)) {
                restoreKey = null
                fallbackPrefix = null
                return true
            }
        }
        return false
    }

    /** Focuses the first registered item matching [fallbackPrefix] (e.g. a row after leaving "See all"). */
    fun restoreFallbackPrefix(): Boolean {
        val prefix = fallbackPrefix ?: return false
        return focusFirstMatching { it.startsWith(prefix) }
    }

    /** Focuses the remembered item, matching fallback prefix, or the first registered content item in composition order. */
    fun restoreOrFirst(): Boolean {
        if (restore()) return true
        if (restoreFallbackPrefix()) return true
        return focusFirstMatching { true }
    }
}

/**
 * Screens in the back stack. Serializable and small (ids, not objects), so Navigation Compose can save the
 * stack and rebuild it after Android ends the process; details look their title up in the catalog again.
 */
@kotlinx.serialization.Serializable
sealed interface Route {
    @kotlinx.serialization.Serializable data object Login : Route
    @kotlinx.serialization.Serializable data object Profiles : Route
    @kotlinx.serialization.Serializable data object Home : Route
    @kotlinx.serialization.Serializable
    data class MovieDetail(val id: Int) : Route {
        constructor(movie: Movie) : this(movie.id)
    }
    @kotlinx.serialization.Serializable
    data class SeriesDetail(val id: Int) : Route {
        constructor(series: Series) : this(series.id)
    }
    @kotlinx.serialization.Serializable
    data class PersonDetail(
        val name: String,
        val character: String? = null,
        val photo: String? = null,
        val personId: String? = null,
    ) : Route {
        constructor(person: dev.relay.tv.data.Tmdb.Person) : this(person.name, person.character, person.photo, person.id)
        val person: dev.relay.tv.data.Tmdb.Person get() = dev.relay.tv.data.Tmdb.Person(name, character, photo, personId)
    }
    @kotlinx.serialization.Serializable data object Setup : Route

    /** Screens that need a chosen profile. */
    val needsProfile: Boolean get() = this != Login && this != Profiles
}

/** Focus memory for one back stack entry; kept while the entry is on the stack and across process death. */
class EntryFocus(handle: androidx.lifecycle.SavedStateHandle) : androidx.lifecycle.ViewModel() {
    val memory = FocusMemory().also { it.lastKey = handle.get<String>("focus") }

    init {
        handle.setSavedStateProvider("focus-state") { androidx.core.os.bundleOf("k" to memory.lastKey) }
        handle.get<android.os.Bundle>("focus-state")?.getString("k")?.let { memory.lastKey = it }
    }
}

/**
 * The app's navigation, on Navigation Compose. Screens call [push], [pop] and [reset]; [stack] mirrors the
 * controller's back stack. Only the top screen is composed: Home is unmounted under detail pages and its
 * scroll and focus come back from [UiState] and its focus memory.
 */
class Nav(val start: Route) {
    internal var controller: androidx.navigation.NavHostController? = null
    var stack: List<Route> by mutableStateOf(listOf(start))
        internal set
    var profileSwitchApproval by mutableStateOf<ProfileSwitchLock?>(null)
        private set

    fun openProfilePicker(approval: ProfileSwitchLock?) {
        reset(Route.Profiles)
        profileSwitchApproval = approval
    }

    fun cancelProfileSwitch() {
        profileSwitchApproval = null
    }

    /** Focus memory of the screen on top; Home uses [home] so it survives profile changes. */
    fun topMemory(home: FocusMemory): FocusMemory {
        val entry = controller?.currentBackStackEntry
        return if (stack.lastOrNull() == Route.Home || entry == null) home else entryMemory(entry)
    }

    internal fun entryMemory(entry: androidx.navigation.NavBackStackEntry): FocusMemory =
        androidx.lifecycle.ViewModelProvider(entry)[EntryFocus::class.java].memory

    fun push(r: Route) {
        dev.relay.tv.data.AppLog.d("Nav", "Open ${r::class.simpleName}")
        controller?.navigate(r) { launchSingleTop = r == Route.Setup || r == Route.Login }
    }

    /** Closes the top screen and asks the one underneath to put focus back where it was. */
    fun pop(home: FocusMemory, activeHome: FocusMemory = home) {
        val c = controller ?: return
        if (stack.size > 1 && c.popBackStack()) {
            val entry = c.currentBackStackEntry
            if (stack.getOrNull(stack.lastIndex - 1) == Route.Home || entry == null) activeHome.restoreDeparture()
            else entryMemory(entry).restoreDeparture()
        }
    }

    fun reset(r: Route) {
        profileSwitchApproval = null
        val c = controller
        if (c == null) {
            stack = listOf(r)
            return
        }
        c.navigate(r) {
            popUpTo(c.graph.id) { inclusive = true }
            launchSingleTop = true
        }
    }

    companion object {
        /** The route an entry shows, or null for the graph itself. */
        fun routeOf(entry: androidx.navigation.NavBackStackEntry): Route? {
            val d = entry.destination
            return when {
                d.hasRoute(Route.Login::class) -> Route.Login
                d.hasRoute(Route.Profiles::class) -> Route.Profiles
                d.hasRoute(Route.Home::class) -> Route.Home
                d.hasRoute(Route.Setup::class) -> Route.Setup
                d.hasRoute(Route.MovieDetail::class) -> entry.toRoute<Route.MovieDetail>()
                d.hasRoute(Route.SeriesDetail::class) -> entry.toRoute<Route.SeriesDetail>()
                d.hasRoute(Route.PersonDetail::class) -> entry.toRoute<Route.PersonDetail>()
                else -> null
            }
        }
    }
}

val LocalNav = staticCompositionLocalOf<Nav> { error("Nav not provided") }
