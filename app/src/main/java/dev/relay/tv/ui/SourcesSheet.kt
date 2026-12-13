package dev.relay.tv.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.relay.tv.RelayApp
import dev.relay.tv.data.AppLog
import dev.relay.tv.data.DeviceCaps
import dev.relay.tv.data.QualityBadges
import dev.relay.tv.data.Source
import dev.relay.tv.data.SourceFacts
import dev.relay.tv.data.SourceGroups
import dev.relay.tv.data.SourceParser
import dev.relay.tv.data.SourceRank
import dev.relay.tv.data.SourcesLookup
import dev.relay.tv.player.DeviceCapsProbe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The other copies of one library title, as the detail page sees them. */
@Stable
class SourcesState {
    var ranked by mutableStateOf<List<Source>>(emptyList())
    var loading by mutableStateOf(false)
    var caps by mutableStateOf<DeviceCaps?>(null)
    var open by mutableStateOf(false)
    var report by mutableStateOf<SourcesLookup.Report?>(null)
    /** The title's running time, for the estimated bitrate in a copy's details. */
    var runtimeSec: Int? = null
}

/** Whether this profile looks for other copies at all (non-kids profile with a TorBox key or an add-on). */
fun sourcesEnabled(): Boolean = RelayApp.instance.let { app ->
    app.session.profile?.kids == false && app.store.settings.let { it.torboxKey.isNotBlank() || it.addonUrls.isNotEmpty() }
}

/**
 * Looks for other copies of a title while its detail page is open. [query] is called once [key] is known (it needs
 * the IMDb number from TMDB); nothing runs when the household set no TorBox key and no add-on.
 */
@Composable
fun rememberSources(key: Any?, runtimeSec: Int?, initiallyOpen: Boolean = false, query: suspend () -> SourcesLookup.Query?): SourcesState {
    val app = RelayApp.instance
    val ctx = LocalContext.current
    val state = remember(key) { SourcesState().apply { open = key != null && initiallyOpen } }
    state.runtimeSec = runtimeSec
    val s = app.store.settings
    LaunchedEffect(key, s.torboxKey, s.addonUrls) {
        if (key == null || !sourcesEnabled()) return@LaunchedEffect
        state.loading = true
        try {
            val q = query() ?: return@LaunchedEffect
            val caps = withContext(Dispatchers.Default) { DeviceCapsProbe.caps(ctx) }
            state.caps = caps
            val (_, report) = app.sourcesLookup.findWithReport(q, s.torboxKey, s.addonUrls) { list -> state.ranked = SourceRank.rank(list, caps, runtimeSec) }
            state.report = report
            AppLog.d("Sources", report.logLine(key.toString()))
        } finally {
            state.loading = false
        }
    }
    return state
}

/**
 * Play with other copies in mind: the IPTV copy straight away when it ranks best, otherwise the Sources sheet. While
 * the lookup is still running, waits up to about 2 s for it, then opens the sheet with what has arrived.
 */
fun playWithSources(state: SourcesState, scope: kotlinx.coroutines.CoroutineScope, playIptv: () -> Unit) {
    if (!sourcesEnabled() || state.caps == null && !state.loading) return playIptv()
    scope.launch {
        var waited = 0
        while (state.loading && waited < 2_000) {
            delay(100)
            waited += 100
        }
        if (state.loading) {
            state.open = true
            return@launch
        }
        when (SourceRank.playDecision(state.ranked)) {
            is SourceRank.PlayDecision.PlayIptv -> playIptv()
            SourceRank.PlayDecision.ChooseSource -> state.open = true
        }
    }
}

/**
 * The Sources sheet: every copy, best first (highest resolution down), with a one-line legend for the status marks.
 * Choosing an IPTV copy plays it; a ready copy is resolved (a one-time TorBox link) and played with the IPTV copy as
 * its fallback; a copy that needs fetching is added to TorBox only after the viewer confirms.
 */
