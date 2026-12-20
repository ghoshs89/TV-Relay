package dev.relay.tv.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import dev.relay.tv.RelayApp
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.requiredWidth
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import coil.compose.AsyncImage
import dev.relay.tv.data.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
fun RelayTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Palette.accent,
            onPrimary = Color.Black,
            secondary = Palette.accent2,
            background = Palette.bg,
            onBackground = Palette.text,
            surface = Palette.surface,
            onSurface = Palette.text,
            surfaceVariant = Palette.surface2,
            onSurfaceVariant = Palette.dim,
        ),
        typography = relayTypography,
        content = content,
    )
}

private val relayTypography = Typography().let { t ->
    t.copy(
        bodyLarge = t.bodyLarge.copy(lineHeight = TextUnit.Unspecified),
        bodyMedium = t.bodyMedium.copy(lineHeight = TextUnit.Unspecified),
        bodySmall = t.bodySmall.copy(lineHeight = TextUnit.Unspecified),
    )
}

/**
 * The least height a button or row gets on a touch screen, so a thumb can hit it. Zero on TVs, where
 * a remote moves focus and the drawn size is all that matters (see DeviceTier).
 */
val minTouch: Dp get() = dev.relay.tv.data.DeviceTier.current.minTouchDp.dp

/** False while a screen is covered by another one, so the D-pad can't wander underneath. */
val LocalFocusEnabled = compositionLocalOf { true }
val LocalFocusMemory = staticCompositionLocalOf { FocusMemory() }

internal class CoordsRef {
    var coords: LayoutCoordinates? = null
}

internal class RowCoordsHost(
    var coords: LayoutCoordinates? = null,
    var fallbackTopPx: Float = 0f,
)

internal class RowPivotAnchor {
    var childTopInRowPx: Float = 0f
    var focusedRowKey: Any? = null
}

internal val LocalRowPivotAnchor = compositionLocalOf<RowPivotAnchor?> { null }
internal val LocalCinematicHome = compositionLocalOf { false }
internal val LocalRowPivotKey = compositionLocalOf<Any?> { null }
internal val LocalRowCoords = compositionLocalOf<RowCoordsHost?> { null }

@OptIn(ExperimentalFoundationApi::class)
internal val LocalHorizontalBringIntoViewSpec = compositionLocalOf<BringIntoViewSpec?> { null }

/**
 * Computes the vertical scroll delta for [TvTopRowPivot] so the focused row's top edge (heading included)
 * lands at [topInsetPx], while keeping a child positioned at [childTopInRowPx] within the row visible.
 */
internal fun topAnchorScrollDistance(
    offset: Float,
    size: Float,
    containerSize: Float,
    topInsetPx: Float,
    childTopInRowPx: Float,
): Float {
    val desiredChildTop = topInsetPx + childTopInRowPx
    val maxChildTop = (containerSize - size).coerceAtLeast(0f)
    val target = desiredChildTop.coerceAtMost(maxChildTop)
    return offset - target
}

/**
 * On Android TV, aligns each focused row's top (including its heading) cleanly to [topInset] below the hero
 * instead of Compose's default 30% child pivot (which exposes the previous row's poster titles under the hero
 * and clips the focused poster's own title at the bottom). Preserves the parent [LocalBringIntoViewSpec] in
 * [LocalHorizontalBringIntoViewSpec] so nested horizontal carousels can restore normal horizontal scrolling.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TvTopRowPivot(enabled: Boolean, topInset: Dp = 6.dp, content: @Composable () -> Unit) {
    if (!enabled) {
        content()
        return
    }
    val parentSpec = LocalBringIntoViewSpec.current
    val topInsetPx = with(LocalDensity.current) { topInset.toPx() }
    val anchor = remember { RowPivotAnchor() }
    val verticalSpec = remember(topInsetPx, anchor) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
                topAnchorScrollDistance(offset, size, containerSize, topInsetPx, anchor.childTopInRowPx)
        }
    }
    CompositionLocalProvider(
        LocalHorizontalBringIntoViewSpec provides parentSpec,
        LocalRowPivotAnchor provides anchor,
        LocalBringIntoViewSpec provides verticalSpec,
        content = content,
    )
}

/** Wraps headerless horizontal rows inside [TvTopRowPivot] so they anchor at topInset and keep horizontal scrolling intact. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RowPivotItem(content: @Composable () -> Unit) {
    if (LocalRowPivotAnchor.current == null) {
        content()
        return
    }
    val horizontalSpec = LocalHorizontalBringIntoViewSpec.current ?: LocalBringIntoViewSpec.current
    val host = remember { RowCoordsHost() }
    Box(Modifier.fillMaxWidth().onGloballyPositioned { host.coords = it }) {
        CompositionLocalProvider(
            LocalRowCoords provides host,
            LocalBringIntoViewSpec provides horizontalSpec,
            content = content,
        )
    }
}

internal data class RowNavSnapshot(val index: Int, val key: Any, val offset: Int, val size: Int)
internal enum class RowNavAction { MOVE_DIRECT, REVEAL_THEN_MOVE, PASS_THROUGH }
internal data class RowNavDecision(val action: RowNavAction, val scrollDeltaPx: Float = 0f)

internal fun decideRowNavStep(
    down: Boolean,
    visibleItems: List<RowNavSnapshot>,
    focusedRowKey: Any?,
    childTopInRowPx: Float,
    viewportStartOffset: Int,
    viewportEndOffset: Int,
    canScrollForward: Boolean,
    canScrollBackward: Boolean,
): RowNavDecision {
    val viewportHeight = (viewportEndOffset - viewportStartOffset).coerceAtLeast(1)
    val nonEmpty = visibleItems.filter { it.size > 0 }
    val curItem = focusedRowKey?.let { key -> visibleItems.firstOrNull { it.key == key } }
        ?: nonEmpty.firstOrNull { it.offset >= viewportStartOffset - 24 }
        ?: nonEmpty.firstOrNull()
    val focusedIdx = curItem?.index
    return if (down) {
        val nextNonEmpty = focusedIdx?.let { fi -> nonEmpty.firstOrNull { it.index > fi } }
        if (nextNonEmpty != null && nextNonEmpty.offset + 180 < viewportEndOffset) {
            RowNavDecision(RowNavAction.MOVE_DIRECT)
        } else if (!canScrollForward) {
            RowNavDecision(RowNavAction.PASS_THROUGH)
        } else {
            val curBottom = curItem?.let { it.offset + it.size } ?: viewportEndOffset
            val needed = (curBottom - viewportEndOffset) + 220f
            val curPosterBottom = (curBottom - 90f).coerceAtLeast((curItem?.offset ?: 0) + childTopInRowPx + 120f)
            val maxSafeDown = (curPosterBottom - viewportStartOffset - 80f).coerceAtLeast(180f)
            RowNavDecision(RowNavAction.REVEAL_THEN_MOVE, needed.coerceIn(180f, maxSafeDown))
        }
    } else {
        val hasPreviousRow = canScrollBackward &&
            (focusedIdx == null || focusedIdx > 0) &&
            (focusedIdx == null || (0 until focusedIdx).any { idx ->
                val item = visibleItems.firstOrNull { it.index == idx }
                item == null || item.size > 0
            })
        if (!hasPreviousRow) {
            RowNavDecision(RowNavAction.PASS_THROUGH)
        } else {
            val prevNonEmpty = focusedIdx?.let { fi -> nonEmpty.lastOrNull { it.index < fi } }
            if (prevNonEmpty != null && prevNonEmpty.offset + prevNonEmpty.size >= 200) {
                RowNavDecision(RowNavAction.MOVE_DIRECT)
            } else {
                val maxReveal = (viewportHeight * 0.52f).coerceIn(180f, 320f)
                val focusedChildTop = (curItem?.offset ?: 0) + childTopInRowPx
                val maxSafeUp = (viewportEndOffset - focusedChildTop - 120f).coerceAtLeast(180f)
                val cap = minOf(maxReveal, maxSafeUp)
                val minScroll = if (prevNonEmpty != null) {
                    minOf(200f, prevNonEmpty.size.toFloat()).coerceIn(120f, cap)
                } else {
                    minOf(200f, cap)
                }
                val desired = if (prevNonEmpty != null) (-prevNonEmpty.offset).toFloat() else cap
                RowNavDecision(RowNavAction.REVEAL_THEN_MOVE, -desired.coerceIn(minScroll, cap))
            }
        }
    }
}

private class JobRef {
    var job: Job? = null
    var direction: FocusDirection? = null
    val presses = ArrayDeque<FocusDirection>()
}

/**
 * Reliable D-pad Up/Down navigation across nested horizontal carousels inside a vertical TV [LazyColumn].
 * When the next/previous non-empty row is off-screen (so Compose's nested beyond-bounds layout misses it),
 * scrolls just enough to expose the target row's cards, waits a frame, moves focus, and [TvTopRowPivot]
 * then snaps that row cleanly below the hero.
 */
