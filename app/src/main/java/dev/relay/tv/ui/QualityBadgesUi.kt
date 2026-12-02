package dev.relay.tv.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.relay.tv.data.MediaTraits
import dev.relay.tv.data.QualityBadges

@Composable
fun QualityBadge(name: String, height: Dp = 18.dp) {
    val shape = RoundedCornerShape(4.dp)
    Text(
        QualityBadges.text(name),
        Modifier.heightIn(min = height).background(Palette.surface2, shape)
            .border(BorderStroke(1.dp, Palette.dim.copy(alpha = 0.5f)), shape)
            .padding(horizontal = 5.dp, vertical = 2.dp),
        color = Palette.text, fontSize = Type.caption, fontWeight = FontWeight.Medium,
        maxLines = 1, softWrap = false,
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
