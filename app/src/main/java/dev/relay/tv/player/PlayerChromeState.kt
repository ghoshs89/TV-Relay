package dev.relay.tv.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import dev.relay.tv.data.Reminder

/** A button in the bar above the player's controls, by what it does. [key] is its focus key (test tag). */
enum class TopId(val key: String) {
    OPTIONS("pc:options"),
    PLAY_ON_TV("pc:playontv"),
    FAVOURITE("pc:fav"),
    CHANNELS("pc:channels"),
}

data class TopButton(val id: TopId, val label: String)

/** What a button on the failure panel does. [key] is its focus key (test tag). */
enum class FailureAction(val label: String, val key: String) {
    RETRY("Retry", "pf:retry"),
    CLOSE("Close", "pf:close"),
    KEEP_WATCHING("Keep watching", "pf:keep"),
    NEXT_CHANNEL("Next channel", "pf:next"),
    CHOOSE_SOURCE("Choose another source", "pf:source"),
    PLAY_IPTV("Play IPTV copy", "pf:iptv"),
    RETURN_TO_DETAILS("Return to details", "pf:details"),
}

/**
 * What the panel over a stream that can't be recovered says and offers. [primary] is the first button:
 * Retry, or Close when the kids limit is reached, or Keep watching for the still-watching question.
 */
data class FailureInfo(
    val title: String,
    val hint: String,
    val primary: FailureAction = FailureAction.RETRY,
    val canSkip: Boolean = false,
    val canChooseSource: Boolean = false,
    val canPlayIptv: Boolean = false,
    val canReturnToDetails: Boolean = false,
) {
    /** The buttons row by row, as the remote meets them: the main choice first, then the ways out. */
    fun rows(): List<List<FailureAction>> = listOf(
        listOfNotNull(primary, FailureAction.NEXT_CHANNEL.takeIf { canSkip }),
        listOfNotNull(
            FailureAction.CHOOSE_SOURCE.takeIf { canChooseSource },
            FailureAction.PLAY_IPTV.takeIf { canPlayIptv },
            FailureAction.RETURN_TO_DETAILS.takeIf { canReturnToDetails },
        ),
    ).filter { it.isNotEmpty() }
}

/** The card over the last 30 seconds: "Up next in 12 s" or a recommendation, and the title. */
data class UpNextInfo(val headline: String, val title: String)

/**
 * Everything drawn around the video by [PlayerChrome]: the bar above the controls, the failure panel,
 * the timeshift bar, the Up next card and the reminder banner. Media3's own controls are not in here.
 * Snapshot state, so the one ComposeView redraws when any of it changes. Owned by [PlayerViewModel].
 */
class PlayerChromeState {
    /** Media3's controls are showing (the top bar goes with them). */
    var controlsVisible by mutableStateOf(false)
    var topButtons by mutableStateOf(emptyList<TopButton>())

    /** A top-bar button has focus. Written by [PlayerChrome]. */
    var topBarFocused by mutableStateOf(false)

    var failure by mutableStateOf<FailureInfo?>(null)

    /** A failure-panel button has focus. Written by [PlayerChrome]. */
    var failureFocused by mutableStateOf(false)

    /** The "behind live" text, or null when the bar is hidden. */
    var timeshift by mutableStateOf<String?>(null)
    var upNext by mutableStateOf<UpNextInfo?>(null)
    var reminder by mutableStateOf<Reminder?>(null)

    /** Bumped when the failure panel opens, so it puts focus on its first button. */
    var failureOpened by mutableIntStateOf(0)

    /** Made here, outside composition, so a key press can move focus at once. */
    val topRequesters: Map<TopId, FocusRequester> = TopId.entries.associateWith { FocusRequester() }
    val failureRequesters: Map<FailureAction, FocusRequester> = FailureAction.entries.associateWith { FocusRequester() }

    val failing: Boolean get() = failure != null

    /** The top bar is drawn: the controls are up, and no failure panel covers them. */
    val topBarVisible: Boolean get() = controlsVisible && topButtons.isNotEmpty() && failure == null

    /** Puts focus on the right-most top button (where Up from the controls always landed). False if none is drawn yet. */
    fun focusTopBar(): Boolean {
        if (!topBarVisible) return false
        val last = topButtons.last().id
        return runCatching { topRequesters.getValue(last).requestFocus() }.isSuccess
    }

    /** Puts focus on the failure panel's first button. False if the panel isn't drawn yet. */
    fun focusFailure(): Boolean {
        val first = failure?.rows()?.firstOrNull()?.firstOrNull() ?: return false
        return runCatching { failureRequesters.getValue(first).requestFocus() }.isSuccess
    }
}

/**
 * Remote movement inside a panel of button rows (the failure panel; the top bar is one row). Left and
 * Right move along a row and stop at its ends; Up and Down move to the next row, to the button at the
 * same place or the row's last, and stop at the first and last rows. Focus never leaves the panel.
 */
object ChromeGrid {
    enum class Dir { LEFT, RIGHT, UP, DOWN }

    /** [rows] holds each row's button count; [row] and [col] are where focus is. Returns where it goes. */
    fun move(rows: List<Int>, row: Int, col: Int, dir: Dir): Pair<Int, Int> {
        if (rows.isEmpty() || row !in rows.indices) return row to col
        val c = col.coerceIn(0, rows[row] - 1)
        return when (dir) {
            Dir.LEFT -> row to (c - 1).coerceAtLeast(0)
            Dir.RIGHT -> row to (c + 1).coerceAtMost(rows[row] - 1)
            Dir.UP -> if (row == 0) row to c else (row - 1) to c.coerceAtMost(rows[row - 1] - 1)
            Dir.DOWN -> if (row == rows.lastIndex) row to c else (row + 1) to c.coerceAtMost(rows[row + 1] - 1)
        }
    }
}