@Composable
internal fun Modifier.tvRowListKeyNav(enabled: Boolean, listState: LazyListState): Modifier {
    if (!enabled) return this
    val anchor = LocalRowPivotAnchor.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val navJob = remember { JobRef() }

    fun revealAndMove(dir: FocusDirection, deltaPx: Float) {
        navJob.direction = dir
        navJob.job = scope.launch {
            var consumed = 0f
            try {
                consumed = listState.scrollBy(deltaPx)
                withFrameNanos { }
                var moved = focusManager.moveFocus(dir)
                if (!moved) {
                    withFrameNanos { }
                    moved = focusManager.moveFocus(dir)
                }
                if (!moved && consumed != 0f) listState.scrollBy(-consumed)
                while (navJob.presses.isNotEmpty()) {
                    val next = navJob.presses.removeFirst()
                    if (!focusManager.moveFocus(next)) {
                        val amount = (listState.layoutInfo.viewportSize.height * 0.3f)
                        listState.scrollBy(if (next == FocusDirection.Down) amount else -amount)
                        withFrameNanos { }
                        focusManager.moveFocus(next)
                    }
                    withFrameNanos { }
                }
            } catch (ce: CancellationException) {
                throw ce
            }
        }
    }

    return this.onKeyEvent { e ->
        if (e.type != KeyEventType.KeyDown || (e.key != Key.DirectionDown && e.key != Key.DirectionUp)) {
            return@onKeyEvent false
        }
        val down = e.key == Key.DirectionDown
        val dir = if (down) FocusDirection.Down else FocusDirection.Up
        if (navJob.job?.isActive == true) {
            if (navJob.direction != dir) {
                navJob.presses.clear()
                navJob.job?.cancel()
            } else {
                if (e.nativeKeyEvent.repeatCount == 0 && navJob.presses.size < 16) navJob.presses.addLast(dir)
                return@onKeyEvent true
            }
        }
        val info = listState.layoutInfo
        val snapshots = info.visibleItemsInfo.map { RowNavSnapshot(it.index, it.key, it.offset, it.size) }
        val decision = decideRowNavStep(
            down = down,
            visibleItems = snapshots,
            focusedRowKey = anchor?.focusedRowKey,
            childTopInRowPx = anchor?.childTopInRowPx ?: 0f,
            viewportStartOffset = info.viewportStartOffset,
            viewportEndOffset = info.viewportEndOffset,
            canScrollForward = listState.canScrollForward,
            canScrollBackward = listState.canScrollBackward,
        )
        when (decision.action) {
            RowNavAction.PASS_THROUGH -> false
            RowNavAction.MOVE_DIRECT -> {
                if (focusManager.moveFocus(dir)) {
                    true
                } else if ((down && listState.canScrollForward) || (!down && listState.canScrollBackward)) {
                    revealAndMove(dir, if (down) 220f else -220f)
                    true
                } else {
                    false
                }
            }
            RowNavAction.REVEAL_THEN_MOVE -> {
                revealAndMove(dir, decision.scrollDeltaPx)
                true
            }
        }
    }
}

private fun isConfirmKeyCode(keyCode: Int): Boolean =
    keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER ||
        keyCode == android.view.KeyEvent.KEYCODE_ENTER ||
        keyCode == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER ||
        keyCode == android.view.KeyEvent.KEYCODE_BUTTON_A ||
        keyCode == android.view.KeyEvent.KEYCODE_BUTTON_SELECT

