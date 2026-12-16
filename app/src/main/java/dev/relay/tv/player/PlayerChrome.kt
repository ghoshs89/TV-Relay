package dev.relay.tv.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.relay.tv.ui.Palette
import dev.relay.tv.ui.PillButton
import dev.relay.tv.ui.ReminderCenter
import dev.relay.tv.ui.Type
import dev.relay.tv.ui.relayTestTags

/** What the chrome's buttons and taps do; [PlayerActivity] carries them out. */
class PlayerChromeActions(
    val onTop: (TopId) -> Unit,
    /** A top-bar button gained or lost focus (the controls must not time out under it). */
    val onTopBarFocus: (Boolean) -> Unit,
    val onFailure: (FailureAction) -> Unit,
    val onTimeshiftSeek: (Int) -> Unit,
    val onTimeshiftLive: () -> Unit,
    val onUpNext: () -> Unit,
    val onReminder: () -> Unit,
)

/**
 * Everything around the video that isn't Media3's control bar, in one Compose tree over the PlayerView:
 * the buttons above the controls, the failure panel, the timeshift bar, the Up next card and the
 * reminder banner. Built from Relay's own [PillButton], [Palette] and [Type], so focus looks the same as
 * in the rest of the app. Only the top bar and the failure panel take focus, and neither lets the
 * remote move it out by itself: [PlayerActivity] moves it between them and the controls.
 */
@Composable
fun PlayerChrome(state: PlayerChromeState, tv: Boolean, actions: PlayerChromeActions) {
    // Test tags as resource ids, so device tests can read which button has focus (as on the other screens).
    BoxWithConstraints(Modifier.fillMaxSize().relayTestTags()) {
        val width = maxWidth
        Column(
            Modifier.align(Alignment.TopEnd).padding(top = 20.dp, end = 24.dp, start = 24.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.topBarVisible) TopBar(state, tv, actions)
            state.reminder?.let { r -> ReminderCard(ReminderCenter.label(r), tv, actions.onReminder) }
        }
        state.timeshift?.let { text ->
            TimeshiftCard(
                text, touch = !tv, actions,
                Modifier.align(Alignment.BottomCenter).padding(start = 24.dp, end = 24.dp, bottom = 60.dp),
            )
        }
        state.upNext?.let { info ->
            UpNextCard(
                info, tv, actions.onUpNext,
                Modifier.align(Alignment.BottomEnd).padding(start = 24.dp, end = 24.dp, bottom = 70.dp).widthIn(max = width * 0.42f),
            )
        }
        state.failure?.let { info -> FailurePanel(state, info, actions, Modifier.align(Alignment.Center)) }
    }
}

@Composable
private fun TopBar(state: PlayerChromeState, tv: Boolean, actions: PlayerChromeActions) {
    val buttons = state.topButtons
    var at by remember { mutableIntStateOf(buttons.lastIndex) }
    val onFocus by rememberUpdatedState(actions.onTopBarFocus)
    // Removed while focused (the controls hid): no focus event comes, so say so here, or the controls'
    // time-out would stay off and the activity would think the top bar still has the remote.
    DisposableEffect(Unit) {
        onDispose {
            if (state.topBarFocused) {
                state.topBarFocused = false
                onFocus(false)
            }
        }
    }
    Row(
        Modifier
            .onFocusChanged {
                state.topBarFocused = it.hasFocus
                onFocus(it.hasFocus)
            }
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val dir = when (e.key) {
                    Key.DirectionLeft -> ChromeGrid.Dir.LEFT
                    Key.DirectionRight -> ChromeGrid.Dir.RIGHT
                    // Up has nowhere to go; Down is taken by the activity before it gets here.
                    Key.DirectionUp, Key.DirectionDown -> return@onPreviewKeyEvent true
                    else -> return@onPreviewKeyEvent false
                }
                val (_, col) = ChromeGrid.move(listOf(buttons.size), 0, at, dir)
                if (col != at) buttons.getOrNull(col)?.let { runCatching { state.topRequesters.getValue(it.id).requestFocus() } }
                true
            },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        buttons.forEachIndexed { i, b ->
            PillButton(
                b.label,
                onClick = { actions.onTop(b.id) },
                modifier = Modifier.onFocusChanged { if (it.hasFocus) at = i },
                key = b.id.key,
                focusRequester = state.topRequesters.getValue(b.id),
                compact = !tv,
            )
        }
    }
}

