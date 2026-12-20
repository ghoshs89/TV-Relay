package dev.relay.tv.ui

import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.focus.FocusRequester
import dev.relay.tv.RelayApp
import dev.relay.tv.companion.CompanionScope
import dev.relay.tv.companion.CompanionServer
import dev.relay.tv.companion.PairHost
import dev.relay.tv.data.smb.*
import dev.relay.tv.sync.*
import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicBoolean

private const val SERVICE = "_relay-smb._tcp."
private const val PREFIX = "Relay folder "

@Composable
internal fun ReceiveSmbDialog(onDismiss: () -> Unit, review: (SmbTarget) -> Unit) {
    val app = RelayApp.instance
    val account = remember { app.store.account }
    val profile = remember { app.session.profileId }
    val first = remember { FocusRequester() }
    var code by remember { mutableStateOf<String?>(null) }
    var address by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<SmbTarget?>(null) }
    val deadline = remember { SystemClock.elapsedRealtime() + PairGate.BUNDLE_WINDOW_MS }
    DisposableEffect(Unit) {
        val active = AtomicBoolean(true)
        val accepted = AtomicBoolean(false)
        val gate = PairGate(clock = SystemClock::elapsedRealtime)
        val main = Handler(Looper.getMainLooper())
        fun waiting() = active.get() && !accepted.get() && SystemClock.elapsedRealtime() < deadline
        val server = CompanionServer(scope = CompanionScope.SOURCES, pair = object : PairHost {
            override fun hello(theirPublic: String): String? = synchronized(gate) {
                if (!waiting() || theirPublic.length > 512) return@synchronized null
                val reply = gate.hello(theirPublic) ?: return@synchronized null
                main.post { if (active.get()) code = reply.code }
                reply.replyPublicKey
            }

            override fun bundle(sealed: ByteArray): Boolean {
                if (!waiting()) return false
                val offer = SmbPairing.open(gate, sealed) ?: return false
                if (!waiting() || !accepted.compareAndSet(false, true)) return false
                main.post { if (active.get()) pending = offer }
                return true
            }
        })
        val host = runCatching { server.start()?.let { Uri.parse(it).host } }.getOrNull()
        val port = server.port
        if (host != null && port != null) address = "$host:$port"
        val stop = if (port != null) PairDiscovery.advertiseAs(app, SERVICE, PREFIX + app.sync.screenName(),
            port, emptyMap(), "SMB", "Waiting for phone pairing") else ({})
        onDispose {
            active.set(false)
            gate.reset()
            stop()
            server.stop()
        }
    }
    LaunchedEffect(Unit) { delay(PairGate.BUNDLE_WINDOW_MS); onDismiss() }
    TvDialog(onDismiss) {
        InitialFocus(first, pending != null)
        Text("Set up with phone", color = Palette.text, fontSize = Type.heading)
        Text("On your phone, open Relay → Settings → Downloads → Set up a TV network folder. Select this TV and compare both codes.", color = Palette.dim)
        Text(address ?: "Connect to the same LAN and reopen setup.", color = Palette.text)
        code?.let { Text(it, color = Palette.accent, fontSize = Type.title) }
        val offer = pending
        if (offer != null) {
            Text("Only continue if you sent these details and the codes match. Nothing has been saved.", color = Palette.text)
            PillButton("Codes match · Review connection", {
                if (app.session.profileId == profile && app.session.profile?.kids == false &&
                    app.session.profileSwitchLock(app.store) == null && app.store.account == account &&
                    SystemClock.elapsedRealtime() < deadline) review(offer) else onDismiss()
            }, focusRequester = first)
        }
        PillButton("Cancel", onDismiss, focusRequester = first.takeIf { offer == null })
    }
}

@Composable
internal fun SendSmbDialog(onDismiss: () -> Unit) {
    val app = RelayApp.instance
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    var devices by remember { mutableStateOf(emptyList<WaitingScreen>()) }
    var manual by remember { mutableStateOf("") }
    var device by remember { mutableStateOf<WaitingScreen?>(null) }
    var agreement by remember { mutableStateOf<PairAgreement?>(null) }
    var confirmed by remember { mutableStateOf(false) }
    var form by remember { mutableStateOf(SmbDraft()) }
    var busy by remember { mutableStateOf(false) }
    var sent by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    DisposableEffect(Unit) {
        val stop = PairDiscovery.discoverAs(app, SERVICE, PREFIX, "SMB") { found ->
            devices = found.map { WaitingScreen(it.name, it.host, it.port) }
        }
        onDispose { stop() }
    }
    fun connect(selected: WaitingScreen) {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            try {
                val session = PairSession.create()
                val peer = withContext(Dispatchers.IO) {
                    require(selected.port in 1024..65535 && selected.host.matches(Regex("[0-9.]+")) &&
                        SmbClient.resolveLan(selected.host).hostAddress == selected.host)
                    PairClient.hello(app.http, selected, session.publicText)
                }
                agreement = requireNotNull(session.agree(peer))
                device = selected
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = "Couldn’t reach the TV. Reopen network folder setup on both devices."
            } finally { busy = false }
        }
    }
    LaunchedEffect(agreement) {
        if (agreement != null) { delay(PairGate.BUNDLE_WINDOW_MS); onDismiss() }
    }
    TvDialog(onDismiss) {
        val pair = agreement
        val tv = device
        InitialFocus(first, listOf(pair != null, confirmed, sent))
        Text("Send a network folder to your TV", color = Palette.text, fontSize = Type.heading)
        when {
            sent -> Text("Sent. Review, test and save the connection on your TV.", color = Palette.accent)
            pair == null || tv == null -> {
                Text("Choose Set up with phone under Download storage on the TV.", color = Palette.dim)
                devices.forEach { found -> PillButton(found.name, { connect(found) }) }
                TvTextField(manual, { manual = it.take(32) }, "TV address (IP:port)", focusRequester = first)
                PillButton("Connect by address", {
                    connect(WaitingScreen("TV", manual.substringBefore(':').trim(), manual.substringAfter(':', "").trim().toIntOrNull() ?: 0))
                })
            }
            !confirmed -> {
                Text("Verify the same code appears on your TV.", color = Palette.dim)
                Text(pair.code, color = Palette.accent, fontSize = Type.title)
                PillButton("Codes match", { confirmed = true }, focusRequester = first)
            }
            else -> {
                SmbFields(form) { if (!busy) { form = it; message = null } }
                PillButton("Send to TV", {
                    val target = form.target()
                    if (target == null) message = "Check the name, server, share, username and password."
                    else if (!busy && app.session.profile?.kids == false && app.session.profileSwitchLock(app.store) == null) {
                        busy = true
                        scope.launch {
                            try {
                                val sealed = withContext(Dispatchers.IO) { SmbPairing.seal(pair, target) }
                                if (sealed == null) {
                                    message = "These details exceed the TV’s 16 KB limit. Shorten the connection details."
                                    return@launch
                                }
                                withContext(Dispatchers.IO) { PairClient.send(app.http, tv, sealed) }
                                form = SmbDraft()
                                message = null
                                sent = true
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                message = "Couldn’t send. Check the LAN address and pairing code, then reopen setup."
                            } finally { busy = false }
                        }
                    }
                }, focusRequester = first, primary = true)
            }
        }
        if (busy) Text("Working…", color = Palette.dim)
        message?.let { Text(it, color = Palette.danger) }
        PillButton(if (sent) "Done" else "Cancel", onDismiss, focusRequester = first.takeIf { sent })
    }
}
