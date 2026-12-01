package dev.relay.tv.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.decode.SvgDecoder
import coil.request.ImageRequest
import dev.relay.tv.data.MediaTraits
import dev.relay.tv.data.QualityBadges

/** One quality badge: its picture from assets/badges/ in a thin outline, or plain words if the file is missing. */
@Composable
fun QualityBadge(name: String, height: Dp = 18.dp) {
    var failed by remember(name) { mutableStateOf(false) }
    val outline = Modifier.border(BorderStroke(1.dp, Color.White.copy(alpha = 0.7f)), RoundedCornerShape(3.dp))
    if (failed) {
        Text(
            QualityBadges.text(name), outline.padding(horizontal = 5.dp, vertical = 1.dp),
            color = Palette.text, fontSize = Type.caption, fontWeight = FontWeight.Medium,
        )
        return
    }
    val ctx = LocalContext.current
    val request = remember(name) {
        ImageRequest.Builder(ctx).data("file:///android_asset/badges/$name.svg").decoderFactory(SvgDecoder.Factory()).crossfade(false).build()
    }
    AsyncImage(
        model = request, contentDescription = QualityBadges.text(name), contentScale = ContentScale.FillHeight,
        modifier = outline.height(height), onError = { failed = true },
    )
}

/** All badges a copy earns, wrapping onto a second line when the row is narrow. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QualityBadgeRow(traits: MediaTraits, modifier: Modifier = Modifier, height: Dp = 18.dp) {
    val names = remember(traits) { QualityBadges.of(traits) }
    if (names.isEmpty()) return
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        names.forEach { QualityBadge(it, height) }
    }
}
