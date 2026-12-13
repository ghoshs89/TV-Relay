package dev.relay.tv.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import dev.relay.tv.ui.Palette
import dev.relay.tv.ui.Type

/**
 * What shows while a film or episode is loading: its poster (or episode picture) filling the screen behind a dark
 * scrim, with the title and a spinner, until the first video frame. For a live channel, its logo small in the
 * middle on black. Drawn above the video and below the player's controls.
 */
@Composable
fun LoadingBackdrop(image: String?, title: String, subtitle: String?, live: Boolean) {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        if (!image.isNullOrBlank()) {
            if (live) {
                AsyncImage(model = image, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(180.dp))
            } else {
                val ctx = androidx.compose.ui.platform.LocalContext.current
                val req = androidx.compose.runtime.remember(image) { coil.request.ImageRequest.Builder(ctx).data(image).size(1280, 720).build() }
                AsyncImage(model = req, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(listOf(Color(0x99000000), Color(0xCC000000), Color(0xEE000000))),
                    ),
                )
            }
        }
        if (!live) {
            Column(Modifier.padding(48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = Palette.accent, modifier = Modifier.size(44.dp))
                Spacer(Modifier.height(20.dp))
                Text(title, color = Palette.text, fontSize = Type.title, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                if (!subtitle.isNullOrBlank()) {
                    Text(subtitle, color = Palette.dim, fontSize = Type.body, textAlign = TextAlign.Center)
                }
            }
        }
    }
}
