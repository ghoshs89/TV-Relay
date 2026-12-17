package dev.relay.tv.ui

import android.os.SystemClock
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Star
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import dev.relay.tv.RelayApp
import dev.relay.tv.data.Category
import dev.relay.tv.data.Channel
import dev.relay.tv.data.EpgEntry
import dev.relay.tv.data.FavItem
import dev.relay.tv.data.ProviderNames
import dev.relay.tv.data.ChannelVersions
import dev.relay.tv.data.AppLog
import dev.relay.tv.data.DeviceTier
import androidx.compose.foundation.layout.heightIn
import dev.relay.tv.data.LanguageDetector
import dev.relay.tv.data.Langs
import dev.relay.tv.player.Playback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import dev.relay.tv.data.ChannelGroup
import dev.relay.tv.data.ContentKinds
import dev.relay.tv.data.LiveQuery
import dev.relay.tv.data.LiveSelection
import dev.relay.tv.data.Store
import dev.relay.tv.data.buildLiveList
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private sealed interface CatRow {
    /** Unique in the list: a pinned category also appears again under its country. */
    val lazyKey: String

    data class Item(
        val id: String, val label: String, val count: Int?, val indent: Boolean = false, val pinned: Boolean = false,
        val icon: ImageVector? = null,
    ) : CatRow {
        override val lazyKey: String get() = (if (pinned) "pin:" else "lc:") + id
    }

    data class Header(val key: String, val label: String, val count: Int, val open: Boolean) : CatRow {
        override val lazyKey: String get() = "lh:$key"
    }
}

