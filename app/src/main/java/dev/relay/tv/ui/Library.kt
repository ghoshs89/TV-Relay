package dev.relay.tv.ui

import kotlinx.coroutines.flow.first

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.relay.tv.RelayApp
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.aspectRatio
import dev.relay.tv.data.BrowseRow
import dev.relay.tv.data.BrowseRows
import dev.relay.tv.data.Category
import dev.relay.tv.data.ContentKinds
import dev.relay.tv.data.CuratedLists
import dev.relay.tv.data.KidsAge
import dev.relay.tv.data.Langs
import dev.relay.tv.data.ProviderNames
import dev.relay.tv.data.TitleParts
import dev.relay.tv.data.TitleQuery
import dev.relay.tv.data.TitleSelection
import dev.relay.tv.data.TitleSort
import dev.relay.tv.data.buildTitleHead
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

@Composable
fun MoviesTab() {
    val app = RelayApp.instance
    val ui = app.ui
    val catalog = app.catalog
    val store = app.store
    val nav = LocalNav.current
    val version = store.version.intValue
    val pid = app.session.profileId
    val restrict = app.session.restrict(store.settings)
    // Kids profiles: the child's age (or blocked without a year of birth); lists and categories follow it.
    val kidsAge = catalog.kidsGate()

    val s = store.settings
    val rank = app.session.langRank(s)
    val featured = app.session.langFeatured(s)
    val langOrder = app.session.langOrder(s)
    val lists = rememberLists(tv = false)
    val cats = remember(catalog.vodCats, restrict, kidsAge, version, catalog.langVersion, lists) {
        arrangeCats(catalog.vodCats, "vod", s.pinnedVod, s.hiddenCats, restrict, featured, kidsAge, lists.cats) { rank.rank(catalog.vodCatLang(it)) }
    }
    val availableKinds = remember(catalog.vodCats, catalog.moviesByAdded, restrict, s.hiddenCats, catalog.libraryVersion, catalog.langVersion) {
        val visible = catalog.vodCats.filter { !(restrict && it.adult) && "vod:${it.id}" !in s.hiddenCats }
        val catPresent = visible.mapNotNull { catalog.vodCatKindOf(it.id) }.toSet()
        ContentKinds.TITLE_ORDER.filter { kind ->
            kind in catPresent || catalog.moviesByAdded.asSequence().take(400).any {
                ContentKinds.matchesApiGenres(catalog.movieMeta(it.id)?.genres.orEmpty(), kind)
            }
        }
    }
    // Rows first (Netflix-style); "See all" or Browse ▾ opens one list as a grid.
    val openList: (String, String, String?, String?, Boolean) -> Unit = { id, name, lang, kind, dubbed ->
        ui.movieCat = id
        ui.movieLangFilter = lang
        ui.movieKindFilter = kind
        ui.movieDubbedFilter = dubbed
        ui.movieSort = TitleSort.DEFAULT
        ui.movieSeeAllTitle = name
        ui.movieSeeAllFocus.lastKey = null
        ui.movieSeeAllFocus.clearDeparture()
        ui.movieSeeAllFocus.fallbackPrefix = null
        ui.movieSeeAll = true
        ui.movieAgeBand = null
    }
    // Kids profiles: titles watched before and favourites, newest first ("Watch again").
    val againIds = if (kidsAge == null) emptyList() else remember(store.history(pid), store.favs(pid)) {
        val fromHistory = store.history(pid).sortedByDescending { it.updated }.mapNotNull { e ->
            e.takeIf { it.kind == "movie" }?.streamId?.toIntOrNull()
        }
        (fromHistory + store.favs(pid).filter { it.kind == "movie" }.map { it.id }).distinct().take(40)
    }
    if (!ui.movieSeeAll) {
        val hasMyList = store.favs(pid).any { it.kind == "movie" }
        val rowSpecs = remember(featured, lists, cats, s.pinnedVod, hasMyList, kidsAge, againIds.isNotEmpty()) {
            if (kidsAge != null) BrowseRows.buildKids(UiState.RECENT, UiState.AGAIN, againIds.isNotEmpty(), kidsAge.coerceAtLeast(0), lists.cats)
            else BrowseRows.build(
                UiState.RECENT, UiState.TOP, UiState.FAV, hasMyList,
                featured.map { it to Langs.label(it) },
                lists = lists.cats, pinned = cats.filter { it.id in s.pinnedVod },
            )
        }
        val queries = rowSpecs.map { r ->
            titleQuery(
                r.cat, "movie", "vod", if (r.cat == UiState.FAV) store.favs(pid) else null,
                restrict, catalog.adultCats, s.hiddenCats, langOrder, r.lang, r.kind, r.dubbed,
                kidsAge?.let { a -> r.ageTo?.let { minOf(it, a) } ?: a }, lists::ids, againIds, r.ageFrom,
            )
        }
        val heads = rememberRowHeads("movie", rowSpecs, queries, titleGeneration(catalog), catalog.movieSource)
        // Look up artwork and languages in the background for the rows that need it most.
        LaunchedEffect(heads) {
            heads?.filter { (r, _) -> r.lang == Langs.HI || r.dubbed || r.kind == ContentKinds.KIDS }?.forEach { app.enricher.enqueueVisibleMovies(it.second) }
        }
        var rowHero by remember(pid) { mutableStateOf<HeroFocus?>(null) }
        val firstRowHero = remember(heads, catalog.langVersion) {
            heads?.firstOrNull()?.second?.firstOrNull()?.let { m -> HeroFocus.Title(m.name, m.poster, app.suggestions.ref(false, m.id)) }
        }
        var browseOpen by remember { mutableStateOf(false) }
        var filterOpen by remember { mutableStateOf(false) }
        BrowseRowsPage(
            rows = heads,
            focusPrefix = "mv",
            loading = if (catalog.loading && catalog.movies.isEmpty()) "Loading movies…" else "Gathering rows…",
            hero = rowHero ?: firstRowHero,
            listState = ui.movieRows,
            railState = { row -> ui.railState("movie:${row.id}") },
            onBrowseAll = { openList(UiState.ALL, "All movies", null, null, false) },
            onBrowse = { browseOpen = true },
            onFilter = { filterOpen = true },
            onSeeAll = { r ->
                openList(r.cat, r.label, r.lang, r.kind, r.dubbed)
                ui.movieAgeBand = r.ageFrom?.let { it to (r.ageTo ?: KidsAge.MAX_KID_AGE) }
            },
            itemId = { it.id },
            top = if (kidsAge == null) null else {
                {
                    // Round icons of what the child watches, so a child who can't read yet can pick by picture.
                    val picks = remember(heads) {
                        heads.orEmpty().filter { (r, _) -> r.id == "again" || r.id.startsWith("age:") }
                            .flatMap { it.second }.distinctBy { it.id }.take(14)
                    }
                    CharacterRow(picks, { it.name }, { it.poster }, { "chm:${it.id}" }) { m -> nav.push(Route.MovieDetail(m)) }
                }
            },
        ) { m, row, cardWidth ->
            val rt = posterScore("m", m.id)
            val tp = remember(m.name, m.year) { TitleParts.parse(m.name, m.year) }
            val sub = remember(tp, m.rating) { listOfNotNull(tp.year, tp.region, m.rating.takeIf { it > 0 }?.let { "%.1f/10".format(it) }).joinToString(" · ") }
            PosterCard(
                m.name, m.poster, { nav.push(Route.MovieDetail(m)) }, key = "mv:${row.id}:${m.id}", width = cardWidth, titleParts = tp,
                subtitle = sub,
                badge = rt?.first, badgeColor = rt?.second ?: Palette.accent,
                onFocused = { rowHero = HeroFocus.Title(m.name, m.poster, app.suggestions.ref(false, m.id)) },
                wide = if (rememberIsTv()) app.suggestions.ref(false, m.id) else null,
            )
        }
        if (browseOpen) {
            CategoryPicker(
                cats, ui.movieCat, { id -> lists.ids(id)?.size ?: catalog.moviesByCat[id]?.size }, remember(s.pinnedVod) { s.pinnedVod.toSet() },
                "Movie categories", onDismiss = { browseOpen = false },
            ) { id ->
                browseOpen = false
                val c = cats.firstOrNull { it.id == id }
                openList(id, c?.let { if (it.id.startsWith("__")) it.name else ProviderNames.clean(it.name) } ?: "Movies", null, null, false)
            }
        }
        if (filterOpen) {
            TitleFilterDialog(
                title = "Filter movies",
                langOptions = Langs.viewOrder(langOrder),
                kindOptions = availableKinds,
                initial = BrowseFilters(),
                onApply = { filters ->
                    if (filters != BrowseFilters()) {
                        openList(UiState.RECENT, "Filtered movies", filters.language, filters.kind, filters.dubbed)
                        ui.movieSort = filters.sort
                    }
                    filterOpen = false
                },
                onDismiss = { filterOpen = false },
            )
        }
        return
    }
    val rowsMemory = LocalFocusMemory.current
    val closeSeeAll: () -> Unit = {
        val seeAllRow = rowsMemory.lastKey?.let { key ->
            when {
                key.startsWith("seeall:") -> key.removePrefix("seeall:")
                key.startsWith("seeall-header:") -> key.removePrefix("seeall-header:")
                else -> null
            }
        }
        if (seeAllRow != null) rowsMemory.fallbackPrefix = "mv:$seeAllRow:"
        ui.movieSeeAll = false
        rowsMemory.scheduleRestore()
    }
    CompositionLocalProvider(LocalFocusMemory provides ui.movieSeeAllFocus) {
        FocusRestorer()
        val seeAllActive = LocalFocusEnabled.current
        // "See all": Back returns to the rows where they were.
        androidx.activity.compose.BackHandler(enabled = seeAllActive) { closeSeeAll() }

        val fixedLangView = ui.movieCat.startsWith(LANG)
        val activeLang = if (fixedLangView) null else ui.movieLangFilter
        // A row's genre (including Music on kids profiles) carries into its "See all".
        val activeKind = ui.movieKindFilter
        val list = rememberTitleList(
            "Movies",
            titleQuery(
                ui.movieCat, "movie", "vod",
                if (ui.movieCat == UiState.FAV) store.favs(pid) else null,
                restrict, catalog.adultCats, s.hiddenCats, langOrder, activeLang, activeKind, ui.movieDubbedFilter,
                kidsAge?.let { a -> ui.movieAgeBand?.second?.let { minOf(it, a) } ?: a }, lists::ids, againIds, ui.movieAgeBand?.first,
                ui.movieSort,
            ).copy(
                kidsProfileId = pid.takeIf { kidsAge != null },
                kidsApprovals = catalog.kidsApprovals(),
            ),
            titleGeneration(catalog), ui.movieLists, catalog.movieSource,
        )
        // Enrich visible Hindi/India/Asia/Dubbed/Kids movies via TMDB/MDBList in background.
        val visibleHeadId = list.items?.firstOrNull()?.id
        LaunchedEffect(ui.movieCat, activeLang, ui.movieDubbedFilter, visibleHeadId) {
            val items = list.items ?: return@LaunchedEffect
            val catName = catalog.vodCatName(ui.movieCat).uppercase()
            val shouldEnrich = ui.movieDubbedFilter ||
                activeLang == Langs.HI ||
                ui.movieCat == "$LANG${Langs.HI}" ||
                "HINDI" in catName || "INDIA" in catName || "ASIA" in catName || "DUB" in catName ||
                "KIDS" in catName || "ANIME" in catName
            if (shouldEnrich) app.enricher.enqueueVisibleMovies(items)
        }

        var focusedHero by remember { mutableStateOf<HeroFocus?>(null) }
        val firstHero = remember(list.items?.firstOrNull()?.id, catalog.langVersion) {
            list.items?.firstOrNull()?.let { m ->
                HeroFocus.Title(m.name, m.poster, app.suggestions.ref(false, m.id))
            }
        }

        Browser(
            cats = cats,
            selected = ui.movieCat,
            // A category picked inside See all starts clean: the row's own type, dubbed and age filters don't follow it.
            onSelect = { id ->
                val c = cats.firstOrNull { it.id == id }
                openList(id, c?.let { if (it.id.startsWith("__")) it.name else ProviderNames.clean(it.name) } ?: "Movies", null, null, false)
            },
            counts = { id -> lists.ids(id)?.size ?: catalog.moviesByCat[id]?.size },
            gridState = ui.gridState(BrowseGridKey(
                Tabs.MOVIES, ui.movieCat, activeLang, activeKind, ui.movieDubbedFilter,
                ui.movieAgeBand, ui.movieSort,
            )),
            items = list.items,
            itemKey = { it.id },
            stale = list.stale,
            empty = when {
                catalog.loading && catalog.movies.isEmpty() -> "Loading movies…"
                activeLang != null || activeKind != null || ui.movieDubbedFilter -> "No movies match these filters."
                ui.movieCat == UiState.FAV -> "Movies you add to My list show up here."
                ui.movieCat.startsWith(CuratedLists.PREFIX) -> "Nothing on this list is in your library, or it is still loading."
                else -> "Nothing here."
            },
            pinnedIds = remember(s.pinnedVod) { s.pinnedVod.toSet() },
            langChips = if (fixedLangView) emptyList() else Langs.viewOrder(langOrder),
            activeLang = activeLang,
            onLangSelect = { ui.movieLangFilter = if (activeLang == it) null else it },
            dubbedOnly = ui.movieDubbedFilter,
            onDubbedToggle = { ui.movieDubbedFilter = !ui.movieDubbedFilter },
            kindChips = availableKinds,
            activeKind = activeKind,
            onKindSelect = { ui.movieKindFilter = if (activeKind == it) null else it },
            sort = ui.movieSort,
            onSortSelect = { ui.movieSort = it },
            onClearFilters = {
                ui.movieLangFilter = null
                ui.movieKindFilter = null
                ui.movieDubbedFilter = false
                ui.movieSort = TitleSort.DEFAULT
            },
            focusKeyOf = { "mv:${it.id}" },
            hero = focusedHero ?: firstHero,
            pickerTitle = "Movie categories",
            header = ui.movieSeeAllTitle.ifBlank { "Movies" },
            onBack = closeSeeAll,
        ) { m, cardFocus ->
            val rt = posterScore("m", m.id)
            val tp = remember(m.name, m.year) { TitleParts.parse(m.name, m.year) }
            val sub = remember(tp, m.rating) { listOfNotNull(tp.year, tp.region, m.rating.takeIf { it > 0 }?.let { "%.1f/10".format(it) }).joinToString(" · ") }
            PosterCard(
                m.name, m.poster, { nav.push(Route.MovieDetail(m)) }, key = "mv:${m.id}", titleParts = tp,
                subtitle = sub,
                badge = rt?.first, badgeColor = rt?.second ?: Palette.accent,
                focusRequester = cardFocus,
                onFocused = { focusedHero = HeroFocus.Title(m.name, m.poster, app.suggestions.ref(false, m.id)) },
            )
        }
    }
}

