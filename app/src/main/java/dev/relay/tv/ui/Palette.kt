package dev.relay.tv.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/**
 * Relay's colours. Screens use these (or [BrandColors] for other companies' marks) rather than their
 * own hex values; a unit test checks. Colours that read [neutral] follow the theme chosen in Settings.
 */
object Palette {
    /** Neutral near-black theme; navy looks very blue on TVs in vivid picture modes. */
    var neutral by mutableStateOf(false)

    val bg: Color get() = if (neutral) Color(0xFF0D0E11) else Color(0xFF0B1220)
    val surface: Color get() = if (neutral) Color(0xFF17191D) else Color(0xFF141E30)
    val surface2: Color get() = if (neutral) Color(0xFF262A31) else Color(0xFF1E2B45)
    val accent = Color(0xFF3DDC97)
    val accent2 = Color(0xFF6CB4FF)
    val text = Color(0xFFE8EEF7)

    /** Text a step quieter than [text] but brighter than [dim], for long lines on a dark panel. */
    val textSoft = Color(0xFFB8C2D3)

    /** Light text over pictures, beside a white primary line. */
    val onImage = Color(0xFFDEDEDE)
    val dim: Color get() = if (neutral) Color(0xFF9AA1AC) else Color(0xFF8A98B0)
    val danger = Color(0xFFFF6B6B)

    /** Behind a warning banner (lost connection, reminder due). */
    val alertBg = Color(0xF0B8462E)

    /** Behind an error banner. */
    val dangerBg = Color(0xEE3A1D24)

    /** The red dot of "live" in the splash mark. */
    val live = Color(0xFFFF5A4E)

    // ---- Over pictures and video ----

    /** A light shade over a picture, behind an unfocused item. */
    val scrimSoft = Color(0x66000000)

    /** A shade over a picture that text can still be read on (a poster's progress track, a gradient's middle). */
    val scrim = Color(0x99000000)

    /** Behind small text on a poster or over video: badges, stats, the seek readout. */
    val badgeBg = Color(0xCC000000)

    /** The darkest shade, where a gradient meets text. */
    val scrimStrong = Color(0xEE000000)

    /** A panel over video (seek readout, timeshift bar, pause title): the page colour, slightly see-through. */
    val overlay: Color get() = bg.copy(alpha = 0xDD / 255f)

    /** A panel over video that holds buttons (failure, Up next): a little more solid than [overlay]. */
    val overlayStrong: Color get() = bg.copy(alpha = 0xEE / 255f)

    /** An unfocused button on [overlay]. */
    val overlayButton: Color get() = surface2.copy(alpha = 0xCC / 255f)

    /** The white tile behind a channel logo, and the initials drawn on it when the logo is missing. */
    val logoTile = Color(0xFFF2F5FA)
    val logoInitials = Color(0xFF5B6B85)

    // ---- Source readiness (Sources sheet) ----

    val statusReady = Color(0xFF2E9E6A)
    val statusFetch = Color(0xFFB7791F)
    val statusUnverified = Color(0xFF5A6475)
    val statusIptv = Color(0xFF3B6EA8)

    /** Subtitles drawn in yellow (Settings → Subtitles). */
    val subtitleYellow = Color(0xFFFFE14D)

    val avatars = listOf(
        Color(0xFF3DDC97), Color(0xFF6CB4FF), Color(0xFFFFB454),
        Color(0xFFFF7AA8), Color(0xFFB78CFF), Color(0xFF5CE1E6),
    )
}