@Composable
fun LiveTab() {
    val app = RelayApp.instance
    val ui = app.ui
    val catalog = app.catalog
    val store = app.store
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // Both counters: the Recently watched list follows the history.
    val version = store.version.intValue + store.historyVersion.intValue
    val pid = app.session.profileId
    val restrict = app.session.restrict(store.settings)
    val relayKeys = useRelayKeyboard()

    // Reopen on the category used last time (once per profile session), and keep it saved.
    LaunchedEffect(Unit) {
        if (!ui.liveRestored) {
            ui.liveRestored = true
            // First visit: start on a short list (favourites, then recent) rather than every channel.
            ui.liveCat = store.lastLiveCat(pid) ?: when {
                store.favs(pid).any { it.kind == "live" } -> UiState.FAV
                store.history(pid).any { it.kind == "live" } -> UiState.HISTORY
                else -> ui.liveCat
            }
        }
    }
    LaunchedEffect(ui.liveCat) {
        store.setLastLiveCat(pid, ui.liveCat)
        AppLog.d("Live", "Category ${ui.liveCat}")
    }

    val groups = store.channelCustom.groups
    val pinned = store.pinnedCats
    val st = store.settings
    val rank = app.session.langRank(st)
    val hidden = st.hiddenCats
    // Kids profiles: only categories whose name and type suit the child's age (channels are checked one by one too).
    val kidsAge = catalog.kidsGate()
    // Kids profiles: only categories holding a channel a parent allowed (each channel is checked too).
    val kidsAllowed = app.session.profile?.takeIf { it.kids }?.kidsChannels
    // Which categories hold an allowed channel means looking at every channel, so it is worked out off the
    // screen thread (it stalled this page for seconds); until then a kids profile sees no categories (fail-closed).
    val liveCats = catalog.liveCats
    val liveChannels = catalog.channels
    val kidsCats by produceState<Set<String>?>(null, kidsAge, kidsAllowed, liveChannels) {
        value = if (kidsAge == null) null
        else withContext(Dispatchers.Default) {
            liveChannels.filter { ch -> catalog.channelMinAge(ch.id) != null }.mapTo(HashSet()) { it.categoryId }
        }
    }
    val allCats = remember(liveCats, restrict, kidsAge, kidsCats) {
        val withAllowed = if (kidsAge == null) null else kidsCats.orEmpty()
        liveCats.filter { c -> !(restrict && c.adult) && (withAllowed == null || c.id in withAllowed) }
    }
    val allGroups = remember(allCats) { LiveBrowse.group(allCats) }
    // Categories hidden one by one or with their whole country (Settings → Manage categories).
    val hiddenIds: Set<String> = remember(allCats, allGroups, hidden) {
        buildSet {
            allCats.forEach { if ("live:${it.id}" in hidden) add(it.id) }
            allGroups?.forEach { g -> if ("livegroup:${g.key}" in hidden) g.cats.forEach { add(it.id) } }
        }
    }
    val providerCats = remember(allCats, hiddenIds) { allCats.filter { it.id !in hiddenIds } }
    // Countries and categories in your languages first; nothing else is removed.
    val countries = remember(allGroups, hiddenIds, rank, catalog.langVersion) {
        allGroups
            ?.filter { g -> "livegroup:${g.key}" !in hidden }
            ?.map { g -> g.copy(cats = g.cats.filter { it.id !in hiddenIds }.sortedBy { rank.rank(catalog.liveCatLang(it.id)) }) }
            ?.filter { it.cats.isNotEmpty() }
            ?.sortedBy { g -> rank.rank(LanguageDetector.ofCode(g.key) ?: LanguageDetector.ofCategory(g.label)) }
    }
    // Counted once when the library is indexed, not on every recomposition.
    val langCounts = remember(catalog.channels, catalog.langVersion) { catalog.channelLangCounts }
    val langOrder = app.session.langOrder(st)
    val shortName: Map<String, String> = remember(providerCats, countries) {
        countries?.flatMap { g -> g.cats.map { it.id to it.name } }?.toMap() ?: providerCats.associate { it.id to it.name }
    }
    val selectedCountry = countries?.firstOrNull { g -> g.cats.any { it.id == ui.liveCat } }?.key
    // null = follow the selected category; "" = all collapsed; otherwise the open country.
    val openCountry = when (val c = ui.liveCountry) {
        null -> selectedCountry
        "" -> null
        else -> c
    }

    val byCat = catalog.channelsByCat
    val rows: List<CatRow> = remember(providerCats, countries, shortName, openCountry, pinned, groups, langCounts, langOrder, byCat) {
      buildList {
        pinned.forEach { id ->
            if (providerCats.any { it.id == id }) {
                val g = countries?.firstOrNull { gr -> gr.cats.any { it.id == id } }
                val prefix = if (g != null && g.key != "__other") "${g.label} · " else ""
                add(CatRow.Item(id, "$prefix${ProviderNames.clean(shortName[id] ?: id)}", byCat[id]?.size, pinned = true, icon = Icons.Filled.Place))
            }
        }
        groups.forEach { add(CatRow.Item("${ChannelEdits.GROUP}${it.id}", it.name, it.channelIds.size, icon = Icons.Filled.List)) }
        // By language: Bangladesh sits right under Bengali.
        Langs.viewOrder(langOrder).forEach { k ->
            val n = langCounts[k] ?: 0
            if (n > 0) add(CatRow.Item("$LANG$k", Langs.label(k), n, icon = RelayIcons.Language))
        }
        if (countries == null) {
            providerCats.forEach { add(CatRow.Item(it.id, ProviderNames.clean(it.name), byCat[it.id]?.size)) }
        } else {
            countries.forEach { g ->
                val open = g.key == openCountry
                add(CatRow.Header(g.key, g.label, g.cats.size, open))
                if (open) g.cats.forEach { add(CatRow.Item(it.id, ProviderNames.clean(it.name), byCat[it.id]?.size, indent = true)) }
            }
        }
    }
    }

    val cat = ui.liveCat
    val sort = remember(cat, version) { store.liveSort(cat) }
    val favSet = remember(version, pid) { store.favs(pid).filter { it.kind == "live" }.map { it.id }.toSet() }
    val selection = remember(cat, version, pid, groups) { liveSelection(store, pid, cat, groups) }
    // Several versions of one channel (HD, FHD, backup) show once, unless you list them yourself.
    val merge = st.mergeVariants && cat != UiState.FAV && cat != UiState.HISTORY && !cat.startsWith(ChannelEdits.GROUP)
    // Typing in Find rebuilds the list once you pause, not after every letter.
    val find = rememberDebounced(ui.liveFind, DeviceTier.current.findPauseMs) { it.isEmpty() }
    val kindCounts = remember(catalog.channels, catalog.langVersion) { catalog.channelKindCounts }
    val availableKinds = remember(kindCounts) { ContentKinds.LIVE_ORDER.filter { (kindCounts[it] ?: 0) > 0 } }
    val activeKind = ui.liveKind?.takeIf { it in availableKinds }
    val kidsChannelSet = catalog.kidsChannels()
    val query = LiveQuery(
        cat = cat, selection = selection, sort = sort, filters = ui.liveFilters, find = find,
        blockedCats = if (restrict) catalog.adultCats else emptySet(), hiddenCats = hiddenIds,
        langOrder = langOrder, merge = merge,
        favIds = if (sort == 3 || selection is LiveSelection.Favourites) favSet.toList() else emptyList(),
        preferred = st.preferredVersions,
        kind = activeKind,
        kidsAge = kidsAge,
        kidsChannels = if (kidsAge != null) kidsChannelSet else emptySet(),
    )
    // The list is built off the screen thread. A new query cancels the one still running, and the
    // previous list stays up until the new one is ready.
    // A parent's change to the allowed channels rebuilds the list too.
    LaunchedEffect(query, catalog.channels, catalog.langVersion, kidsChannelSet) {
        val t = SystemClock.elapsedRealtime()
        val built = withContext(Dispatchers.Default) { buildLiveList(catalog.liveData, query) { ensureActive() } }
        ui.liveResult = built
        val ms = SystemClock.elapsedRealtime() - t
        AppLog.d("Live", "Channel list for $cat: ${ms} ms, ${built.channels.size} shown")
        // Slow list building is what makes a TV feel frozen; log it when it happens.
        if (ms > 150) AppLog.w("Live", "Channel list for $cat took $ms ms off the screen thread (${built.baseSize} channels, ${built.channels.size} shown)")
    }
    val shown = ui.liveResult?.takeIf { it.query == query }
    val channels: List<Channel> = shown?.channels ?: emptyList()
    // Providers that don't number channels would leave an empty column; leave it out then.
    val showNumbers = remember(channels) { channels.any { it.num > 0 } }
    val focused = remember { mutableStateOf<Channel?>(null) }
    var infoChannel by remember { mutableStateOf<Channel?>(null) }
    val isTv = rememberIsTv()
    var finding by remember { mutableStateOf(false) }

    val isProviderCat = providerCats.any { it.id == ui.liveCat }
    val isPinned = ui.liveCat in pinned
    var catPickerOpen by remember { mutableStateOf(false) }
    var filtersOpen by remember { mutableStateOf(false) }

    val selectedCatLabel = remember(cat, shortName, groups, activeKind) {
        when {
            activeKind != null && cat == UiState.ALL -> ContentKinds.label(activeKind)
            cat == UiState.FAV -> "Favourites"
            cat == UiState.HISTORY -> "Recent"
            cat == UiState.ALL -> "All"
            cat.startsWith(LANG) -> Langs.label(cat.removePrefix(LANG))
            cat.startsWith(ChannelEdits.GROUP) -> groups.firstOrNull { "${ChannelEdits.GROUP}${it.id}" == cat }?.name ?: "Group"
            else -> ProviderNames.clean(shortName[cat] ?: providerCats.firstOrNull { it.id == cat }?.name ?: "Category")
        }
    }
    val inSubCat = (cat != UiState.FAV && cat != UiState.HISTORY && cat != UiState.ALL) || activeKind != null

    androidx.activity.compose.BackHandler(enabled = LocalFocusEnabled.current && ui.liveGrid) { ui.liveGrid = false }
    // TV: Back from deep in the channel list goes to the top bar first (on the current chip); the next Back
    // goes to the sidebar on Home.
    var inChannelList by remember { mutableStateOf(false) }
    val liveMemory = LocalFocusMemory.current
    val currentChip = when {
        activeKind != null -> null
        cat == UiState.FAV -> "tb:fav"
        cat == UiState.HISTORY -> "tb:hist"
        cat == UiState.ALL -> "tb:all"
        else -> null
    }
    androidx.activity.compose.BackHandler(enabled = LocalFocusEnabled.current && isTv && !ui.liveGrid && inChannelList) {
        scope.launch { ui.liveChList.scrollToItem(0) }
        val chip = currentChip
        if (!(chip != null && liveMemory.focusFirstMatching { it == chip }) && !liveMemory.focusFirstMatching { it.startsWith("tb:") }) {
            inChannelList = false
        }
    }
    val channelRequesters = remember { HashMap<Int, FocusRequester>() }
    val letters = shown?.letters.orEmpty()
    val showLetters = sort == 2 && letters.isNotEmpty() && !ui.liveGrid

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val narrow = maxWidth < 600.dp
        val portraitGuide = !isTv && narrow && maxHeight > maxWidth
        val showPanel = (isTv || !narrow) && (isTv || focused.value != null)
        val side = if (narrow) 16.dp else 32.dp
        val panelWidth = (maxWidth * 0.34f).coerceIn(240.dp, 360.dp)
        // Up from the first channel (or the first guide row, even a far-right programme) goes to the A–Z
        // strip if shown, else the active top chip, never the sidebar. Down from the chips goes to the strip.
        val liveMemory = LocalFocusMemory.current
        val activeChip = when {
            inSubCat -> "tb:cats"
            cat == UiState.FAV -> "tb:fav"
            cat == UiState.HISTORY -> "tb:hist"
            else -> "tb:all"
        }
        val focusTop: () -> Boolean = {
            val letter = letters.firstOrNull()?.first
            (showLetters && letter != null && liveMemory.focusFirstMatching { it == "az:$letter" }) ||
                liveMemory.focusFirstMatching { it == activeChip }
        }
        val upFromFirstRow: (androidx.compose.ui.input.key.KeyEvent) -> Boolean = { e ->
            val first = channels.firstOrNull()
            val last = liveMemory.lastKey
            isTv && e.type == KeyEventType.KeyDown && e.key == Key.DirectionUp && first != null && last != null &&
                LiveBrowse.isFirstRowKey(last, first.id.toString()) && focusTop()
        }
        Column(Modifier.fillMaxSize().padding(start = side, end = side, bottom = 12.dp)) {
            // Horizontally scrollable slim bar so all 7 controls stay reachable at 360 dp:
            // Favourites, Recent, All, Categories ▾, Sort & filter ▾, Guide, Find.
            LazyRow(
                Modifier
                    .fillMaxWidth()
                    .onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown || e.key != Key.DirectionDown || channels.isEmpty()) false
                        else if (ui.liveGrid) {
                            val first = channels.getOrNull(ui.guideList.firstVisibleItemIndex)
                            isTv && first != null && liveMemory.focusFirstMatching { it == "gch:${first.id}" }
                        } else if (showLetters) letters.firstOrNull()?.let { (l, _) -> liveMemory.focusFirstMatching { it == "az:$l" } } == true
                        else {
                            val target = channelRequesters[ui.liveChList.firstVisibleItemIndex] ?: channelRequesters.values.firstOrNull()
                            target != null && runCatching { target.requestFocus() }.isSuccess
                        }
                    },
                contentPadding = PaddingValues(top = 4.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "tb:fav") {
                    Chip("Favourites", cat == UiState.FAV && activeKind == null, "tb:fav") {
                        ui.liveCat = UiState.FAV; ui.liveKind = null; ui.liveFind = ""; scope.launch { ui.liveChList.scrollToItem(0) }
                    }
                }
                item(key = "tb:hist") {
                    Chip("Recent", cat == UiState.HISTORY && activeKind == null, "tb:hist") {
                        ui.liveCat = UiState.HISTORY; ui.liveKind = null; ui.liveFind = ""; scope.launch { ui.liveChList.scrollToItem(0) }
                    }
                }
                item(key = "tb:all") {
                    Chip("All", cat == UiState.ALL && activeKind == null, "tb:all") {
                        ui.liveCat = UiState.ALL; ui.liveKind = null; ui.liveFind = ""; scope.launch { ui.liveChList.scrollToItem(0) }
                    }
                }
                item(key = "tb:cats") {
                    Chip(if (inSubCat) "$selectedCatLabel ▾" else "Categories ▾", inSubCat, "tb:cats") { catPickerOpen = true }
                }
                item(key = "tb:filters") {
                    val active = ui.liveFilters.size + (if (sort != 0) 1 else 0)
                    Chip(if (active > 0) "Sort & filter ($active) ▾" else "Sort & filter ▾", active > 0, "tb:filters") { filtersOpen = true }
                }
                if (isTv) {
                    // Two segments, the current one ticked (one "✓ List view" chip read as on while the guide showed).
                    item(key = "tb:list") {
                        Chip("List", !ui.liveGrid, "tb:list") { ui.liveGrid = false }
                    }
                    item(key = "tb:grid") {
                        Chip("Guide", ui.liveGrid, "tb:grid") { ui.liveGrid = true }
                    }
                    item(key = "tb:find") {
                        Chip(if (ui.liveFind.isBlank()) "Find" else "Find: ${ui.liveFind}", ui.liveFind.isNotBlank(), "tb:find") { finding = true }
                    }
                }
                if (ui.liveFind.isNotBlank()) item(key = "tb:clear") { Chip("Clear", false, "tb:clear") { ui.liveFind = "" } }
            }

            if (!isTv) {
                LazyRow(
                    Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item(key = "tb:channels") {
                        Chip("Channels", !ui.liveGrid, "tb:channels") { ui.liveGrid = false }
                    }
                    item(key = "tb:grid") {
                        Chip("Guide", ui.liveGrid, "tb:grid") { ui.liveGrid = true }
                    }
                    item(key = "tb:find") {
                        Chip("Find", ui.liveFind.isNotBlank(), "tb:find") { finding = true }
                    }
                }
            }

            // A–Z quick jump strip when sorted by name in list mode.
            if (showLetters) {
                LazyRow(
                    Modifier.onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown || e.key != Key.DirectionDown) false
                        else {
                            val target = channelRequesters[ui.liveChList.firstVisibleItemIndex] ?: channelRequesters.values.firstOrNull()
                            target != null && runCatching { target.requestFocus() }.isSuccess
                        }
                    },
                    contentPadding = PaddingValues(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(letters) { (letter, index) ->
                        Chip(letter, false, "az:$letter", compact = true) {
                            scope.launch { ui.liveChList.scrollToItem(index) }
                        }
                    }
                }
            }

            // Main content area: 2-pane on TV/wide screens, full-width list on narrow portrait phones.
            if (shown == null) {
                EmptyState("Loading channels…", Modifier.weight(1f))
            } else if (channels.isEmpty()) {
                EmptyState(
                    when {
                        kidsAllowed != null && kidsAllowed.isEmpty() ->
                            "No channels yet. A parent chooses them in Settings → Profiles & parental controls → Live TV channels."
                        shown.baseSize > 0 -> "No channels match these filters."
                        ui.liveCat == UiState.FAV -> "No favourite channels yet. Tap ☆ or hold a channel."
                        ui.liveCat == UiState.HISTORY -> "Channels you watch will show up here."
                        catalog.loading -> "Loading… ${catalog.progress?.text.orEmpty()}"
                        else -> "No channels in this category."
                    },
                    Modifier.weight(1f),
                )
            } else if (ui.liveGrid) {
                if (portraitGuide) {
                    GuideAgenda(channels, Modifier.weight(1f).fillMaxWidth())
                } else {
                    GuideGrid(channels, Modifier.weight(1f).fillMaxWidth().onPreviewKeyEvent(upFromFirstRow))
                }
            } else {
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    LazyColumn(
                        Modifier.weight(1f).fillMaxHeight().fadeEdges().onPreviewKeyEvent(upFromFirstRow)
                            .onFocusChanged { inChannelList = it.hasFocus },
                        state = ui.liveChList,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        contentPadding = PaddingValues(vertical = 8.dp),
                    ) {
                        itemsIndexed(channels, key = { _, c -> c.id }, contentType = { _, _ -> "channel" }) { i, ch ->
                            val rowRequester = remember(ch.id) { FocusRequester() }
                            DisposableEffect(i, rowRequester) {
                                channelRequesters[i] = rowRequester
                                onDispose { if (channelRequesters[i] === rowRequester) channelRequesters.remove(i) }
                            }
                            ChannelRow(
                                ch,
                                fav = ch.id in favSet,
                                showNumber = showNumbers,
                                onFocused = { focused.value = ch },
                                // The ☆ at the end of the row (Right from the row), or hold OK on the row.
                                onToggleFav = {
                                    if (pid != null) {
                                        val added = dev.relay.tv.data.Favourites.toggleChannel(store, pid, ch.id, ch.name, ch.logo)
                                        Toast.makeText(ctx, dev.relay.tv.data.Favourites.message(added), Toast.LENGTH_SHORT).show()
                                    }
                                },
                                onInfo = if (!isTv) ({ if (narrow) infoChannel = ch else focused.value = ch }) else null,
                                focusRequester = rowRequester,
                                onClick = { Playback.live(ctx, channels, i) },
                            )
                        }
                    }
                    // Phones in portrait open ChannelDetails via the row's Info button; TVs/wide keep it beside the list.
                    if (showPanel) {
                        Spacer(Modifier.width(16.dp))
                        ChannelPanel(
                            focused,
                            // The list has 8 dp of padding above and below: the panel lines up with its rows.
                            Modifier.width(panelWidth).fillMaxHeight().padding(vertical = 8.dp),
                            groupId = ui.liveCat.takeIf { it.startsWith(ChannelEdits.GROUP) }?.removePrefix(ChannelEdits.GROUP),
                        )
                    }
                }
            }
        }
    }

    infoChannel?.let { ch ->
        val closeFocus = remember { FocusRequester() }
        TvDialog({ infoChannel = null }, width = 520.dp, scrollContent = false) {
            FocusOnOpen(skip = { it == "chinfo:close" })
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Channel info", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
                PillButton("Close", { infoChannel = null }, focusRequester = closeFocus, key = "chinfo:close", compact = true)
            }
            Column(Modifier.fillMaxWidth().heightIn(max = 540.dp)) {
                ChannelDetails(
                    ch,
                    groupId = ui.liveCat.takeIf { it.startsWith(ChannelEdits.GROUP) }?.removePrefix(ChannelEdits.GROUP),
                    inDialog = true,
                )
            }
        }
    }

    if (filtersOpen) {
        val first = remember { FocusRequester() }
        TvDialog({ filtersOpen = false }, width = 560.dp, scrollContent = false) {
            FocusOnOpen(selected = "lf:sort", skip = { it == "lf:done" })
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Sort & filter", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
                PillButton("Done", { filtersOpen = false }, focusRequester = first, key = "lf:done", compact = true)
            }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                item(key = "lf:sort") {
                    ListRow(
                        "Sort", {
                            store.setLiveSort(ui.liveCat, (sort + 1) % LiveBrowse.SORTS.size)
                            scope.launch { ui.liveChList.scrollToItem(0) }
                        },
                        key = "lf:sort", trailing = LiveBrowse.SORTS[sort.coerceIn(0, LiveBrowse.SORTS.size - 1)],
                    )
                }
                if (isProviderCat) item(key = "lf:pin") {
                    ListRow(
                        if (isPinned) "Unpin this category" else "Pin this category to the top", {
                            store.pinnedCats = if (isPinned) pinned - ui.liveCat else pinned + ui.liveCat
                        },
                        key = "lf:pin", selected = isPinned,
                    )
                }
                item(key = "lf:stream") { Text("Streams", color = Palette.dim, fontSize = Type.small, modifier = Modifier.padding(top = 6.dp)) }
                items(listOf(LiveBrowse.F_HD to "HD / 4K", LiveBrowse.F_CATCHUP to "Catch-up", LiveBrowse.F_GUIDE to "Has guide"), key = { "lf:${it.first}" }) { (f, label) ->
                    val on = f in ui.liveFilters
                    ListRow(label, { ui.liveFilters = if (on) ui.liveFilters - f else ui.liveFilters + f }, key = "lf:$f", selected = on, trailing = if (on) "✓" else null)
                }
                if (ui.liveFilters.isNotEmpty() || sort != 0) {
                    item(key = "lf:clear") {
                        ListRow(
                            "Clear filters", {
                                ui.liveFilters = emptySet()
                                if (sort != 0) store.setLiveSort(ui.liveCat, 0)
                            },
                            key = "lf:clear",
                        )
                    }
                }
            }
        }
    }
    if (catPickerOpen) {
        val first = remember { FocusRequester() }
        TvDialog({ catPickerOpen = false }, width = 580.dp, scrollContent = false) {
            // The current topic or category, scrolled into view; never Close.
            val current = if (activeKind != null) "dlg:topic:$activeKind"
                else rows.firstOrNull { it is CatRow.Item && it.id == ui.liveCat }?.let { "dlg:${it.lazyKey}" }
            FocusOnOpen(selected = current, skip = { it == "lcat:close" || it.startsWith("dlg:lh:") && current != null }) {
                val index = rows.indexOfFirst { "dlg:${it.lazyKey}" == current }
                if (index >= 0) ui.liveCatList.scrollToItem(index + (if (availableKinds.isNotEmpty()) availableKinds.size + 2 else 1))
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Live TV categories", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
                PillButton("Close", { catPickerOpen = false }, focusRequester = first, key = "lcat:close", compact = true)
            }
            LazyColumn(
                Modifier.fillMaxWidth().heightIn(max = 460.dp),
                state = ui.liveCatList,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (availableKinds.isNotEmpty()) {
                    item(key = "lcat:hdr:topics") {
                        Text("Topics", color = Palette.dim, fontSize = Type.caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp, bottom = 2.dp))
                    }
                    items(availableKinds, key = { "dlg:topic:$it" }) { kind ->
                        ListRow(
                            ContentKinds.label(kind),
                            onClick = {
                                ui.liveCat = UiState.ALL
                                ui.liveKind = kind
                                ui.liveFind = ""
                                catPickerOpen = false
                                scope.launch { ui.liveChList.scrollToItem(0) }
                            },
                            selected = activeKind == kind,
                            key = "dlg:topic:$kind",
                        )
                    }
                }
                if (rows.isNotEmpty()) {
                    item(key = "lcat:hdr:cats") {
                        Text("Categories & languages", color = Palette.dim, fontSize = Type.caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
                    }
                }
                items(rows, key = { it.lazyKey }) { row ->
                    when (row) {
                        is CatRow.Item -> ListRow(
                            if (row.indent) "   ${row.label}" else row.label,
                            onClick = {
                                ui.liveCat = row.id
                                ui.liveKind = null
                                ui.liveFind = ""
                                catPickerOpen = false
                                scope.launch { ui.liveChList.scrollToItem(0) }
                            },
                            selected = ui.liveCat == row.id && activeKind == null,
                            key = "dlg:${row.lazyKey}",
                            trailing = row.count?.toString(),
                            icon = row.icon,
                        )
                        is CatRow.Header -> ListRow(
                            row.label,
                            onClick = { ui.liveCountry = if (row.open) "" else row.key },
                            key = "dlg:lh:${row.key}",
                            trailing = row.count.toString(),
                            trailingIcon = if (row.open) Icons.Filled.ArrowDropDown else Icons.Filled.KeyboardArrowRight,
                            textColor = Palette.accent2,
                        )
                    }
                }
            }
        }
    }

    if (finding) {
        if (relayKeys) {
            KeyboardDialog(
                label = "Find in this list",
                value = ui.liveFind,
                onValueChange = { ui.liveFind = it },
                password = false,
                onDone = { finding = false },
                onDismiss = { finding = false },
            )
        } else {
            LiveTextDialog("Find in this list", ui.liveFind, { ui.liveFind = it }, onDismiss = { finding = false })
        }
    }
}

