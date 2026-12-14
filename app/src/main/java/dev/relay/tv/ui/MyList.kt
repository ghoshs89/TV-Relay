package dev.relay.tv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.relay.tv.RelayApp
import dev.relay.tv.data.FavItem
import dev.relay.tv.player.Playback

/**
 * My list: the profile's saved films and series and its favourite channels in one place, with chips to
 * show one kind. Holding OK takes an item off the list. Kids and adult rules apply as everywhere else.
 */
@Composable
fun MyListTab() {
    val app = RelayApp.instance
    val store = app.store
    val catalog = app.catalog
    val nav = LocalNav.current
    val ctx = LocalContext.current
    store.version.intValue
    val pid = app.session.profileId.orEmpty()
    val restrict = app.session.restrict(store.settings)
    val access = remember(restrict, catalog.adultCats, catalog.libraryVersion, catalog.langVersion, catalog.kidsGate()) { catalog.restrictions(restrict) }
    var filter by rememberSaveable { mutableStateOf("all") }
    var removing by remember { mutableStateOf<FavItem?>(null) }

    val favs = store.favs(pid)
    val items = remember(favs, filter, access, catalog.libraryVersion) {
        favs.filter { f ->
            val ok = when (f.kind) {
                "movie" -> access.allowsTitle(false, f.id)
                "series" -> access.allowsTitle(true, f.id)
                "live" -> access.allowsChannel(f.id)
                else -> false
            }
            ok && (filter == "all" || f.kind == filter)
        }.distinctBy { it.kind to it.id }
    }
    val channels = remember(items) { items.filter { it.kind == "live" }.mapNotNull { catalog.channelById[it.id] } }

    val portrait = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 520
    val sideStart = if (portrait) 16.dp else 40.dp
    val sideEnd = if (portrait) 16.dp else 24.dp
    // On a TV the chips sit above a wide grid, and a far-right card's Up (or the chips' Down) could land in
    // the sidebar. Both edges are steered here: Up from the first grid row to the active chip, Down from the
    // chips to the first card on screen.
    val tv = rememberIsTv()
    val memory = LocalFocusMemory.current
    val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    val focusedIndex = remember { IntArray(1) { -1 } }
    val keyOf: (FavItem) -> String = { "my:${it.kind}:${it.id}" }
    androidx.compose.runtime.DisposableEffect(memory, items, tv) {
        if (tv) memory.prepareRestore = { key ->
            val index = items.indexOfFirst { keyOf(it) == key }
            if (index >= 0) gridState.scrollToItem(index)
        }
        onDispose { if (tv) memory.prepareRestore = null }
    }
    Column(Modifier.fillMaxSize().padding(start = sideStart, end = sideEnd)) {
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(bottom = 12.dp).onPreviewKeyEvent { e ->
                if (!tv || e.type != KeyEventType.KeyDown || e.key != Key.DirectionDown) return@onPreviewKeyEvent false
                val first = gridState.layoutInfo.visibleItemsInfo.firstOrNull()?.index ?: return@onPreviewKeyEvent false
                val target = items.getOrNull(first)?.let(keyOf) ?: return@onPreviewKeyEvent false
                memory.focusFirstMatching { it == target }
            },
        ) {
            Text("My list", fontSize = Type.title, fontWeight = FontWeight.Bold, color = Palette.text, modifier = Modifier.padding(end = 16.dp))
            listOf("all" to "All", "movie" to "Movies", "series" to "Series", "live" to "Live TV").forEach { (k, label) ->
                Chip(label, filter == k, "my:$k", compact = true) { filter = k }
            }
        }
        if (items.isEmpty()) {
            EmptyState(
                if (favs.isEmpty()) "Nothing on your list yet. Add films and series with My list on their page, and favourite channels by holding OK."
                else "Nothing of this kind on your list.",
            )
            return@Column
        }
        LazyVerticalGrid(
            GridCells.Adaptive(150.dp),
            Modifier.fillMaxSize().fadeEdges().onPreviewKeyEvent { e ->
                if (!tv || e.type != KeyEventType.KeyDown || e.key != Key.DirectionUp) return@onPreviewKeyEvent false
                val info = gridState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == focusedIndex[0] }
                info != null && info.row == 0 && gridState.firstVisibleItemIndex == 0 &&
                    memory.focusFirstMatching { it == "my:$filter" }
            },
            state = gridState,
            contentPadding = PaddingValues(top = 6.dp, bottom = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            itemsIndexed(items, key = { _, it -> "${it.kind}:${it.id}" }) { index, f ->
                val onFocused = { focusedIndex[0] = index }
                when (f.kind) {
                    "live" -> catalog.channelById[f.id]?.let { ch ->
                        ChannelTile(
                            ch, { Playback.live(ctx, channels, channels.indexOf(ch).coerceAtLeast(0)) }, key = "my:live:${f.id}",
                            nowPlaying = catalog.nowPlaying(ch.id), width = 150.dp, onLongClick = { removing = f }, onFocused = onFocused,
                        )
                    }
                    else -> PosterCard(
                        f.name, f.image,
                        {
                            if (f.kind == "movie") catalog.movieById[f.id]?.let { nav.push(Route.MovieDetail(it)) }
                            else catalog.seriesById[f.id]?.let { nav.push(Route.SeriesDetail(it)) }
                        },
                        key = keyOf(f), onLongClick = { removing = f }, onFocused = onFocused,
                    )
                }
            }
        }
    }

    removing?.let { f ->
        val first = remember { androidx.compose.ui.focus.FocusRequester() }
        val confirmed = remember(f) { booleanArrayOf(false) }
        TvDialog({ removing = null }, restoreOnClose = { !confirmed[0] }) {
            InitialFocus(first)
            Text("Remove from My list", fontSize = Type.title, fontWeight = FontWeight.Bold, color = Palette.text)
            Text(f.name, fontSize = Type.bodyLarge, color = Palette.dim)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PillButton("Remove", {
                    if (tv) {
                        confirmed[0] = true
                        val index = items.indexOf(f)
                        val neighbor = items.getOrNull(index + 1) ?: items.getOrNull(index - 1)
                        memory.scheduleRestore(neighbor?.let(keyOf) ?: "my:$filter", "my:$filter")
                    }
                    store.toggleFav(pid, f)
                    removing = null
                }, danger = true, key = "my:rm")
                PillButton("Cancel", { removing = null }, focusRequester = first, key = "my:cancel")
            }
        }
    }
}