@Composable
fun SeriesTab() {
    val app = RelayApp.instance
    val ui = app.ui
    val catalog = app.catalog
    val store = app.store
    val nav = LocalNav.current
    val version = store.version.intValue
    val pid = app.session.profileId
    val restrict = app.session.restrict(store.settings)
    // Kids profiles: the child's age (or blocked without a year of birth); lists and categories follow it.
    val kidsAge = catalog.kidsGate()

    val s = store.settings
    val rank = app.session.langRank(s)
    val featured = app.session.langFeatured(s)
    val langOrder = app.session.langOrder(s)
    val lists = rememberLists(tv = true)
    val cats = remember(catalog.seriesCats, restrict, kidsAge, version, catalog.langVersion, lists) {
        arrangeCats(catalog.seriesCats, "series", s.pinnedSeries, s.hiddenCats, restrict, featured, kidsAge, lists.cats) { rank.rank(catalog.seriesCatLang(it)) }
    }
    val availableKinds = remember(catalog.seriesCats, catalog.seriesByAdded, restrict, s.hiddenCats, catalog.libraryVersion, catalog.langVersion) {
        val visible = catalog.seriesCats.filter { !(restrict && it.adult) && "series:${it.id}" !in s.hiddenCats }
        val catPresent = visible.mapNotNull { catalog.seriesCatKindOf(it.id) }.toSet()
        ContentKinds.TITLE_ORDER.filter { kind ->
            kind in catPresent || catalog.seriesByAdded.asSequence().take(400).any {
                ContentKinds.matchesApiGenres(catalog.seriesMeta(it.id)?.genres.orEmpty(), kind)
            }
        }
    }
    // Rows first (Netflix-style); "See all" or Browse ▾ opens one list as a grid.
    val openList: (String, String, String?, String?, Boolean) -> Unit = { id, name, lang, kind, dubbed ->
        ui.seriesCat = id
        ui.seriesLangFilter = lang
        ui.seriesKindFilter = kind
        ui.seriesDubbedFilter = dubbed
        ui.seriesSort = TitleSort.DEFAULT
        ui.seriesSeeAllTitle = name
        ui.seriesSeeAllFocus.lastKey = null
        ui.seriesSeeAllFocus.clearDeparture()
        ui.seriesSeeAllFocus.fallbackPrefix = null
        ui.seriesSeeAll = true
        ui.seriesAgeBand = null
    }
    // Kids profiles: titles watched before and favourites, newest first ("Watch again").
    val againIds = if (kidsAge == null) emptyList() else remember(store.history(pid), store.favs(pid)) {
        val fromHistory = store.history(pid).sortedByDescending { it.updated }.mapNotNull { e ->
            e.takeIf { it.kind == "episode" }?.seriesId
        }
        (fromHistory + store.favs(pid).filter { it.kind == "series" }.map { it.id }).distinct().take(40)
    }
    if (!ui.seriesSeeAll) {
        val hasMyList = store.favs(pid).any { it.kind == "series" }
        val rowSpecs = remember(featured, lists, cats, s.pinnedSeries, hasMyList, kidsAge, againIds.isNotEmpty()) {
            if (kidsAge != null) BrowseRows.buildKids(UiState.RECENT, UiState.AGAIN, againIds.isNotEmpty(), kidsAge.coerceAtLeast(0), lists.cats)
            else BrowseRows.build(
                UiState.RECENT, UiState.TOP, UiState.FAV, hasMyList,
                featured.map { it to Langs.label(it) },
                lists = lists.cats, pinned = cats.filter { it.id in s.pinnedSeries },
            )
        }
        val queries = rowSpecs.map { r ->
            titleQuery(
                r.cat, "series", "series", if (r.cat == UiState.FAV) store.favs(pid) else null,
                restrict, catalog.adultCats, s.hiddenCats, langOrder, r.lang, r.kind, r.dubbed,
                kidsAge?.let { a -> r.ageTo?.let { minOf(it, a) } ?: a }, lists::ids, againIds, r.ageFrom,
            )
        }
        val heads = rememberRowHeads("series", rowSpecs, queries, titleGeneration(catalog), catalog.seriesSource)
        // Look up artwork and languages in the background for the rows that need it most.
        LaunchedEffect(heads) {
            heads?.filter { (r, _) -> r.lang == Langs.HI || r.dubbed || r.kind == ContentKinds.KIDS }?.forEach { app.enricher.enqueueVisibleSeries(it.second) }
        }
        var rowHero by remember(pid) { mutableStateOf<HeroFocus?>(null) }
        val firstRowHero = remember(heads, catalog.langVersion) {
            heads?.firstOrNull()?.second?.firstOrNull()?.let { sr -> HeroFocus.Title(sr.name, sr.cover, app.suggestions.ref(true, sr.id)) }
        }
        var browseOpen by remember { mutableStateOf(false) }
        var filterOpen by remember { mutableStateOf(false) }
        BrowseRowsPage(
            rows = heads,
            focusPrefix = "sr",
            loading = if (catalog.loading && catalog.series.isEmpty()) "Loading series…" else "Gathering rows…",
            hero = rowHero ?: firstRowHero,
            listState = ui.seriesRows,
            railState = { row -> ui.railState("series:${row.id}") },
            onBrowseAll = { openList(UiState.ALL, "All series", null, null, false) },
            onBrowse = { browseOpen = true },
            onFilter = { filterOpen = true },
            onSeeAll = { r ->
                openList(r.cat, r.label, r.lang, r.kind, r.dubbed)
                ui.seriesAgeBand = r.ageFrom?.let { it to (r.ageTo ?: KidsAge.MAX_KID_AGE) }
            },
            itemId = { it.id },
            top = if (kidsAge == null) null else {
                {
                    // Round icons of what the child watches, so a child who can't read yet can pick by picture.
                    val picks = remember(heads) {
                        heads.orEmpty().filter { (r, _) -> r.id == "again" || r.id.startsWith("age:") }
                            .flatMap { it.second }.distinctBy { it.id }.take(14)
                    }
                    CharacterRow(picks, { it.name }, { it.cover }, { "chs:${it.id}" }) { sr -> nav.push(Route.SeriesDetail(sr)) }
                }
            },
        ) { sr, row, cardWidth ->
            val rt = posterScore("s", sr.id)
            val tp = remember(sr.name, sr.year) { TitleParts.parse(sr.name, sr.year) }
            val sub = remember(tp, sr.rating) { listOfNotNull(tp.year, tp.region, sr.rating.takeIf { it > 0 }?.let { "%.1f/10".format(it) }).joinToString(" · ") }
            PosterCard(
                sr.name, sr.cover, { nav.push(Route.SeriesDetail(sr)) }, key = "sr:${row.id}:${sr.id}", width = cardWidth, titleParts = tp,
                subtitle = sub,
                badge = rt?.first, badgeColor = rt?.second ?: Palette.accent,
                onFocused = { rowHero = HeroFocus.Title(sr.name, sr.cover, app.suggestions.ref(true, sr.id)) },
                wide = if (rememberIsTv()) app.suggestions.ref(true, sr.id) else null,
            )
        }
        if (browseOpen) {
            CategoryPicker(
                cats, ui.seriesCat, { id -> lists.ids(id)?.size ?: catalog.seriesByCat[id]?.size }, remember(s.pinnedSeries) { s.pinnedSeries.toSet() },
                "Series categories", onDismiss = { browseOpen = false },
            ) { id ->
                browseOpen = false
                val c = cats.firstOrNull { it.id == id }
                openList(id, c?.let { if (it.id.startsWith("__")) it.name else ProviderNames.clean(it.name) } ?: "Series", null, null, false)
            }
        }
        if (filterOpen) {
            TitleFilterDialog(
                title = "Filter series",
                langOptions = Langs.viewOrder(langOrder),
                kindOptions = availableKinds,
                initial = BrowseFilters(),
                onApply = { filters ->
                    if (filters != BrowseFilters()) {
                        openList(UiState.RECENT, "Filtered series", filters.language, filters.kind, filters.dubbed)
                        ui.seriesSort = filters.sort
                    }
                    filterOpen = false
                },
                onDismiss = { filterOpen = false },
            )
        }
        return
    }
    val rowsMemory = LocalFocusMemory.current
    val closeSeeAll: () -> Unit = {
        val seeAllRow = rowsMemory.lastKey?.let { key ->
            when {
                key.startsWith("seeall:") -> key.removePrefix("seeall:")
                key.startsWith("seeall-header:") -> key.removePrefix("seeall-header:")
                else -> null
            }
        }
        if (seeAllRow != null) rowsMemory.fallbackPrefix = "sr:$seeAllRow:"
        ui.seriesSeeAll = false
        rowsMemory.scheduleRestore()
    }
    CompositionLocalProvider(LocalFocusMemory provides ui.seriesSeeAllFocus) {
        FocusRestorer()
        val seeAllActive = LocalFocusEnabled.current
        // "See all": Back returns to the rows where they were.
        androidx.activity.compose.BackHandler(enabled = seeAllActive) { closeSeeAll() }

        val fixedLangView = ui.seriesCat.startsWith(LANG)
        val activeLang = if (fixedLangView) null else ui.seriesLangFilter
        // A row's genre (including Music on kids profiles) carries into its "See all".
        val activeKind = ui.seriesKindFilter
        val list = rememberTitleList(
            "Series",
            titleQuery(
                ui.seriesCat, "series", "series",
                if (ui.seriesCat == UiState.FAV) store.favs(pid) else null,
                restrict, catalog.adultCats, s.hiddenCats, langOrder, activeLang, activeKind, ui.seriesDubbedFilter,
                kidsAge?.let { a -> ui.seriesAgeBand?.second?.let { minOf(it, a) } ?: a }, lists::ids, againIds, ui.seriesAgeBand?.first,
                ui.seriesSort,
            ).copy(
                kidsProfileId = pid.takeIf { kidsAge != null },
                kidsApprovals = catalog.kidsApprovals(),
            ),
            titleGeneration(catalog), ui.seriesLists, catalog.seriesSource,
        )
        val visibleHeadId = list.items?.firstOrNull()?.id
        LaunchedEffect(ui.seriesCat, activeLang, ui.seriesDubbedFilter, visibleHeadId) {
            val items = list.items ?: return@LaunchedEffect
            val catName = catalog.seriesCatName(ui.seriesCat).uppercase()
            val shouldEnrich = ui.seriesDubbedFilter ||
                activeLang == Langs.HI ||
                ui.seriesCat == "$LANG${Langs.HI}" ||
                "HINDI" in catName || "INDIA" in catName || "ASIA" in catName || "DUB" in catName ||
                "KIDS" in catName || "ANIME" in catName
            if (shouldEnrich) app.enricher.enqueueVisibleSeries(items)
        }

        var focusedHero by remember { mutableStateOf<HeroFocus?>(null) }
        val firstHero = remember(list.items?.firstOrNull()?.id, catalog.langVersion) {
            list.items?.firstOrNull()?.let { sr ->
                HeroFocus.Title(sr.name, sr.cover, app.suggestions.ref(true, sr.id))
            }
        }

        Browser(
            cats = cats,
            selected = ui.seriesCat,
            // A category picked inside See all starts clean: the row's own type, dubbed and age filters don't follow it.
            onSelect = { id ->
                val c = cats.firstOrNull { it.id == id }
                openList(id, c?.let { if (it.id.startsWith("__")) it.name else ProviderNames.clean(it.name) } ?: "Series", null, null, false)
            },
            counts = { id -> lists.ids(id)?.size ?: catalog.seriesByCat[id]?.size },
            gridState = ui.gridState(BrowseGridKey(
                Tabs.SERIES, ui.seriesCat, activeLang, activeKind, ui.seriesDubbedFilter,
                ui.seriesAgeBand, ui.seriesSort,
            )),
            items = list.items,
            itemKey = { it.id },
            stale = list.stale,
            empty = when {
                catalog.loading && catalog.series.isEmpty() -> "Loading series…"
                activeLang != null || activeKind != null || ui.seriesDubbedFilter -> "No series match these filters."
                ui.seriesCat == UiState.FAV -> "Series you add to My list show up here."
                ui.seriesCat.startsWith(CuratedLists.PREFIX) -> "Nothing on this list is in your library, or it is still loading."
                else -> "Nothing here."
            },
            pinnedIds = remember(s.pinnedSeries) { s.pinnedSeries.toSet() },
            langChips = if (fixedLangView) emptyList() else Langs.viewOrder(langOrder),
            activeLang = activeLang,
            onLangSelect = { ui.seriesLangFilter = if (activeLang == it) null else it },
            dubbedOnly = ui.seriesDubbedFilter,
            onDubbedToggle = { ui.seriesDubbedFilter = !ui.seriesDubbedFilter },
            kindChips = availableKinds,
            activeKind = activeKind,
            onKindSelect = { ui.seriesKindFilter = if (activeKind == it) null else it },
            sort = ui.seriesSort,
            onSortSelect = { ui.seriesSort = it },
            onClearFilters = {
                ui.seriesLangFilter = null
                ui.seriesKindFilter = null
                ui.seriesDubbedFilter = false
                ui.seriesSort = TitleSort.DEFAULT
            },
            focusKeyOf = { "sr:${it.id}" },
            hero = focusedHero ?: firstHero,
            pickerTitle = "Series categories",
            header = ui.seriesSeeAllTitle.ifBlank { "Series" },
            onBack = closeSeeAll,
        ) { sr, cardFocus ->
            val rt = posterScore("s", sr.id)
            val tp = remember(sr.name, sr.year) { TitleParts.parse(sr.name, sr.year) }
            val sub = remember(tp, sr.rating) { listOfNotNull(tp.year, tp.region, sr.rating.takeIf { it > 0 }?.let { "%.1f/10".format(it) }).joinToString(" · ") }
            PosterCard(
                sr.name, sr.cover, { nav.push(Route.SeriesDetail(sr)) }, key = "sr:${sr.id}", titleParts = tp,
                subtitle = sub,
                badge = rt?.first, badgeColor = rt?.second ?: Palette.accent,
                focusRequester = cardFocus,
                onFocused = { focusedHero = HeroFocus.Title(sr.name, sr.cover, app.suggestions.ref(true, sr.id)) },
            )
        }
    }
}