@Composable
fun SourcesSheet(
    state: SourcesState,
    season: Int?,
    episode: Int?,
    playIptv: () -> Unit,
    playResolved: (url: String, headers: Map<String, String>, label: String) -> Unit,
    onClose: () -> Unit = {},
    onlyChosen: Boolean = false,
) {
    if (!state.open) return
    val app = RelayApp.instance
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Source?>(null) }
    var details by remember { mutableStateOf<Source?>(null) }
    val caps = state.caps
    val first = remember { FocusRequester() }
    InitialFocus(first)
    val close = { state.open = false; onClose() }
    // Single reversible filter row: Ready only + source chips. If refreshed results drop the selected place, reset it.
    var filter by remember { mutableStateOf(SourceGroups.Filter()) }
    LaunchedEffect(state.ranked) {
        val p = filter.place
        if (p != null && state.ranked.none { SourceGroups.place(it) == p }) {
            filter = filter.copy(place = null)
        }
    }
    val shown = remember(state.ranked, filter) { SourceGroups.apply(state.ranked, filter) }
    TvDialog(close, width = 720.dp, scrollContent = false) {
        val short = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 480
        val sheetTitle = if (season != null && episode != null) "Choose a source · S$season E$episode" else "Choose a source"
        if (short) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(sheetTitle, Modifier.weight(1f).padding(end = 8.dp), fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                PillButton("Close", close, key = "src:close", compact = true)
            }
        } else {
            Text(sheetTitle, fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        }
        SourceFilters(state.ranked, filter) { filter = it }
        if (!short) {
            Text(
                "● Ready plays now · ● Download first: service fetches first · ● Unverified: may take a moment",
                fontSize = Type.caption, color = Palette.dim,
            )
        }
        if (state.loading) Text("Still looking for more copies…", fontSize = Type.small, color = Palette.dim)
        else if (state.ranked.isEmpty() && onlyChosen) {
            Text("No sources available for this title.", fontSize = Type.small, color = Palette.dim)
        } else if (!short) {
            state.report?.let { r -> searchedText(r)?.let { Text(it, fontSize = Type.small, color = Palette.dim) } }
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (short) {
                item(key = "src:legend") {
                    Column(Modifier.padding(bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            "● Ready plays now · ● Download first: service fetches first · ● Unverified: may take a moment",
                            fontSize = Type.caption, color = Palette.dim,
                        )
                        if (!state.loading && !(state.ranked.isEmpty() && onlyChosen)) {
                            state.report?.let { r -> searchedText(r)?.let { Text(it, fontSize = Type.small, color = Palette.dim) } }
                        }
                    }
                }
            }
            if (shown.isEmpty() && state.ranked.isNotEmpty()) {
                item(key = "none") {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("No copies match the current filter.", fontSize = Type.small, color = Palette.dim, modifier = Modifier.weight(1f))
                        PillButton("Clear filters", { filter = SourceGroups.Filter() }, key = "src:clear", compact = true)
                    }
                }
            }
            itemsIndexed(shown, key = { _, s -> s.id }) { i, s ->
                val playable = caps == null || SourceRank.playable(s.traits, caps)
                SourceRow(s, playable, busy == s.id, if (i == 0) first else null, onInfo = { details = s }) {
                    when {
                        busy != null -> Unit
                        s.origin == Source.Origin.IPTV -> {
                            close()
                            playIptv()
                        }
                        s.readiness == Source.Readiness.NEEDS_FETCH -> confirm = s
                        else -> {
                            busy = s.id
                            scope.launch {
                                val key = app.store.settings.torboxKey
                                if (onlyChosen) {
                                    val resolved = app.sourcesLookup.resolve(s, key, season, episode)
                                    busy = null
                                    if (resolved is SourcesLookup.Resolved.Play) {
                                        close()
                                        playResolved(resolved.url, resolved.headers, "${s.originName} · ${SourceParser.badge(s.traits)}")
                                    } else {
                                        Toast.makeText(ctx, (resolved as SourcesLookup.Resolved.Failed).message, Toast.LENGTH_LONG).show()
                                    }
                                    return@launch
                                }
                                // The chosen copy, else the next ready ones no better than it, else IPTV.
                                val got = app.sourcesLookup.resolveFirst(s, state.ranked, key, season, episode) { bad, msg ->
                                    AppLog.i("Sources", "A copy from ${bad.originName} didn't resolve: $msg")
                                    Toast.makeText(ctx, "$msg Trying the next copy…", Toast.LENGTH_SHORT).show()
                                }
                                busy = null
                                close()
                                if (got != null) {
                                    val (used, r) = got
                                    AppLog.i("Sources", "Playing a ${SourceParser.badge(used.traits)} copy from ${used.originName}")
                                    playResolved(r.url, r.headers, "${used.originName} · ${SourceParser.badge(used.traits)}")
                                } else {
                                    AppLog.i("Sources", "No other copy resolved; playing IPTV")
                                    Toast.makeText(ctx, "Those copies didn't work. Playing your IPTV copy.", Toast.LENGTH_LONG).show()
                                    playIptv()
                                }
                            }
                        }
                    }
                }
            }
        }
        if (!short) PillButton("Close", close, key = "src:close")
    }
    details?.let { s -> SourceDetails(s, caps, state.runtimeSec) { details = null } }
    confirm?.let { s ->
        val isDirect = s.kind is Source.Kind.DirectUrl
        TvDialog({ confirm = null }, width = 560.dp) {
            Text(
                if (isDirect) "Uncached add-on stream" else "Add to TorBox?",
                fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text,
            )
            Text(
                if (isDirect) {
                    "${s.originName} marks this copy as uncached on TorBox. Opening it will ask the add-on to start downloading it " +
                        "to TorBox—playback may take a moment or fall back to IPTV until TorBox finishes."
                } else {
                    "TorBox doesn't have this copy ready. It will download it first, which can take minutes and uses your TorBox " +
                        "downloads and hourly limit. You can play it from here once it is ready."
                },
                fontSize = Type.small, color = Palette.dim,
            )
            val yes = remember { FocusRequester() }
            InitialFocus(yes)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (isDirect) {
                    PillButton("Open anyway", {
                        confirm = null
                        busy = s.id
                        scope.launch {
                            val r = app.sourcesLookup.resolve(s, app.store.settings.torboxKey, season, episode)
                            busy = null
                            if (r is SourcesLookup.Resolved.Play || !onlyChosen) close()
                            if (r is SourcesLookup.Resolved.Play) {
                                AppLog.i("Sources", "Opening uncached ${SourceParser.badge(s.traits)} copy from ${s.originName}")
                                playResolved(r.url, r.headers, "${s.originName} · ${SourceParser.badge(s.traits)}")
                            } else {
                                val msg = (r as? SourcesLookup.Resolved.Failed)?.message ?: "Couldn't open that copy."
                                Toast.makeText(ctx, if (onlyChosen) msg else "$msg Playing your IPTV copy.", Toast.LENGTH_LONG).show()
                                if (!onlyChosen) playIptv()
                            }
                        }
                    }, key = "src:open_uncached", focusRequester = yes, primary = true)
                } else {
                    PillButton("Add to TorBox", {
                        confirm = null
                        scope.launch {
                            val msg = app.sourcesLookup.queue(s, app.store.settings.torboxKey)
                            AppLog.i("Sources", "Uncached copy sent to TorBox: $msg")
                            Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                        }
                    }, key = "src:add", focusRequester = yes, primary = true)
                }
                PillButton("Cancel", { confirm = null }, key = "src:cancel")
            }
        }
    }
}