/**
 * The single focus primitive for the whole app: scales and outlines on focus, remembers
 * itself by [key] so focus can return here after a detail page is closed.
 *
 * Kept cheap because a list can have dozens on screen: restoring focus is done once per screen by
 * [FocusRestorer], not by every item. Focus is read from the interaction source and the scale is
 * animated from an effect, not from inside the focus callback: starting the animation there made
 * holding Up through a long poster grid several times slower in the benchmark (frames over 100 ms
 * went from 4 to 28 over 60 key presses).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Focusable(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    key: String? = null,
    shape: Shape = RoundedCornerShape(10.dp),
    focusRequester: FocusRequester? = null,
    scaleOnFocus: Float = 1.05f,
    onFocused: () -> Unit = {},
    /** Long tap, or OK held down on a remote (and the Menu key, where the remote has one). */
    onLongClick: (() -> Unit)? = null,
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    val enabled = LocalFocusEnabled.current
    val memory = LocalFocusMemory.current
    val rowAnchor = LocalRowPivotAnchor.current
    val rowHost = LocalRowCoords.current
    val rowKey = LocalRowPivotKey.current
    val ownCoords = remember { CoordsRef() }
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val ownRequester = remember { FocusRequester() }
    val requester = focusRequester ?: ownRequester
    val latestOnFocused by rememberUpdatedState(onFocused)
    val cinematicHome = LocalCinematicHome.current
    val activate = {
        if (key != null) memory.rememberDeparture(key)
        onClick()
    }
    val latestOnClick by rememberUpdatedState(activate)
    val latestOnLongClick by rememberUpdatedState(onLongClick)
    val scale = remember { Animatable(1f) }
    var hadFocus by remember { mutableStateOf(false) }
    val press = if (onLongClick != null) remember(key) { OkPressTracker() } else null
    // OK acts on its key-up, and only for a press that started here: a key-up or repeat left over from the
    // control that opened this screen or dialog never acts (this replaced the dialog's window key hook).
    val confirm = remember { ConfirmPress() }
    val pressScope = rememberCoroutineScope()
    val timer = remember(press) { JobRef() }
    if (press != null) DisposableEffect(press, enabled) {
        onDispose { timer.job?.cancel(); press.cancel() }
    }

    LaunchedEffect(focused) {
        if (focused) {
            hadFocus = true
            if (!cinematicHome) latestOnFocused()
        }
        if (focused || hadFocus) scale.animateTo(if (focused) scaleOnFocus else 1f)
    }

    // Only items that can take focus are offered to Right from the sidebar and to focus restoring:
    // a card dimmed while its list is replaced must not swallow the move.
    // Lazy lists compose cards ahead of the viewport (prefetch) without placing them. Such a card must not be
    // offered to focus restoring: focus would land on a card nobody can see and look lost until Back.
    var placed by remember { mutableStateOf(false) }
    val layout = remember { CoordsRef() }
    val visible = remember(layout) { { layout.coords.mostlyOnScreen() } }
    if (key != null && enabled && placed) {
        DisposableEffect(memory, key, requester, rowKey) {
            memory.register(key, requester, rowKey, visible)
            onDispose { memory.unregister(key, requester) }
        }
    }

    Box(
        modifier
            // Tests find the focused control by this tag (exposed as its resource id), from native focus.
            .then(if (key != null) Modifier.testTag(key) else Modifier)
            .then(
                if (key != null) Modifier.onGloballyPositioned {
                    layout.coords = it
                    if (!placed) placed = true
                } else Modifier,
            )
            .focusRequester(requester)
            .onFocusChanged {
                confirm.self = it.isFocused
                if (!it.isFocused) { timer.job?.cancel(); press?.cancel(); confirm.fresh = false }
                if (enabled && key != null) memory.onFocusChanged(key, it.isFocused)
                if (enabled && cinematicHome && it.isFocused) latestOnFocused()
            }
            .then(
                if (rowAnchor == null) Modifier
                else Modifier
                    .onGloballyPositioned { ownCoords.coords = it }
                    .onFocusChanged { fs ->
                        if (fs.isFocused) {
                            rowAnchor.focusedRowKey = rowKey
                            val rc = rowHost?.coords
                            val oc = ownCoords.coords
                            rowAnchor.childTopInRowPx = if (rc != null && oc != null && rc.isAttached && oc.isAttached) {
                                rc.localPositionOf(oc, Offset.Zero).y.coerceAtLeast(0f)
                            } else {
                                rowHost?.fallbackTopPx ?: 0f
                            }
                        }
                    },
            )
            .graphicsLayer {
                val v = scale.value
                if (v != 1f) {
                    scaleX = v
                    scaleY = v
                }
            }
            .clip(shape)
            .border(if (focused) 3.dp else 1.dp, if (focused) Palette.accent else Color.Transparent, shape)
            .then(
                if (press == null) {
                    Modifier
                        .onPreviewKeyEvent { e ->
                            if (!enabled) return@onPreviewKeyEvent false
                            val event = e.nativeKeyEvent
                            if (!isConfirmKeyCode(event.keyCode)) return@onPreviewKeyEvent false
                            if (LongPressGuard.swallows(event.keyCode, event.action, event.repeatCount, event.isCanceled)) {
                                return@onPreviewKeyEvent true
                            }
                            // A control inside this one has focus: the press is its own.
                            if (!confirm.self) return@onPreviewKeyEvent false
                            if (confirm.onKey(e.type == KeyEventType.KeyDown, event.repeatCount, event.isCanceled)) latestOnClick()
                            true
                        }
                        .clickable(interactionSource = source, indication = null, enabled = enabled, onClick = activate)
                } else {
                    Modifier
                        .onPreviewKeyEvent { e ->
                            if (!enabled) return@onPreviewKeyEvent false
                            val code = e.nativeKeyEvent.keyCode
                            when {
                                e.key == Key.Menu -> {
                                    if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) {
                                        LongPressGuard.arm(code)
                                        latestOnLongClick?.invoke()
                                    }
                                    true
                                }
                                isConfirmKeyCode(code) && LongPressGuard.swallows(
                                    code, e.nativeKeyEvent.action, e.nativeKeyEvent.repeatCount, e.nativeKeyEvent.isCanceled,
                                ) -> true
                                // OK is handled here, not by combinedClickable, which doesn't treat a held OK as a long press.
                                isConfirmKeyCode(code) -> {
                                    val event = e.nativeKeyEvent
                                    val timeout = android.view.ViewConfiguration.getLongPressTimeout().toLong()
                                    val elapsed = event.eventTime - event.downTime
                                    val result = when {
                                        event.isCanceled -> { timer.job?.cancel(); press.cancel(); OkPressTracker.Result.Nothing }
                                        e.type == KeyEventType.KeyUp -> { timer.job?.cancel(); press.up(elapsed, timeout) }
                                        event.repeatCount == 0 -> {
                                            timer.job?.cancel()
                                            timer.job = pressScope.launch {
                                                delay(timeout)
                                                if (press.timeout() == OkPressTracker.Result.LongClick) {
                                                    LongPressGuard.arm(code)
                                                    latestOnLongClick?.invoke()
                                                }
                                            }
                                            press.down(0)
                                        }
                                        elapsed >= timeout || event.isLongPress -> {
                                            timer.job?.cancel()
                                            press.timeout()
                                        }
                                        else -> OkPressTracker.Result.Nothing
                                    }
                                    when (result) {
                                        OkPressTracker.Result.Click -> latestOnClick()
                                        OkPressTracker.Result.LongClick -> {
                                            timer.job?.cancel()
                                            if (e.type != KeyEventType.KeyUp) LongPressGuard.arm(code)
                                            latestOnLongClick?.invoke()
                                        }
                                        OkPressTracker.Result.Nothing -> Unit
                                    }
                                    true
                                }
                                else -> false
                            }
                        }
                        .combinedClickable(
                            interactionSource = source, indication = null, enabled = enabled,
                            onClick = activate, onLongClick = onLongClick,
                        )
                },
            ),
    ) {
        content(focused)
    }
}

/**
 * Restores an active screen once its previously focused control is on screen.
 *
 * Event driven: it tries when the window has focus and again each time a keyed control joins the
 * screen (a lazy row composing its items), never on a frame-polling loop. A navigation key press
 * abandons it, so it can't pull focus back after the viewer has moved.
 */
@Composable
fun FocusRestorer() {
    val enabled = LocalFocusEnabled.current
    val input = androidx.compose.ui.platform.LocalInputModeManager.current
    val remote = rememberIsTv() || input.inputMode == androidx.compose.ui.input.InputMode.Keyboard
    val memory = LocalFocusMemory.current
    val tick = memory.restoreTick
    val inputVersion = NavigationInput.version
    val window = androidx.compose.ui.platform.LocalWindowInfo.current
    LaunchedEffect(memory, tick, enabled, remote, window, inputVersion) {
        if (!enabled || !remote || !memory.consumeRestore()) return@LaunchedEffect
        val nearestRows = memory.restoreRows
        val target = if (nearestRows.isEmpty()) memory.restoreKey ?: memory.lastKey else null
        if (target == null && memory.fallbackPrefix == null && nearestRows.isEmpty() && memory.onRestoreMissing == null) return@LaunchedEffect
        val moved = { NavigationInput.version != inputVersion || tick != memory.restoreTick }
        memory.activeRestoreTick = tick
        try {
            val done = kotlinx.coroutines.withTimeoutOrNull(2500) {
                androidx.compose.runtime.snapshotFlow { window.isWindowFocused }.first { it }
                var prepared = false
                // Each registration change is one attempt, after the frame that attached it.
                androidx.compose.runtime.snapshotFlow { memory.registrationVersion }.first {
                    withFrameNanos { }
                    if (moved()) return@first true
                    if (target != null && !memory.hasTarget(target) && !prepared) {
                        prepared = true
                        memory.prepareRestore?.invoke(target)
                    }
                    memory.restore(target) || memory.restoreNearestRow() ||
                        (target != null && !memory.hasTarget(target) && prepared && memory.restoreFallbackPrefix())
                }
            }
            if (moved() || !window.isWindowFocused) return@LaunchedEffect
            if (done == null && !memory.restore(target) && !memory.restoreFallbackPrefix() &&
                !memory.restoreNearestRow() && !memory.hasFocus
            ) memory.onRestoreMissing?.invoke()
        } finally {
            if (memory.activeRestoreTick == tick) memory.activeRestoreTick = 0
        }
    }
}

/** At least half of this layout is inside its window, after every parent's clipping (scrolling lists clip). */
internal fun LayoutCoordinates?.mostlyOnScreen(): Boolean {
    val c = this ?: return false
    if (!c.isAttached) return false
    val w = c.size.width.toFloat()
    val h = c.size.height.toFloat()
    if (w <= 0f || h <= 0f) return false
    val b = c.boundsInWindow()
    return b.width * b.height >= w * h * 0.5f
}

/**
 * The safety net for a screen that has lost focus with nothing else taking it (the focused card was
 * replaced while a list loaded, say). [focusGuard] tries to put focus back as soon as that happens; if it
 * can't, the next arrow or OK key does it here instead of being lost, so Back is never needed to recover.
 */
object FocusRescue {
    /** Set while the top screen has no focus: places focus somewhere sensible; true when it did. */
    @Volatile internal var pending: (() -> Boolean)? = null

    /** Home on a TV: focuses the current tab's sidebar item (the last resort for a page with nothing to focus). */
    @Volatile internal var sidebar: (() -> Boolean)? = null

    /** Called by the activity for a navigation or OK key press; true when focus was placed (the key is used up). */
    fun onNavigationKey(): Boolean {
        val rescue = pending ?: return false
        val placed = runCatching { rescue() }.getOrDefault(false)
        if (placed) pending = null
        return placed
    }
}

