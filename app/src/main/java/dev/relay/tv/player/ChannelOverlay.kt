package dev.relay.tv.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import dev.relay.tv.RelayApp
import dev.relay.tv.data.PlayItem
import dev.relay.tv.ui.Focusable
import dev.relay.tv.ui.InitialFocus
import dev.relay.tv.ui.LogoImage
import dev.relay.tv.ui.Palette
import dev.relay.tv.ui.PillButton
import dev.relay.tv.ui.initials
import dev.relay.tv.ui.Type

/** Channel list drawn over live video. OK picks a channel; Right reaches its ☆ (favourite); Back closes it. */
@Composable
fun ChannelOverlay(items: List<PlayItem>, current: Int, profileId: String, onPrevious: (() -> Unit)? = null, onClose: (() -> Unit)? = null, onPick: (Int) -> Unit) {
    val app = RelayApp.instance
    val ctx = androidx.compose.ui.platform.LocalContext.current
    app.store.version.intValue // favourites redraw when one is added or removed
    val favIds = remember(app.store.version.intValue) {
        app.store.favs(profileId).filter { it.kind == "live" }.map { it.id }.toHashSet()
    }
    val toggle: (PlayItem) -> Unit = { item ->
        item.streamId.toIntOrNull()?.let { id ->
            val ch = app.catalog.channelById[id]
            val added = dev.relay.tv.data.Favourites.toggleChannel(app.store, profileId, id, ch?.name ?: item.title, ch?.logo ?: item.image)
            android.widget.Toast.makeText(ctx, dev.relay.tv.data.Favourites.message(added), android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    val state = rememberLazyListState(initialFirstVisibleItemIndex = (current - 4).coerceAtLeast(0))
    val currentFocus = remember { FocusRequester() }
    InitialFocus(currentFocus)

    // Fetch "now playing" for the rows around the current channel.
    var loaded by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        val around = items.subList((current - 6).coerceAtLeast(0), (current + 10).coerceAtMost(items.size))
        around.forEach {
            it.streamId.toIntOrNull()?.let { id -> app.catalog.shortEpg(id) }
            loaded++
        }
    }
    loaded // read, so the rows pick up each programme title as it arrives

    val narrow = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 600
    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.horizontalGradient(0f to Color(0xEE000000), 0.45f to Color(0x99000000), 0.7f to Color.Transparent))
            // A tap on the picture beside the list closes it (phones and tablets).
            .then(
                if (onClose == null) Modifier
                else Modifier.pointerInput(Unit) { detectTapGestures { onClose() } },
            ),
    ) {
        // Fits a phone: most of the width, at most 440 dp, with a smaller margin.
        Column(
            Modifier.fillMaxWidth(if (narrow) 0.88f else 1f).widthIn(max = 440.dp).fillMaxHeight()
                .padding(start = if (narrow) 12.dp else 32.dp, top = if (narrow) 12.dp else 28.dp, bottom = 20.dp)
                .pointerInput(Unit) { detectTapGestures { } },
        ) {
            androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Channels", Modifier.weight(1f), color = Palette.text, fontSize = Type.title, fontWeight = FontWeight.Bold)
                if (onClose != null && narrow) PillButton("✕", onClose, compact = true)
            }
            Text(
                if (narrow) "Tap to watch  ·  hold for favourite" else "OK to watch  ·  Right then OK: favourite  ·  Back to close",
                color = Palette.dim, fontSize = Type.label,
            )
            if (onPrevious != null) {
                Spacer(Modifier.height(8.dp))
                PillButton("Previous channel", onPrevious, compact = true)
            }
            Spacer(Modifier.height(10.dp))
            LazyColumn(
                state = state,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                contentPadding = PaddingValues(vertical = 6.dp, horizontal = 4.dp),
            ) {
                itemsIndexed(items) { i, item ->
                    val playing = i == current
                    val fav = item.streamId.toIntOrNull()?.let { it in favIds } == true
                    androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
                    Focusable(
                        { onPick(i) },
                        Modifier.weight(1f).height(58.dp),
                        shape = RoundedCornerShape(8.dp),
                        scaleOnFocus = 1.02f,
                        focusRequester = if (playing) currentFocus else null,
                        onLongClick = { toggle(item) },
                    ) { f ->
                        Row(
                            Modifier
                                .fillMaxSize()
                                .background(if (f) Palette.surface2 else if (playing) Palette.surface else Color(0x66000000))
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(item.subtitle ?: "", Modifier.width(44.dp), color = Palette.dim, fontSize = Type.caption)
                            Box(
                                Modifier.size(width = 58.dp, height = 38.dp).background(Color(0xFFF2F5FA), RoundedCornerShape(6.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                LogoImage(item.image, Modifier.fillMaxSize().padding(3.dp)) {
                                    Text(initials(item.title), color = Color(0xFF5B6B85), fontSize = Type.label, fontWeight = FontWeight.Bold)
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    item.title, color = if (playing) Palette.accent else Palette.text, fontSize = Type.body,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    fontWeight = if (playing) FontWeight.SemiBold else FontWeight.Normal,
                                )
                                item.streamId.toIntOrNull()?.let { app.catalog.nowPlaying(it) }?.let {
                                    Text(it, color = Palette.dim, fontSize = Type.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    Focusable(
                        { toggle(item) },
                        Modifier.size(58.dp),
                        shape = RoundedCornerShape(8.dp),
                        scaleOnFocus = 1.05f,
                    ) { f ->
                        Box(
                            Modifier.fillMaxSize().background(if (f) Palette.surface2 else Color(0x66000000)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(if (fav) "★" else "☆", color = if (fav) Palette.accent else Palette.dim, fontSize = Type.title)
                        }
                    }
                    }
                }
            }
        }
    }
}
