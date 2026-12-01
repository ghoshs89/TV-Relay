package dev.relay.tv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.relay.tv.RelayApp
import dev.relay.tv.companion.CompanionDialog
import dev.relay.tv.companion.QrCode
import dev.relay.tv.data.AddonClient
import dev.relay.tv.data.AppLog
import dev.relay.tv.data.TorBoxClient
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * TorBox and add-ons in Settings: sign in to TorBox with a code (TorBox's device sign-in: scan or open the address,
 * enter the code, and the TV receives the account's key), see the plan and the add-ons, send add-on addresses from
 * the phone page, or remove them. The key and add-on addresses are never shown.
 */
@Composable
fun TorBoxDialog(onDismiss: () -> Unit) {
    val app = RelayApp.instance
    val store = app.store
    store.version.intValue
    val s = store.settings
    var signingIn by remember { mutableStateOf(false) }
    var fromPhone by remember { mutableStateOf(false) }
    var plan by remember { mutableStateOf<String?>(null) }
    var probe by remember { mutableStateOf<List<String>?>(null) }
    var probing by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(s.torboxKey) {
        plan = null
        if (s.torboxKey.isNotBlank()) {
            plan = when (val r = app.torbox.account(s.torboxKey)) {
                is TorBoxClient.Result.Ok -> "${r.value.planName} plan"
                is TorBoxClient.Result.Err -> if (r.failure == TorBoxClient.Failure.BadKey) "The saved key no longer works" else "Couldn't reach TorBox"
            }
        }
    }
    if (signingIn) {
        TorBoxSignIn(onDone = { signingIn = false })
        return
    }
    if (fromPhone) {
        CompanionDialog(
            onDismiss = { fromPhone = false },
            onSignedIn = {},
            title = "TorBox and add-ons from your phone",
            subtitle = "Your phone must be on the same Wi-Fi. Open the page and use \"TorBox and add-ons\": paste your TorBox key or the " +
                "addresses of Stremio-style add-ons you use with TorBox (set up with your TorBox key on the add-on's own page). Each is checked before it is saved.",
            scope = dev.relay.tv.companion.CompanionScope.KEYS,
        )
        return
    }
    val first = remember { FocusRequester() }
    InitialFocus(first)
    TvDialog(onDismiss, width = 600.dp) {
        Text("TorBox and add-ons", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        Text(
            "Optional. With a TorBox account, films and series in your library can also play from better copies (4K, HDR, better " +
                "sound). Relay looks in your own TorBox downloads. TorBox itself can't search for new copies (and its own add-on was " +
                "switched off in May 2026), so to find copies you don't have yet, add a Stremio-style add-on that works with TorBox. " +
                "Without any of this, Relay plays your IPTV copies as always.",
            fontSize = Type.small, color = Palette.dim,
        )
        val status = when {
            s.torboxKey.isBlank() -> "Not signed in"
            plan == null -> "Signed in · checking…"
            else -> "Signed in · $plan"
        }
        Text("TorBox: $status", fontSize = Type.body, color = Palette.text)
        Text(
            "Add-ons: " + if (s.addonUrls.isEmpty()) {
                if (s.torboxKey.isBlank()) "none" else "none. Only your TorBox downloads are searched."
            } else s.addonUrls.joinToString(", ") { AddonClient.displayName("", it).removePrefix(" · ") },
            fontSize = Type.body, color = Palette.text,
        )
        probe?.forEach { Text(it, fontSize = Type.small, color = Palette.dim) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PillButton(if (s.torboxKey.isBlank()) "Sign in to TorBox" else "Sign in again", { signingIn = true }, key = "tb:signin", focusRequester = first, primary = s.torboxKey.isBlank())
            PillButton("From my phone", { fromPhone = true }, key = "tb:phone")
            if (s.torboxKey.isNotBlank() || s.addonUrls.isNotEmpty()) {
                PillButton(if (probing) "Testing…" else "Test sources", {
                    if (!probing) {
                        probing = true
                        scope.launch {
                            val lines = app.sourcesLookup.probe(s.torboxKey, s.addonUrls)
                            lines.forEach { AppLog.i("Sources", "Test: $it") }
                            probe = lines
                            probing = false
                        }
                    }
                }, key = "tb:test")
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (s.torboxKey.isNotBlank()) {
                PillButton("Remove TorBox", {
                    store.settings = store.settings.copy(torboxKey = "")
                    AppLog.i("Sources", "TorBox key removed")
                }, key = "tb:remove", danger = true)
            }
            if (s.addonUrls.isNotEmpty()) {
                PillButton("Remove add-ons", {
                    store.settings = store.settings.copy(addonUrls = emptyList())
                    AppLog.i("Sources", "Add-ons removed")
                }, key = "tb:rmaddons", danger = true)
            }
            PillButton("Close", onDismiss, key = "tb:close")
        }
    }
}

/** TorBox's device sign-in: a code and an address (and QR code) to approve on any phone or computer. */
@Composable
private fun TorBoxSignIn(onDone: () -> Unit) {
    val app = RelayApp.instance
    var start by remember { mutableStateOf<TorBoxClient.DeviceStart?>(null) }
    var message by remember { mutableStateOf("Asking TorBox for a code…") }
    LaunchedEffect(Unit) {
        val s = when (val r = app.torbox.deviceStart("Relay")) {
            is TorBoxClient.Result.Ok -> r.value
            is TorBoxClient.Result.Err -> {
                message = if (r.failure is TorBoxClient.Failure.RateLimited) "TorBox is busy. Try again in a minute." else "Couldn't reach TorBox. Check the connection and try again."
                return@LaunchedEffect
            }
        }
        start = s
        message = "Waiting for you to approve…"
        val until = System.currentTimeMillis() + s.expiresInSec * 1000L
        while (System.currentTimeMillis() < until) {
            delay(s.intervalSec * 1000L)
            when (val t = app.torbox.deviceToken(s.deviceCode)) {
                is TorBoxClient.Result.Ok -> {
                    val key = t.value ?: continue
                    val plan = (app.torbox.account(key) as? TorBoxClient.Result.Ok)?.value?.planName
                    app.store.settings = app.store.settings.copy(torboxKey = key)
                    AppLog.i("Sources", "Signed in to TorBox" + (plan?.let { " ($it plan)" } ?: ""))
                    message = "Signed in" + (plan?.let { " · $it plan" } ?: "")
                    delay(1200)
                    onDone()
                    return@LaunchedEffect
                }
                is TorBoxClient.Result.Err -> when (val f = t.failure) {
                    is TorBoxClient.Failure.RateLimited -> delay(f.retryAfterSec * 1000L)
                    // Expired or already used: TorBox won't accept this code any more.
                    is TorBoxClient.Failure.Refused -> {
                        start = null
                        message = f.detail
                        return@LaunchedEffect
                    }
                    else -> Unit
                }
            }
        }
        start = null
        message = "The code expired. Start again to get a new one."
    }
    val first = remember { FocusRequester() }
    InitialFocus(first)
    TvDialog(onDone, width = 620.dp) {
        Text("Sign in to TorBox", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        val st = start
        if (st != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                QrCode(st.verificationUrl, 180.dp)
                Spacer(Modifier.width(20.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Scan the code, or open", fontSize = Type.small, color = Palette.dim)
                    Text(st.friendlyUrl ?: "torbox.app/oauth/device", fontSize = Type.body, color = Palette.text)
                    Text("and enter", fontSize = Type.small, color = Palette.dim)
                    Text(st.code, fontSize = Type.title, fontWeight = FontWeight.Bold, color = Palette.accent)
                }
            }
        }
        Text(message, fontSize = Type.small, color = Palette.dim)
        PillButton("Cancel", onDone, key = "tb:cancel", focusRequester = first)
    }
}