/**
 * Watches a whole screen's focus on a TV. When the screen loses focus while its window still has it (no
 * dialog or popup took it), it puts focus back with [recover] after the frame in which focus could still be
 * moving, then again each time a keyed control joins the screen, for a few seconds. [onKey] is the
 * stronger fallback used only when the viewer presses a key (the sidebar, for Home). Event-driven: it
 * never polls frames.
 */
@Composable
fun Modifier.focusGuard(
    active: Boolean,
    label: () -> String,
    recover: () -> Boolean,
    onKey: (() -> Boolean)? = null,
    /** The memory the screen's controls register in (Home: the current tab's). */
    focusMemory: (() -> FocusMemory)? = null,
): Modifier {
    val tv = rememberIsTv()
    var has by remember { mutableStateOf(false) }
    var hadFocus by remember { mutableStateOf(false) }
    var lastKeyBefore by remember { mutableStateOf<String?>(null) }
    val window = androidx.compose.ui.platform.LocalWindowInfo.current
    val entryMemory = LocalFocusMemory.current
    val memory = focusMemory?.invoke() ?: entryMemory
    val latestRecover by rememberUpdatedState(recover)
    val latestOnKey by rememberUpdatedState(onKey)
    val latestLabel by rememberUpdatedState(label)
    val rescue = remember {
        {
            latestRecover() || (latestOnKey?.invoke() == true)
        }
    }
    LaunchedEffect(tv, active, has, window.isWindowFocused, memory, memory.activeRestoreTick) {
        if (!tv || !active || has || !window.isWindowFocused || memory.activeRestoreTick != 0) {
            if (FocusRescue.pending === rescue) FocusRescue.pending = null
            return@LaunchedEffect
        }
        val input = NavigationInput.version
        val lost = memory.lastKey
        withFrameNanos { }
        delay(120)
        if (has || !window.isWindowFocused || memory.activeRestoreTick != 0) return@LaunchedEffect
        FocusRescue.pending = rescue
        // A screen still opening places its own first focus (InitialFocus, FocusRestorer); only a screen that
        // had focus and lost it is put right here. Until then the next key press is the safety net.
        if (!hadFocus) return@LaunchedEffect
        if (lost != null && lost == memory.lastKey && input == NavigationInput.version) {
            androidx.compose.runtime.snapshotFlow { memory.movingCard }.first { it != lost }
            if (!has && window.isWindowFocused) memory.revealRemembered(lost, input)
            withFrameNanos { }
        }
        val placed = kotlinx.coroutines.withTimeoutOrNull(4_000) {
            androidx.compose.runtime.snapshotFlow { memory.registrationVersion }.first {
                withFrameNanos { }
                has || !window.isWindowFocused || memory.activeRestoreTick != 0 ||
                    memory.lastKey != lost || NavigationInput.version != input || latestRecover()
            }
        }
        if (has) {
            AppLog.d("Focus", "Focus was lost on ${latestLabel()} (last ${lastKeyBefore ?: "none"}); restored to ${memory.lastKey ?: "a control"}")
        } else if (placed == null && NavigationInput.version == input && window.isWindowFocused) {
            // Nothing in the page could take focus: the stronger fallback (Home's sidebar item) beats nothing.
            val fallback = latestOnKey?.invoke() == true
            AppLog.d(
                "Focus",
                "Focus was lost on ${latestLabel()} (last ${lastKeyBefore ?: "none"}); " +
                    if (fallback) "nothing in the page could take it, so it went to the sidebar" else "the next key will place it",
            )
        }
    }
    // Rows added above the focused card (recommendations arriving) push it out of sight while it keeps focus,
    // which looks exactly like lost focus. After each change to the screen's controls, once things settle and
    // the viewer hasn't moved, focus goes to the first control on screen.
    LaunchedEffect(tv, active, memory) {
        if (!tv || !active) return@LaunchedEffect
        androidx.compose.runtime.snapshotFlow {
            Triple(memory.registrationVersion, memory.currentFocusKey, memory.movingCard)
        }.collectLatest { (_, target, moving) ->
            if (target == null || moving != null) return@collectLatest
            val input = NavigationInput.version
            delay(400)
            if (!has || !window.isWindowFocused || memory.activeRestoreTick != 0 || !memory.focusedOffScreen()) return@collectLatest
            memory.revealRemembered(target, input)
            delay(250)
            if (NavigationInput.version != input || !window.isWindowFocused || memory.currentFocusKey != target ||
                !has || memory.activeRestoreTick != 0 || !memory.focusedOffScreen()) return@collectLatest
            val from = memory.describe()
            if (latestRecover()) AppLog.d("Focus", "${latestLabel()}: $from was pushed off screen; focus moved to ${memory.describe()}")
        }
    }
    return this
        .onFocusChanged {
            if (has != it.hasFocus) AppLog.d("Focus", "${latestLabel()}: ${if (it.hasFocus) "has focus" else "lost focus (last ${memory.lastKey})"}")
            if (has && !it.hasFocus) lastKeyBefore = memory.lastKey
            has = it.hasFocus
            if (it.hasFocus) hadFocus = true
            if (it.hasFocus && FocusRescue.pending === rescue) FocusRescue.pending = null
        }
        .focusGroup()
}

/** [value], but a change only shows up after it has stayed the same for [ms] (at once when [immediate] says so). */
@Composable
fun <T> rememberDebounced(value: T, ms: Long, immediate: (T) -> Boolean = { false }): T {
    var out by remember { mutableStateOf(value) }
    LaunchedEffect(value) {
        if (value != out) {
            if (!immediate(value)) delay(ms)
            out = value
        }
    }
    return out
}

/**
 * Requests focus once the target is attached: after the first frame, then again each time a keyed control
 * joins the screen (a lazy list laying out), for up to a second. Any navigation key press cancels it.
 */
@Composable
fun InitialFocus(requester: FocusRequester, key: Any? = Unit, onlyIfNoMemory: Boolean = false, allowed: Boolean = true) {
    val memory = LocalFocusMemory.current
    val input = NavigationInput.version
    LaunchedEffect(key, allowed) {
        if (!allowed || onlyIfNoMemory && memory.lastKey != null) return@LaunchedEffect
        // Tried on every frame until the control takes focus (or the viewer moves first), for up to a second. A
        // control inside a dialog is composed in the dialog's own window, often a frame or two after this call,
        // and registers in the dialog's focus memory rather than [memory]: waiting for [memory] to change, as this
        // used to, missed it and left a freshly opened dialog with nothing focused.
        kotlinx.coroutines.withTimeoutOrNull(1000) {
            while (true) {
                withFrameNanos { }
                if (NavigationInput.version != input || runCatching { requester.requestFocus() }.isSuccess) break
            }
        }
    }
}

/**
 * Inside a dialog or list: focuses the row [selected] (the current choice) once it is on screen, else the first
 * keyed control that [skip] does not exclude (a Close, Done or Cancel button), so OK never just closes it.
 * Event driven, like [InitialFocus]; [reveal] scrolls the selected row into view first.
 */
@Composable
fun FocusOnOpen(selected: String? = null, skip: (String) -> Boolean = { false }, reveal: (suspend () -> Unit)? = null) {
    val memory = LocalFocusMemory.current
    val latestSkip by rememberUpdatedState(skip)
    LaunchedEffect(Unit) {
        val input = NavigationInput.version
        if (selected != null && !memory.hasTarget(selected)) runCatching { reveal?.invoke() }
        var attempts = 0
        kotlinx.coroutines.withTimeoutOrNull(1500) {
            androidx.compose.runtime.snapshotFlow { memory.registrationVersion }.first {
                withFrameNanos { }
                attempts++
                NavigationInput.version != input ||
                    (selected != null && memory.hasTarget(selected) && memory.restore(selected)) ||
                    ((selected == null || attempts > 2 || !memory.hasTarget(selected)) && attempts > 1 && memory.focusFirstMatching { !latestSkip(it) })
            }
        }
    }
}