/**
 * "Stats for nerds" for one copy: everything Relay knows about it before playing. Names, hosts and a short torrent
 * hash only, never a link (links can carry keys).
 */
@Composable
private fun SourceDetails(s: Source, caps: DeviceCaps?, runtimeSec: Int?, onDismiss: () -> Unit) {
    val back = remember { FocusRequester() }
    InitialFocus(back)
    TvDialog(onDismiss, width = 640.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${SourceParser.badge(s.traits)} · ${s.originName}", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
            Spacer(Modifier.width(12.dp))
            StateChip(s.readiness)
        }
        QualityBadgeRow(s.traits, height = 20.dp)
        for ((k, v) in SourceFacts.lines(s, caps, runtimeSec)) {
            Row {
                Text(k, color = Palette.dim, fontSize = Type.small, modifier = Modifier.width(150.dp))
                Text(v, color = Palette.text, fontSize = Type.small)
            }
        }
        PillButton("Back", onDismiss, key = "src:details:back", focusRequester = back)
    }
}

/** Words and colours for each state, used by the rows and the legend alike. */
internal fun stateLabel(r: Source.Readiness): String = when (r) {
    Source.Readiness.READY -> "Ready"
    Source.Readiness.NEEDS_FETCH -> "Download first"
    Source.Readiness.UNVERIFIED -> "Unverified"
    Source.Readiness.IPTV -> "IPTV"
}

private fun stateColor(r: Source.Readiness): Color = when (r) {
    Source.Readiness.READY -> Color(0xFF2E9E6A)
    Source.Readiness.NEEDS_FETCH -> Color(0xFFB7791F)
    Source.Readiness.UNVERIFIED -> Color(0xFF5A6475)
    Source.Readiness.IPTV -> Color(0xFF3B6EA8)
}

