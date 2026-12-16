package dev.relay.tv.player

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import dev.relay.tv.ui.Palette
import androidx.compose.ui.graphics.toArgb

/**
 * The panel over the video when a stream can't be recovered: what went wrong, a hint, and
 * Retry (plus Next channel on live TV). The player decides when to show it; this only draws it.
 */
class FailurePanel(
    private val context: Context,
    private val onRetry: () -> Unit,
    onNext: () -> Unit,
    private val onChooseSource: (() -> Unit)? = null,
    private val onPlayIptv: (() -> Unit)? = null,
    private val onReturnToDetails: (() -> Unit)? = null,
) {
    /** What the first button does: Retry normally, Keep watching while the still-watching question is up. */
    private var primary: () -> Unit = onRetry

    private fun button(label: String, onClick: () -> Unit) = TextView(context).apply {
        text = label
        textSize = 18f
        setPadding(context.tvPx(40), context.tvPx(20), context.tvPx(40), context.tvPx(20))
        setTextColor(Color.WHITE)
        setBackgroundColor(Palette.surface2.toArgb())
        isFocusable = true
        setOnFocusChangeListener { v, focused ->
            v.setBackgroundColor(if (focused) Palette.accent.toArgb() else Palette.surface2.toArgb())
            (v as TextView).setTextColor(if (focused) Color.BLACK else Color.WHITE)
        }
        setOnClickListener { onClick() }
    }

    private val title = TextView(context).apply {
        setTextColor(Color.WHITE)
        textSize = 20f
        gravity = Gravity.CENTER
        setPadding(0, 0, 0, context.tvPx(8))
    }
    private val hint = TextView(context).apply {
        setTextColor(Palette.textSoft.toArgb())
        textSize = 15f
        gravity = Gravity.CENTER
        maxWidth = 900
        setPadding(0, 0, 0, context.tvPx(28))
    }
    private val retry = button("Retry") { primary() }
    private val next = button("Next channel") { onNext() }
    private val chooseSource = button("Choose another source") { onChooseSource?.invoke() }.apply { visibility = View.GONE }
    private val playIptv = button("Play IPTV copy") { onPlayIptv?.invoke() }.apply { visibility = View.GONE }
    private val returnToDetails = button("Return to details") { onReturnToDetails?.invoke() }.apply { visibility = View.GONE }

    private val extraRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        visibility = View.GONE
        addView(chooseSource)
        addView(
            playIptv,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = 28 },
        )
        addView(
            returnToDetails,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = 28 },
        )
    }

    private val panel = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(context.tvPx(56), context.tvPx(44), context.tvPx(56), context.tvPx(44))
        setBackgroundColor(Palette.overlayStrong.toArgb())
        visibility = View.GONE
        addView(title)
        addView(hint)
        addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                addView(retry)
                addView(
                    next,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = 28 },
                )
            },
        )
        addView(
            extraRow,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = context.tvPx(16) },
        )
    }

    val showing: Boolean get() = panel.visibility == View.VISIBLE

    fun addTo(root: FrameLayout) {
        root.addView(
            panel,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER),
        )
    }

    /** Sets what the panel says; it can be changed again while it is showing. */
    fun setMessage(message: String, hintText: String) {
        title.text = message
        hint.text = hintText
    }

    /** Shows the panel with focus on Retry. [canSkip] adds Next channel. */
    fun show(
        canSkip: Boolean,
        canChooseSource: Boolean = false,
        canPlayIptv: Boolean = false,
        canReturnToDetails: Boolean = false,
    ) {
        next.visibility = if (canSkip) View.VISIBLE else View.GONE
        val showChoose = canChooseSource && onChooseSource != null
        val showIptv = canPlayIptv && onPlayIptv != null
        val showDetails = canReturnToDetails && onReturnToDetails != null
        chooseSource.visibility = if (showChoose) View.VISIBLE else View.GONE
        playIptv.visibility = if (showIptv) View.VISIBLE else View.GONE
        returnToDetails.visibility = if (showDetails) View.VISIBLE else View.GONE
        (playIptv.layoutParams as LinearLayout.LayoutParams).marginStart = if (showChoose) 28 else 0
        (returnToDetails.layoutParams as LinearLayout.LayoutParams).marginStart = if (showChoose || showIptv) 28 else 0
        extraRow.visibility = if (showChoose || showIptv || showDetails) View.VISIBLE else View.GONE
        panel.visibility = View.VISIBLE
        retry.requestFocus()
    }

    /** The kids viewing limit was reached: the only button is Close. */
    fun showTimesUp(reason: String) {
        setMessage("Time's up", "$reason A parent can add time in Settings.")
        retry.text = "Close"
        show(canSkip = false)
    }

    /** The "Are you still watching?" question: playback is paused and [onKeep] resumes it. */
    fun showStillWatching(onKeep: () -> Unit) {
        setMessage("Are you still watching?", "Playback is paused. Choose Keep watching to carry on, or press Back to leave.")
        retry.text = "Keep watching"
        primary = onKeep
        show(canSkip = false)
    }

    fun hide() {
        panel.visibility = View.GONE
        retry.text = "Retry"
        primary = onRetry
    }
}
