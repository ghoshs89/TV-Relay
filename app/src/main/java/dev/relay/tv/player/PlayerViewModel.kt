package dev.relay.tv.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.relay.tv.data.Reminder
import dev.relay.tv.ui.ReminderCenter
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The player's on-screen state outside Media3's controls ([PlayerChromeState]) and the rules for it:
 * what each panel says, when the reminder goes, what sits on top of what. [PlayerActivity] keeps the
 * ExoPlayer, the remote's keys and the lifecycle, and tells this what happened.
 */
class PlayerViewModel : ViewModel() {
    val chrome = PlayerChromeState()
    private var reminderJob: Job? = null

    // ---- Top bar ----

    /** Media3's controls showed or hid; [buttons] are the ones that apply now (left to right). */
    fun controls(visible: Boolean, buttons: List<TopButton>) {
        chrome.controlsVisible = visible
        chrome.topButtons = buttons
        if (!visible) chrome.topBarFocused = false
    }

    /** Relabels a top button that is already there (Favourite after a toggle). */
    fun relabel(id: TopId, label: String) {
        chrome.topButtons = chrome.topButtons.map { if (it.id == id) it.copy(label = label) else it }
    }

    // ---- Failure panel ----

    /** Shows the panel (or changes it, if it is up) and hides the Up next card, so OK belongs to the panel. */
    fun showFailure(info: FailureInfo) {
        val opening = chrome.failure == null
        chrome.failure = info
        chrome.upNext = null
        if (opening) chrome.failureOpened++
    }

    /** Changes what the panel says while it is up (the diagnosis arriving); nothing if it is not. */
    fun setFailureMessage(title: String, hint: String) {
        chrome.failure = chrome.failure?.copy(title = title, hint = hint)
    }

    /** The kids viewing limit was reached: the only button is Close. */
    fun showTimesUp(reason: String) = showFailure(
        FailureInfo("Time's up", "$reason A parent can add time in Settings.", primary = FailureAction.CLOSE),
    )

    /** "Are you still watching?": playback is paused, and Keep watching resumes it. */
    fun showStillWatching() = showFailure(
        FailureInfo(
            "Are you still watching?",
            "Playback is paused. Choose Keep watching to carry on, or press Back to leave.",
            primary = FailureAction.KEEP_WATCHING,
        ),
    )

    fun hideFailure() {
        chrome.failure = null
        chrome.failureFocused = false
    }

    // ---- Timeshift bar, Up next card ----

    fun timeshift(text: String?) {
        chrome.timeshift = text
    }

    /** Shows the card unless a failure panel is up (OK belongs to the panel then). */
    fun showUpNext(headline: String, title: String) {
        chrome.upNext = if (chrome.failing) null else UpNextInfo(headline, title)
    }

    fun hideUpNext() {
        chrome.upNext = null
    }

    // ---- Reminder banner ----

    /** Shows the "programme starting" banner; it goes by itself after [REMINDER_MS]. */
    fun showReminder(r: Reminder) {
        chrome.reminder = r
        reminderJob?.cancel()
        reminderJob = viewModelScope.launch {
            delay(REMINDER_MS)
            dismissReminder()
        }
    }

    /** Back, or the time ran out: the banner goes and the reminder is no longer due. */
    fun dismissReminder() {
        reminderJob?.cancel()
        val r = chrome.reminder
        chrome.reminder = null
        if (r != null && ReminderCenter.due == r) ReminderCenter.due = null
    }

    /** OK on the banner: it goes and the reminder to act on is returned. */
    fun takeReminder(): Reminder? {
        reminderJob?.cancel()
        return chrome.reminder.also { chrome.reminder = null }
    }

    companion object {
        const val REMINDER_MS = 30_000L
    }
}