@Composable
private fun StateChip(r: Source.Readiness, modifier: Modifier = Modifier) {
    Box(modifier.background(stateColor(r), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 2.dp), contentAlignment = Alignment.Center) {
        Text(stateLabel(r), color = Color.White, fontSize = Type.caption, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** The dot a copy is drawn with: green Ready (IPTV copies too), amber Download first, grey Unverified. */
private fun dotColor(d: SourceGroups.Dot): Color = when (d) {
    SourceGroups.Dot.READY -> Color(0xFF2E9E6A)
    SourceGroups.Dot.NEEDS_FETCH -> Color(0xFFB7791F)
    SourceGroups.Dot.UNVERIFIED -> Color(0xFF5A6475)
}

private fun dotLabel(d: SourceGroups.Dot): String = when (d) {
    SourceGroups.Dot.READY -> "Ready"
    SourceGroups.Dot.NEEDS_FETCH -> "Download first"
    SourceGroups.Dot.UNVERIFIED -> "Unverified"
}

@Composable
private fun Dot(d: SourceGroups.Dot, size: androidx.compose.ui.unit.Dp = 14.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(dotColor(d)))
}

/** One legend entry, which is also a filter: lit when it is the one chosen. */
@Composable
private fun LegendChip(label: String, count: Int, dot: SourceGroups.Dot?, selected: Boolean, key: String, onClick: () -> Unit) {
    Focusable(onClick, Modifier, key = key, shape = RoundedCornerShape(14.dp), scaleOnFocus = 1.04f) { f ->
        Row(
            Modifier
                .background(if (f) Palette.surface2 else Color.Transparent, RoundedCornerShape(14.dp))
                .border(1.dp, if (selected) Palette.accent else Palette.dim.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (dot != null) {
                Dot(dot, 12.dp)
                Spacer(Modifier.width(6.dp))
            }
            Text(label, color = if (selected) Palette.accent else Palette.text, fontSize = Type.caption, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
            Spacer(Modifier.width(6.dp))
            Text(count.toString(), color = Palette.dim, fontSize = Type.caption)
        }
    }
}

/** Single compact filter row: "Ready only" toggle + source chips when multiple sources exist. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourceFilters(all: List<Source>, filter: SourceGroups.Filter, onChange: (SourceGroups.Filter) -> Unit) {
    val dots = SourceGroups.dotCounts(all, filter)
    val readyCount = dots.getValue(SourceGroups.Dot.READY)
    val hasNonReady = dots.getValue(SourceGroups.Dot.NEEDS_FETCH) > 0 || dots.getValue(SourceGroups.Dot.UNVERIFIED) > 0
    val places = SourceGroups.placeCounts(all, filter)
    val showReadyToggle = hasNonReady || filter.dot != null
    val showPlaces = places.size > 1 || filter.place != null
    if (!showReadyToggle && !showPlaces) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (showReadyToggle) {
            LegendChip(
                "Ready only", readyCount, SourceGroups.Dot.READY, filter.dot == SourceGroups.Dot.READY, "src:filter:ready",
            ) {
                onChange(filter.copy(dot = if (filter.dot == SourceGroups.Dot.READY) null else SourceGroups.Dot.READY))
            }
        }
        if (showPlaces) {
            for ((p, n) in places) {
                if (n == 0 && filter.place != p) continue
                LegendChip(p, n, null, filter.place == p, "src:filter:place:$p") {
                    onChange(filter.copy(place = if (filter.place == p) null else p))
                }
            }
        }
    }
}

@Composable
private fun SourceRow(s: Source, playable: Boolean, busy: Boolean, focusRequester: FocusRequester?, onInfo: () -> Unit, onClick: () -> Unit) {
    val t = s.traits
    val details = listOfNotNull(
        t.languages.takeIf { it.isNotEmpty() }?.joinToString(" "),
        t.sizeBytes?.let { sizeText(it) },
        if (!playable) "may not play on this TV" else null,
        if (busy) "getting the link…" else null,
    ).joinToString(" · ")
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val narrow = maxWidth < 520.dp
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Focusable(onClick, Modifier.weight(1f), key = "src:${s.id}", shape = RoundedCornerShape(8.dp), focusRequester = focusRequester, scaleOnFocus = 1.01f) { f ->
                if (narrow) {
                    Column(Modifier.fillMaxWidth().background(if (f) Palette.surface2 else Color.Transparent).padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Dot(SourceGroups.dot(s.readiness), 11.dp)
                            Spacer(Modifier.width(8.dp))
                            if (QualityBadges.of(t).isEmpty()) {
                                Text(SourceParser.badge(t), color = if (playable) Palette.text else Palette.dim, fontSize = Type.body, fontWeight = FontWeight.Bold)
                            } else {
                                Box(Modifier.alpha(if (playable) 1f else 0.55f)) { QualityBadgeRow(t, height = 15.dp) }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                SourceGroups.place(s), color = Palette.text, fontSize = Type.caption, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 140.dp).border(1.dp, Palette.dim.copy(alpha = 0.6f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
                            )
                            if (details.isNotEmpty()) {
                                Spacer(Modifier.width(8.dp))
                                Text(details, color = if (playable) Palette.text else Palette.dim, fontSize = Type.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Text(s.label.clip(140), color = Palette.dim, fontSize = Type.caption, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                } else {
                    Row(
                        Modifier.fillMaxWidth().background(if (f) Palette.surface2 else Color.Transparent).padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Dot(SourceGroups.dot(s.readiness))
                        Spacer(Modifier.width(12.dp))
                        if (QualityBadges.of(t).isEmpty()) {
                            Text(SourceParser.badge(t), color = if (playable) Palette.text else Palette.dim, fontSize = Type.body, fontWeight = FontWeight.Bold, modifier = Modifier.width(250.dp))
                        } else {
                            Box(Modifier.width(250.dp).alpha(if (playable) 1f else 0.55f)) { QualityBadgeRow(t, height = 16.dp) }
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    SourceGroups.place(s), color = Palette.text, fontSize = Type.caption, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 150.dp).border(1.dp, Palette.dim.copy(alpha = 0.6f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
                                )
                                if (details.isNotEmpty()) {
                                    Spacer(Modifier.width(8.dp))
                                    Text(details, color = if (playable) Palette.text else Palette.dim, fontSize = Type.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Text(s.label.clip(160), color = Palette.dim, fontSize = Type.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            Spacer(Modifier.width(6.dp))
            Focusable(onInfo, Modifier, key = "src:i:${s.id}", shape = RoundedCornerShape(16.dp)) { f ->
                Box(
                    Modifier.background(if (f) Palette.accent2 else Palette.surface2, RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) { Text("i", color = if (f) Color.Black else Palette.text, fontSize = Type.body, fontWeight = FontWeight.Bold) }
            }
        }
    }
}

/**
 * The line under the legend: what was searched, so "nothing found" can be told from "nothing searched". A failure
 * shows TorBox's own reason.
 */
private fun searchedText(r: SourcesLookup.Report): String? {
    val failed = r.failures.firstOrNull()
    if (failed != null) return "Some places didn't answer ($failed)."
    if (r.addons == 0) {
        return if (r.minePart) "Searched your IPTV and your TorBox downloads. To find copies you don't have yet, add a Stremio-style add-on in Settings."
        else null
    }
    if (!r.imdb) return "Add-ons need the title's IMDb number; neither TMDB nor Cinemeta had a sure match for this title."
    return null
}

private fun sizeText(b: Long): String = if (b >= 1_000_000_000L) "%.1f GB".format(b / 1e9) else "${b / 1_000_000} MB"

/**
 * The library's own copy as a source. Its quality comes from the provider's name and category ("4K", "FHD"); when
 * they say nothing, it counts as 1080p, which most provider films are, so an unknown IPTV copy isn't passed over
 * for any external copy.
 */
fun iptvSource(id: String, streamId: String, nameAndCategory: String): Source {
    val t = SourceParser.traits(nameAndCategory)
    return Source(
        id = "iptv:$id", origin = Source.Origin.IPTV, originName = "IPTV",
        kind = Source.Kind.Iptv(streamId), traits = if (t.height == null) t.copy(height = 1080) else t,
        readiness = Source.Readiness.IPTV, label = dev.relay.tv.data.TitleParts.parse(nameAndCategory).title,
    )
}

/** "Sources (5)", or "Sources…" while still looking. Opens the sheet. */
@Composable
fun SourcesButton(
    state: SourcesState,
    key: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    fill: Boolean = false,
) {
    val n = state.ranked.size
    PillButton(
        if (state.loading) "Sources…" else if (n > 0) "Sources ($n)" else "Sources",
        { state.open = true },
        modifier = modifier,
        key = key,
        compact = compact,
        fill = fill,
    )
}