private fun liveSelection(store: Store, pid: String, cat: String, groups: List<ChannelGroup>): LiveSelection = when {
    cat == UiState.FAV -> LiveSelection.Favourites(store.favs(pid).filter { it.kind == "live" }.map { it.id })
    cat == UiState.HISTORY ->
        LiveSelection.History(store.history(pid).filter { it.kind == "live" }.mapNotNull { it.streamId.toIntOrNull() })
    cat == UiState.ALL -> LiveSelection.All
    cat.startsWith(LANG) -> LiveSelection.Language(cat.removePrefix(LANG))
    cat.startsWith(ChannelEdits.GROUP) ->
        LiveSelection.Group(groups.firstOrNull { "${ChannelEdits.GROUP}${it.id}" == cat }?.channelIds.orEmpty())
    else -> LiveSelection.Category(cat)
}

@Composable
internal fun Chip(
    label: String,
    on: Boolean,
    key: String,
    compact: Boolean = false,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    Focusable(onClick, key = key, shape = RoundedCornerShape(50), focusRequester = focusRequester, scaleOnFocus = 1.06f) { f ->
        Text(
            if (on && !compact) "✓ $label" else label,
            Modifier
                .background(if (f) Palette.accent else if (on) Palette.surface2 else Palette.surface)
                // On a touch screen a chip is at least as tall and wide as a thumb needs; the label stays centred.
                .defaultMinSize(minWidth = minTouch, minHeight = minTouch)
                .padding(horizontal = if (compact) 10.dp else 14.dp, vertical = 7.dp)
                .wrapContentSize(Alignment.Center),
            color = if (f) Color.Black else if (on) Palette.accent else Palette.text,
            fontSize = Type.caption, maxLines = 1, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

/** System-keyboard version of a live-updating text prompt. */
@Composable
fun LiveTextDialog(title: String, value: String, onValueChange: (String) -> Unit, onDismiss: () -> Unit) {
    val fr = remember { FocusRequester() }
    InitialFocus(fr)
    TvDialog(onDismiss) {
        Text(title, fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        TvTextField(
            value, onValueChange, title, Modifier.fillMaxWidth(),
            focusRequester = fr, autoOpen = true, imeAction = ImeAction.Done, onDone = onDismiss,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PillButton("Done", onDismiss, primary = true)
            PillButton("Clear", { onValueChange("") })
        }
    }
}

@Composable
private fun ChannelRow(
    ch: Channel,
    fav: Boolean,
    showNumber: Boolean,
    onFocused: () -> Unit,
    onToggleFav: () -> Unit,
    onInfo: (() -> Unit)? = null,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    val catalog = RelayApp.instance.catalog
    // Each row loads and shows its own programmes, so one arriving doesn't redraw the whole list.
    val guideRound = catalog.epgVersion
    var loaded by remember(ch.id) { mutableIntStateOf(0) }
    LaunchedEffect(ch.id, guideRound) {
        delay(DeviceTier.current.rowGuideDelayMs) // rows passed while scrolling quickly don't ask the provider
        catalog.prefetchNowNext(ch.id)
        loaded++
    }
    val nn = remember(ch.id, loaded, guideRound, catalog.minute) { catalog.nowNext(ch.id) }
    val tv = rememberIsTv()
    val name = remember(ch.name) { ProviderNames.clean(ch.name) }
    ChannelRowContent(
        ch = ch,
        name = name,
        showNumber = showNumber,
        tv = tv,
        fav = fav,
        nowNext = nn,
        onInfo = onInfo,
        onToggleFav = onToggleFav,
        onFocused = onFocused,
        focusRequester = focusRequester,
        onClick = onClick,
    )
}

@Composable
internal fun ChannelRowContent(
    ch: Channel,
    name: String,
    showNumber: Boolean,
    tv: Boolean,
    fav: Boolean,
    nowNext: Pair<EpgEntry?, EpgEntry?>?,
    onInfo: (() -> Unit)? = null,
    onToggleFav: () -> Unit,
    onFocused: () -> Unit = {},
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
        Focusable(
            onClick,
            Modifier.weight(1f).fillMaxHeight().heightIn(min = 66.dp), // tagged with its key, "ch:<id>"
            key = "ch:${ch.id}",
            shape = RoundedCornerShape(8.dp),
            focusRequester = focusRequester,
            scaleOnFocus = 1.02f,
            onFocused = onFocused,
            onLongClick = onToggleFav,
        ) { f ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 66.dp)
                    .background(if (f) Palette.surface2 else Palette.surface)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showNumber && tv) {
                    Text(
                        if (ch.num > 0) ch.num.toString() else "",
                        Modifier.width(52.dp),
                        color = Palette.dim,
                        fontSize = Type.small,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                Box(
                    Modifier.size(width = if (tv) 76.dp else 44.dp, height = 46.dp).background(Palette.bg, RoundedCornerShape(6.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    LogoImage(ch.logo, Modifier.fillMaxSize().padding(4.dp)) {
                        Text(initials(ch.name), color = Palette.dim, fontSize = Type.small, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.width(if (tv) 14.dp else 8.dp))
                Column(Modifier.weight(1f)) {
                    val title = if (!tv && showNumber && ch.num > 0) "${ch.num} · $name" else name
                    Text(
                        title,
                        Modifier.testTag("channel_row_title"),
                        color = Palette.text,
                        fontSize = Type.bodyLarge,
                        maxLines = if (tv) 1 else 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val cur = nowNext?.first
                    val next = nowNext?.second
                    when {
                        nowNext == null -> {}
                        cur == null && next == null -> Text(
                            "No guide available",
                            Modifier.testTag("channel_row_epg"),
                            color = Palette.dim,
                            fontSize = Type.label,
                        )
                        else -> {
                            val epgText = if (tv && next != null) {
                                "${cur?.title ?: "Nothing on now"}   Next: ${next.title}"
                            } else {
                                cur?.title ?: "Nothing on now"
                            }
                            Text(
                                epgText,
                                Modifier.testTag("channel_row_epg"),
                                color = Palette.text.copy(alpha = 0.8f),
                                fontSize = Type.label,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (cur != null) {
                                val nowSec = System.currentTimeMillis() / 1000
                                val p = ((nowSec - cur.start).toFloat() / (cur.end - cur.start).coerceAtLeast(1)).coerceIn(0f, 1f)
                                Box(Modifier.padding(top = 3.dp).fillMaxWidth(0.6f).height(2.dp).background(Palette.bg)) {
                                    Box(Modifier.fillMaxWidth(p).fillMaxHeight().background(Palette.accent))
                                }
                            }
                        }
                    }
                }
                if (tv && ch.hasArchive) {
                    Text(
                        "CATCH-UP",
                        color = Palette.accent2,
                        fontSize = Type.label,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                    )
                    Spacer(Modifier.width(8.dp))
                }
            }
        }
        if (onInfo != null) {
            Spacer(Modifier.width(6.dp))
            Focusable(
                onInfo,
                Modifier.fillMaxHeight().heightIn(min = 66.dp).width(48.dp), // tagged with its key, "chinfo:<id>"
                key = "chinfo:${ch.id}",
                shape = RoundedCornerShape(8.dp),
                scaleOnFocus = 1.04f,
            ) { f ->
                Box(
                    Modifier.fillMaxSize().background(if (f) Palette.surface2 else Palette.surface),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("i", color = Palette.accent2, fontSize = Type.title, fontWeight = FontWeight.Bold)
                }
            }
        }
        Spacer(Modifier.width(6.dp))
        // One press to add or take off Favourites: Right from the row, then OK.
        Focusable(
            onToggleFav,
            Modifier.fillMaxHeight().heightIn(min = 66.dp).width(if (tv) 66.dp else 48.dp), // tagged with its key, "chfav:<id>"
            key = "chfav:${ch.id}",
            shape = RoundedCornerShape(8.dp),
            scaleOnFocus = 1.04f,
            onFocused = onFocused,
        ) { f ->
            Box(
                Modifier.fillMaxSize().background(if (f) Palette.surface2 else Palette.surface),
                contentAlignment = Alignment.Center,
            ) {
                Text(if (fav) "★" else "☆", color = if (fav) Palette.accent else Palette.dim, fontSize = Type.title)
            }
        }
    }
}

private val timeFmt = SimpleDateFormat("h:mm a", Locale.getDefault())
private val dayFmt = SimpleDateFormat("EEE d MMM", Locale.getDefault())
private fun hm(sec: Long) = timeFmt.format(Date(sec * 1000))

@Composable
private fun ChannelPanel(focus: State<Channel?>, modifier: Modifier, groupId: String?) {
    // Read here, not by the screen, and debounce so held D-pad keys don't rebuild the panel on every row.
    val ch = rememberDebounced(focus.value, 180) { it == null }
    Column(modifier.background(Palette.surface, RoundedCornerShape(12.dp)).padding(16.dp)) {
        if (ch == null) {
            Text("Move through the list to see what's on.", color = Palette.dim, fontSize = Type.body)
        } else {
            ChannelDetails(ch, groupId)
        }
    }
}

@Composable
private fun ChannelDetails(ch: Channel, groupId: String?, inDialog: Boolean = false) {
    val app = RelayApp.instance
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = app.store
    store.version.intValue
    val pid = app.session.profileId
    run {
        val nowSec = System.currentTimeMillis() / 1000
        var epg by remember(ch.id) { mutableStateOf<List<EpgEntry>?>(null) }
        var epgFailed by remember(ch.id) { mutableStateOf(false) }
        var epgRetry by remember(ch.id) { mutableIntStateOf(0) }
        var archive by remember(ch.id) { mutableStateOf<List<EpgEntry>?>(null) }
        var archiveFailed by remember(ch.id) { mutableStateOf(false) }
        var showArchive by remember(ch.id) { mutableStateOf(false) }
        var options by remember(ch.id) { mutableStateOf(false) }
        var versionsOpen by remember(ch.id) { mutableStateOf(false) }
        // Phones that sync can tune this channel on a TV of the household instead.
        val playOnTv = playOnTvAvailable()
        var playOnTvOpen by remember(ch.id) { mutableStateOf(false) }
        var sendCatchup by remember(ch.id) { mutableStateOf<EpgEntry?>(null) }
        val sentToTv = rememberPlayOnTvToast()
        sendCatchup?.let { e ->
            PlayOnTvDialog(
                command = {
                    dev.relay.tv.sync.PlayOnTvClient.catchupCommand(ch.id.toString(), e.rawStart, e.rawEnd, e.title, 0, store.deviceId)
                },
                onSent = { sendCatchup = null; sentToTv(it) },
                onDismiss = { sendCatchup = null },
            )
        }
        if (playOnTvOpen) {
            PlayOnTvDialog(
                command = {
                    dev.relay.tv.sync.PlayCommand(
                        from = store.deviceId, nonce = dev.relay.tv.sync.PlayCommand.newNonce(), sentAt = System.currentTimeMillis(),
                        kind = dev.relay.tv.sync.PlayCommand.LIVE, id = ch.id.toString(), title = ch.name.take(300),
                    )
                },
                onSent = { playOnTvOpen = false; sentToTv(it) },
                onDismiss = { playOnTvOpen = false },
            )
        }
        LaunchedEffect(ch.id, epgRetry) {
            delay(250)
            epgFailed = false
            val got = app.catalog.shortEpgOrNull(ch.id, fresh = epgRetry > 0)
            epg = got
            epgFailed = got == null
        }
        val loadArchive: () -> Unit = {
            archiveFailed = false
            scope.launch {
                val got = app.catalog.archiveOrNull(ch.id)
                archive = got
                archiveFailed = got == null
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(width = 96.dp, height = 58.dp).background(Palette.bg, RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center,
            ) {
                LogoImage(ch.logo, Modifier.fillMaxSize().padding(6.dp)) {}
            }
            Spacer(Modifier.width(14.dp))
            // The same cleaned name the list shows, not the provider's raw one.
            Text(ProviderNames.clean(ch.name), color = Palette.text, fontSize = Type.title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(12.dp))
        val fav = store.isFav(pid, "live", ch.id)
        val current = epg?.firstOrNull { it.start <= nowSec && nowSec < it.end }
        val restrict = app.session.restrict(store.settings)
        val kidsAge = app.catalog.kidsGate()
        val restrictions = remember(restrict, app.catalog.adultCats, kidsAge) { app.catalog.restrictions(restrict) }
        val versions = remember(ch.id, app.catalog.channels, store.settings.preferredVersions, restrict, app.catalog.adultCats, kidsAge) {
            app.catalog.versionsOf(ch.id).filter { restrictions.allowsChannel(it.id) }
        }
        // Two buttons per row, so up to five of them leave room for the programme list on a 540 dp screen.
        val actions = buildList {
            add(PanelAction("Favourite", if (fav) Icons.Filled.Star else Icons.Filled.Add, "pf:${ch.id}") {
                store.toggleFav(pid, FavItem("live", ch.id, ch.name, ch.logo))
            })
            if (ch.hasArchive) {
                add(PanelAction(if (showArchive) "Guide" else "Catch-up", Icons.Filled.DateRange, "pa:${ch.id}") {
                    showArchive = !showArchive
                    if (archive == null) loadArchive()
                })
            }
            if (ch.hasArchive && current != null) {
                add(PanelAction("Start over", Icons.Filled.Refresh, "ps:${ch.id}") { Playback.catchup(ctx, ch, current) })
            }
            if (versions.size > 1) {
                add(PanelAction("Versions", Icons.Filled.List, "pv:${ch.id}") { versionsOpen = true })
            }
            if (playOnTv) add(PanelAction("Play on TV", RelayIcons.Tv, "ptv:${ch.id}") { playOnTvOpen = true })
            add(PanelAction("Options", Icons.Filled.Settings, "po:${ch.id}") { options = true })
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            actions.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    pair.forEach { a ->
                        PillButton(a.text, a.onClick, Modifier.weight(1f), icon = a.icon, key = a.key, compact = true, fill = true)
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        if (options) ChannelOptionsDialog(ch, groupId, onDismiss = { options = false })
        if (versionsOpen) ChannelVersionsDialog(ch, onDismiss = { versionsOpen = false })
        Spacer(Modifier.height(12.dp))

        if (!showArchive) {
            val list = epg
            when {
                list == null && epgFailed -> LoadFailed("Couldn't load the guide.", key = "pr:${ch.id}") { epgRetry++ }
                list == null -> Text("Loading guide…", color = Palette.dim)
                list.none { it.end > nowSec } -> Text("No guide data for this channel.", color = Palette.dim)
                else -> LazyColumn(
                    if (inDialog) Modifier.fillMaxWidth().heightIn(max = 300.dp) else Modifier,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(list.filter { it.end > nowSec }) { e ->
                        val live = e.start <= nowSec
                        Column {
                            Text(
                                (if (live) "NOW  " else "") + "${hm(e.start)} – ${hm(e.end)}",
                                color = if (live) Palette.accent else Palette.dim, fontSize = Type.label,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(e.title, color = Palette.text, fontSize = Type.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (live && e.description.isNotBlank()) {
                                Text(e.description, color = Palette.dim, fontSize = Type.caption, maxLines = 4, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        } else {
            val list = archive
            val oldest = nowSec - ch.archiveDays * 86_400L
            val past = list?.filter { it.end <= nowSec && (it.hasArchive || it.start >= oldest) }
                ?.sortedByDescending { it.start }
            when {
                past == null && archiveFailed -> LoadFailed("Couldn't load catch-up.", key = "prc:${ch.id}") { loadArchive() }
                past == null -> Text("Loading catch-up…", color = Palette.dim)
                past.isEmpty() -> Text("No recorded programmes available.", color = Palette.dim)
                else -> LazyColumn(
                    if (inDialog) Modifier.fillMaxWidth().heightIn(max = 300.dp) else Modifier,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(past) { e ->
                        Focusable(
                            { Playback.catchup(ctx, ch, e) }, Modifier.fillMaxWidth(),
                            key = "cu:${ch.id}:${e.start}", shape = RoundedCornerShape(8.dp), scaleOnFocus = 1.02f,
                            // Phones that sync: hold a programme to play it on a TV of the household instead.
                            onLongClick = if (playOnTv) ({ sendCatchup = e }) else null,
                        ) { f ->
                            Column(Modifier.fillMaxWidth().background(if (f) Palette.surface2 else Palette.bg).padding(10.dp)) {
                                Text(
                                    "${dayFmt.format(Date(e.start * 1000))}  ${hm(e.start)}",
                                    color = Palette.dim, fontSize = Type.label,
                                )
                                Text(e.title, color = Palette.text, fontSize = Type.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

private class PanelAction(val text: String, val icon: ImageVector, val key: String, val onClick: () -> Unit)

/** Every version of a channel: play one, or make it the one lists show and play first. */
@Composable
private fun ChannelVersionsDialog(ch: Channel, onDismiss: () -> Unit) {
    val app = RelayApp.instance
    val store = app.store
    store.version.intValue
    val ctx = LocalContext.current
    val restrict = app.session.restrict(store.settings)
    val restrictions = remember(restrict, app.catalog.adultCats, app.catalog.kidsGate()) { app.catalog.restrictions(restrict) }
    val versions = app.catalog.versionsOf(ch.id).filter { restrictions.allowsChannel(it.id) }
    val key = app.catalog.versionKeyOf(ch.id)
    val chosen = key?.let { store.settings.preferredVersions[it] }
    val first = remember { FocusRequester() }
    InitialFocus(first)
    TvDialog(onDismiss, width = 620.dp, scrollContent = false) {
        Text("Versions of ${ProviderNames.clean(ch.name)}", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        Text(
            "Lists show the first one. If it fails to play, Relay tries the next. OK plays a version; " +
                "Use as main moves it to the top.",
            fontSize = Type.small, color = Palette.dim,
        )
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 300.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(versions.size) { i ->
                val v = versions[i]
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ListRow(
                        ProviderNames.clean(v.name),
                        onClick = { Playback.live(ctx, versions, i) },
                        modifier = Modifier.weight(1f),
                        key = "vr:${v.id}",
                        trailing = ChannelVersions.describe(v.name) + if (v.id == chosen) "  ·  Main" else "",
                        focusRequester = if (i == 0) first else null,
                    )
                    if (key != null && v.id != chosen) {
                        PillButton("Use as main", {
                            val s = store.settings
                            store.settings = s.copy(preferredVersions = s.preferredVersions + (key to v.id))
                            AppLog.i("Channels", "Main version of ${ProviderNames.clean(ch.name)}: ${v.name}")
                        }, key = "vm:${v.id}")
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PillButton("Done", onDismiss, primary = true)
            if (chosen != null && key != null) {
                PillButton("Best quality first", {
                    val s = store.settings
                    store.settings = s.copy(preferredVersions = s.preferredVersions - key)
                })
            }
        }
    }
}
