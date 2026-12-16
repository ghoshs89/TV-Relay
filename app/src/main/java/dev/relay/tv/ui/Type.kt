package dev.relay.tv.ui

import androidx.compose.ui.unit.sp

/**
 * Text sizes used across the app; screens use these rather than their own numbers (a unit test
 * checks). Nothing is smaller than [label]: on a TV viewed from a sofa, 9 to 11 sp text can't be read.
 */
object Type {
    /** Badges, times, secondary lines. The smallest size used anywhere. */
    val label = 12.sp
    val caption = 13.sp
    val small = 14.sp
    val body = 15.sp
    val bodyLarge = 16.sp

    /** A line that leads a group or sits alone: the progress line, a profile's name, a TV plot. */
    val subtitle = 18.sp
    val title = 20.sp
    val heading = 22.sp

    /** Page and dialog titles that stand on their own. */
    val headline = 24.sp

    /** The title over the artwork on Home, Movies and Series, and other names that lead a page. */
    val hero = 28.sp

    /** Very large single lines: a film's name on its TV page, a pairing code. */
    val display = 40.sp

    /** The Relay wordmark on the splash and sign-in screens. */
    val wordmark = 54.sp
}
