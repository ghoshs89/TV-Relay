package dev.relay.tv.ui

import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.relay.tv.RelayApp
import dev.relay.tv.data.ProviderNames
import dev.relay.tv.data.EpgEntry
import android.widget.Toast
import dev.relay.tv.data.AppLog
import dev.relay.tv.data.Channel
import dev.relay.tv.data.Movie
import dev.relay.tv.data.SearchText
import dev.relay.tv.data.Series
import dev.relay.tv.player.Playback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// The Search tab: channels, programmes on now, movies and series matching what you type.

private class Results(
    val onTv: List<Pair<Channel, EpgEntry>> = emptyList(),
    val channels: List<Channel> = emptyList(),
    val movies: List<Movie> = emptyList(),
    val series: List<Series> = emptyList(),
)

@Composable
fun SearchTab() {
    val app = RelayApp.instance
    val ui = app.ui
    val catalog = app.catalog
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val restrict = app.session.restrict(app.store.settings)
    val focusManager = LocalFocusManager.current
    val profile = app.session.profile
    val approvals = catalog.kidsApprovals()
    val query = ui.query
    val tv = rememberIsTv()
    val searchPadding = if (tv) 48.dp else 16.dp
    var results by remember(query, profile, approvals, restrict) { mutableStateOf(Results()) }
    var searching by remember(query, profile, approvals, restrict) { mutableStateOf(query.isNotBlank()) }
    val searchList = ui.searchList

    val kidsAge = catalog.kidsGate()
    val hiddenCats = app.store.settings.hiddenCats
    LaunchedEffect(query, profile, approvals, catalog.channels, catalog.movies, catalog.series, restrict, kidsAge, hiddenCats) {
        val match = SearchText.matcher(query)
        val ready = SearchText.matcherNormalized(query)
        if (match == null || ready == null) {
            results = Results()
            searching = false
            return@LaunchedEffect
        }
        searching = true
        delay(dev.relay.tv.data.DeviceTier.current.searchPauseMs)
        val t0 = System.currentTimeMillis()
        val rank = app.session.langRank(app.store.settings)
        results = withContext(Dispatchers.Default) {
            // Gather more than shown, then put your languages first.
            val hidden = hiddenCats
            val hiddenLiveCatIds = buildSet {
                catalog.liveCats.forEach { if ("live:${it.id}" in hidden) add(it.id) }
                LiveBrowse.group(catalog.liveCats)?.forEach { g ->
                    if ("livegroup:${g.key}" in hidden) g.cats.forEach { add(it.id) }
                }
            }
            // The same check as playback: adult categories and, on a kids profile, the child's age.
            val access = catalog.restrictions(restrict)
            Results(
                onTv = catalog.searchGuide(match).filter { (ch, _) ->
                    access.allowsChannel(ch.id) && "live:${ch.categoryId}" !in hidden && ch.categoryId !in hiddenLiveCatIds
                }.sortedBy { (ch, _) -> rank.rank(catalog.channelLang(ch.id)) }.take(30),
                channels = found(catalog.channels, catalog.searchChannels, 400, ready) {
                    access.allowsChannel(it.id) && "live:${it.categoryId}" !in hidden && it.categoryId !in hiddenLiveCatIds
                }.sortedBy { rank.rank(catalog.channelLang(it.id)) }.take(40),
                movies = found(catalog.movies, catalog.searchMovies, 600, ready) {
                    access.allowsTitle(false, it.id) && "vod:${it.categoryId}" !in hidden
                }.sortedBy { rank.rank(catalog.movieLang(it.id)) }.take(60),
                series = found(catalog.series, catalog.searchSeries, 600, ready) {
                    access.allowsTitle(true, it.id) && "series:${it.categoryId}" !in hidden
                }.sortedBy { rank.rank(catalog.seriesLang(it.id)) }.take(60),
            )
        }
        searching = false
        AppLog.d(
            "Search",
            "Query (${query.length} chars) in ${System.currentTimeMillis() - t0} ms: " +
                "onTv=${results.onTv.size}, ch=${results.channels.size}, movies=${results.movies.size}, series=${results.series.size}",
        )
    }

    val relay = useRelayKeyboard()
    val entry = remember { FocusRequester() }
    val focusMemory = LocalFocusMemory.current
    androidx.compose.runtime.DisposableEffect(focusMemory, entry) {
        focusMemory.register("search:input", entry)
        onDispose { focusMemory.unregister("search:input", entry) }
    }
    // Opening Search goes straight to typing unless returning with saved focus.
    if (rememberIsTv()) InitialFocus(entry, onlyIfNoMemory = true)

    val r = results
    val resultRows: LazyListScope.() -> Unit = {
        // Stable keys, and a rail only when it has results, so focus and scroll don't shift as rails come and go.
        if (searching) item(key = "s:searching") { Text("Searching…", Modifier.padding(horizontal = searchPadding), color = Palette.dim) }
        if (ui.query.isNotBlank() && !searching && r.onTv.isEmpty() && r.channels.isEmpty() && r.movies.isEmpty() && r.series.isEmpty()) {
            item(key = "s:none") { Text("No matches for \"${ui.query}\"", Modifier.padding(horizontal = searchPadding), color = Palette.dim) }
        }
        if (ui.query.isBlank()) {
            item(key = "s:hint") {
                Text(
                    "Start typing: results appear as you go.", Modifier.padding(horizontal = searchPadding, vertical = 8.dp),
                    color = Palette.dim,
                )
            }
        }
        if (r.onTv.isNotEmpty()) item(key = "rail:ontv") {
            Rail("On TV", r.onTv, key = { (ch, e) -> "${ch.id}:${e.start}" }) { (ch, e) ->
                ProgrammeCard(ch, e) {
                    val nowSec = System.currentTimeMillis() / 1000
                    if (e.start <= nowSec) {
                        Playback.live(ctx, listOf(ch), 0)
                    } else {
                        Toast.makeText(ctx, ReminderCenter.toggle(ch, e), Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        if (r.channels.isNotEmpty()) item(key = "rail:channels") {
            Rail("Channels", r.channels, key = { it.id }) { ch ->
                ChannelTile(
                    ch, { Playback.live(ctx, r.channels, r.channels.indexOf(ch)) },
                    key = "s:ch:${ch.id}", nowPlaying = catalog.nowPlaying(ch.id),
                )
            }
        }
        if (r.movies.isNotEmpty()) item(key = "rail:movies") {
            Rail("Movies", r.movies, key = { it.id }) { m ->
                val rt = posterScore("m", m.id)
                PosterCard(
                    m.name, m.poster, { nav.push(Route.MovieDetail(m)) }, key = "s:mv:${m.id}", subtitle = m.year,
                    badge = rt?.first, badgeColor = rt?.second ?: Palette.accent,
                )
            }
        }
        if (r.series.isNotEmpty()) item(key = "rail:series") {
            Rail("Series", r.series, key = { it.id }) { s ->
                val rt = posterScore("s", s.id)
                PosterCard(
                    s.name, s.cover, { nav.push(Route.SeriesDetail(s)) }, key = "s:sr:${s.id}", subtitle = s.year,
                    badge = rt?.first, badgeColor = rt?.second ?: Palette.accent,
                )
            }
        }
    }

    if (relay) {
        // Relay keyboard docked on the left; results update on the right while typing.
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.width(420.dp).padding(start = 32.dp, top = 16.dp, end = 4.dp)) {
                Box(
                    Modifier.fillMaxWidth().background(Palette.surface, RoundedCornerShape(10.dp))
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Text(
                        if (ui.query.isEmpty()) "Search channels, movies, series" else ui.query + "▏",
                        color = if (ui.query.isEmpty()) Palette.dim else Palette.text,
                        fontSize = Type.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(12.dp))
                RelayKeyboard(
                    value = ui.query,
                    onValueChange = { ui.query = it },
                    // Results: the first result itself, not whatever lies to the right of the key.
                    onDone = {
                        if (!focusMemory.focusFirstMatching { it.startsWith("s:") && it != "search:input" }) {
                            focusManager.moveFocus(FocusDirection.Right)
                        }
                    },
                    firstKey = entry,
                    keyHeight = 40.dp,
                    doneLabel = "Results",
                )
            }
            // The same row pivot and Up/Down handling as the library rows, so a far rail is revealed
            // before focus moves and the focused rail sits at the top instead of half off screen.
            Box(Modifier.weight(1f).fillMaxHeight()) {
                TvTopRowPivot(enabled = tv, topInset = 6.dp) {
                    LazyColumn(
                        Modifier.fillMaxSize().tvRowListKeyNav(tv, searchList).fadeEdges(),
                        contentPadding = PaddingValues(top = 16.dp, bottom = if (tv) 180.dp else 48.dp),
                        state = searchList,
                        content = resultRows,
                    )
                }
            }
        }
    } else {
        TvTopRowPivot(enabled = tv, topInset = 6.dp) {
        LazyColumn(
            Modifier.fillMaxSize().tvRowListKeyNav(tv, searchList).fadeEdges(),
            state = searchList,
            contentPadding = PaddingValues(top = 12.dp, bottom = if (tv) 180.dp else 48.dp),
        ) {
            item(key = "s:field") {
                Row(Modifier.fillMaxWidth().padding(horizontal = searchPadding, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    TvTextField(
                        ui.query, { ui.query = it }, "Search channels, movies and series",
                        Modifier.weight(1f).widthIn(max = 680.dp), imeAction = ImeAction.Search,
                        focusRequester = entry, autoOpen = false,
                        // Keyboard closes on the search key; focus jumps to the first result.
                        onDone = { focusManager.moveFocus(FocusDirection.Down) },
                    )
                    // Clear, inline, while there is something to clear.
                    if (ui.query.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        PillButton("✕", { ui.query = ""; runCatching { entry.requestFocus() } }, key = "search:clear", compact = true)
                    }
                }
            }
            resultRows()
        }
        }
    }
}

private val progTime = java.text.SimpleDateFormat("EEE h:mm a", java.util.Locale.getDefault())

/** A programme found in the guide: on now (OK watches) or later (OK sets a reminder). */
@Composable
private fun ProgrammeCard(ch: Channel, e: EpgEntry, onClick: () -> Unit) {
    val nowSec = System.currentTimeMillis() / 1000
    val live = e.start <= nowSec
    val reminder = !live && ReminderCenter.isSet(ch.id, e.start)
    Focusable(onClick, Modifier.width(280.dp).height(110.dp), key = "s:tv:${ch.id}:${e.start}", shape = RoundedCornerShape(10.dp)) { f ->
        Column(
            Modifier.fillMaxSize().background(if (f) Palette.surface2 else Palette.surface).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                if (live) "NOW · OK to watch" else progTime.format(java.util.Date(e.start * 1000)) + if (reminder) " · Reminder set" else "",
                color = if (live) Palette.accent else Palette.dim, fontSize = Type.label, fontWeight = FontWeight.SemiBold,
            )
            Text(e.title, color = Palette.text, fontSize = Type.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(ProviderNames.clean(ch.name), color = Palette.dim, fontSize = Type.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * The first [limit] items of [list], in library order, that are [allowed] and whose name matches. Names
 * are compared in their prepared form (kept by [names]), so only the first search after a library loads
 * pays for preparing them.
 */
private fun <T> found(
    list: List<T>,
    names: dev.relay.tv.data.NormalizedNames<T>,
    limit: Int,
    match: (String) -> Boolean,
    allowed: (T) -> Boolean,
): List<T> {
    val prepared = names.of(list)
    val out = ArrayList<T>()
    for (i in list.indices) {
        val item = list[i]
        if (allowed(item) && match(prepared[i])) {
            out += item
            if (out.size >= limit) break
        }
    }
    return out
}