@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    key: String? = null,
    focusRequester: FocusRequester? = null,
    primary: Boolean = false,
    danger: Boolean = false,
    /** Tighter padding and a smaller label, for bars and side panels. */
    compact: Boolean = false,
    /** Fill the width it is given and centre the label (two buttons side by side). */
    fill: Boolean = false,
) {
    // On a narrow phone two filled buttons share about 330 dp: the outer box fills too (or the Row's
    // fillMaxWidth measured against a wrap-content parent and cut "Download an episode" short), and the side
    // padding shrinks below 400 dp.
    val narrow = LocalConfiguration.current.screenWidthDp < 400
    val side = when {
        compact -> 12.dp
        narrow -> 14.dp
        else -> 22.dp
    }
    Focusable(onClick, if (fill) modifier.fillMaxWidth() else modifier, key = key, shape = RoundedCornerShape(50), focusRequester = focusRequester) { f ->
        val bg = when {
            f -> if (danger) Palette.danger else Palette.accent
            primary -> Palette.surface2
            else -> Palette.surface
        }
        val fg = if (f) Color.Black else if (danger) Palette.danger else Palette.text
        Row(
            (if (fill) Modifier.fillMaxWidth() else Modifier)
                .background(bg)
                .defaultMinSize(minHeight = minTouch)
                .padding(horizontal = side, vertical = if (compact) 8.dp else 11.dp),
            horizontalArrangement = if (fill) Arrangement.Center else Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(if (compact) 16.dp else 20.dp))
                Spacer(Modifier.width(if (compact) 6.dp else 8.dp))
            }
            Text(
                text, color = fg, fontWeight = FontWeight.SemiBold, fontSize = if (compact) Type.caption else Type.body,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ListRow(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    key: String? = null,
    trailing: String? = null,
    focusRequester: FocusRequester? = null,
    onFocused: () -> Unit = {},
    textColor: Color = Palette.text,
    /** Drawn before the text (a pin, a star, a language mark). */
    icon: ImageVector? = null,
    /** Drawn after the count (open or closed section arrow). */
    trailingIcon: ImageVector? = null,
    /** 1f for wide rows (Settings), where growing on focus shifts the icon out of its column. */
    scaleOnFocus: Float = 1.02f,
) {
    Focusable(
        onClick, modifier.fillMaxWidth(), key = key, shape = RoundedCornerShape(8.dp),
        focusRequester = focusRequester, scaleOnFocus = scaleOnFocus, onFocused = onFocused,
    ) { f ->
        Row(
            Modifier
                .fillMaxWidth()
                .background(if (f) Palette.surface2 else if (selected) Palette.surface else Color.Transparent)
                .defaultMinSize(minHeight = minTouch)
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selected) {
                Box(Modifier.size(width = 3.dp, height = 18.dp).background(Palette.accent))
                Spacer(Modifier.width(10.dp))
            }
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = if (selected) Palette.accent else textColor, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
            }
            // A long name scrolls while focused so the whole of it can be read.
            Text(
                text, Modifier.weight(1f).then(if (f) Modifier.basicMarquee(iterations = Int.MAX_VALUE) else Modifier),
                color = if (selected) Palette.accent else textColor,
                fontSize = Type.body, maxLines = 1, overflow = if (f) TextOverflow.Clip else TextOverflow.Ellipsis,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            )
            if (trailing != null) Text(trailing, color = Palette.dim, fontSize = Type.caption, maxLines = 1)
            if (trailingIcon != null) {
                Spacer(Modifier.width(4.dp))
                Icon(trailingIcon, contentDescription = null, tint = Palette.dim, modifier = Modifier.size(18.dp))
            }
        }
    }
}

/** At most [max] characters for text drawn in lists, so an enormous provider string can't stall a frame. */
fun String.clip(max: Int): String = if (length <= max) this else take(max - 1) + "…"