@Composable
private fun FailurePanel(state: PlayerChromeState, info: FailureInfo, actions: PlayerChromeActions, modifier: Modifier) {
    val rows = info.rows()
    var at by remember { mutableStateOf(0 to 0) }
    DisposableEffect(Unit) { onDispose { state.failureFocused = false } }
    // Focus starts on the first button each time the panel opens, once it is drawn.
    LaunchedEffect(state.failureOpened) {
        at = 0 to 0
        repeat(30) {
            withFrameNanos { }
            if (state.failureFocused || state.focusFailure()) return@LaunchedEffect
        }
    }
    Column(
        modifier
            .background(Palette.overlayStrong)
            .padding(horizontal = 28.dp, vertical = 22.dp)
            .onFocusChanged { state.failureFocused = it.hasFocus }
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val dir = when (e.key) {
                    Key.DirectionLeft -> ChromeGrid.Dir.LEFT
                    Key.DirectionRight -> ChromeGrid.Dir.RIGHT
                    Key.DirectionUp -> ChromeGrid.Dir.UP
                    Key.DirectionDown -> ChromeGrid.Dir.DOWN
                    else -> return@onPreviewKeyEvent false
                }
                val (r, c) = ChromeGrid.move(rows.map { it.size }, at.first, at.second, dir)
                if (r to c != at) rows.getOrNull(r)?.getOrNull(c)?.let { runCatching { state.failureRequesters.getValue(it).requestFocus() } }
                true
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(info.title, color = Palette.text, fontSize = Type.title, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(4.dp))
        Text(
            info.hint, Modifier.widthIn(max = 450.dp),
            color = Palette.textSoft, fontSize = Type.body, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(14.dp))
        rows.forEachIndexed { r, row ->
            if (r > 0) Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                row.forEachIndexed { c, action ->
                    PillButton(
                        action.label,
                        onClick = { actions.onFailure(action) },
                        modifier = Modifier.onFocusChanged { if (it.hasFocus) at = r to c },
                        key = action.key,
                        focusRequester = state.failureRequesters.getValue(action),
                    )
                }
            }
        }
    }
}

/** "1:05 behind live"; phones also get −10s, +30s and Live, which are taps and never take focus. */
@Composable
private fun TimeshiftCard(text: String, touch: Boolean, actions: PlayerChromeActions, modifier: Modifier) {
    Row(
        modifier.background(Palette.overlay, RoundedCornerShape(8.dp)).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.padding(horizontal = 8.dp, vertical = 8.dp), color = Palette.text, fontSize = Type.bodyLarge)
        if (touch) {
            listOf("−10s" to -10, "+30s" to 30, "Live" to Int.MAX_VALUE).forEach { (label, delta) ->
                Text(
                    label,
                    Modifier
                        .pointerInput(delta) {
                            detectTapGestures { if (delta == Int.MAX_VALUE) actions.onTimeshiftLive() else actions.onTimeshiftSeek(delta) }
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    color = Palette.accent, fontSize = Type.bodyLarge, fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

/** The end-of-title card. OK (handled by the activity's keys) or a tap plays it; it never takes focus. */
@Composable
private fun UpNextCard(info: UpNextInfo, tv: Boolean, onPlay: () -> Unit, modifier: Modifier) {
    Column(
        modifier
            .background(Palette.overlayStrong, RoundedCornerShape(7.dp))
            .border(BorderStroke(1.5.dp, Palette.accent), RoundedCornerShape(7.dp))
            .pointerInput(Unit) { detectTapGestures { onPlay() } }
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        val size = if (tv) Type.subtitle else Type.body
        Text(info.headline, color = Palette.accent, fontSize = size, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(info.title, color = Palette.text, fontSize = size, fontWeight = FontWeight.Bold, maxLines = 2)
        Text(if (tv) "OK: play now  ·  Back: hide" else "Tap to play now", color = Palette.dim, fontSize = Type.small)
    }
}

/** "Programme starting". OK (the activity's keys) or a tap watches it; Back dismisses it. Never takes focus. */
@Composable
private fun ReminderCard(label: String, tv: Boolean, onWatch: () -> Unit) {
    Column(
        Modifier
            .background(Palette.alertBg, RoundedCornerShape(7.dp))
            .pointerInput(Unit) { detectTapGestures { onWatch() } }
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text("⏰  $label", color = Palette.text, fontSize = Type.subtitle)
        Text(if (tv) "Press OK to watch · Back to dismiss" else "Tap to watch", color = Palette.text, fontSize = Type.small)
    }
}