const val LANG = "__lang:"

/** Changes when the library is replaced or the language guesses move, which makes cached lists stale. */
private fun titleGeneration(catalog: dev.relay.tv.data.Catalog): Long =
    (catalog.libraryVersion.toLong() shl 32) or (catalog.langVersion.toLong() and 0xFFFFFFFFL)

/**
 * What one Movies or Series list needs from the screen and the store, and nothing else, so that
 * a write that doesn't touch it leaves the query equal and the list isn't built again.
 * [favs] is only passed for My list.
 */
private fun titleQuery(
    cat: String,
    favKind: String,
    hiddenKind: String,
    favs: List<dev.relay.tv.data.FavItem>?,
    restrict: Boolean,
    adultCats: Set<String>,
    hiddenCats: Set<String>,
    langOrder: List<String>,
    langFilter: String? = null,
    kindFilter: String? = null,
    dubbedOnly: Boolean = false,
    kidsAge: Int? = null,
    listIds: (String) -> List<Int>? = { null },
    /** Kids profiles: "Watch again" titles, and an age group's lower end (its upper end is in [kidsAge]). */
    againIds: List<Int> = emptyList(),
    ageFrom: Int? = null,
    sort: TitleSort = TitleSort.DEFAULT,
): TitleQuery {
    val selection = when {
        cat == UiState.RECENT -> TitleSelection.Recent
        cat == UiState.TOP -> TitleSelection.Top
        cat == UiState.FAV -> TitleSelection.Favourites(favs.orEmpty().filter { it.kind == favKind }.map { it.id })
        cat == UiState.AGAIN -> TitleSelection.Favourites(againIds)
        cat == UiState.ALL -> TitleSelection.All
        cat.startsWith(LANG) -> TitleSelection.Language(cat.removePrefix(LANG))
        cat.startsWith(CuratedLists.PREFIX) -> TitleSelection.Ids(cat, listIds(cat).orEmpty())
        else -> TitleSelection.Category(cat)
    }
    val prefix = "$hiddenKind:"
    val mixed = selection == TitleSelection.Recent || selection == TitleSelection.Top || selection == TitleSelection.All
    val hides = mixed || selection is TitleSelection.Ids
    return TitleQuery(
        selection = selection,
        blockedCats = if (restrict) adultCats else emptySet(),
        hiddenCats = if (hides) hiddenCats.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }.toSet() else emptySet(),
        langOrder = if (mixed) langOrder else emptyList(),
        langFilter = langFilter,
        kindFilter = kindFilter,
        dubbedOnly = dubbedOnly,
        kidsAge = kidsAge,
        ageFrom = if (kidsAge != null) ageFrom else null,
        sort = sort,
    )
}

