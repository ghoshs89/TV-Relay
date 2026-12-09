package dev.relay.tv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.relay.tv.RelayApp
import dev.relay.tv.data.AppLog
import dev.relay.tv.data.KidsAge
import dev.relay.tv.data.Profile

/**
 * Shown once, on a grown-up's Home, after updating from a version that had no years of birth: every kids
 * profile is locked until a parent sets the child's year of birth, and its Live TV is empty until a parent
 * allows channels. Each step is behind the parent PIN; **Later** leaves it to Settings and the lock screen.
 */
@Composable
fun KidsSetupPrompt() {
    val app = RelayApp.instance
    val store = app.store
    store.version.intValue
    var open by remember { mutableStateOf(store.kidsSetupDue()) }
    if (!open || app.session.profile?.kids == true) return
    val gate = rememberParentGate()
    var yearFor by remember { mutableStateOf<Profile?>(null) }
    var channelsFor by remember { mutableStateOf<Profile?>(null) }
    val kids = store.profiles.filter { it.kids }
    val close = {
        store.kidsSetupOffered()
        open = false
        AppLog.i("Access", "Kids set-up prompt closed")
    }
    val first = remember { FocusRequester() }
    InitialFocus(first)
    TvDialog(onDismiss = close, width = 640.dp) {
        Text("Set up kids profiles", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        Text(
            "Kids profiles now go by the child's year of birth: each child sees only the films and series suited to " +
                "their age. Titles without an age rating wait until you approve them, and Live TV shows only " +
                "channels you allow. Until the year of birth is set, a kids profile shows a lock.",
            fontSize = Type.small, color = Palette.dim,
        )
        kids.forEachIndexed { i, p ->
            Text(p.name, fontSize = Type.body, fontWeight = FontWeight.Bold, color = Palette.text)
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(
                    if (p.birthYear == 0) "Set year of birth" else KidsAge.birthYearLabel(p.birthYear),
                    { gate.run("Parent PIN to set the year of birth") { yearFor = p } },
                    key = "ksp:year:${p.id}",
                    focusRequester = if (i == 0) first else null,
                    primary = p.birthYear == 0,
                )
                PillButton(
                    if (p.kidsChannels.isEmpty()) "Choose Live TV channels" else "Live TV: ${p.kidsChannels.size / 2} allowed",
                    { gate.run("Parent PIN to choose channels") { channelsFor = p } },
                    key = "ksp:ch:${p.id}",
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val done = kids.all { it.birthYear != 0 }
            PillButton(if (done) "Done" else "Later", close, key = "ksp:close", primary = done)
        }
        Text("You can change all of this later in Settings → Profiles & parental controls.", fontSize = Type.small, color = Palette.dim)
    }
    yearFor?.let { p ->
        YearOfBirthDialog(p.name, p.birthYear, onDismiss = { yearFor = null }) { y ->
            saveBirthYear(p, y)
            yearFor = null
        }
    }
    channelsFor?.let { p -> KidsChannelsDialog(p.id, onDismiss = { channelsFor = null }) }
}
