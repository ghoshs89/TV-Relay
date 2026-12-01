package dev.relay.tv.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import coil.decode.SvgDecoder
import coil.request.ImageRequest
import dev.relay.tv.data.RatingSource
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.relay.tv.RelayApp
import dev.relay.tv.data.Score

/** Colours for poster badges, and the tipped popcorn tub (no spilled-popcorn logo file was available). */
val RtRed = Color(0xFFE5482D)
val RtGreen = Color(0xFF5BB85D)
private val Popcorn = Color(0xFFF5C451)

/**
 * A picture bundled in the app's assets folder (logos and badges ship as SVG files there so one
 * folder can be swapped without touching code). Draws nothing until it has loaded.
 */
@Composable
fun AssetSvg(path: String, modifier: Modifier, contentDescription: String? = null) {
    val ctx = LocalContext.current
    val request = remember(path) {
        ImageRequest.Builder(ctx).data("file:///android_asset/$path").decoderFactory(SvgDecoder.Factory()).crossfade(false).build()
    }
    AsyncImage(model = request, contentDescription = contentDescription, modifier = modifier, contentScale = ContentScale.Fit)
}

/** Everything the page should show: MDBList's scores, plus TMDB's own when MDBList has no TMDB entry. */
fun ratingsToShow(score: Score?, tmdbRating: Double?): List<Pair<RatingSource, Int>> {
    val have = score?.shown.orEmpty()
    val tmdb = tmdbRating?.takeIf { it > 0.0 && it <= 10.0 && have.none { (s, _) -> s == RatingSource.Tmdb } }
        ?.let { RatingSource.Tmdb to (it * 10).toInt().coerceIn(1, 100) }
    return if (tmdb == null) have else (have + tmdb).sortedBy { it.first.ordinal }
}

/**
 * The row under a film or series title: each source's logo, then its score in that source's own
 * style (IMDb 7.4, Letterboxd 3.7, Metacritic 79, Rotten Tomatoes 96%). Only sources that have a
 * score are drawn. [compact] is for the Home picture: IMDb and Rotten Tomatoes only.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RatingsRow(score: Score?, tmdbRating: Double?, modifier: Modifier = Modifier, compact: Boolean = false) {
    val all = ratingsToShow(score, tmdbRating)
    val shown = if (compact) all.filter { it.first in compactSources } else all
    if (shown.isEmpty()) return
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        shown.forEach { (source, pct) -> RatingEntry(source, pct) }
    }
}

private val compactSources = setOf(RatingSource.Imdb, RatingSource.Tomatoes)

@Composable
private fun RatingEntry(source: RatingSource, pct: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        RatingLogo(source, pct)
        Spacer(Modifier.width(7.dp))
        Text(source.text(pct), color = Palette.text, fontSize = Type.body, fontWeight = FontWeight.SemiBold)
    }
}

/** The source's logo at a common height; sources without a logo file get a small lettered chip. */
@Composable
private fun RatingLogo(source: RatingSource, pct: Int) {
    val h = 22.dp
    when (source) {
        RatingSource.Imdb -> AssetSvg("logos/imdb.svg", Modifier.height(18.dp).width(36.dp), "IMDb")
        RatingSource.Tmdb -> AssetSvg("logos/tmdb.svg", Modifier.height(h).width(31.dp), "TMDB")
        RatingSource.Trakt -> AssetSvg("logos/trakt.svg", Modifier.size(h), "Trakt")
        RatingSource.Letterboxd -> AssetSvg("logos/letterboxd.svg", Modifier.height(18.dp).width(38.dp), "Letterboxd")
        RatingSource.Tomatoes ->
            AssetSvg(if (pct >= 60) "logos/tomato-fresh.svg" else "logos/tomato-rotten.svg", Modifier.size(h), "Rotten Tomatoes critics")
        RatingSource.Popcorn ->
            if (pct >= 60) AssetSvg("logos/popcorn-full.svg", Modifier.height(h).width(17.dp), "Rotten Tomatoes audience")
            else PopcornMark(full = false)
        RatingSource.Metacritic -> AssetSvg("logos/metacritic.svg", Modifier.size(h), "Metacritic")
        RatingSource.MetacriticUser -> NameChip("MC users")
        RatingSource.RogerEbert -> NameChip("Ebert")
        RatingSource.MyAnimeList -> NameChip("MAL")
    }
}

@Composable
private fun NameChip(name: String) {
    Text(
        name, Modifier.border(BorderStroke(1.dp, Palette.dim), RoundedCornerShape(3.dp)).padding(horizontal = 4.dp, vertical = 1.dp),
        color = Palette.dim, fontSize = Type.label, fontWeight = FontWeight.Bold,
    )
}

/** The year, length and genres line, with the age certificate in an outlined box as on streaming apps. */
@Composable
fun MetaLine(parts: List<String>, certificate: String?) {
    if (parts.isEmpty() && certificate == null) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (parts.isNotEmpty()) Text(parts.joinToString("   ·   "), color = Palette.dim, fontSize = Type.body)
        if (certificate != null) {
            if (parts.isNotEmpty()) Spacer(Modifier.width(12.dp))
            Text(
                certificate,
                Modifier.border(BorderStroke(1.dp, Palette.dim), RoundedCornerShape(3.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
                color = Palette.dim, fontSize = Type.label, fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/** A popcorn tub: full when the audience score is 60% or higher, tipped over below. */
@Composable
private fun PopcornMark(full: Boolean) {
    Canvas(Modifier.size(18.dp)) {
        val w = size.width
        val h = size.height
        val tub = Path().apply {
            moveTo(w * 0.18f, h * 0.42f)
            lineTo(w * 0.82f, h * 0.42f)
            lineTo(w * 0.70f, h * 0.98f)
            lineTo(w * 0.30f, h * 0.98f)
            close()
        }
        if (!full) {
            drawPath(tub, RtGreen)
            return@Canvas
        }
        drawCircle(Popcorn, w * 0.16f, Offset(w * 0.32f, h * 0.34f))
        drawCircle(Popcorn, w * 0.18f, Offset(w * 0.52f, h * 0.24f))
        drawCircle(Popcorn, w * 0.16f, Offset(w * 0.70f, h * 0.34f))
        drawPath(tub, RtRed)
    }
}

/** Poster badge from a score saved earlier: never triggers a lookup. */
fun posterScore(kind: String, id: Int): Pair<String, Color>? {
    val app = RelayApp.instance
    val s = app.store.settings
    if (!s.posterScores || s.ratingsKey.isBlank()) return null
    val c = app.ratings.saved("$kind:$id")?.critics ?: return null
    return "$c%" to if (c >= 60) RtRed else RtGreen
}
