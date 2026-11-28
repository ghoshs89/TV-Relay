package dev.relay.tv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.relay.tv.RelayApp
import dev.relay.tv.companion.CompanionDialog
import dev.relay.tv.companion.CompanionScope
import dev.relay.tv.companion.QrCode
import dev.relay.tv.data.KeyText
import dev.relay.tv.data.Trakt
import kotlinx.coroutines.delay

/** What the Trakt row in Settings says. */
fun traktStatus(): String {
    val app = RelayApp.instance
    val t = app.trakt
    t.version
    if (!t.configured) return "Not set up"
    val linked = app.store.profiles.filter { !it.kids }.mapNotNull { p -> t.link(p.id)?.let { p.name to it.username } }
    return if (linked.isEmpty()) "Set up · no profile signed in" else linked.joinToString(", ") { (n, u) -> "$n: @$u" }
}

/**
 * Settings → Library & guide → Trakt. Set up the Trakt app once (its ID and secret, from the phone or
 * typed), then sign each grown-up profile in with a code. A sign-in made on one screen reaches the
 * others through sync. Kids profiles never use Trakt.
 */
@Composable
fun TraktDialog(onDismiss: () -> Unit) {
    val app = RelayApp.instance
    val t = app.trakt
    t.version
    app.store.version.intValue
    val s = app.store.settings
    var phone by remember { mutableStateOf(false) }
    var typing by remember { mutableIntStateOf(0) }
    var typedId by remember { mutableStateOf("") }
    var connecting by remember { mutableStateOf<String?>(null) }
    var disconnecting by remember { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }
    InitialFocus(first)
    TvDialog(onDismiss, width = 720.dp) {
        Text("Trakt", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!t.configured) {
                Text(
                    "Trakt keeps what you watch, your watchlist and your lists, and apps such as Watcht show the same. " +
                        "Make a free Trakt app once: on developer.trakt.tv, My Apps → Create an app, any name, Development, " +
                        "redirect URI urn:ietf:wg:oauth:2.0:oob. Then give Relay its Client ID, and its Client Secret if Trakt shows one. " +
                        "They are shared with your other screens and never go into backups.",
                    fontSize = Type.small, color = Palette.dim,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PillButton("Send from my phone", { phone = true }, primary = true, focusRequester = first, key = "trakt:phone")
                    PillButton("Type it here", { typing = 1 }, key = "trakt:type")
                }
            } else {
                Text("Sign each profile in once; your other screens get the sign-in by sync.", fontSize = Type.small, color = Palette.dim)
                val grownUps = app.store.profiles.filter { !it.kids }
                grownUps.forEachIndexed { i, p ->
                    val link = t.link(p.id)
                    val status = when {
                        t.needsSignIn[p.id] == true -> "Needs signing in again"
                        link != null -> "Signed in as @${link.username}"
                        else -> "Not signed in"
                    }
                    ListRow(
                        p.name, { if (link != null && t.needsSignIn[p.id] != true) disconnecting = p.id else connecting = p.id },
                        key = "trakt:p:${p.id}", trailing = status, focusRequester = if (i == 0) first else null,
                    )
                }
                ListRow("Send what I watch to Trakt", { app.store.settings = s.copy(traktScrobble = !s.traktScrobble) }, key = "trakt:scrobble", trailing = if (s.traktScrobble) "On" else "Off")
                ListRow("My list also changes the Trakt watchlist", { app.store.settings = s.copy(traktWatchlist = !s.traktWatchlist) }, key = "trakt:wl", trailing = if (s.traktWatchlist) "On" else "Off")
                if (app.sync.enabled) {
                    ListRow("Sync now", { t.refresh(); app.lists.reload(); app.sync.runNow() }, key = "trakt:sync", trailing = "Gets sign-ins from your other screens")
                }
                ListRow("Change the Trakt app", { typing = 1 }, key = "trakt:change", trailing = "Signs every profile out")
            }
        }
        PillButton("Close", onDismiss, key = "trakt:close")
    }
    if (phone) {
        CompanionDialog(
            onDismiss = { phone = false },
            onSignedIn = {},
            title = "Send the Trakt app from your phone",
            subtitle = "Your phone must be on the same Wi-Fi. Open the page, paste the Client ID (and the Client Secret, if Trakt shows one) under Trakt, and press Save Trakt app.",
            onKeys = { phone = false },
            scope = CompanionScope.KEYS,
        )
    }
    if (typing == 1) {
        TextEditDialog("Trakt Client ID", "", { typing = 0 }, { v -> typedId = KeyText.traktKey(v); typing = 2 }, hint = "From developer.trakt.tv → My Apps")
    }
    if (typing == 2) {
        TextEditDialog("Trakt Client Secret", "", { typing = 0 }, { v ->
            val secret = KeyText.traktKey(v)
            if (typedId.isNotBlank() && typedId != secret) t.setApp(typedId, secret)
            typing = 0
        }, hint = "Leave empty if Trakt says the secret is not issued", password = true)
    }
    connecting?.let { pid -> TraktSignInDialog(pid) { connecting = null } }
    disconnecting?.let { pid ->
        val name = app.store.profiles.firstOrNull { it.id == pid }?.name.orEmpty()
        val f = remember { FocusRequester() }
        InitialFocus(f)
        TvDialog({ disconnecting = null }) {
            Text("Sign $name out of Trakt?", fontSize = Type.title, fontWeight = FontWeight.Bold, color = Palette.text)
            Text("On every screen. What is already on Trakt stays there.", fontSize = Type.small, color = Palette.dim)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PillButton("Sign out", { t.disconnect(pid); disconnecting = null }, primary = true, focusRequester = f, key = "trakt:out")
                PillButton("Cancel", { disconnecting = null }, key = "trakt:out:cancel")
            }
        }
    }
}

