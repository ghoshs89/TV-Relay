package dev.relay.tv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.relay.tv.RelayApp
import dev.relay.tv.data.AppLog
import dev.relay.tv.data.KidsAge
import dev.relay.tv.data.Profile

/**
 * Picks a child's year of birth: this year back to 17 years ago. The age is the year minus it and goes
 * up every 1 January. [current] 0 starts on the year a 6-year-old was born.
 */
@Composable
fun YearOfBirthDialog(name: String, current: Int, onDismiss: () -> Unit, onSave: (Int) -> Unit) {
    val now = KidsAge.currentYear()
    val choices = remember(now) { KidsAge.birthYearChoices(now) }
    var year by remember { mutableIntStateOf(current.takeIf { it in choices } ?: (now - 6)) }
    val first = remember { FocusRequester() }
    InitialFocus(first)
    TvDialog(onDismiss, width = 560.dp) {
        Text("Year of birth for $name", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        Text(
            "Films and series follow their age ratings. Unrated titles need a parent’s approval. Unfamiliar ratings need approval for that specific title. " +
                "Live TV shows the channels a parent allowed. The age goes up by one every 1 January.",
            fontSize = Type.small, color = Palette.dim,
        )
        Text(KidsAge.birthYearLabel(year, now), fontSize = Type.title, fontWeight = FontWeight.Bold, color = Palette.accent)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PillButton("Earlier year", { year = (year - 1).coerceAtLeast(choices.last()) }, key = "yob:minus", focusRequester = first)
            PillButton("Later year", { year = (year + 1).coerceAtMost(choices.first()) }, key = "yob:plus")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PillButton("Save", { onSave(year) }, primary = true, key = "yob:save")
            PillButton("Cancel", onDismiss, key = "yob:cancel")
        }
    }
}

/** Saves [p] with a year of birth, everywhere it is held. */
fun saveBirthYear(p: Profile, year: Int) {
    val app = RelayApp.instance
    val updated = p.copy(birthYear = year)
    app.store.profiles = app.store.profiles.map { if (it.id == p.id) updated else it }
    if (app.session.profile?.id == p.id) app.session.profile = updated
    AppLog.i("Access", "Year of birth set for a kids profile: age ${KidsAge.ageFromBirthYear(year)}")
}

/**
 * What a kids profile without a year of birth shows instead of Relay: nothing can be opened or played
 * until a parent sets it (behind the parent PIN when one is set).
 */
@Composable
fun KidsBlocker(p: Profile, onSwitchProfile: () -> Unit) {
    val gate = rememberParentGate()
    var asking by remember { mutableIntStateOf(0) }
    val first = remember { FocusRequester() }
    InitialFocus(first)
    Box(Modifier.fillMaxSize().padding(40.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 620.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Ask a parent to set ${p.name}'s year of birth", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text, textAlign = TextAlign.Center)
            Spacer(Modifier.height(10.dp))
            Text(
                "Kids profiles now show only what suits the child's age, worked out from the year of birth. " +
                    "Until it is set, nothing on this profile can be opened or played.",
                fontSize = Type.body, color = Palette.dim, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(20.dp))
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("Set year of birth", { gate.run("Parent PIN to set the year of birth") { asking = 1 } }, primary = true, key = "kb:set", focusRequester = first)
                PillButton("Switch profile", onSwitchProfile, key = "kb:switch")
            }
        }
    }
    if (asking == 1) {
        YearOfBirthDialog(p.name, p.birthYear, onDismiss = { asking = 0 }) { y ->
            saveBirthYear(p, y)
            asking = 0
        }
    }
}
