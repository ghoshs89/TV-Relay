package dev.relay.tv.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.relay.tv.RelayApp
import dev.relay.tv.data.AppLog
import dev.relay.tv.data.AudioCodec
import dev.relay.tv.data.DeviceCaps
import dev.relay.tv.data.Source
import dev.relay.tv.data.SourceFacts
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

/** Whether this household looks for other copies at all (a TorBox key or an add-on). */
fun sourcesEnabled(): Boolean = RelayApp.instance.store.settings.let { it.torboxKey.isNotBlank() || it.addonUrls.isNotEmpty() }

/**
 * Looks for other copies of a title while its detail page is open. [query] is called once [key] is known (it needs
 * the IMDb number from TMDB); nothing runs when the household set no TorBox key and no add-on.
 */
@Composable
fun rememberSources(key: Any?, runtimeSec: Int?, query: suspend () -> SourcesLookup.Query?): SourcesState {
    val app = RelayApp.instance
    val ctx = LocalContext.current
    val state = remember(key) { SourcesState() }
    state.runtimeSec = runtimeSec
    val s = app.store.settings
    LaunchedEffect(key, s.torboxKey, s.addonUrls) {
        if (key == null || !sourcesEnabled()) return@LaunchedEffect
        val q = query() ?: return@LaunchedEffect
        state.loading = true
        val caps = withContext(Dispatchers.Default) { DeviceCapsProbe.caps(ctx) }
        state.caps = caps
        try {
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
    val close = { state.open = false }
    TvDialog(close, width = 720.dp, scrollContent = false) {
        Text("Choose a source", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        // The legend uses the same chips as the rows.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            StateChip(Source.Readiness.READY)
            StateChip(Source.Readiness.NEEDS_FETCH)
            StateChip(Source.Readiness.UNVERIFIED)
            StateChip(Source.Readiness.IPTV)
            Text("i: details", fontSize = Type.caption, color = Palette.dim)
        }
        Text(
            "Ready plays at once · Download first: TorBox fetches it first · Unverified: the add-on didn't say, it may take a moment",
            fontSize = Type.caption, color = Palette.dim,
        )
        if (state.loading) Text("Still looking for more copies…", fontSize = Type.small, color = Palette.dim)
        else state.report?.let { r -> searchedText(r)?.let { Text(it, fontSize = Type.small, color = Palette.dim) } }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(state.ranked, key = { _, s -> s.id }) { i, s ->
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
        PillButton("Close", close, key = "src:close")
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
                            close()
                            if (r is SourcesLookup.Resolved.Play) {
                                AppLog.i("Sources", "Opening uncached ${SourceParser.badge(s.traits)} copy from ${s.originName}")
                                playResolved(r.url, r.headers, "${s.originName} · ${SourceParser.badge(s.traits)}")
                            } else {
                                val msg = (r as? SourcesLookup.Resolved.Failed)?.message ?: "Couldn't open that copy."
                                Toast.makeText(ctx, "$msg Playing your IPTV copy.", Toast.LENGTH_LONG).show()
                                playIptv()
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

@Composable
private fun SourceRow(s: Source, playable: Boolean, busy: Boolean, focusRequester: FocusRequester?, onInfo: () -> Unit, onClick: () -> Unit) {
    val t = s.traits
    val details = listOfNotNull(
        audioText(t.audio, t.atmos, t.channels),
        t.languages.takeIf { it.isNotEmpty() }?.joinToString(" "),
        t.sizeBytes?.let { sizeText(it) },
        s.originName,
        if (!playable) "may not play on this TV" else null,
        if (busy) "getting the link…" else null,
    ).joinToString(" · ")
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Focusable(onClick, Modifier.weight(1f), key = "src:${s.id}", shape = RoundedCornerShape(8.dp), focusRequester = focusRequester, scaleOnFocus = 1.01f) { f ->
            Row(
                Modifier.fillMaxWidth().background(if (f) Palette.surface2 else Color.Transparent).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StateChip(s.readiness, Modifier.width(118.dp))
                Spacer(Modifier.width(10.dp))
                Text(SourceParser.badge(t), color = if (playable) Palette.text else Palette.dim, fontSize = Type.body, fontWeight = FontWeight.Bold, modifier = Modifier.width(110.dp))
                Column(Modifier.weight(1f)) {
                    Text(details, color = if (playable) Palette.text else Palette.dim, fontSize = Type.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(s.label.clip(160), color = Palette.dim, fontSize = Type.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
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

private fun audioText(a: AudioCodec?, atmos: Boolean, ch: Int?): String? {
    val name = when (a) {
        AudioCodec.TRUEHD -> "TrueHD"
        AudioCodec.DTS_HD -> "DTS-HD"
        AudioCodec.DTS -> "DTS"
        AudioCodec.EAC3 -> "Dolby Digital+"
        AudioCodec.AC3 -> "Dolby Digital"
        AudioCodec.AAC -> "AAC"
        AudioCodec.OPUS -> "Opus"
        AudioCodec.OTHER, null -> return if (atmos) "Atmos" else null
    }
    val chs = when (ch) {
        6 -> " 5.1"
        8 -> " 7.1"
        2 -> " 2.0"
        else -> ""
    }
    return name + chs + if (atmos) " Atmos" else ""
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
fun SourcesButton(state: SourcesState, key: String) {
    val n = state.ranked.size
    PillButton(if (state.loading) "Sources…" else if (n > 0) "Sources ($n)" else "Sources", { state.open = true }, key = key)
}