/**
 * Signs a profile in: shows trakt.tv/activate as a QR code with the 8-character code, and waits (asking
 * Trakt every few seconds) until it is approved on the phone or computer.
 */
@Composable
fun TraktSignInDialog(pid: String, onDone: () -> Unit) {
    val app = RelayApp.instance
    val t = app.trakt
    var code by remember { mutableStateOf<Trakt.DeviceCode?>(null) }
    var note by remember { mutableStateOf("Asking Trakt for a code…") }
    var left by remember { mutableIntStateOf(0) }
    LaunchedEffect(pid) {
        val s = app.store.settings
        val dc = t.client.deviceCode(s.traktClientId)
        if (dc == null) {
            note = "Trakt didn't give a code. Check the Trakt app's Client ID, and that this screen is online."
            return@LaunchedEffect
        }
        code = dc
        note = "Waiting for you to approve…"
        var interval = dc.interval
        val end = System.currentTimeMillis() + dc.expiresIn * 1000L
        while (System.currentTimeMillis() < end) {
            left = ((end - System.currentTimeMillis()) / 1000).toInt()
            delay(interval * 1000L)
            when (val r = t.client.pollToken(s.traktClientId, s.traktClientSecret, dc.deviceCode)) {
                Trakt.Poll.Pending -> Unit
                Trakt.Poll.SlowDown -> interval += 1
                is Trakt.Poll.Done -> {
                    val name = t.client.username(s.traktClientId, r.tokens.access).orEmpty()
                    t.saveSignIn(pid, r.tokens, name)
                    note = "Signed in as @$name. Your other screens get it with the next sync."
                    delay(1500)
                    onDone()
                    return@LaunchedEffect
                }
                Trakt.Poll.Denied -> { note = "Trakt says the sign-in was declined."; return@LaunchedEffect }
                Trakt.Poll.Expired, Trakt.Poll.Invalid -> { note = "The code ran out. Close this and try again."; return@LaunchedEffect }
                is Trakt.Poll.Failed -> if (r.code == 401 || r.code == 403) {
                    note = if (s.traktClientSecret.isBlank()) "Trakt wants the app's Client Secret for this sign-in. Add it under Change the Trakt app and try again."
                    else "Trakt refused the app's Client Secret. Change the Trakt app and try again."
                    return@LaunchedEffect
                }
            }
        }
        note = "The code ran out. Close this and try again."
    }
    val close = remember { FocusRequester() }
    InitialFocus(close)
    TvDialog(onDone, width = 640.dp) {
        Text("Sign in to Trakt", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        code?.let { dc ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                QrCode(dc.verificationUrl, 150.dp)
                Spacer(Modifier.width(20.dp))
                Column {
                    Text("Scan, or open ${dc.verificationUrl.removePrefix("https://")}, and enter:", fontSize = Type.small, color = Palette.dim)
                    Text(dc.userCode, fontSize = 36.sp, fontWeight = FontWeight.ExtraBold, color = Palette.accent, letterSpacing = 4.sp)
                    if (left > 0) Text("${left / 60}:${"%02d".format(left % 60)} left", fontSize = Type.small, color = Palette.dim)
                }
            }
        }
        Text(note, fontSize = Type.small, color = Palette.text, modifier = Modifier.fillMaxWidth())
        PillButton("Close", onDone, focusRequester = close, key = "trakt:signin:close")
    }
}
