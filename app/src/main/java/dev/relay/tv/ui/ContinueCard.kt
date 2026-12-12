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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import dev.relay.tv.RelayApp
import dev.relay.tv.data.ContinueItem
import dev.relay.tv.data.TitleParts

@Composable
internal fun ContinueCard(
    item: ContinueItem, hero: HeroFocus.Title, tv: Boolean, focusKey: String,
    play: () -> Unit, options: () -> Unit, onFocused: () -> Unit,
) {
    val e = item.entry
    val r = hero.ref
    val app = RelayApp.instance
    var backdrop by remember(r) { mutableStateOf(r?.let { app.tmdb.cached(it.tv, it.tmdbId, it.name, it.year)?.backdrop }) }
    LaunchedEffect(r) {
        if (r != null && backdrop == null) backdrop = app.tmdb.cachedOrDisk(r.tv, r.tmdbId, r.name, r.year)?.backdrop
    }
    val cover = e.seriesId?.let { app.catalog.seriesById[it]?.cover }
    val still = e.image?.takeIf { e.kind == "episode" && it != cover }
    val image = still ?: backdrop ?: e.image ?: cover
    val badge = if (item.next != null) "Next episode" else ContinueItem.remaining(e.duration, e.position)
    val episode = e.subtitle.takeIf { e.kind == "episode" }
    val title = TitleParts.parse(e.title).title
    val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    val width = if (tv) 260.dp else 246.dp
    Focusable(play, Modifier.width(width).height((width * 9 / 16) * fontScale.coerceAtLeast(1f)),
        key = focusKey, onLongClick = options, onFocused = onFocused, scaleOnFocus = 1.025f) { focused ->
        Box(Modifier.fillMaxSize().background(Palette.surface2)) {
            // Unknown provider artwork can be a portrait even when labelled as an episode still.
            if (image != null) {
                if (image != backdrop) {
                    AsyncImage(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = 0.16f)
                }
                AsyncImage(image, null, Modifier.fillMaxSize(), contentScale = if (image == backdrop && fontScale <= 1f) ContentScale.Crop else ContentScale.Fit)
            }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.25f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.95f))))
            if (badge != null) Text(badge, Modifier.align(Alignment.TopEnd).padding(9.dp)
                .background(Color.Black.copy(alpha = 0.78f), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
                color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            if (!tv) Box(Modifier.size(48.dp).semantics { contentDescription = "Options for $title" }.clickable(onClick = options), contentAlignment = Alignment.Center) {
                Text("•••", Modifier.background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(8.dp)).padding(5.dp), color = Color.White)
            }
            Column(Modifier.align(Alignment.BottomStart).padding(12.dp)) {
                if (episode != null) Label(episode.substringBefore(" · "), false)
                Label(title, true)
                episode?.substringAfter(" · ", "")?.takeIf { it.isNotBlank() }?.let { Label(it, false) }
            }
            if (e.inProgress) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color.DarkGray)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(e.position.toFloat() / e.duration).background(Palette.accent))
            }
            if (tv && focused) {
                var show by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) { kotlinx.coroutines.delay(800); show = true; kotlinx.coroutines.delay(2400); show = false }
                if (show) Text("Hold OK", Modifier.padding(9.dp).background(Color.Black.copy(alpha = 0.8f), RoundedCornerShape(6.dp)).padding(4.dp),
                    color = Color.White, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun Label(value: String, primary: Boolean) {
    Text(value, color = if (primary) Color.White else Color(0xffdedede),
        fontSize = if (primary) 17.sp else 13.sp, fontWeight = if (primary) FontWeight.Bold else FontWeight.Medium,
        maxLines = 1, overflow = TextOverflow.Ellipsis)
}