/** How long focus rests on a poster before it widens to the title's landscape picture (TV rails). */
internal const val WIDE_DWELL_MS = 1_200L

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PosterCard(
    title: String,
    image: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    key: String? = null,
    width: Dp = 150.dp,
    aspect: Float = 2f / 3f,
    subtitle: String? = null,
    progress: Float? = null,
    badge: String? = null,
    badgeColor: Color = Palette.accent,
    /** Draw a star before the badge text (a rating). */
    badgeStar: Boolean = false,
    fit: Boolean = false,
    focusRequester: FocusRequester? = null,
    onFocused: () -> Unit = {},
    parseTitle: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    /** The title already split into its parts by the caller, so it isn't parsed twice per card. */
    titleParts: dev.relay.tv.data.TitleParts? = null,
    /**
     * TV rails: the title to widen for. After focus rests here for [WIDE_DWELL_MS], the card grows to a 16:9 card
     * of the same height showing the title's landscape picture with its logo (or name), and the cards after it move
     * along; it narrows again when focus leaves. Only when TMDB has a landscape picture (the hero above has just
     * looked the title up, so it is usually in the cache already). Same height, so Up and Down are unchanged.
     */
    wide: dev.relay.tv.data.TitleRef? = null,
    /** When true, show a fixed-height title and subtitle strip below the art (used for episode cards). */
    showCaption: Boolean = false,
) {
    // Provider names like "ES - Nocturno (2026) (US)" show as "Nocturno" with an "ES" tag on the art.
    val parts = titleParts ?: remember(title, parseTitle) { if (parseTitle) dev.relay.tv.data.TitleParts.parse(title) else null }
    // Capped: a provider can send an enormous name, and measuring it while focus moves froze a TV for seconds.
    val shown = (parts?.title ?: title).clip(140)
    val tag = parts?.tag
    val cinematicHome = LocalCinematicHome.current
    var hasFocus by remember { mutableStateOf(false) }
    val shared = if (cinematicHome && hasFocus) LocalHeroArt.current else null
    var borrowed by remember(wide) { mutableStateOf<HeroArt?>(null) }
    var wideArt by remember(wide) { mutableStateOf<dev.relay.tv.data.Tmdb.Info?>(null) }
    var expanded by remember(wide) { mutableStateOf(false) }
    var expansionInput by remember(wide) { mutableIntStateOf(0) }
    val inputVersion = if (cinematicHome && (hasFocus || expanded)) NavigationInput.version else 0
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val cardHeight = width / aspect
    val wideWidth = cardHeight * (16f / 9f)
    val wideHPx = with(density) { cardHeight.roundToPx() }.coerceIn(120, 540)
    val wideWPx = wideHPx * 16 / 9
    if (wide != null) {
        LaunchedEffect(hasFocus, wide, inputVersion, shared) {
            if (!hasFocus) {
                expanded = false
                return@LaunchedEffect
            }
            suspend fun widen() {
                delay(WIDE_DWELL_MS)
                if (cinematicHome) {
                    if (shared == null || shared.key != wide.key) return
                    val loaded = androidx.compose.runtime.snapshotFlow { shared.backdrop }.first { it != null } ?: return
                    if (hasFocus && inputVersion == NavigationInput.version) {
                        borrowed = shared
                        wideArt = loaded.first
                        expansionInput = inputVersion
                        expanded = true
                    }
                    return
                }
                val tmdb = RelayApp.instance.tmdb
                repeat(2) { attempt ->
                    val info = tmdb.cached(wide.tv, wide.tmdbId, wide.name, wide.year)
                        ?: tmdb.cachedOrDisk(wide.tv, wide.tmdbId, wide.name, wide.year)
                    val backdropUrl = info?.backdrop
                    if (backdropUrl != null) {
                        val backdropReq = ImageRequest.Builder(ctx)
                            .data(dev.relay.tv.data.TmdbImages.poster(backdropUrl, wideWPx))
                            .size(wideWPx, wideHPx)
                            .crossfade(false)
                            .build()
                        info.logo?.let { logoUrl ->
                            ctx.imageLoader.enqueue(
                                ImageRequest.Builder(ctx).data(logoUrl).size(400, 160).crossfade(false).build(),
                            )
                        }
                        val result = ctx.imageLoader.execute(backdropReq)
                        if (result is SuccessResult && hasFocus && (!cinematicHome || inputVersion == NavigationInput.version)) {
                            wideArt = info
                            expansionInput = inputVersion
                            expanded = true
                        }
                        return
                    }
                    if (attempt == 0) delay(1_000)
                }
            }
            if (cinematicHome) NavigationInput.whileCurrent(inputVersion) { widen() } else widen()
        }
    }
    val showWide = expanded && hasFocus && (!cinematicHome || expansionInput == inputVersion)
    LaunchedEffect(showWide) {
        if (!showWide && borrowed != null) {
            delay(260)
            borrowed = null
            wideArt = null
        }
    }
    val shownWidth by androidx.compose.animation.core.animateDpAsState(
        if (showWide) wideWidth else width,
        androidx.compose.animation.core.tween(260),
        label = "posterWidth",
    )
    val bringer = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    val memory = LocalFocusMemory.current
    if (cinematicHome && key != null && wide != null) DisposableEffect(memory, key, bringer) {
        val reveal: suspend () -> Unit = { bringer.bringIntoView() }
        memory.revealCard[key] = reveal
        onDispose { if (memory.revealCard[key] === reveal) memory.revealCard.remove(key) }
    }
    LaunchedEffect(showWide, inputVersion, key) {
        if (!showWide) return@LaunchedEffect
        suspend fun revealWide() {
            delay(280)
            if (hasFocus) bringer.bringIntoView()
        }
        if (!cinematicHome) revealWide() else NavigationInput.whileCurrent(inputVersion) {
            memory.movingCard = key
            try { revealWide() } finally {
                if (memory.movingCard == key) memory.movingCard = null
            }
        }
    }
    val visibility = rememberRowArtwork(cinematicHome)
    Column(
        modifier.then(visibility.modifier)
            .width(shownWidth)
            .then(
                if (wide == null) Modifier
                else Modifier.onFocusChanged { hasFocus = it.hasFocus }.bringIntoViewRequester(bringer),
            ),
    ) {
        // The poster shows the name; the details page has the rest. Screen readers get the name and year here.
        val described = listOfNotNull(shown, subtitle).joinToString(", ")
        Focusable(
            onClick,
            (if (wide == null) Modifier.fillMaxWidth().aspectRatio(aspect) else Modifier.fillMaxWidth().height(cardHeight))
                .semantics { contentDescription = described },
            key = key,
            focusRequester = focusRequester, onFocused = onFocused, onLongClick = onLongClick,
            scaleOnFocus = if (cinematicHome) 1.035f else 1.05f,
        ) { _ ->
            Box(Modifier.fillMaxSize().background(Palette.surface2)) {
                // No picture (or it failed): the name on the card, since nothing is written under it any more.
                var failed by remember(image) { mutableStateOf(false) }
                if (image.isNullOrBlank() || failed) {
                    Text(
                        shown, Modifier.align(Alignment.Center).padding(10.dp), color = Palette.text,
                        fontSize = Type.body, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                        maxLines = 4, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!image.isNullOrBlank() && visibility.visible) {
                    val w = with(density) { (width * 1.05f).roundToPx().coerceIn(160, 960) }
                    val req = remember(image, aspect, w) {
                        val h = (w / aspect).toInt()
                        // A card-sized TMDB poster, not the provider's original: the artwork cache keeps what is downloaded.
                        ImageRequest.Builder(ctx).data(dev.relay.tv.data.TmdbImages.poster(image, w)).size(w, h).crossfade(false).build()
                    }
                    AsyncImage(
                        model = req,
                        contentDescription = null,
                        contentScale = if (fit) ContentScale.Fit else ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().padding(if (fit) 14.dp else 0.dp),
                        onError = { failed = true },
                        onSuccess = { failed = false },
                    )
                }
                val art = wideArt
                if (wide != null && art?.backdrop != null) {
                    val a by androidx.compose.animation.core.animateFloatAsState(
                        if (showWide) 1f else 0f,
                        androidx.compose.animation.core.tween(if (showWide) 180 else 90),
                        label = "wideArt",
                    )
                    if (a > 0f) {
                        Box(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.CenterStart) {
                            WideArt(
                                art,
                                shown,
                                cardHeight,
                                wideWPx,
                                wideHPx,
                                borrowed,
                                Modifier.requiredWidth(wideWidth).fillMaxHeight().graphicsLayer { alpha = a },
                            )
                        }
                    }
                }
                if (tag != null) {
                    Text(
                        tag,
                        Modifier
                            .align(Alignment.TopStart)
                            .padding(6.dp)
                            .background(Palette.badgeBg, RoundedCornerShape(4.dp))
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                        color = Color.White, fontSize = Type.label, fontWeight = FontWeight.Bold,
                    )
                }
                if (badge != null && !cinematicHome) {
                    Row(
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .background(Palette.badgeBg, RoundedCornerShape(4.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (badgeStar) {
                            Icon(Icons.Filled.Star, contentDescription = null, tint = badgeColor, modifier = Modifier.size(12.dp))
                            Spacer(Modifier.width(3.dp))
                        }
                        Text(badge, color = badgeColor, fontSize = Type.label, fontWeight = FontWeight.Bold)
                    }
                }
                if (progress != null) {
                    Box(
                        Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp)
                            .background(Palette.scrim),
                    ) {
                        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().background(Palette.accent))
                    }
                }
            }
        }
        if (showCaption) {
            Spacer(Modifier.height(6.dp))
            Column(Modifier.fillMaxWidth().height(38.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    shown,
                    color = Palette.text,
                    fontSize = Type.small,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    subtitle.orEmpty(),
                    color = Palette.dim,
                    fontSize = Type.caption,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// Lazy precomposition must not queue unseen thumbnails ahead of the focused artwork.
internal class RowArtwork(defer: Boolean) {
    var visible by mutableStateOf(!defer)
        private set
    val modifier = if (!defer) Modifier else Modifier.onGloballyPositioned {
        visible = it.isAttached && !it.boundsInWindow().isEmpty
    }
}

@Composable
internal fun rememberRowArtwork(home: Boolean) = remember(home) { RowArtwork(home) }

/** The widened poster: the landscape picture, a fade at the bottom, and the logo or the title on it. */
@Composable
private fun WideArt(
    info: dev.relay.tv.data.Tmdb.Info,
    title: String,
    height: Dp,
    wPx: Int,
    hPx: Int,
    borrowed: HeroArt?,
    modifier: Modifier,
) {
    val ctx = LocalContext.current
    val backdrop = remember(info.backdrop, wPx, hPx) {
        ImageRequest.Builder(ctx).data(dev.relay.tv.data.TmdbImages.poster(info.backdrop, wPx)).size(wPx, hPx).crossfade(false).build()
    }
    Box(modifier) {
        val picture = borrowed?.backdrop?.second
        if (picture != null) androidx.compose.foundation.Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else AsyncImage(backdrop, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.4f to Color.Transparent, 1f to Palette.scrimStrong)))
        val logo = info.logo
        val logoPainter = borrowed?.logo
        if (logoPainter != null) {
            androidx.compose.foundation.Image(
                logoPainter, title, Modifier.align(Alignment.BottomStart).padding(10.dp).fillMaxWidth(0.55f).height(height * 0.28f),
                alignment = Alignment.BottomStart,
            )
        } else if (logo != null && borrowed == null) {
            val req = remember(logo) { ImageRequest.Builder(ctx).data(logo).size(400, 160).crossfade(false).build() }
            AsyncImage(
                req, contentDescription = title, contentScale = ContentScale.Fit, alignment = Alignment.BottomStart,
                modifier = Modifier.align(Alignment.BottomStart).padding(10.dp).fillMaxWidth(0.55f).height(height * 0.28f),
            )
        } else {
            Text(
                title, Modifier.align(Alignment.BottomStart).padding(10.dp),
                color = Palette.text, fontSize = Type.subtitle, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun <T> Rail(
    title: String,
    items: List<T>,
    key: ((T) -> Any)? = null,
    hint: String? = null,
    sidePadding: Dp? = null,
    /** Shown after the last item (a "Clear all" button, say). */
    footer: (@Composable () -> Unit)? = null,
    state: LazyListState? = null,
    headerAction: (@Composable () -> Unit)? = null,
    content: @Composable (T) -> Unit,
) {
    if (items.isEmpty()) return
    val cinematicHome = LocalCinematicHome.current
    val side = sidePadding ?: when {
        cinematicHome -> Sidebar.COLLAPSED + 20.dp
        LocalConfiguration.current.screenWidthDp < 520 -> 16.dp
        else -> 48.dp
    }
    val anchor = LocalRowPivotAnchor.current
    val horizontalSpec = LocalHorizontalBringIntoViewSpec.current
    val rowTopPadPx = with(LocalDensity.current) { 6.dp.toPx() }
    val host = remember { RowCoordsHost() }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 20.dp)
            .then(if (anchor == null) Modifier else Modifier.onGloballyPositioned { host.coords = it }),
    ) {
        Row(
            Modifier
                .padding(start = side, end = side, bottom = 8.dp)
                .then(if (anchor == null) Modifier else Modifier.onSizeChanged { host.fallbackTopPx = it.height.toFloat() + rowTopPadPx }),
            verticalAlignment = Alignment.Bottom,
        ) {
            Text(title, Modifier.weight(1f, fill = false), fontSize = Type.title, fontWeight = FontWeight.SemiBold, color = Palette.text)
            if (headerAction != null) {
                Spacer(Modifier.width(12.dp))
                headerAction()
            }
            if (hint != null && !cinematicHome) {
                Text(hint, Modifier.padding(start = 14.dp, bottom = 2.dp), fontSize = Type.caption, color = Palette.dim)
            }
        }
        val rowContent: @Composable () -> Unit = {
            LazyRow(
                state = state ?: androidx.compose.foundation.lazy.rememberLazyListState(),
                contentPadding = PaddingValues(start = side, end = if (cinematicHome) 20.dp else side, top = 6.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(if (cinematicHome) 12.dp else 18.dp),
            ) {
                items(items, key = key, contentType = { "card" }) { content(it) }
                if (footer != null) item(key = "__footer", contentType = "footer") { footer() }
            }
        }
        if (anchor != null) {
            CompositionLocalProvider(
                LocalRowCoords provides host,
                LocalBringIntoViewSpec provides (horizontalSpec ?: LocalBringIntoViewSpec.current),
                content = rowContent,
            )
        } else {
            rowContent()
        }
    }
}

@Composable
fun TvTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    password: Boolean = false,
    number: Boolean = false,
    focusRequester: FocusRequester? = null,
    imeAction: ImeAction = ImeAction.Next,
    onDone: () -> Unit = {},
    autoOpen: Boolean = false,
    singleLine: Boolean = true,
) {
    if (singleLine && useRelayKeyboard()) {
        RelayTextField(value, onValueChange, label, modifier, password = password, focusRequester = focusRequester, onDone = onDone)
        return
    }
    val fm = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val fr = focusRequester ?: remember { FocusRequester() }
    val imeAsked = remember { BooleanArray(1) }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        singleLine = singleLine,
        maxLines = if (singleLine) 1 else 4,
        enabled = LocalFocusEnabled.current,
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = when {
                number -> KeyboardType.NumberPassword
                password -> KeyboardType.Password
                else -> KeyboardType.Text
            },
            imeAction = imeAction,
        ),
        keyboardActions = KeyboardActions(
            onNext = { fm.moveFocus(FocusDirection.Down) },
            onDone = {
                keyboard?.hide()
                onDone()
            },
            onSearch = {
                keyboard?.hide()
                onDone()
            },
        ),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Palette.accent,
            unfocusedBorderColor = Palette.surface2,
            focusedLabelColor = Palette.accent,
            unfocusedLabelColor = Palette.dim,
            focusedTextColor = Palette.text,
            unfocusedTextColor = Palette.text,
            cursorColor = Palette.accent,
        ),
        modifier = modifier
            .focusRequester(fr)
            .onFocusChanged {
                if (!it.isFocused) imeAsked[0] = false
                if (it.isFocused && autoOpen) { keyboard?.show(); imeAsked[0] = true }
            }
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.key) {
                    // A multi-line field keeps Up and Down for moving between its own lines.
                    Key.DirectionDown -> singleLine && fm.moveFocus(FocusDirection.Down)
                    Key.DirectionUp -> singleLine && fm.moveFocus(FocusDirection.Up)
                    // TVs give the field focus without asking Android for the keyboard: OK (or Enter, or A on a
                    // game pad) does that. In a multi-line field Enter stays a new line once the keyboard is up.
                    Key.DirectionCenter, Key.NumPadEnter, Key.ButtonA -> {
                        keyboard?.show()
                        imeAsked[0] = true
                        true
                    }
                    // A hardware keyboard's Enter submits once the field is being typed in.
                    Key.Enter -> if (singleLine && !imeAsked[0]) { keyboard?.show(); imeAsked[0] = true; true } else false
                    else -> false
                }
            },
    )
}

@Composable
fun TvDialog(
    onDismiss: () -> Unit,
    width: Dp = 560.dp,
    scrollContent: Boolean = true,
    restoreOnClose: () -> Boolean = { true },
    content: @Composable ColumnScope.() -> Unit,
) {
    val shouldRestore by rememberUpdatedState(restoreOnClose)
    val parentMemory = LocalFocusMemory.current
    DisposableEffect(parentMemory) {
        val opener = parentMemory.lastKey
        onDispose {
            if (shouldRestore() && opener != null) parentMemory.scheduleRestore(opener)
        }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val dialogMemory = remember { FocusMemory() }
        CompositionLocalProvider(LocalFocusEnabled provides true, LocalFocusMemory provides dialogMemory) {
            BoxWithConstraints(
                Modifier
                    .fillMaxWidth()
                    .relayTestTags()
                    .onPreviewKeyEvent { e ->
                        // The rest of a long press that opened this dialog (fields and other non-Focusable controls).
                        val event = e.nativeKeyEvent
                        LongPressGuard.swallows(event.keyCode, event.action, event.repeatCount, event.isCanceled)
                    },
                contentAlignment = Alignment.Center,
            ) {
                val narrow = maxWidth < 520.dp
                val short = maxHeight < 480.dp
                Column(
                    Modifier
                        .padding(horizontal = if (narrow) 12.dp else 24.dp, vertical = if (short) 8.dp else 0.dp)
                        .widthIn(max = width)
                        .fillMaxWidth()
                        .then(if (scrollContent) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                        .background(Palette.surface, RoundedCornerShape(16.dp))
                        .padding(horizontal = if (narrow) 18.dp else 28.dp, vertical = if (short) 14.dp else if (narrow) 18.dp else 28.dp),
                    verticalArrangement = Arrangement.spacedBy(if (short) 8.dp else if (narrow) 10.dp else 14.dp),
                    content = content,
                )
            }
        }
    }
}

@Composable
fun TextEditDialog(
    title: String,
    initial: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    hint: String? = null,
    password: Boolean = false,
) {
    var text by remember { mutableStateOf(initial) }
    val fr = remember { FocusRequester() }
    InitialFocus(fr)
    TvDialog(onDismiss) {
        Text(title, fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        if (hint != null) Text(hint, fontSize = Type.small, color = Palette.dim)
        TvTextField(
            text, { text = it }, title, Modifier.fillMaxWidth(), password = password,
            focusRequester = fr, imeAction = ImeAction.Done, onDone = { onSave(text.trim()) },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PillButton("Save", { onSave(text.trim()) }, primary = true)
            PillButton("Cancel", onDismiss)
        }
    }
}

@Composable
fun PinDialog(title: String, onDismiss: () -> Unit, check: (String) -> Boolean, onOk: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    var tries by remember { mutableIntStateOf(0) }
    var lockedUntil by remember { mutableStateOf(0L) }
    var waitSec by remember { mutableIntStateOf(0) }
    val fr = remember { FocusRequester() }
    InitialFocus(fr)
    LaunchedEffect(lockedUntil) {
        while (lockedUntil > 0L) {
            val rem = ((lockedUntil - android.os.SystemClock.elapsedRealtime() + 999) / 1_000).toInt()
            if (rem <= 0) {
                waitSec = 0
                lockedUntil = 0L
                break
            }
            waitSec = rem
            delay(500)
        }
    }
    val submit: () -> Unit = {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now < lockedUntil) {
            pin = ""
        } else if (check(pin)) {
            tries = 0
            onOk()
        } else {
            tries++
            wrong = true
            pin = ""
            if (tries >= 5) {
                tries = 0
                lockedUntil = now + 30_000L
            }
        }
    }
    TvDialog(onDismiss, width = 440.dp) {
        Text(title, fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        TvTextField(
            pin, { if (it.length <= 8 && waitSec == 0) pin = it.filter(Char::isDigit) }, "PIN", Modifier.fillMaxWidth(),
            password = true, number = true, focusRequester = fr, imeAction = ImeAction.Done, onDone = submit,
        )
        if (waitSec > 0) {
            Text("Too many wrong tries. Wait ${waitSec}s before trying again.", color = Palette.danger, fontSize = Type.small)
        } else if (wrong) {
            Text("Wrong PIN, try again", color = Palette.danger, fontSize = Type.small)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PillButton("Unlock", submit, primary = waitSec == 0)
            PillButton("Cancel", onDismiss)
        }
    }
}

@Composable
fun Backdrop(url: String?) {
    Box(Modifier.fillMaxSize()) {
        if (!url.isNullOrBlank()) {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val request = remember(url) { coil.request.ImageRequest.Builder(ctx).data(url).size(1280, 720).crossfade(true).build() }
            AsyncImage(
                model = request, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = 0.45f },
            )
        }
        Box(
            Modifier.fillMaxSize().background(
                androidx.compose.ui.graphics.Brush.horizontalGradient(
                    0f to Palette.bg, 0.45f to Palette.bg.copy(alpha = 0.85f), 1f to Palette.bg.copy(alpha = 0.2f),
                ),
            ),
        )
        Box(
            Modifier.fillMaxSize().background(
                androidx.compose.ui.graphics.Brush.verticalGradient(
                    0f to Color.Transparent, 0.6f to Color.Transparent, 1f to Palette.bg,
                ),
            ),
        )
    }
}

@Composable
fun EmptyState(text: String, modifier: Modifier = Modifier) {
    // "Loading…" gets a small spinner so a list that is still being built never reads as empty.
    val loading = text.startsWith("Loading")
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (loading) {
                CircularProgressIndicator(Modifier.size(18.dp), color = Palette.accent, strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
            }
            Text(text, color = Palette.dim, fontSize = Type.bodyLarge)
        }
    }
}

fun initials(s: String): String =
    s.split(' ', '-', ':', '|').filter { it.isNotBlank() && it.first().isLetterOrDigit() }
        .take(2).joinToString("") { it.first().uppercase() }

fun fmtDuration(ms: Long): String {
    val totalMin = ms / 60_000
    val h = totalMin / 60
    val m = totalMin % 60
    return if (h > 0) "${h}h ${m}m" else "${m}m"
}

/** "CA: CBC CALGARY" -> ("CA", "CBC CALGARY"). */
fun splitChannelName(name: String): Pair<String?, String> = dev.relay.tv.data.ChannelKeys.split(name)

/**
 * Channel card: a near-square tile so square logos fill it, a soft light plate behind the
 * logo so logos with white or transparent backgrounds both read cleanly, the country tag
 * as a small badge, and what's on now underneath.
 */
@Composable
fun ChannelTile(
    ch: dev.relay.tv.data.Channel,
    onClick: () -> Unit,
    key: String,
    nowPlaying: String? = null,
    width: Dp = 168.dp,
    onLongClick: (() -> Unit)? = null,
    onFocused: () -> Unit = {},
) {
    val (tag, rawTitle) = remember(ch.name) { splitChannelName(ch.name) }
    val title = remember(rawTitle) { dev.relay.tv.data.ProviderNames.clean(rawTitle) }
    var logoOk by remember(ch.logo) { mutableStateOf(false) }
    Column(Modifier.width(width)) {
        Focusable(onClick, Modifier.fillMaxWidth().aspectRatio(1.25f), key = key, shape = RoundedCornerShape(14.dp), onLongClick = onLongClick, onFocused = onFocused) { f ->
            Box(
                Modifier.fillMaxSize().background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        listOf(if (f) Palette.surface2 else Palette.surface, Palette.bg),
                    ),
                ),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .fillMaxSize(0.72f)
                        .background(Palette.logoTile, RoundedCornerShape(12.dp))
                        .padding(8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    // Initials stay visible until the logo actually loads, so a broken logo never leaves a blank tile.
                    if (!logoOk) Text(initials(title), color = Palette.logoInitials, fontSize = Type.heading, fontWeight = FontWeight.Bold)
                    if (!ch.logo.isNullOrBlank() && !LogoFailures.has(ch.logo)) {
                        val ctx = LocalContext.current
                        val logoReq = remember(ch.logo) {
                            ImageRequest.Builder(ctx).data(ch.logo).size(240, 180).crossfade(false).build()
                        }
                        AsyncImage(
                            model = logoReq, contentDescription = null, contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize(),
                            onSuccess = { logoOk = true },
                            onError = {
                                logoOk = false
                                LogoFailures.add(ch.logo)
                            },
                        )
                    }
                }
                if (tag != null) {
                    Text(
                        tag,
                        Modifier
                            .align(Alignment.TopStart)
                            .padding(6.dp)
                            .background(Palette.bg.copy(alpha = 0.85f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                        color = Palette.accent, fontSize = Type.label, fontWeight = FontWeight.Bold,
                    )
                }
                if (ch.hasArchive) {
                    Text(
                        "CATCH-UP",
                        Modifier
                            .align(Alignment.BottomEnd)
                            .padding(6.dp)
                            .background(Palette.bg.copy(alpha = 0.85f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                        color = Palette.accent2, fontSize = Type.label, fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(title, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, fontSize = Type.caption, color = Palette.text, fontWeight = FontWeight.SemiBold)
        Text(nowPlaying.orEmpty(), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, fontSize = Type.label, color = Palette.dim)
    }
}

/**
 * Fades the top and bottom edges of a scrolling area so rows that scroll under the tab bar
 * dissolve instead of being sliced in half. Lists add matching top padding so nothing is
 * faded at rest. The fade is a gradient of the background colour drawn over the content
 * ([over], read when drawing), not an offscreen layer: an extra full-size buffer per frame is
 * what made lists stutter on TV graphics chips.
 */
fun Modifier.fadeEdges(top: Dp = 20.dp, bottom: Dp = 28.dp, over: () -> Color = { Palette.bg }): Modifier = this
    .drawWithCache {
        val w = size.width
        val h = size.height
        val t = top.toPx()
        val b = bottom.toPx()
        val c = over()
        val topBrush = if (t > 0f) androidx.compose.ui.graphics.Brush.verticalGradient(0f to c, 1f to Color.Transparent, startY = 0f, endY = t) else null
        val botBrush = if (b > 0f && h > b) androidx.compose.ui.graphics.Brush.verticalGradient(0f to Color.Transparent, 1f to c, startY = h - b, endY = h) else null
        onDrawWithContent {
            drawContent()
            if (topBrush != null) {
                drawRect(brush = topBrush, size = androidx.compose.ui.geometry.Size(w, t))
            }
            if (botBrush != null) {
                drawRect(
                    brush = botBrush,
                    topLeft = androidx.compose.ui.geometry.Offset(0f, h - b),
                    size = androidx.compose.ui.geometry.Size(w, b),
                )
            }
        }
    }


/**
 * OK on a focused control: acts on key-up, only for a press whose key-down this control saw.
 * Pure, so it is covered by a JVM test.
 */
class ConfirmPress {
    var self = false
    var fresh = false

    /** True when this event completes a click. */
    fun onKey(down: Boolean, repeatCount: Int, canceled: Boolean): Boolean {
        if (down) {
            if (repeatCount == 0) fresh = true
            return false
        }
        val click = fresh && !canceled
        fresh = false
        return click
    }
}

/** Exposes test tags as resource ids, so UI Automator tests can read native focus by key. Each window root needs it. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
fun Modifier.relayTestTags(): Modifier = semantics { testTagsAsResourceId = true }