/**
 * Category list for Movies or Series: Relay's own lists, one per featured language, pinned
 * categories, then the rest with your languages first. Hidden categories are left out.
 */
private fun arrangeCats(
    cats: List<Category>,
    type: String,
    pinned: List<String>,
    hidden: Set<String>,
    restrict: Boolean,
    featured: List<String>,
    kidsAge: Int? = null,
    lists: List<Category> = emptyList(),
    rank: (String) -> Int,
): List<Category> {
    val visible = cats.filter { !(restrict && it.adult) && "$type:${it.id}" !in hidden && kidsCategoryOk(it.name, kidsAge) }
    val byId = visible.associateBy { it.id }
    val top = pinned.mapNotNull { byId[it] }
    val topIds = top.map { it.id }.toSet()
    val rest = visible.filter { it.id !in topIds }.sortedBy { rank(it.id) }
    return specials() + featured.map { Category("$LANG$it", Langs.label(it)) } + lists +
        top.map { it.copy(name = ProviderNames.clean(it.name)) } + rest
}

/**
 * Which provider categories a kids profile sees: under 13 only children's, family and animation
 * categories; from 13 any category whose name isn't a blocked one (its titles are still checked one by one).
 */
private fun kidsCategoryOk(name: String, kidsAge: Int?): Boolean {
    val age = kidsAge ?: return true
    if (age < 0) return false
    val c = dev.relay.tv.data.KidsAge.categoryCues(name)
    return !c.blocked && (age >= 13 || c.forChildren)
}

