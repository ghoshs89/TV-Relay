package dev.relay.tv.ui

import androidx.compose.ui.graphics.Color

/**
 * Other companies' colours, used only to draw their own marks and scores (ratings). Kept apart from
 * [Palette] so a theme change never alters them and Relay's own colours never borrow them.
 */
object BrandColors {
    /** IMDb's yellow, for its score. */
    val imdb = Color(0xFFFFD255)

    /** TMDB's teal, for its score. */
    val tmdb = Color(0xFF54DEF1)

    /** Trakt's red, for its score. */
    val trakt = Color(0xFFFF7A84)

    /** Rotten Tomatoes: fresh red and rotten green, and the popcorn of its audience score. */
    val tomatoRed = Color(0xFFE5482D)
    val tomatoGreen = Color(0xFF5BB85D)
    val popcorn = Color(0xFFF5C451)
}
