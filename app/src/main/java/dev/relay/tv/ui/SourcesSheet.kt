package dev.relay.tv.ui

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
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
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.relay.tv.RelayApp
import dev.relay.tv.data.AddonClient
import dev.relay.tv.data.AppLog
import dev.relay.tv.data.DeviceCaps
import dev.relay.tv.data.QualityBadges
import dev.relay.tv.data.Source
import dev.relay.tv.data.SourceFacts
import dev.relay.tv.data.SourceGroups
import dev.relay.tv.data.SourceParser
import dev.relay.tv.data.SourcePolicy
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
    var raw by mutableStateOf<List<Source>>(emptyList())
    var ranked by mutableStateOf<List<Source>>(emptyList())
    var loading by mutableStateOf(false)
    var caps by mutableStateOf<DeviceCaps?>(null)
    var open by mutableStateOf(false)
    var report by mutableStateOf<SourcesLookup.Report?>(null)
    /** The title's running time, for the estimated bitrate in a copy's details. */
    var runtimeSec: Int? = null
    var imdbId: String? by mutableStateOf(null)
}

private fun toSourceLangs(order: List<String>): List<String> = order.flatMap { code ->
    when (code.lowercase()) {
        "en", "eng" -> listOf("ENG")
        "hi", "hin" -> listOf("HIN")
        "bn", "ben", "bd" -> listOf("BEN")
        "ta", "tam" -> listOf("TAM")
        "te", "tel" -> listOf("TEL")
        "ml", "mal" -> listOf("MAL")
        "kn", "kan" -> listOf("KAN")
        "mr", "mar" -> listOf("MAR")
        "pa", "pun" -> listOf("PUN")
        "ur", "urd" -> listOf("URD")
        "south" -> listOf("TAM", "TEL", "MAL", "KAN")
        "es", "spa" -> listOf("SPA")
        "fr", "fre" -> listOf("FRE")
        "de", "ger" -> listOf("GER")
        "it", "ita" -> listOf("ITA")
        "pt", "por" -> listOf("POR")
        "ru", "rus" -> listOf("RUS")
        "ja", "jpn" -> listOf("JPN")
        "ko", "kor" -> listOf("KOR")
        "zh", "chi" -> listOf("CHI")
        "ar", "ara" -> listOf("ARA")
        "tr", "tur" -> listOf("TUR")
        else -> listOf(code.uppercase())
    }
}.distinct()

internal fun currentSourcePolicy(): SourcePolicy {
    val app = RelayApp.instance
    val s = app.store.settings
    val langOrder = app.session.profile?.langOrder ?: s.langOrder
    return SourcePolicy(
        playPolicy = s.sourcePlayPolicy,
        maxHeight = s.sourceMaxHeight,
        prefer = s.sourcePrefer,
        preferredLangs = toSourceLangs(langOrder),
    )
}

/**
 * Whether Sources buttons show at all: on every grown-up profile. Without a TorBox key or an add-on on this
 * screen they open a note saying how to set them up, instead of the buttons silently disappearing.
 */
fun sourcesOffered(): Boolean = RelayApp.instance.session.profile?.kids == false

/** Opens Settings on Home (from a detail page). Null where there is no navigation (the player). */
val LocalOpenSettings = androidx.compose.runtime.staticCompositionLocalOf<(() -> Unit)?> { null }