/** The lists for one kind (films or series): their picker entries, and their titles by category id. */
@androidx.compose.runtime.Immutable
private class ListCats(val cats: List<Category>, private val byId: Map<String, List<Int>>) {
    fun ids(catId: String): List<Int>? = byId[catId]
}

/**
 * Lists from MDBList and TMDB that hold films ([tv] false) or series the profile may see, worked out
 * in the background (see [dev.relay.tv.lists.CuratedListsService]).
 */
@Composable
private fun rememberLists(tv: Boolean): ListCats {
    val app = RelayApp.instance
    val service = app.lists
    val stamp = service.stamp()
    LaunchedEffect(stamp) { service.refresh(stamp) }
    val state = service.state
    return remember(state, tv) {
        val pairs = state.lists.mapNotNull { l ->
            val ids = if (tv) l.seriesIds else l.movieIds
            if (ids.isEmpty()) null else Category(CuratedLists.PREFIX + l.key, l.name) to ids
        }
        ListCats(pairs.map { it.first }, pairs.associate { it.first.id to it.second })
    }
}

private fun specials() = listOf(
    Category(UiState.RECENT, "Recently added"),
    Category(UiState.TOP, "Top rated"),
    Category(UiState.FAV, "My list"),
    Category(UiState.ALL, "All A–Z"),
)

private val PRESET_IDS = setOf(UiState.RECENT, UiState.TOP, UiState.FAV, UiState.ALL)

