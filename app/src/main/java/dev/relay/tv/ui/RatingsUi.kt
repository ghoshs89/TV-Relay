package dev.relay.tv.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.Column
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
 * A picture bundled in the app's assets folder (rating logos ship as SVG files there so one
 * folder can be swapped without touching code). Draws nothing until it has loaded.
 */
@Composable
fun AssetSvg(path: String, modifier: Modifier, contentDescription: String? = null) {
    val ctx = LocalContext.current
    val request = remember(path) {
        ImageRequest.Builder(ctx)
            .data("file:///android_asset/$path")
            .decoderFactory(SvgDecoder.Factory())
            .size(120, 60)
            .crossfade(false)
            .build()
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
 * [scrollable] renders a single horizontal pill strip for narrow portrait phones.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RatingsRow(
    score: Score?,
    tmdbRating: Double?,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    scrollable: Boolean = false,
    limit: Int = Int.MAX_VALUE,
) {
    val all = ratingsToShow(score, tmdbRating)
    val shown = (if (compact) all.filter { it.first in compactSources } else all).take(limit)
    if (shown.isEmpty()) return
    if (scrollable) {
        Row(
            modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            shown.forEach { (source, pct) -> RatingBadge(source, pct) }
        }
    } else {
        FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            shown.forEach { (source, pct) -> RatingEntry(source, pct) }
        }
    }
}

private val compactSources = setOf(RatingSource.Imdb, RatingSource.Tomatoes)

@Composable
private fun RatingBadge(source: RatingSource, pct: Int) {
    Row(
        Modifier
            .background(Palette.surface, RoundedCornerShape(8.dp))
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RatingLogo(source, pct, compact = true)
        Spacer(Modifier.width(6.dp))
        Text(source.text(pct), color = Palette.text, fontSize = Type.small, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun RatingEntry(source: RatingSource, pct: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        RatingLogo(source, pct, compact = false)
        Spacer(Modifier.width(7.dp))
        Text(source.text(pct), color = Palette.text, fontSize = Type.body, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
    }
}

/** The source's logo at a common height; sources without a logo file get a small lettered chip. */
@Composable
private fun RatingLogo(source: RatingSource, pct: Int, compact: Boolean) {
    val h = if (compact) 16.dp else 20.dp
    when (source) {
        RatingSource.Imdb -> AssetSvg("logos/imdb.svg", Modifier.height(if (compact) 14.dp else 17.dp).width(if (compact) 28.dp else 34.dp), "IMDb")
        RatingSource.Tmdb -> AssetSvg("logos/tmdb.svg", Modifier.height(h).width(if (compact) 24.dp else 29.dp), "TMDB")
        RatingSource.Trakt -> AssetSvg("logos/trakt.svg", Modifier.size(h), "Trakt")
        RatingSource.Letterboxd -> AssetSvg("logos/letterboxd.svg", Modifier.height(if (compact) 14.dp else 17.dp).width(if (compact) 30.dp else 36.dp), "Letterboxd")
        RatingSource.Tomatoes ->
            AssetSvg(if (pct >= 60) "logos/tomato-fresh.svg" else "logos/tomato-rotten.svg", Modifier.size(h), "Rotten Tomatoes critics")
        RatingSource.Popcorn ->
            if (pct >= 60) AssetSvg("logos/popcorn-full.svg", Modifier.height(h).width(if (compact) 13.dp else 16.dp), "Rotten Tomatoes audience")
            else PopcornMark(full = false)
        RatingSource.Metacritic -> AssetSvg("logos/metacritic.svg", Modifier.size(h), "Metacritic")
        RatingSource.MetacriticUser -> NameChip("MC")
        RatingSource.RogerEbert -> NameChip("Ebert")
        RatingSource.MyAnimeList -> NameChip("MAL")
    }
}

@Composable
private fun NameChip(name: String) {
    Text(
        name,
        Modifier
            .border(BorderStroke(1.dp, Palette.dim), RoundedCornerShape(4.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
        color = Palette.dim, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
    )
}

/** The year, length and genres line, with the age certificate in an outlined box as on streaming apps. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MetaLine(parts: List<String>, certificate: String?) {
    if (parts.isEmpty() && certificate == null) return
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (parts.isNotEmpty()) {
            Text(
                parts.joinToString("  ·  "),
                Modifier.align(Alignment.CenterVertically),
                color = Palette.dim, fontSize = Type.body,
            )
        }
        if (certificate != null) {
            Text(
                certificate,
                Modifier
                    .align(Alignment.CenterVertically)
                    .border(BorderStroke(1.dp, Palette.dim), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 1.dp),
                color = Palette.dim, fontSize = Type.label, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false,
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

/** The details page leads with two ratings and reveals the remaining sources on request. */
@Composable
internal fun DetailRatings(score: Score?, tmdbRating: Double?, scrollable: Boolean) {
    var expanded by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        RatingsRow(score, tmdbRating, scrollable = scrollable, limit = if (expanded) Int.MAX_VALUE else 2)
        if (ratingsToShow(score, tmdbRating).size > 2) {
            PillButton(if (expanded) "Fewer ratings" else "More ratings", { expanded = !expanded }, key = "details:ratings", compact = true)
        }
    }
}
