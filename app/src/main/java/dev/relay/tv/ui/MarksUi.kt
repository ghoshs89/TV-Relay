package dev.relay.tv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.relay.tv.data.Marks

/** The three Netflix-style answers, plus taking the answer back. [current] is 0, 3, 8 or 10. */
@Composable
fun ThumbDialog(title: String, current: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    InitialFocus(first)
    TvDialog(onDismiss, width = 520.dp) {
        Text("How was it?", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        Text(title.clip(80), fontSize = Type.small, color = Palette.dim)
        Spacer(Modifier.height(4.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((i, v) in listOf(Marks.NOT_FOR_ME, Marks.LIKE, Marks.LOVE).withIndex()) {
                PillButton(
                    Marks.label(v), { onPick(v); onDismiss() },
                    icon = when {
                        current == v -> Icons.Filled.Check
                        v == Marks.NOT_FOR_ME -> RelayIcons.ThumbDown
                        v == Marks.LOVE -> Icons.Filled.Favorite
                        else -> RelayIcons.ThumbUp
                    },
                    key = "thumb:$v", focusRequester = if (i == 1) first else null, primary = current == v, fill = true,
                )
            }
            if (current != 0) PillButton("Take my answer back", { onPick(0); onDismiss() }, icon = Icons.Filled.Close, key = "thumb:clear", fill = true)
            PillButton("Back", onDismiss, key = "thumb:back", fill = true)
        }
    }
}

/** What a long press on an episode offers. */
@Composable
fun EpisodeMenuDialog(
    title: String,
    watched: Boolean,
    thumb: Int,
    onWatched: () -> Unit,
    onSources: (() -> Unit)? = null,
    onRate: () -> Unit,
    onPlayOnTv: (() -> Unit)?,
    onDownload: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val first = remember { FocusRequester() }
    InitialFocus(first)
    TvDialog(onDismiss, width = 520.dp) {
        Text(title.clip(80), fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(
                if (watched) "Mark unwatched" else "Mark watched", { onWatched(); onDismiss() },
                icon = Icons.Filled.Check, key = "epmenu:watched", focusRequester = first, fill = true,
            )
            PillButton(if (thumb == 0) "Rate" else Marks.label(thumb), { onDismiss(); onRate() }, icon = RelayIcons.ThumbUp, key = "epmenu:rate", fill = true)
            if (onSources != null) PillButton("Choose source", { onDismiss(); onSources() }, key = "epmenu:sources", fill = true)
            if (onDownload != null) PillButton("Download", { onDismiss(); onDownload() }, icon = RelayIcons.Download, key = "epmenu:download", fill = true)
            if (onPlayOnTv != null) PillButton("Play on TV", { onDismiss(); onPlayOnTv() }, icon = RelayIcons.Tv, key = "epmenu:tv", fill = true)
            PillButton("Back", onDismiss, key = "epmenu:back", fill = true)
        }
    }
}