@Composable
private fun <T> Browser(
    cats: List<Category>,
    selected: String,
    onSelect: (String) -> Unit,
    counts: (String) -> Int?,
    gridState: LazyGridState,
    items: List<T>?,
    /** Stable id of a title, for keying grid cells. Lists from [buildTitleList] hold each id once. */
    itemKey: (T) -> Any,
    /** [items] belong to the previous category and are being replaced: shown dimmed, not selectable. */
    stale: Boolean = false,
    empty: String,
    pinnedIds: Set<String>,
    langChips: List<String> = emptyList(),
    activeLang: String? = null,
    onLangSelect: (String) -> Unit = {},
    dubbedOnly: Boolean = false,
    onDubbedToggle: () -> Unit = {},
    kindChips: List<String> = emptyList(),
    activeKind: String? = null,
    onKindSelect: (String) -> Unit = {},
    focusKeyOf: ((T) -> String)? = null,
    hero: HeroFocus? = null,
    pickerTitle: String = "Categories",
    /** "See all" mode: one header row (Back, the list's name, Filter ▾, Categories ▾). */
    header: String? = null,
    sort: TitleSort = TitleSort.DEFAULT,
    onSortSelect: (TitleSort) -> Unit = {},
    onClearFilters: () -> Unit = {},
    onBack: () -> Unit = {},
    card: @Composable (T, FocusRequester) -> Unit,
) {
    var pickerOpen by remember { mutableStateOf(false) }
    var filterOpen by remember { mutableStateOf(false) }
    // On a TV the compact hero leaves a tall gap between the chip rows and the grid, and Android's focus
    // search then prefers a sidebar icon to the first poster. Down from the chips and Up from the grid's
    // first row are therefore steered here (found on the TV emulator, TvNavigationTest).
    val chipsEntry = remember { FocusRequester() }
    val cardRequesters = remember { HashMap<Int, FocusRequester>() }
    val focusedCard = remember { IntArray(1) { -1 } }
    val downToGrid: (androidx.compose.ui.input.key.KeyEvent) -> Boolean = { e ->
        if (e.type != KeyEventType.KeyDown || e.key != Key.DirectionDown || stale) false
        else {
            // The first visible card that is attached: right after a scroll or a filter change the first
            // index can still be composing, and falling through let geometry pick something else.
            gridState.layoutInfo.visibleItemsInfo.any { info ->
                val target = cardRequesters[info.index]
                target != null && runCatching { target.requestFocus() }.isSuccess && focusedCard[0] == info.index
            }
        }
    }
    val upToChips: (androidx.compose.ui.input.key.KeyEvent) -> Boolean = { e ->
        if (e.type != KeyEventType.KeyDown || e.key != Key.DirectionUp) false
        else {
            val info = gridState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == focusedCard[0] }
            info != null && info.row == 0 && runCatching { chipsEntry.requestFocus() }.isSuccess
        }
    }
    val memory = LocalFocusMemory.current
    androidx.compose.runtime.DisposableEffect(memory, gridState, items, stale, focusKeyOf) {
        if (!stale && focusKeyOf != null) memory.prepareRestore = restore@{ target ->
            val data = items ?: return@restore
            val index = data.indexOfFirst { focusKeyOf(it) == target }
            if (index >= 0) gridState.scrollToItem(index)
        }
        onDispose { memory.prepareRestore = null }
    }
    // Opened from "See all" or a category: focus starts on the first poster (or Back while it is empty),
    // not in the sidebar, where it would fall when the rows went away. Defer to FocusRestorer when returning.
    if (header != null && rememberIsTv() && LocalFocusEnabled.current) {
        val inputAtEntry = remember(header, gridState) { NavigationInput.version }
        val window = androidx.compose.ui.platform.LocalWindowInfo.current
        LaunchedEffect(header, gridState, items, stale) {
            if (stale || items == null || memory.lastKey?.let { !it.startsWith("sp:") } == true) return@LaunchedEffect
            if (items.isNotEmpty()) kotlinx.coroutines.withTimeoutOrNull(600) {
                androidx.compose.runtime.snapshotFlow { gridState.layoutInfo.visibleItemsInfo.firstOrNull()?.index }
                    .first { it != null }
            }
            androidx.compose.runtime.withFrameNanos { }
            if (NavigationInput.version != inputAtEntry || !window.isWindowFocused || focusedCard[0] >= 0) return@LaunchedEffect
            val first = gridState.layoutInfo.visibleItemsInfo.firstOrNull()?.index
            val target = if (items.isEmpty()) chipsEntry else first?.let(cardRequesters::get)
            if (target != null) runCatching { target.requestFocus() }
        }
    }
    val activeFilterCount = (if (activeLang != null) 1 else 0) +
        (if (activeKind != null) 1 else 0) +
        (if (dubbedOnly) 1 else 0) +
        (if (sort != TitleSort.DEFAULT) 1 else 0)

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val narrow = maxWidth < 760.dp
        val side = if (narrow) 16.dp else 32.dp
        val showHero = maxHeight >= 460.dp && hero != null
        val heroHeight = (maxHeight * 0.27f).coerceIn(136.dp, 210.dp)

        Column(Modifier.fillMaxSize()) {
            if (narrow) {
                Column(
                    Modifier.onPreviewKeyEvent(downToGrid)
                        .padding(start = side, end = side, top = 4.dp, bottom = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Chip("‹  Back", false, "sp:back", focusRequester = chipsEntry) { onBack() }
                        Text(
                            header.orEmpty(),
                            Modifier.weight(1f),
                            color = Palette.text, fontSize = Type.bodyLarge,
                            fontWeight = FontWeight.Bold, maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                    }
                    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                    androidx.compose.foundation.layout.FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Chip(
                            if (activeFilterCount > 0) "Filter ($activeFilterCount) ▾" else "Filter ▾",
                            activeFilterCount > 0,
                            "sp:filter",
                        ) { filterOpen = true }
                        Chip("Categories ▾", false, "sp:cats") { pickerOpen = true }
                    }
                }
            } else {
                Row(
                    Modifier.onPreviewKeyEvent(downToGrid)
                        .padding(start = side, end = side, top = 4.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Chip("‹  Back", false, "sp:back", focusRequester = chipsEntry) { onBack() }
                    Text(
                        header.orEmpty(),
                        Modifier.weight(1f, fill = false),
                        color = Palette.text, fontSize = Type.title,
                        fontWeight = FontWeight.Bold, maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                    Chip(
                        if (activeFilterCount > 0) "Filter ($activeFilterCount) ▾" else "Filter ▾",
                        activeFilterCount > 0,
                        "sp:filter",
                    ) { filterOpen = true }
                    Chip("Categories ▾", false, "sp:cats") { pickerOpen = true }
                }
            }

            // Compact focused Hero strip matching Home.
            if (showHero) {
                HomeHero(hero, heroHeight, compact = true)
            }

            // Full-width content grid beside the TV sidebar.
            if (items == null || (stale && items.isEmpty())) {
                EmptyState("Loading…", Modifier.weight(1f))
            } else if (items.isEmpty()) {
                EmptyState(empty, Modifier.weight(1f))
            } else {
                val enabled = LocalFocusEnabled.current
                CompositionLocalProvider(LocalFocusEnabled provides (enabled && !stale)) {
                    LazyVerticalGrid(
                        modifier = Modifier.onPreviewKeyEvent(upToChips)
                            .weight(1f).fillMaxWidth().alpha(if (stale) 0.35f else 1f).fadeEdges(),
                        columns = GridCells.Adaptive(150.dp),
                        state = gridState,
                        contentPadding = PaddingValues(top = 8.dp, bottom = 40.dp, start = side, end = side),
                        horizontalArrangement = Arrangement.spacedBy(22.dp),
                        verticalArrangement = Arrangement.spacedBy(22.dp),
                    ) {
                        itemsIndexed(items, key = { _, item -> itemKey(item) }) { index, item ->
                            val requester = remember { FocusRequester() }
                            DisposableEffect(index, requester) {
                                cardRequesters[index] = requester
                                onDispose { if (cardRequesters[index] === requester) cardRequesters.remove(index) }
                            }
                            Box(
                                Modifier.onFocusChanged {
                                    if (it.hasFocus) focusedCard[0] = index else if (focusedCard[0] == index) focusedCard[0] = -1
                                },
                            ) { card(item, requester) }
                        }
                    }
                }
            }
        }
    }

    // A new filter or category replaces the grid: forget the card that had focus, so neither Down from the
    // chips nor FocusRestorer aims at a poster that has gone (it then fell to the sidebar).
    val forgetCard = {
        focusedCard[0] = -1
        if (memory.lastKey?.startsWith("sp:") != true) memory.lastKey = null
    }
    if (pickerOpen) {
        CategoryPicker(cats, selected, counts, pinnedIds, pickerTitle, onDismiss = { pickerOpen = false }) { id ->
            if (id != selected) forgetCard()
            onSelect(id)
            pickerOpen = false
        }
    }
    if (filterOpen) {
        val initial = BrowseFilters(activeLang, activeKind, dubbedOnly, sort)
        TitleFilterDialog(
            title = "Filter & sort",
            langOptions = langChips,
            kindOptions = kindChips,
            initial = initial,
            onApply = { filters ->
                if (filters != initial) forgetCard()
                if (filters == BrowseFilters()) {
                    onClearFilters()
                } else {
                    if (activeLang != filters.language) (filters.language ?: activeLang)?.let(onLangSelect)
                    if (activeKind != filters.kind) (filters.kind ?: activeKind)?.let(onKindSelect)
                    if (dubbedOnly != filters.dubbed) onDubbedToggle()
                    if (sort != filters.sort) onSortSelect(filters.sort)
                }
                filterOpen = false
            },
            onDismiss = { filterOpen = false },
        )
    }
}

private data class BrowseFilters(
    val language: String? = null,
    val kind: String? = null,
    val dubbed: Boolean = false,
    val sort: TitleSort = TitleSort.DEFAULT,
)