/** Shown in place of the sources list when this screen has no TorBox key and no stream add-on. */
@Composable
internal fun SourcesNotSetUpDialog(onClose: () -> Unit) {
    val openSettings = LocalOpenSettings.current
    val first = remember { FocusRequester() }
    TvDialog(onClose, width = 560.dp) {
        InitialFocus(first)
        Text("Sources aren't set up on this screen", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        Text(
            "Add your TorBox key or a stream add-on in Settings → Library & guide. Each TV and phone keeps its own.",
            fontSize = Type.small, color = Palette.dim,
        )
        if (openSettings != null) {
            ListRow("Open Settings", { onClose(); openSettings() }, key = "srcsetup:settings", focusRequester = first)
            ListRow("Close", onClose, key = "srcsetup:close")
        } else {
            ListRow("Close", onClose, key = "srcsetup:close", focusRequester = first)
        }
    }
}

/** Whether this profile looks for other copies at all (non-kids profile with a TorBox key or an enabled stream add-on). */
fun sourcesEnabled(): Boolean = RelayApp.instance.let { app ->
    if (app.session.profile?.kids != false) return@let false
    val s = app.store.settings
    if (s.torboxKey.isNotBlank()) return@let true
    val metas = app.store.addonMeta()
    s.addonUrls.any { base ->
        val id = AddonClient.addonIdentity(base)
        id !in s.disabledAddonIds && metas[id].let { it == null || it.resources.isEmpty() || "stream" in it.resources }
    }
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
    val profileLangOrder = app.session.profile?.langOrder
    LaunchedEffect(key, s.torboxKey, s.addonUrls, s.disabledAddonIds) {
        if (key == null || !sourcesEnabled()) return@LaunchedEffect
        state.loading = true
        try {
            val q = query() ?: return@LaunchedEffect
            state.imdbId = q.imdbId
            val caps = withContext(Dispatchers.Default) { DeviceCapsProbe.caps(ctx) }
            state.caps = caps
            val (_, report) = app.sourcesLookup.findWithReport(
                q, s.torboxKey, s.addonUrls,
                onUpdate = { list ->
                    if (state.imdbId == null) state.imdbId = list.firstNotNullOfOrNull { it.resolvedImdbId }
                    state.raw = list
                    state.ranked = SourceRank.rank(list, caps, runtimeSec, currentSourcePolicy())
                },
                disabledAddonIds = s.disabledAddonIds,
                addonMetas = app.store.addonMeta(),
                onMeta = { app.store.setAddonMeta(it.id, it) },
            )
            state.report = report
            AppLog.d("Sources", report.logLine(safeLogKey(key)))
        } finally {
            state.loading = false
        }
    }
    LaunchedEffect(s.sourceMaxHeight, s.sourcePrefer, profileLangOrder) {
        val caps = state.caps ?: return@LaunchedEffect
        if (state.raw.isNotEmpty()) {
            state.ranked = SourceRank.rank(state.raw, caps, state.runtimeSec, currentSourcePolicy())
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
        when (SourceRank.playDecision(state.ranked, currentSourcePolicy())) {
            is SourceRank.PlayDecision.PlayIptv -> playIptv()
            SourceRank.PlayDecision.ChooseSource -> state.open = true
        }
    }
}

internal fun safeLogKey(key: Any?): String {
    val raw = key?.toString()?.trim().orEmpty()
    if (raw.isEmpty()) return "-"
    if (raw.contains("://") || raw.contains("?") || raw.contains("\n")) {
        return "opaque#${raw.hashCode().toUInt().toString(16)}"
    }
    return raw.take(64)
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
    onSourcePicked: ((Source, String, Map<String, String>, String) -> Unit)? = null,
    titleOverride: String? = null,
) {
    if (!state.open) return
    if (!sourcesEnabled()) {
        SourcesNotSetUpDialog { state.open = false; onClose() }
        return
    }
    val app = RelayApp.instance
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Source?>(null) }
    var details by remember { mutableStateOf<Source?>(null) }
    var prefsOpen by remember { mutableStateOf(false) }
    var filtersExpanded by remember { mutableStateOf(false) }
    val caps = state.caps
    val first = remember { FocusRequester() }
    InitialFocus(first)
    val close = { state.open = false; onClose() }
    val deliver: (() -> Unit) -> Unit = { action ->
        state.open = false
        action()
        onClose()
    }
    val deliverResolved: (Source, String, Map<String, String>, String) -> Unit = { src, url, headers, label ->
        if (onSourcePicked != null) onSourcePicked(src, url, headers, label)
        else playResolved(url, headers, label)
    }
    // Single reversible filter row: All, Ready only, quality, language, source chips. If refreshed results drop the selected place/lang, reset it.
    var filter by remember { mutableStateOf(SourceGroups.Filter()) }
    LaunchedEffect(state.ranked) {
        val p = filter.place
        val l = filter.lang
        var next = filter
        if (p != null && state.ranked.none { SourceGroups.place(it) == p }) next = next.copy(place = null)
        if (l != null && state.ranked.none { l in it.traits.languages }) next = next.copy(lang = null)
        if (next != filter) filter = next
    }
    val shown = remember(state.ranked, filter) { SourceGroups.apply(state.ranked, filter) }
    val hasRecommended = !filter.active && caps != null && SourceRank.recommendedIndex(shown, caps) == 0
    // A long list: "Top" (and, on a TV, the first Back) returns to the first copy instead of pressing Up all the way.
    val listState = rememberLazyListState()
    val scrolled by remember { derivedStateOf { listState.firstVisibleItemIndex > 2 } }
    val tv = rememberIsTv()
    val toTop: () -> Unit = {
        scope.launch {
            listState.animateScrollToItem(0)
            withFrameNanos { }
            runCatching { first.requestFocus() }
        }
    }
    val backOrClose: () -> Unit = {
        if (tv && (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0)) toTop() else close()
    }
    TvDialog(backOrClose, width = 720.dp, scrollContent = false) {
        val cfg = androidx.compose.ui.platform.LocalConfiguration.current
        val short = cfg.screenHeightDp < 480
        val narrow = cfg.screenWidthDp < 560
        val compactHeader = narrow
        val closeInHeader = short && cfg.screenWidthDp >= 420
        val baseTitle = titleOverride ?: if (season != null && episode != null) "Choose a source · S$season E$episode" else "Choose a source"
        val compactTitle = titleOverride ?: if (season != null && episode != null) "Sources · S$season E$episode" else "Sources"
        val sheetTitle = if (compactHeader) compactTitle else baseTitle
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(
                sheetTitle,
                Modifier.weight(1f).padding(end = 8.dp),
                fontSize = if (compactHeader) Type.title else Type.heading,
                lineHeight = if (compactHeader) 24.sp else androidx.compose.ui.unit.TextUnit.Unspecified,
                fontWeight = FontWeight.Bold,
                color = Palette.text,
                maxLines = if (compactHeader) 3 else 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (scrolled && !compactHeader) {
                PillButton("↑ Top", toTop, key = "src:top", compact = true)
                Spacer(Modifier.width(6.dp))
            }
            if (compactHeader) {
                Focusable(
                    { prefsOpen = true },
                    Modifier.defaultMinSize(minWidth = 44.dp, minHeight = 44.dp).semantics { contentDescription = "Source preferences" },
                    key = "src:prefs",
                    shape = CircleShape,
                ) { f ->
                    Box(
                        Modifier.background(if (f) Palette.accent2 else Palette.surface2, CircleShape).padding(10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Settings, contentDescription = null, tint = if (f) Color.Black else Palette.text, modifier = Modifier.size(18.dp))
                    }
                }
            } else {
                PillButton("Source preferences", { prefsOpen = true }, key = "src:prefs", compact = true)
            }
            if (closeInHeader) {
                Spacer(Modifier.width(6.dp))
                PillButton("Close", close, key = "src:close", compact = true)
            }
        }
        if (scrolled && compactHeader) PillButton("↑ Top", toTop, key = "src:top", compact = true)
        SourceFilters(
            state.ranked, filter, compact = compactHeader,
            expanded = filtersExpanded, onToggleExpand = { filtersExpanded = !filtersExpanded },
        ) { filter = it }
        if (!short) SourceLegend()
        if (state.loading) Text("Still looking for more copies…", fontSize = Type.small, color = Palette.dim)
        else if (state.ranked.isEmpty() && onlyChosen) {
            Text("No sources available for this title.", fontSize = Type.small, color = Palette.dim)
        } else if (!short) {
            state.report?.let { r -> searchedText(r)?.let { Text(it, fontSize = Type.small, color = Palette.dim) } }
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 420.dp).testTag("sources_list"), state = listState, verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
                val isRec = hasRecommended && i == 0
                if (isRec) {
                    Text(
                        "RECOMMENDED",
                        color = Palette.accent,
                        fontSize = Type.label,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                    )
                } else if (hasRecommended && i == 1) {
                    Text(
                        "OTHER SOURCES",
                        color = Palette.dim,
                        fontSize = Type.label,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 4.dp, top = 6.dp),
                    )
                }
                val rowModifier = if (isRec) {
                    Modifier
                        .fillMaxWidth()
                        .background(Palette.surface.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                        .border(1.dp, Palette.accent.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                        .padding(2.dp)
                } else Modifier.fillMaxWidth()
                Box(rowModifier) {
                SourceRow(s, playable, busy == s.id, if (i == 0) first else null, onInfo = { details = s }) {
                    when {
                        busy != null -> Unit
                        s.origin == Source.Origin.IPTV -> deliver { playIptv() }
                        s.readiness == Source.Readiness.NEEDS_FETCH -> confirm = s
                        else -> {
                            busy = s.id
                            scope.launch {
                                val key = app.store.settings.torboxKey
                                if (onlyChosen) {
                                    val resolved = app.sourcesLookup.resolve(s, key, season, episode)
                                    busy = null
                                    if (resolved is SourcesLookup.Resolved.Play) {
                                        deliver {
                                            deliverResolved(s, resolved.url, resolved.headers, "${s.originName} · ${SourceParser.badge(s.traits)}")
                                        }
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
                                if (got != null) {
                                    val (used, r) = got
                                    AppLog.i("Sources", "Playing a ${SourceParser.badge(used.traits)} copy from ${used.originName}")
                                    deliver {
                                        deliverResolved(used, r.url, r.headers, "${used.originName} · ${SourceParser.badge(used.traits)}")
                                    }
                                } else {
                                    AppLog.i("Sources", "No other copy resolved; playing IPTV")
                                    Toast.makeText(ctx, "Those copies didn't work. Playing your IPTV copy.", Toast.LENGTH_LONG).show()
                                    deliver { playIptv() }
                                }
                            }
                        }
                    }
                }
                }
            }
            if (short) {
                item(key = "src:legend") {
                    Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        SourceLegend()
                        if (!state.loading && !(state.ranked.isEmpty() && onlyChosen)) {
                            state.report?.let { r -> searchedText(r)?.let { Text(it, fontSize = Type.small, color = Palette.dim) } }
                        }
                    }
                }
            }
        }
        if (!closeInHeader) PillButton("Close", close, key = "src:close", compact = short)
    }
    if (prefsOpen) SourcePreferencesSheetDialog { prefsOpen = false }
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
                            if (r is SourcesLookup.Resolved.Play) {
                                AppLog.i("Sources", "Opening uncached ${SourceParser.badge(s.traits)} copy from ${s.originName}")
                                deliver {
                                    deliverResolved(s, r.url, r.headers, "${s.originName} · ${SourceParser.badge(s.traits)}")
                                }
                            } else {
                                val msg = (r as? SourcesLookup.Resolved.Failed)?.message ?: "Couldn't open that copy."
                                Toast.makeText(ctx, if (onlyChosen) msg else "$msg Playing your IPTV copy.", Toast.LENGTH_LONG).show()
                                if (!onlyChosen) deliver { playIptv() }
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
    Source.Readiness.READY -> Palette.statusReady
    Source.Readiness.NEEDS_FETCH -> Palette.statusFetch
    Source.Readiness.UNVERIFIED -> Palette.statusUnverified
    Source.Readiness.IPTV -> Palette.statusIptv
}

@Composable
private fun StateChip(r: Source.Readiness, modifier: Modifier = Modifier) {
    Box(modifier.background(stateColor(r), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 2.dp), contentAlignment = Alignment.Center) {
        Text(stateLabel(r), color = Color.White, fontSize = Type.caption, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** The dot a copy is drawn with: green Ready (IPTV copies too), amber Download first, grey Unverified. */
private fun dotColor(d: SourceGroups.Dot): Color = when (d) {
    SourceGroups.Dot.READY -> Palette.statusReady
    SourceGroups.Dot.NEEDS_FETCH -> Palette.statusFetch
    SourceGroups.Dot.UNVERIFIED -> Palette.statusUnverified
}

private fun dotLabel(d: SourceGroups.Dot): String = when (d) {
    SourceGroups.Dot.READY -> "Ready"
    SourceGroups.Dot.NEEDS_FETCH -> "Download first"
    SourceGroups.Dot.UNVERIFIED -> "Unverified"
}

@Composable
private fun Dot(d: SourceGroups.Dot, size: androidx.compose.ui.unit.Dp = 14.dp) = StatusDot(d, size)

/**
 * A copy's state by shape as well as colour, so it reads without telling green from amber: a filled dot for
 * Ready, a ring for Download first, a dashed ring for Unverified.
 */
@Composable
internal fun StatusDot(d: SourceGroups.Dot, size: androidx.compose.ui.unit.Dp = 14.dp) {
    val color = dotColor(d)
    androidx.compose.foundation.Canvas(Modifier.size(size)) {
        val stroke = this.size.minDimension / 5f
        val radius = (this.size.minDimension - stroke) / 2f
        when (d) {
            SourceGroups.Dot.READY -> drawCircle(color, radius = this.size.minDimension / 2f)
            SourceGroups.Dot.NEEDS_FETCH -> drawCircle(color, radius = radius, style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke))
            SourceGroups.Dot.UNVERIFIED -> {
                val dash = (2f * Math.PI.toFloat() * radius) / 8f
                drawCircle(
                    color, radius = radius,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(
                        width = stroke,
                        pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(dash * 0.6f, dash * 0.4f)),
                    ),
                )
            }
        }
    }
}

/** What each state means, for the legend and for screen readers. */
internal fun dotMeaning(d: SourceGroups.Dot): String = when (d) {
    SourceGroups.Dot.READY -> "Ready: plays now"
    SourceGroups.Dot.NEEDS_FETCH -> "Download first: the service fetches it first"
    SourceGroups.Dot.UNVERIFIED -> "Unverified: may take a moment"
}

/** The legend: each state's own mark and colour beside its meaning (it used to be three grey "●"). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourceLegend(modifier: Modifier = Modifier) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SourceGroups.Dot.entries.forEach { d ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(d, 11.dp)
                Spacer(Modifier.width(6.dp))
                Text(dotMeaning(d), fontSize = Type.caption, color = Palette.dim)
            }
        }
    }
}

/** One legend entry, which is also a filter: lit when it is the one chosen. */
@Composable
private fun LegendChip(label: String, count: Int?, dot: SourceGroups.Dot?, selected: Boolean, key: String, onClick: () -> Unit) {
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
            if (count != null) {
                Spacer(Modifier.width(6.dp))
                Text(count.toString(), color = Palette.dim, fontSize = Type.caption)
            }
        }
    }
}

/** Compact preferences dialog opened from the Sources sheet. */
@Composable
private fun SourcePreferencesSheetDialog(onDismiss: () -> Unit) {
    val store = RelayApp.instance.store
    store.version.intValue
    val s = store.settings
    val first = remember { FocusRequester() }
    InitialFocus(first)
    val policies = listOf("smart", "ask", "auto")
    val heights = listOf(0, 2160, 1080, 720)
    val prefers = listOf("quality", "reliability", "smaller")

    fun policyLabel(p: String) = when (p) {
        "ask" -> "Always ask"
        "auto" -> "Auto-play best"
        else -> "Smart"
    }
    fun heightLabel(h: Int) = when (h) {
        2160 -> "4K (2160p)"
        1080 -> "1080p"
        720 -> "720p"
        else -> "Any"
    }
    fun preferLabel(p: String) = when (p) {
        "reliability", "speed" -> "Reliability"
        "smaller", "data" -> "Smaller size"
        else -> "Best quality"
    }

    TvDialog(onDismiss, width = 560.dp) {
        Text("Source preferences", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        ListRow(
            "Play policy",
            onClick = {
                val idx = policies.indexOf(s.sourcePlayPolicy).let { if (it < 0) 0 else it }
                store.settings = s.copy(sourcePlayPolicy = policies[(idx + 1) % policies.size])
            },
            key = "src:pref:policy",
            trailing = policyLabel(s.sourcePlayPolicy),
            focusRequester = first,
            scaleOnFocus = 1f,
        )
        ListRow(
            "Max resolution",
            onClick = {
                val idx = heights.indexOf(s.sourceMaxHeight).let { if (it < 0) 0 else it }
                store.settings = s.copy(sourceMaxHeight = heights[(idx + 1) % heights.size])
            },
            key = "src:pref:height",
            trailing = heightLabel(s.sourceMaxHeight),
            scaleOnFocus = 1f,
        )
        ListRow(
            "Prefer",
            onClick = {
                val idx = prefers.indexOf(s.sourcePrefer).let { if (it < 0) 0 else it }
                store.settings = s.copy(sourcePrefer = prefers[(idx + 1) % prefers.size])
            },
            key = "src:pref:prefer",
            trailing = preferLabel(s.sourcePrefer),
            scaleOnFocus = 1f,
        )
        PillButton("Done", onDismiss, key = "src:pref:done", primary = true)
    }
}

/** Single compact filter row: All, "Ready only", quality chips, top languages, and source chips. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourceFilters(
    all: List<Source>,
    filter: SourceGroups.Filter,
    compact: Boolean = false,
    expanded: Boolean = true,
    onToggleExpand: () -> Unit = {},
    onChange: (SourceGroups.Filter) -> Unit,
) {
    if (all.isEmpty()) return
    val dots = SourceGroups.dotCounts(all, filter)
    val readyCount = dots.getValue(SourceGroups.Dot.READY)
    val hasNonReady = dots.getValue(SourceGroups.Dot.NEEDS_FETCH) > 0 || dots.getValue(SourceGroups.Dot.UNVERIFIED) > 0
    val places = SourceGroups.placeCounts(all, filter)
    val qualities = SourceGroups.qualityCounts(all, filter)
    val langs = SourceGroups.langCounts(all, filter).filter { it.second > 0 || filter.lang == it.first }.take(2)
    val showReadyToggle = hasNonReady || filter.dot != null
    val show4k = (qualities[SourceGroups.QualityChip.UHD_4K] ?: 0) > 0 || filter.quality == SourceGroups.QualityChip.UHD_4K
    val show1080 = (qualities[SourceGroups.QualityChip.FHD_1080] ?: 0) > 0 || filter.quality == SourceGroups.QualityChip.FHD_1080
    val showPlaces = places.size > 1 || filter.place != null
    val hasSecondary = show4k || show1080 || langs.isNotEmpty() || showPlaces
    val secondaryActiveCount =
        (if (filter.quality != SourceGroups.QualityChip.ALL) 1 else 0) +
            (if (filter.lang != null) 1 else 0) +
            (if (filter.place != null) 1 else 0)
    val showSecondary = !compact || expanded
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        LegendChip("All", all.size, null, !filter.active, "src:filter:all") {
            onChange(SourceGroups.Filter())
        }
        if (showReadyToggle) {
            LegendChip(
                "Ready only", readyCount, SourceGroups.Dot.READY, filter.dot == SourceGroups.Dot.READY, "src:filter:ready",
            ) {
                onChange(filter.copy(dot = if (filter.dot == SourceGroups.Dot.READY) null else SourceGroups.Dot.READY))
            }
        }
        if (compact && hasSecondary) {
            val label = if (secondaryActiveCount > 0) "Filters ($secondaryActiveCount)" else if (expanded) "Hide filters" else "Filters"
            LegendChip(label, null, null, expanded || secondaryActiveCount > 0, "src:filter:more") {
                onToggleExpand()
            }
        }
        if (showSecondary) {
            if (show4k) {
                LegendChip(
                    "4K", qualities[SourceGroups.QualityChip.UHD_4K] ?: 0, null,
                    filter.quality == SourceGroups.QualityChip.UHD_4K, "src:filter:4k",
                ) {
                    val next = if (filter.quality == SourceGroups.QualityChip.UHD_4K) SourceGroups.QualityChip.ALL else SourceGroups.QualityChip.UHD_4K
                    onChange(filter.copy(quality = next))
                }
            }
            if (show1080) {
                LegendChip(
                    "1080p", qualities[SourceGroups.QualityChip.FHD_1080] ?: 0, null,
                    filter.quality == SourceGroups.QualityChip.FHD_1080, "src:filter:1080p",
                ) {
                    val next = if (filter.quality == SourceGroups.QualityChip.FHD_1080) SourceGroups.QualityChip.ALL else SourceGroups.QualityChip.FHD_1080
                    onChange(filter.copy(quality = next))
                }
            }
            for ((l, n) in langs) {
                LegendChip(l, n, null, filter.lang == l, "src:filter:lang:$l") {
                    onChange(filter.copy(lang = if (filter.lang == l) null else l))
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
    val tv = rememberIsTv()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val narrow = maxWidth < 520.dp
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val state = SourceGroups.dot(s.readiness)
            Focusable(
                onClick,
                Modifier.weight(1f).semantics { stateDescription = dotMeaning(state) },
                key = "src:${s.id}", shape = RoundedCornerShape(8.dp), focusRequester = focusRequester, scaleOnFocus = 1.01f,
            ) { f ->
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
                        Text(
                            SourceGroups.place(s), color = Palette.text, fontSize = Type.caption, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.border(1.dp, Palette.dim.copy(alpha = 0.6f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                        if (details.isNotEmpty()) {
                            Text(details, color = if (playable) Palette.text else Palette.dim, fontSize = Type.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
            Focusable(
                onInfo,
                Modifier
                    .then(if (tv) Modifier else Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp))
                    .semantics { contentDescription = "Details for ${SourceGroups.place(s)}" },
                key = "src:i:${s.id}",
                shape = RoundedCornerShape(16.dp),
            ) { f ->
                Box(
                    Modifier
                        .then(if (tv) Modifier else Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp))
                        .background(if (f) Palette.accent2 else Palette.surface2, RoundedCornerShape(16.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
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

@Composable
internal fun ResumeSourceRecoveryDialog(
    title: String,
    reason: String,
    onTryAgain: () -> Unit,
    onChooseAnother: () -> Unit,
    onPlayIptv: () -> Unit,
    onDismiss: () -> Unit,
) {
    val first = remember { FocusRequester() }
    TvDialog(onDismiss, width = 560.dp) {
        InitialFocus(first)
        Text("Source unavailable", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        Text("$title\n$reason", fontSize = Type.small, color = Palette.dim)
        ListRow("Try again", { onDismiss(); onTryAgain() }, key = "rec:retry", focusRequester = first)
        ListRow("Choose another source", { onDismiss(); onChooseAnother() }, key = "rec:choose")
        ListRow("Play IPTV copy", { onDismiss(); onPlayIptv() }, key = "rec:iptv")
        ListRow("Cancel", onDismiss, key = "rec:cancel")
    }
}

