package dev.relay.tv.ui

import androidx.compose.foundation.basicMarquee
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import dev.relay.tv.RelayApp
import dev.relay.tv.data.Channel
import dev.relay.tv.data.EpgEntry
import dev.relay.tv.player.Playback
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.material.icons.filled.PlayArrow

private const val DP_PER_MIN = GuideTimes.DP_PER_MIN // 1 hour = 240 dp
private val CHANNEL_COL = 170.dp

object GuideLayout {
    fun rowHeightDp(fontScale: Float): Float = (60f * fontScale.coerceAtLeast(1f)).coerceAtLeast(60f)
    fun rulerHeightDp(fontScale: Float): Float = maxOf(30f, 24f * fontScale.coerceAtLeast(1f) + 8f)

    /** The ruler also holds "Jump to now" over the date (two short lines), at its left. */
    fun rulerWithJumpHeightDp(fontScale: Float): Float = maxOf(rulerHeightDp(fontScale), 44f * fontScale.coerceAtLeast(1f))
}

/**
 * TiviMate-style guide: channels down the side, time across. D-pad moves cell to cell and the
 * timeline follows focus; phones can drag it sideways. OK on a past show opens catch-up, on the
 * current show plays the channel, on a future show sets or clears a reminder.
 */
@Composable
fun GuideGrid(channels: List<Channel>, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val density = LocalDensity.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis() / 1000) }
    val initialRefresh = remember { now / 900 }
    LaunchedEffect(Unit) {
        while (true) {
            val time = System.currentTimeMillis()
            now = time / 1000
            delay(60_000 - time % 60_000)
        }
    }
    val window = GuideWindow.at(now)
    val windowStart = window.start
    val windowEnd = window.end
    val totalMin = ((windowEnd - windowStart) / 60).toFloat()
    val ui = RelayApp.instance.ui
    val initialStart = ui.guideTimeOrigin ?: windowStart
    val shiftMin = (windowStart - initialStart) / 60f
    var anchorMin by ui.guideAnchorMinutes
    androidx.compose.runtime.LaunchedEffect(ui) {
        if (ui.guideTimeOrigin == null) {
            ui.guideTimeOrigin = windowStart
            anchorMin = (now - initialStart) / 60f - 30
        }
    }
    val animatedAnchor = animateFloatAsState(anchorMin, label = "guideScroll")
    val store = RelayApp.instance.store
    // Programmes with a reminder, as (channel, start). Equal sets keep the same instance, so rows aren't redrawn needlessly.
    val reminders by remember { derivedStateOf { store.version.intValue; store.reminders.map { it.channelId to it.start }.toSet() } }
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(message) {
        if (message != null) {
            delay(2_500)
            message = null
        }
    }

    BoxWithConstraints(modifier) {
        val viewportMin = ((maxWidth - CHANNEL_COL).value / DP_PER_MIN).coerceAtLeast(1f)
        val maxOffset = (totalMin - viewportMin).coerceAtLeast(0f)
        val pxPerMin = with(density) { DP_PER_MIN.dp.toPx() }
        val rowHeight = GuideLayout.rowHeightDp(density.fontScale).dp
        val rulerHeight = GuideLayout.rulerWithJumpHeightDp(density.fontScale).dp
        val shown = remember(animatedAnchor, shiftMin, maxOffset) {
            derivedStateOf { (animatedAnchor.value - shiftMin).coerceIn(0f, maxOffset) }
        }
        fun offset() = (anchorMin - shiftMin).coerceIn(0f, maxOffset)

        fun reveal(startMin: Float, endMin: Float) {
            val offsetMin = offset()
            anchorMin = shiftMin + when {
                endMin <= offsetMin + 5 -> (startMin - 10).coerceIn(0f, maxOffset)
                startMin >= offsetMin + viewportMin - 25 -> (startMin - 30).coerceIn(0f, maxOffset)
                else -> offsetMin
            }
        }

        Column(
            Modifier.fillMaxSize().pointerInput(maxOffset, shiftMin, pxPerMin) {
                detectHorizontalDragGestures { _, dx ->
                    anchorMin = shiftMin + (offset() - dx / pxPerMin).coerceIn(0f, maxOffset)
                }
            },
        ) {
            // Time ruler. "Jump to now" sits at its left over the date, in the channel column, instead of taking a
            // row of its own above the guide.
            Row(Modifier.fillMaxWidth().height(rulerHeight)) {
                Box(Modifier.width(CHANNEL_COL).fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
                    val day = dayFormat.format(Date(now * 1000))
                    Focusable(
                        { anchorMin = (now - initialStart) / 60f - viewportMin / 4 },
                        Modifier.padding(end = 6.dp).semantics { contentDescription = "Jump to now, $day" },
                        shape = RoundedCornerShape(8.dp),
                        scaleOnFocus = 1f,
                    ) { f ->
                        Column(
                            Modifier.background(if (f) Palette.accent else Palette.surface).padding(horizontal = 10.dp, vertical = 3.dp),
                        ) {
                            Text(
                                "Jump to now", color = if (f) Color.Black else Palette.text, fontSize = Type.caption,
                                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            Text(day, color = if (f) Color.Black else Palette.dim, fontSize = Type.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Box(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
                    Box(
                        Modifier
                            .wrapContentWidth(Alignment.Start, unbounded = true)
                            .width((totalMin * DP_PER_MIN).dp)
                            .fillMaxHeight()
                            .offset { IntOffset(-(shown.value * pxPerMin).roundToInt(), 0) },
                    ) {
                        var t = windowStart
                        val fmt = rulerFormat
                        while (t < windowEnd) {
                            val x = ((t - windowStart) / 60f * DP_PER_MIN).dp
                            Text(fmt.format(Date(t * 1000)), color = Palette.dim, fontSize = Type.label, modifier = Modifier.offset(x = x + 4.dp, y = 6.dp))
                            t += 1800
                        }
                        NowLine(((now - windowStart) / 60f * DP_PER_MIN).dp, ruler = true)
                    }
                }
            }
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().fadeEdges(top = 8.dp),
                state = ui.guideList,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                contentPadding = PaddingValues(vertical = 8.dp),
            ) {
                itemsIndexed(channels, key = { _, c -> c.id }) { i, ch ->
                    GuideRow(
                        ch = ch,
                        refresh = now / 900,
                        initialRefresh = initialRefresh,
                        windowStart = windowStart,
                        windowEnd = windowEnd,
                        now = now,
                        totalMin = totalMin,
                        shown = shown,
                        reminders = reminders,
                        pxPerMin = pxPerMin,
                        rowHeight = rowHeight,
                        onReveal = ::reveal,
                        onWatch = { Playback.live(ctx, channels, i) },
                        onMessage = { message = it },
                    )
                }
            }
        }
        message?.let {
            Text(
                it,
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(12.dp)
                    .background(Palette.surface2, RoundedCornerShape(8.dp))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                color = Palette.text, fontSize = Type.small,
            )
        }
    }
}

@Composable
internal fun GuideAgenda(channels: List<Channel>, modifier: Modifier = Modifier) {
    val app = RelayApp.instance
    val ui = app.ui
    val context = LocalContext.current
    var chooseChannel by remember { mutableStateOf(false) }
    val index = channels.indexOfFirst { it.id == ui.guideChannelId }.coerceAtLeast(0)
    val channel = channels.getOrNull(index) ?: return
    var now by remember { mutableLongStateOf(System.currentTimeMillis() / 1000) }
    LaunchedEffect(Unit) {
        while (true) {
            val time = System.currentTimeMillis()
            now = time / 1000
            delay(60_000 - time % 60_000)
        }
    }
    val window = GuideWindow.at(now)
    var programmes by remember(channel.id) { mutableStateOf<List<EpgEntry>?>(null) }
    var failed by remember(channel.id) { mutableStateOf(false) }
    var retry by remember(channel.id) { mutableIntStateOf(0) }
    LaunchedEffect(channel.id, window, app.catalog.epgVersion, retry) {
        val result = app.catalog.gridEpgOrNull(channel, window.start, window.end, fresh = retry > 0)
        failed = result == null
        programmes = result?.sortedBy { it.start }
    }
    fun select(entry: Channel) {
        if (ui.guideChannelId != entry.id) ui.guideAgendaList = androidx.compose.foundation.lazy.LazyListState()
        ui.guideChannelId = entry.id
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Previous and next channel either side of the picker, so stepping through doesn't need the list.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            PillButton("‹", { channels.getOrNull(index - 1)?.let(::select) }, compact = true, key = "agenda:prev")
            Box(Modifier.weight(1f)) {
                PillButton(splitChannelName(channel.name).second + " ▾", { chooseChannel = true }, fill = true, key = "agenda:pick")
            }
            PillButton("›", { channels.getOrNull(index + 1)?.let(::select) }, compact = true, key = "agenda:next")
        }
        PillButton("Watch live", { Playback.live(context, channels, index) }, primary = true)
        val upcoming = programmes?.filter { it.end > now }
        when {
            failed -> PillButton("Retry guide", { retry++ })
            upcoming == null -> Text("Loading schedule…", color = Palette.dim)
            upcoming.isEmpty() -> Text("No upcoming programmes", color = Palette.dim)
            else -> LazyColumn(state = ui.guideAgendaList, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(upcoming, key = { _, programme -> programme.start }) { _, programme ->
                    val current = programme.start <= now && now < programme.end
                    val reminder = !current && ReminderCenter.isSet(channel.id, programme.start)
                    // A tap on what is on now watches it; on a later programme it sets (or clears) a reminder.
                    Focusable(
                        {
                            if (current) Playback.live(context, channels, index)
                            else android.widget.Toast.makeText(context, ReminderCenter.toggle(channel, programme), android.widget.Toast.LENGTH_SHORT).show()
                        },
                        Modifier.fillMaxWidth(),
                        key = "agenda:${channel.id}:${programme.start}",
                        scaleOnFocus = 1f,
                    ) { f ->
                        Column(Modifier.fillMaxWidth().background(if (f) Palette.surface2 else Palette.surface).padding(12.dp)) {
                            Text(
                                when {
                                    current -> "Now · ${hhmm(programme.start)} · tap to watch"
                                    reminder -> "${hhmm(programme.start)} · Reminder set"
                                    else -> "${hhmm(programme.start)} · tap for a reminder"
                                },
                                color = if (current) Palette.accent else Palette.dim, fontSize = Type.label,
                            )
                            Text(programme.title, color = Palette.text, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
    if (chooseChannel) {
        var find by remember { mutableStateOf("") }
        val shown = remember(channels, find) {
            val q = find.trim().lowercase()
            if (q.isEmpty()) channels else channels.filter { q in it.name.lowercase() }
        }
        TvDialog({ chooseChannel = false }, scrollContent = false) {
            Text("Choose a channel", color = Palette.text, fontSize = Type.title)
            if (channels.size > 12) TvTextField(find, { find = it }, "Find channel", Modifier.fillMaxWidth())
            val listState = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex = if (find.isEmpty()) index.coerceAtLeast(0) else 0)
            LazyColumn(Modifier.weight(1f, fill = false), state = listState) {
                itemsIndexed(shown, key = { _, entry -> entry.id }) { _, entry ->
                    ListRow(splitChannelName(entry.name).second, {
                        select(entry)
                        chooseChannel = false
                    }, selected = entry.id == channel.id, key = "agenda:ch:${entry.id}")
                }
            }
            PillButton("Cancel", { chooseChannel = false })
        }
    }
}

@Composable
private fun NowLine(x: androidx.compose.ui.unit.Dp, ruler: Boolean = false) {
    if (ruler) {
        // In the time ruler: a solid tick ending in a dot, where the eye looks for "now".
        Box(Modifier.offset(x = x).width(2.dp).fillMaxHeight().background(Palette.accent))
        Box(
            Modifier.offset(x = x - 3.dp).fillMaxHeight().width(8.dp),
            contentAlignment = Alignment.BottomCenter,
        ) { Box(Modifier.size(8.dp).background(Palette.accent, androidx.compose.foundation.shape.CircleShape)) }
    } else {
        // Through the programmes: a thin, faint line that doesn't cover their titles.
        Box(Modifier.offset(x = x).width(1.dp).fillMaxHeight().background(Palette.accent.copy(alpha = 0.38f)))
    }
}

@Composable
private fun GuideRow(
    ch: Channel,
    refresh: Long,
    initialRefresh: Long,
    windowStart: Long,
    windowEnd: Long,
    now: Long,
    totalMin: Float,
    shown: State<Float>,
    reminders: Set<Pair<Int, Long>>,
    pxPerMin: Float,
    rowHeight: Dp = GuideLayout.rowHeightDp(LocalDensity.current.fontScale).dp,
    onReveal: (Float, Float) -> Unit,
    onWatch: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val app = RelayApp.instance
    val ctx = LocalContext.current
    var entries by remember(ch.id) { mutableStateOf<List<EpgEntry>?>(null) }
    var failed by remember(ch.id) { mutableStateOf(false) }
    var retry by remember(ch.id) { mutableIntStateOf(0) }
    LaunchedEffect(ch.id, refresh, retry, windowStart, windowEnd) {
        delay(dev.relay.tv.data.DeviceTier.current.gridRowDelayMs) // let fast scrolling skip rows before asking the provider
        val fresh = refresh != initialRefresh || retry > 0
        val got = app.catalog.gridEpgOrNull(ch, windowStart, windowEnd, fresh)
        // A failed reload keeps what's already on screen.
        if (got != null) entries = got
        failed = got == null && entries == null
    }
    val window = GuideWindow(windowStart, windowEnd)
    val memory = LocalFocusMemory.current
    val programmePrefix = "gp:${ch.id}:"
    var lastProgramme by remember(ch.id) { mutableStateOf<EpgEntry?>(null) }
    LaunchedEffect(window, entries) {
        val previous = lastProgramme ?: return@LaunchedEffect
        if (memory.lastKey == "$programmePrefix${previous.start}" && window.expired(previous)) {
            val current = entries?.firstOrNull { it.start <= now && now < it.end && window.shows(it) }
            memory.lastKey = current?.let { "$programmePrefix${it.start}" } ?: "gch:${ch.id}"
            memory.scheduleRestore()
        }
    }
    val (tag, title) = remember(ch.name) { splitChannelName(ch.name) }
    // OK on the programme that is on now: channels with catch-up offer to start it from the beginning.
    var startOver by remember(ch.id) { mutableStateOf<EpgEntry?>(null) }
    startOver?.let { e ->
        val first = remember { FocusRequester() }
        InitialFocus(first)
        TvDialog({ startOver = null }) {
            Text(e.title, fontSize = Type.title, fontWeight = FontWeight.Bold, color = Palette.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("on $title", fontSize = Type.bodyLarge, color = Palette.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PillButton("Watch live", { startOver = null; onWatch() }, focusRequester = first, primary = true, icon = Icons.Filled.PlayArrow, key = "so:live")
                PillButton("Start over", { startOver = null; Playback.catchup(ctx, ch, e) }, icon = Icons.Filled.Refresh, key = "so:restart")
            }
        }
    }

    Row(Modifier.fillMaxWidth().height(rowHeight)) {
        Focusable(onWatch, Modifier.width(CHANNEL_COL - 6.dp).fillMaxHeight(), key = "gch:${ch.id}", shape = RoundedCornerShape(8.dp), scaleOnFocus = 1f) { f ->
            Row(
                Modifier.fillMaxSize().background(if (f) Palette.surface2 else Palette.surface).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(width = 44.dp, height = 30.dp).background(Color(0xFFF2F5FA), RoundedCornerShape(4.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    LogoImage(ch.logo, Modifier.fillMaxSize().padding(2.dp)) {
                        Text(initials(title), color = Color(0xFF5B6B85), fontSize = Type.label, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(title, color = Palette.text, fontSize = Type.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(ch.num.takeIf { it > 0 }?.toString(), tag).joinToString("  "),
                        color = Palette.dim, fontSize = Type.label, maxLines = 1,
                    )
                }
            }
        }
        Spacer(Modifier.width(6.dp))
        var viewportPx by remember { mutableIntStateOf(0) }
        Box(Modifier.weight(1f).fillMaxHeight().clipToBounds().onSizeChanged { viewportPx = it.width }) {
            // Programmes more than a screen away can't take focus, so a geometric search can't jump far along
            // the row; the neighbours on each side stay focusable so Left and Right still scroll the guide.
            val viewMin = if (pxPerMin > 0f && viewportPx > 0) viewportPx / pxPerMin else Float.MAX_VALUE
            fun near(startMin: Float, endMin: Float): Boolean =
                endMin >= shown.value - viewMin && startMin <= shown.value + 2 * viewMin
            Box(
                Modifier
                    .wrapContentWidth(Alignment.Start, unbounded = true)
                    .width((totalMin * DP_PER_MIN).dp)
                    .fillMaxHeight()
                    .offset { IntOffset(-(shown.value * pxPerMin).roundToInt(), 0) },
            ) {
                val list = remember(entries, window) { entries?.filter(window::shows) }
                val nowX = ((now - windowStart) / 60f * DP_PER_MIN).dp
                when {
                    list == null && failed -> {
                        val s = ((now - windowStart) / 60f).coerceAtLeast(0f)
                        val w = 180f
                        Focusable({ failed = false; retry++ }, Modifier.offset(x = (s * DP_PER_MIN).dp).width((w * DP_PER_MIN).dp).fillMaxHeight(), key = "gfail:${ch.id}", shape = RoundedCornerShape(6.dp), scaleOnFocus = 1f, onFocused = { onReveal(s, s + w) }) { f ->
                            Box(Modifier.fillMaxSize().background(if (f) Palette.surface2 else Palette.surface).padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) {
                                Text("Couldn't load guide · OK to retry", color = Palette.danger, fontSize = Type.caption, maxLines = 1)
                            }
                        }
                    }
                    // Focusable, so a row still loading doesn't make Up and Down skip it; OK watches the channel.
                    list == null -> {
                        val s = ((now - windowStart) / 60f).coerceAtLeast(0f)
                        val w = 180f
                        Focusable(onWatch, Modifier.offset(x = (s * DP_PER_MIN).dp).width((w * DP_PER_MIN).dp).fillMaxHeight(), key = "gload:${ch.id}", shape = RoundedCornerShape(6.dp), scaleOnFocus = 1f, onFocused = { onReveal(s, s + w) }) { f ->
                            Box(Modifier.fillMaxSize().background(if (f) Palette.surface2 else Color.Transparent).padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) {
                                Text("Loading…", color = Palette.dim, fontSize = Type.label, maxLines = 1)
                            }
                        }
                    }
                    list.isEmpty() -> {
                        val s = ((now - windowStart) / 60f).coerceAtLeast(0f)
                        val w = 180f
                        Focusable(onWatch, Modifier.offset(x = (s * DP_PER_MIN).dp).width((w * DP_PER_MIN).dp).fillMaxHeight(), key = "gnone:${ch.id}", shape = RoundedCornerShape(6.dp), scaleOnFocus = 1f, onFocused = { onReveal(s, s + w) }) { f ->
                            Box(Modifier.fillMaxSize().background(if (f) Palette.surface2 else Palette.surface).padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) {
                                Text("No guide data · OK to watch", color = Palette.dim, fontSize = Type.caption, maxLines = 1)
                            }
                        }
                    }
                    else -> list.forEach { e ->
                        key(e.start) {
                            val s = ((maxOf(e.start, windowStart) - windowStart) / 60f)
                            val en = ((minOf(e.end, windowEnd) - windowStart) / 60f)
                            val past = e.end <= now
                            val live = e.start <= now && now < e.end
                            val canCatchUp = past && ch.hasArchive && e.start >= now - ch.archiveDays * 86_400L
                            val reminder = !past && !live && (ch.id to e.start) in reminders
                            Focusable(
                                onClick = {
                                    when {
                                        live -> { if (ch.hasArchive) startOver = e else onWatch() }
                                        past -> if (canCatchUp) Playback.catchup(ctx, ch, e) else onMessage("This show isn't available on catch-up")
                                        else -> onMessage(ReminderCenter.toggle(ch, e))
                                    }
                                },
                                modifier = Modifier
                                    .focusProperties { canFocus = near(s, en) }
                                    .offset(x = (s * DP_PER_MIN).dp)
                                    .width(((en - s) * DP_PER_MIN).dp - 3.dp)
                                    .fillMaxHeight(),
                                key = "gp:${ch.id}:${e.start}",
                                shape = RoundedCornerShape(6.dp),
                                scaleOnFocus = 1f,
                                onFocused = {
                                    lastProgramme = e
                                    onReveal(s, en)
                                },
                            ) { f ->
                                Column(
                                    Modifier
                                        .fillMaxSize()
                                        .background(
                                            when {
                                                f -> Palette.accent
                                                live -> Palette.surface2
                                                past -> Palette.bg
                                                else -> Palette.surface
                                            },
                                        )
                                        .padding(horizontal = 8.dp, vertical = 5.dp),
                                ) {
                                    val fg = if (f) Color.Black else if (past && !canCatchUp) Palette.dim else Palette.text
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (reminder) {
                                            Icon(Icons.Filled.Notifications, contentDescription = null, tint = fg, modifier = Modifier.size(12.dp))
                                            Spacer(Modifier.width(3.dp))
                                        }
                                        if (canCatchUp) {
                                            Icon(Icons.Filled.Refresh, contentDescription = null, tint = fg, modifier = Modifier.size(12.dp))
                                            Spacer(Modifier.width(3.dp))
                                        }
                                        Text(
                                            e.title,
                                            Modifier.testTag("guide_prog_title"),
                                            color = fg, fontSize = Type.caption, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            fontWeight = if (live) FontWeight.SemiBold else FontWeight.Normal,
                                        )
                                    }
                                    // Short enough to fit the cell (start only below 45 minutes); the focused cell shows the
                                    // whole range, and screen readers always get it.
                                    val fullTimes = GuideTimes.full(e.start, e.end)
                                    Text(
                                        if (f) fullTimes else GuideTimes.range(e.start, e.end, (en - s) * DP_PER_MIN),
                                        // A focused cell too short for its range ("11:45 PM–12:15 AM" in half an
                                        // hour) scrolls it rather than cutting it off.
                                        Modifier.testTag("guide_prog_time").semantics { contentDescription = fullTimes }
                                            .then(if (f) Modifier.basicMarquee(iterations = Int.MAX_VALUE) else Modifier),
                                        color = if (f) Color.Black else Palette.dim, fontSize = Type.label, maxLines = 1,
                                        overflow = if (f) TextOverflow.Clip else TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
                NowLine(nowX)
            }
        }
    }
}

private val dayFormat = SimpleDateFormat("EEE d MMM", Locale.getDefault())
private val rulerFormat = SimpleDateFormat("h:mm", Locale.getDefault())
private val hm = SimpleDateFormat("h:mm a", Locale.getDefault())
private fun hhmm(sec: Long): String = hm.format(Date(sec * 1000))