@Composable
private fun TitleFilterDialog(
    title: String,
    langOptions: List<String>,
    kindOptions: List<String>,
    initial: BrowseFilters,
    onApply: (BrowseFilters) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember(initial) { mutableStateOf(initial) }
    val first = remember { FocusRequester() }
    val hasActive = draft != BrowseFilters()
    TvDialog(onDismiss, width = 560.dp, scrollContent = false) {
        // The first option (Sort), not Apply or Cancel.
        FocusOnOpen(selected = "tf:sort", skip = { it == "tf:apply" || it == "tf:cancel" })
        Text(title, fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item(key = "tf:sort") {
                val nextSort = TitleSort.entries[(draft.sort.ordinal + 1) % TitleSort.entries.size]
                ListRow("Sort", { draft = draft.copy(sort = nextSort) }, key = "tf:sort", trailing = draft.sort.label)
            }
            if (langOptions.isNotEmpty()) {
                item(key = "tf:hdr:lang") {
                    Text("Language", color = Palette.dim, fontSize = Type.caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
                }
                items(langOptions, key = { "tf:lang:$it" }) { lang ->
                    val on = draft.language == lang
                    ListRow(Langs.label(lang), { draft = draft.copy(language = lang.takeUnless { on }) }, key = "tf:lang:$lang", selected = on, trailing = if (on) "✓" else null)
                }
            }
            if (kindOptions.isNotEmpty()) {
                item(key = "tf:hdr:kind") {
                    Text("Genre", color = Palette.dim, fontSize = Type.caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
                }
                items(kindOptions, key = { "tf:kind:$it" }) { kind ->
                    val on = draft.kind == kind
                    ListRow(ContentKinds.label(kind), { draft = draft.copy(kind = kind.takeUnless { on }) }, key = "tf:kind:$kind", selected = on, trailing = if (on) "✓" else null)
                }
            }
            item(key = "tf:hdr:other") {
                Text("Version", color = Palette.dim, fontSize = Type.caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
            }
            item(key = "tf:dubbed") {
                ListRow("Dubbed only", { draft = draft.copy(dubbed = !draft.dubbed) }, key = "tf:dubbed", selected = draft.dubbed, trailing = if (draft.dubbed) "✓" else null)
            }
            if (hasActive) {
                item(key = "tf:clear") {
                    ListRow("Clear all", { draft = BrowseFilters() }, key = "tf:clear")
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton("Apply", { onApply(draft) }, focusRequester = first, key = "tf:apply", primary = true)
            PillButton("Cancel", onDismiss, key = "tf:cancel")
        }
    }
}

private sealed interface CatPickerEntry {
    val key: String
    data class Header(val title: String) : CatPickerEntry {
        override val key: String get() = "hdr:$title"
    }
    data class Item(val cat: Category) : CatPickerEntry {
        override val key: String get() = "dlg:${cat.id}"
    }
}

/** Every category of the page in grouped sections (Categories ▾). */
@Composable
private fun CategoryPicker(
    cats: List<Category>,
    selected: String,
    counts: (String) -> Int?,
    pinnedIds: Set<String>,
    title: String,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    val first = remember { FocusRequester() }
    var find by remember { mutableStateOf("") }
    val entries = remember(cats, pinnedIds, find) {
        val q = find.trim().lowercase()
        val filtered = if (q.isEmpty()) cats else cats.filter {
            val label = if (it.id.startsWith("__")) it.name else ProviderNames.clean(it.name)
            q in label.lowercase()
        }
        val quick = filtered.filter { it.id in PRESET_IDS }
        val pinned = filtered.filter { it.id in pinnedIds && it.id !in PRESET_IDS }
        val curated = filtered.filter { it.id.startsWith(CuratedLists.PREFIX) }
        val langs = filtered.filter { it.id.startsWith(LANG) }
        val provider = filtered.filter {
            it.id !in PRESET_IDS && it.id !in pinnedIds && !it.id.startsWith(CuratedLists.PREFIX) && !it.id.startsWith(LANG)
        }
        buildList {
            fun addSection(label: String, list: List<Category>) {
                if (list.isEmpty()) return
                add(CatPickerEntry.Header(label))
                list.forEach { add(CatPickerEntry.Item(it)) }
            }
            addSection("Quick views", quick)
            addSection("Pinned", pinned)
            addSection("Curated lists", curated)
            addSection("Languages", langs)
            addSection("Provider categories", provider)
        }
    }
    val catList = androidx.compose.foundation.lazy.rememberLazyListState()
    TvDialog(onDismiss, width = 560.dp, scrollContent = false) {
        // The current category (scrolled into view), never Close or the Find field: Up from the first row reaches Find.
        FocusOnOpen(selected = "catdlg:$selected", skip = { it == "catdlg:close" }) {
            val index = entries.indexOfFirst { it is CatPickerEntry.Item && it.cat.id == selected }
            if (index >= 0) catList.scrollToItem(index)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
            PillButton("Close", onDismiss, focusRequester = first, key = "catdlg:close", compact = true)
        }
        if (cats.size > 20) {
            TvTextField(find, { find = it }, "Find category", Modifier.fillMaxWidth())
        }
        LazyColumn(
            Modifier.fillMaxWidth().heightIn(max = 420.dp),
            state = catList,
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            items(entries, key = { it.key }) { entry ->
                when (entry) {
                    is CatPickerEntry.Header -> Text(
                        entry.title,
                        color = Palette.dim, fontSize = Type.caption, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                    )
                    is CatPickerEntry.Item -> {
                        val c = entry.cat
                        ListRow(
                            if (c.id.startsWith("__")) c.name else ProviderNames.clean(c.name),
                            onClick = { onPick(c.id) },
                            selected = selected == c.id,
                            key = "catdlg:${c.id}",
                            trailing = counts(c.id)?.toString(),
                            icon = when {
                                c.id == UiState.FAV -> Icons.Filled.Star
                                c.id in pinnedIds -> Icons.Filled.Place
                                c.id.startsWith(LANG) -> RelayIcons.Language
                                c.id.startsWith(CuratedLists.PREFIX) -> Icons.AutoMirrored.Filled.List
                                c.id == selected -> Icons.Filled.ArrowDropDown
                                else -> null
                            },
                        )
                    }
                }
            }
        }
    }
}

/**
 * The first titles of each row, worked out off the screen thread in one go and kept in [UiState.browseHeads]
 * until the library, the profile or a row's rules change. Rows with nothing in them are left out.
 */
@Composable
private fun <T> rememberRowHeads(
    page: String,
    rows: List<BrowseRow>,
    queries: List<TitleQuery>,
    generation: Long,
    source: dev.relay.tv.data.TitleSource<T>,
): List<Pair<BrowseRow, List<T>>>? {
    val app = RelayApp.instance
    val ui = app.ui
    val pid = app.session.profileId
    // Profile and approvals are part of the key, even when two kids are the same age.
    val approvals = app.catalog.kidsApprovals()
    val inputs = listOf(pid, generation, rows, queries, approvals)
    val build = remember(page, inputs) { ProfileRowBuild(pid) }
    val currentBuild by androidx.compose.runtime.rememberUpdatedState(build)
    val memory = LocalFocusMemory.current
    // Kept across changes of the inputs: when languages or artwork arrive (langVersion), the rows on
    // screen stay until the new ones are ready. Emptying them took the focused card away, and Android
    // TV then put focus in the sidebar.
    @Suppress("UNCHECKED_CAST")
    var heads by remember(page, pid) {
        mutableStateOf(ui.browseHeads[page]?.takeIf { (it.first as? List<*>)?.firstOrNull() == pid }?.second as List<Pair<BrowseRow, List<T>>>?)
    }
    LaunchedEffect(page, inputs) {
        @Suppress("UNCHECKED_CAST")
        val kept = ui.browseHeads[page]?.takeIf { it.first == inputs }?.second as List<Pair<BrowseRow, List<T>>>?
        if (kept != null) {
            heads = kept
            return@LaunchedEffect
        }
        val t0 = System.currentTimeMillis()
        val built = withContext(Dispatchers.Default) {
            rows.zip(queries).map { (r, q) -> r to buildTitleHead(source, q) { ensureActive() } }.filter { it.second.isNotEmpty() }
        }
        if (!build.canPublish(app.session.profileId, currentBuild) || app.catalog.kidsApprovals() != approvals) {
            return@LaunchedEffect
        }
        @Suppress("UNCHECKED_CAST")
        ui.browseHeads[page] = inputs to (built as List<Pair<BrowseRow, List<Any?>>>)
        heads = built
        keepFocusInRows(memory, page, built)
        dev.relay.tv.data.AppLog.d("Library", "$page rows: ${built.size} in ${System.currentTimeMillis() - t0} ms")
    }
    return heads
}

/**
 * After new rows replace the old ones: when the card that had focus is no longer in them, focus goes
 * to its row (or the first row) instead of being lost.
 */
private fun <T> keepFocusInRows(memory: FocusMemory, page: String, rows: List<Pair<BrowseRow, List<T>>>) {
    val prefix = if (page == "movie") "mv" else "sr"
    val key = memory.lastKey ?: return
    if (!key.startsWith("$prefix:")) return
    // "mv:<row>:<id>", where the row itself can hold colons ("cat:12", "lang:hi").
    val rest = key.removePrefix("$prefix:")
    val rowId = rest.substringBeforeLast(':', "")
    val id = rest.substringAfterLast(':')
    if (rowId.isEmpty()) return
    val row = rows.firstOrNull { it.first.id == rowId }
    val stillThere = row?.second?.any { titleId(it)?.toString() == id } == true
    if (stillThere) return
    val target = row ?: rows.firstOrNull() ?: return
    val fallback = "$prefix:${target.first.id}:"
    memory.scheduleRestore(target.second.firstNotNullOfOrNull { titleId(it) }?.let { "$fallback$it" }, fallback)
}

private fun titleId(t: Any?): Int? = when (t) {
    is dev.relay.tv.data.Movie -> t.id
    is dev.relay.tv.data.Series -> t.id
    else -> null
}

/**
 * The Movies or Series page: the focused title large at the top, then rows (Recently added, Top rated,
 * your languages, genres, lists, pinned categories), each ending in "See all ›". Browse ▾ lists every
 * category. Up and Down move between rows, Left and Right along one.
 */
@Composable
private fun <T> BrowseRowsPage(
    rows: List<Pair<BrowseRow, List<T>>>?,
    focusPrefix: String,
    loading: String,
    hero: HeroFocus?,
    listState: androidx.compose.foundation.lazy.LazyListState,
    railState: (BrowseRow) -> androidx.compose.foundation.lazy.LazyListState,
    onBrowseAll: () -> Unit,
    onBrowse: () -> Unit,
    onFilter: () -> Unit,
    onSeeAll: (BrowseRow) -> Unit,
    itemId: (T) -> Int,
    /** Kids profiles: round character icons above the rows. */
    top: (@Composable () -> Unit)? = null,
    card: @Composable (T, BrowseRow, Dp) -> Unit,
) {
    val tv = rememberIsTv()
    val memory = LocalFocusMemory.current
    androidx.compose.runtime.DisposableEffect(memory, rows, tv) {
        if (tv) memory.prepareRestore = restore@{ target ->
            val data = rows ?: return@restore
            val rowId = when {
                target.startsWith("$focusPrefix:") -> target.removePrefix("$focusPrefix:").substringBeforeLast(':')
                target.startsWith("seeall:") -> target.removePrefix("seeall:")
                else -> return@restore
            }
            val rowIndex = data.indexOfFirst { it.first.id == rowId }
            if (rowIndex < 0) return@restore
            val (row, items) = data[rowIndex]
            val index = if (target.startsWith("seeall:")) items.size
                else items.indexOfFirst { itemId(it).toString() == target.substringAfterLast(':') }
            if (index < 0) return@restore
            if (listState.layoutInfo.visibleItemsInfo.none { it.key == "row:$rowId" }) {
                listState.scrollToItem(rowIndex + if (top != null) 1 else 0)
            }
            railState(row).scrollToItem(index)
        }
        onDispose { if (tv) memory.prepareRestore = null }
    }
    val firstRowId = rows?.firstOrNull()?.first?.id
    val cardWidth = if (tv) 120.dp else 150.dp
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val portrait = maxWidth < 520.dp
        val side = if (portrait) 16.dp else 48.dp
        // On a TV the hero and the chip bar under it share the 30% that the hero alone takes on Home, so a full
        // row of posters and the top of the next row show above the fold (U-13; measured in the 1080p gallery).
        val heroHeight = if (tv) maxHeight * 0.30f - TV_CHIP_BAR else if (portrait) (maxHeight * 0.28f).coerceIn(140.dp, 210.dp) else (maxHeight * 0.38f).coerceIn(120.dp, 170.dp)
        Column(Modifier.fillMaxSize()) {
            HomeHero(hero, heroHeight, compact = !tv)
            if (tv) {
                BrowseChipBar(
                    side = side,
                    tv = true,
                    hasTop = top != null,
                    atTop = listState.firstVisibleItemIndex == 0,
                    firstRowId = firstRowId,
                    onBrowseAll = onBrowseAll,
                    onBrowse = onBrowse,
                    onFilter = onFilter,
                )
            }
            TvTopRowPivot(enabled = tv, topInset = 6.dp) {
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth().tvRowListKeyNav(tv, listState).fadeEdges(
                        top = if (tv) 6.dp else 20.dp,
                        bottom = if (tv) 12.dp else 28.dp,
                    ).testTag("browse-rows"),
                    state = listState,
                    contentPadding = PaddingValues(top = if (tv) 6.dp else 4.dp, bottom = if (tv) 180.dp else 48.dp),
                ) {
                    if (top != null) {
                        item(key = "characters") {
                            CompositionLocalProvider(LocalRowPivotKey provides "characters") { top() }
                        }
                    }
                    if (!tv) {
                        item(key = "browse") {
                            BrowseChipBar(
                                side = side,
                                tv = false,
                                hasTop = top != null,
                                atTop = listState.firstVisibleItemIndex == 0,
                                firstRowId = firstRowId,
                                onBrowseAll = onBrowseAll,
                                onBrowse = onBrowse,
                                onFilter = onFilter,
                            )
                        }
                    }
                    if (rows == null) {
                        item(key = "loading") { Text(loading, Modifier.padding(start = side), color = Palette.dim, fontSize = Type.body) }
                    } else {
                        rows.forEach { (row, items) ->
                            val itemKey = "row:${row.id}"
                            item(key = itemKey, contentType = "poster-rail") {
                                CompositionLocalProvider(LocalRowPivotKey provides itemKey) {
                                    Rail(
                                        row.label, items, key = { itemId(it) }, state = railState(row),
                                        headerAction = if (!tv) ({
                                            PillButton("See all", { onSeeAll(row) }, key = "seeall-header:${row.id}", compact = true)
                                        }) else null,
                                        footer = if (tv) ({ SeeAllCard(row, cardWidth) { onSeeAll(row) } }) else null,
                                    ) { t -> card(t, row, cardWidth) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BrowseChipBar(
    side: Dp,
    tv: Boolean,
    hasTop: Boolean,
    atTop: Boolean,
    firstRowId: String?,
    onBrowseAll: () -> Unit,
    onBrowse: () -> Unit,
    onFilter: () -> Unit,
) {
    val memory = LocalFocusMemory.current
    LazyRow(
        contentPadding = PaddingValues(horizontal = side, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .padding(top = if (tv) 2.dp else 0.dp, bottom = if (tv) 6.dp else 12.dp)
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown || e.key != Key.DirectionDown || firstRowId == null) false
                else {
                    (hasTop && atTop &&
                        memory.focusFirstMatching { it.startsWith("chm:") || it.startsWith("chs:") }) ||
                        memory.focusFirstMatching { it.startsWith("mv:$firstRowId:") || it.startsWith("sr:$firstRowId:") } ||
                        memory.focusFirstMatching { !it.startsWith("sp:") && !it.startsWith("chm:") && !it.startsWith("chs:") }
                }
            },
    ) {
        item(key = "sp:all") { Chip("Browse all", false, "sp:all") { onBrowseAll() } }
        item(key = "sp:browse") { Chip("Categories ▾", false, "sp:browse") { onBrowse() } }
        item(key = "sp:filter") { Chip("Filter ▾", false, "sp:filter") { onFilter() } }
    }
}

@Composable
private fun SeeAllCard(row: BrowseRow, width: Dp = 150.dp, onClick: () -> Unit) {
    Focusable(onClick, Modifier.width(width).aspectRatio(2f / 3f), key = "seeall:${row.id}") { f ->
        Box(
            Modifier.fillMaxSize().background(if (f) Palette.surface2 else Palette.surface),
            contentAlignment = Alignment.Center,
        ) {
            Text("See all ›", color = if (f) Palette.accent else Palette.text, fontSize = Type.bodyLarge, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** Round character icons (Watch again and the child's age rows) at the top of a kids profile's page. */
@Composable
private fun <T> CharacterRow(
    items: List<T>,
    name: (T) -> String,
    image: (T) -> String?,
    key: (T) -> String,
    onClick: (T) -> Unit,
) {
    if (items.isEmpty()) return
    val side = if (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 520) 16.dp else 48.dp
    RowPivotItem {
        LazyRow(
            contentPadding = PaddingValues(start = side, end = side, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            items(items, key = key) { t ->
                Column(Modifier.width(108.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Focusable(
                        { onClick(t) }, Modifier.size(96.dp), key = key(t),
                        shape = androidx.compose.foundation.shape.CircleShape, scaleOnFocus = 1.08f,
                    ) { _ ->
                        Box(Modifier.fillMaxSize().background(Palette.surface2), contentAlignment = Alignment.Center) {
                            Text(initials(name(t)), color = Palette.dim, fontSize = Type.title, fontWeight = FontWeight.Bold)
                            image(t)?.takeIf { it.isNotBlank() }?.let {
                                val ctx = LocalContext.current
                                val req = remember(it) {
                                    coil.request.ImageRequest.Builder(ctx).data(it).size(200, 200).crossfade(false).build()
                                }
                                coil.compose.AsyncImage(
                                    req, contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }
                    Text(
                        TitleParts.parse(name(t)).title.clip(28), Modifier.padding(top = 6.dp),
                        color = Palette.text, fontSize = Type.label, maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** The height the TV chip bar (Browse all, Categories, Filter) takes under the hero on Movies and Series. */
private val TV_CHIP_BAR = 50.dp
