package dev.relay.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import dev.relay.tv.RelayApp
import dev.relay.tv.data.ContinueItem
import dev.relay.tv.data.TitleParts
import dev.relay.tv.data.TmdbImages

object ContinueCardLayout {
    fun widthDp(availableWidthDp: Float, tv: Boolean): Float =
        if (tv) ((availableWidthDp - (Sidebar.COLLAPSED.value + 20f) - 20f - 24f) / 3f).coerceIn(96f, 280f)
        else (availableWidthDp * 0.64f).coerceIn(180f, 260f)

    fun artHeightDp(cardWidthDp: Float): Float = cardWidthDp * 9f / 16f
}

@Composable
internal fun ContinueCard(
    item: ContinueItem,
    hero: HeroFocus.Title,
    tv: Boolean,
    focusKey: String,
    play: () -> Unit,
    options: () -> Unit,
    onFocused: () -> Unit,
    availableWidthDp: Float = if (tv) 960f else 411f,
) {
    val e = item.entry
    val r = hero.ref
    val app = RelayApp.instance
    val profileId = app.session.profileId
    var backdrop by remember(r, profileId) { mutableStateOf(r?.let { app.tmdb.cached(it.tv, it.tmdbId, it.name, it.year)?.backdrop }) }
    LaunchedEffect(r, profileId) {
        if (r != null && backdrop == null) backdrop = app.tmdb.cachedOrDisk(r.tv, r.tmdbId, r.name, r.year)?.backdrop
    }
    val cover = e.seriesId?.let { app.catalog.seriesById[it]?.cover }
    val still = e.image?.takeIf { e.kind == "episode" && it != cover }
    val image = still ?: backdrop ?: e.image ?: cover
    val isPortraitFallback = still == null && backdrop == null && image != null
    val badge = if (item.next != null && tv) "Next up" else if (item.next != null) "Next episode" else ContinueItem.remaining(e.duration, e.position)
    val episode = e.subtitle.takeIf { e.kind == "episode" }
    val title = TitleParts.parse(e.title).title
    val progressFraction = if (e.inProgress && e.duration > 0L) e.position.toFloat() / e.duration else 0f

    ContinueCardContent(
        title = title,
        episode = episode,
        badge = badge,
        image = image,
        inProgress = e.inProgress,
        progressFraction = progressFraction,
        tv = tv,
        focusKey = focusKey,
        availableWidthDp = availableWidthDp,
        play = play,
        options = options,
        onFocused = onFocused,
        portraitFallback = isPortraitFallback,
    )
}

@Composable
internal fun ContinueCardContent(
    title: String,
    episode: String?,
    badge: String?,
    image: String?,
    inProgress: Boolean,
    progressFraction: Float,
    tv: Boolean,
    focusKey: String,
    availableWidthDp: Float = if (tv) 960f else 411f,
    play: () -> Unit,
    options: () -> Unit,
    onFocused: () -> Unit,
    portraitFallback: Boolean = false,
) {
    val cardWidthDp = ContinueCardLayout.widthDp(availableWidthDp, tv)
    val density = LocalDensity.current
    val ctx = LocalContext.current
    val wPx = with(density) { cardWidthDp.dp.roundToPx() }.coerceAtLeast(1)
    val hPx = with(density) { ContinueCardLayout.artHeightDp(cardWidthDp).dp.roundToPx() }.coerceAtLeast(1)
    val sizedUrl = remember(image, wPx) { TmdbImages.poster(image, wPx) }
    val request = remember(sizedUrl, wPx, hPx, ctx) {
        sizedUrl?.let { ImageRequest.Builder(ctx).data(it).size(wPx, hPx).crossfade(false).build() }
    }
    val portraitRequest = remember(sizedUrl, hPx, portraitFallback, ctx) {
        if (!portraitFallback || sizedUrl == null) null
        else ImageRequest.Builder(ctx).data(sizedUrl).size((hPx * 2 / 3).coerceAtLeast(1), hPx).crossfade(false).build()
    }

    val visibility = rememberRowArtwork(tv)
    Focusable(
        play,
        Modifier.width(cardWidthDp.dp).then(visibility.modifier),
        key = focusKey,
        onLongClick = options,
        onFocused = onFocused,
        scaleOnFocus = 1.025f,
    ) { focused ->
        // Only the picture: the title sits on it over a dark fade, so the row takes no room for text and every card
        // is one height (the whole card takes focus; a taller card in a row counted as "below" the focused one).
        Box(Modifier.fillMaxWidth().background(Palette.surface2)) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .testTag("continue_card_art"),
            ) {
                if (visibility.visible && portraitFallback && request != null && portraitRequest != null) {
                    AsyncImage(
                        model = request,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize().graphicsLayer { alpha = 0.22f },
                        contentScale = ContentScale.Crop,
                    )
                    AsyncImage(
                        model = portraitRequest,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize().padding(vertical = 4.dp),
                        contentScale = ContentScale.Fit,
                    )
                } else if (visibility.visible && request != null) {
                    AsyncImage(
                        model = request,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                }
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to Palette.scrimStrong)),
                )
                if (badge != null) {
                    Text(
                        badge,
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(start = if (!tv) 52.dp else 9.dp, top = 9.dp, end = 9.dp)
                            .background(Color.Black.copy(alpha = 0.78f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                            .testTag("continue_card_badge"),
                        color = Color.White,
                        fontSize = Type.caption,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!tv) {
                    Box(
                        Modifier
                            .align(Alignment.TopStart)
                            .size(48.dp)
                            .testTag("continue_card_options")
                            .semantics { contentDescription = "Options for $title" }
                            .clickable(onClick = options),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "•••",
                            Modifier.background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(8.dp)).padding(5.dp),
                            color = Color.White,
                            fontSize = Type.body,
                        )
                    }
                }
                if (tv && focused) {
                    var show by remember { mutableStateOf(false) }
                    LaunchedEffect(Unit) { kotlinx.coroutines.delay(800); show = true; kotlinx.coroutines.delay(2400); show = false }
                    if (show) {
                        Text(
                            "Hold OK",
                            Modifier
                                .align(Alignment.TopStart)
                                .padding(9.dp)
                                .background(Color.Black.copy(alpha = 0.8f), RoundedCornerShape(6.dp))
                                .padding(4.dp),
                            color = Color.White,
                            fontSize = Type.label,
                        )
                    }
                }
                Column(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = if (inProgress) 12.dp else 9.dp)
                        .testTag("continue_card_text"),
                ) {
                    // TV: "S2 E10", the series, then the episode's name; a film is just its title. A phone's card is
                    // too short for three lines under its time-left badge (320 dp at large text), so there it is one
                    // line: "S2 E10 · The Rainmaker".
                    val number = episode?.substringBefore(" · ")?.takeIf { it.isNotBlank() }
                    val name = episode?.substringAfter(" · ", "")?.takeIf { it.isNotBlank() }
                    if (tv) {
                        if (number != null) Label(number, false)
                        Label(title, true)
                        if (name != null) Label(name, false)
                    } else {
                        Label(if (number != null) "$number · $title" else title, true)
                    }
                }
                if (inProgress) {
                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Palette.scrim)) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(progressFraction.coerceIn(0f, 1f)).background(Palette.accent))
                    }
                }
            }
        }
    }
}

@Composable
private fun Label(value: String, primary: Boolean) {
    Text(value, color = if (primary) Color.White else Palette.onImage,
        fontSize = if (primary) Type.bodyLarge else Type.caption, fontWeight = if (primary) FontWeight.Bold else FontWeight.Medium,
        maxLines = 1, overflow = TextOverflow.Ellipsis)
}
