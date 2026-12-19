package dev.relay.tv.ui

import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import dev.relay.tv.RelayApp
import dev.relay.tv.companion.CompanionScope
import dev.relay.tv.companion.CompanionServer
import dev.relay.tv.companion.PairHost
import dev.relay.tv.companion.QrCode
import dev.relay.tv.data.AddonClient
import dev.relay.tv.data.Jsons
import dev.relay.tv.data.SourceCredentials
import dev.relay.tv.sync.PairAgreement
import dev.relay.tv.sync.PairClient
import dev.relay.tv.sync.PairDiscovery
import dev.relay.tv.sync.PairGate
import dev.relay.tv.sync.PairSession
import dev.relay.tv.sync.WaitingScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

private const val SOURCE_SERVICE = "_relay-source._tcp."
private const val SOURCE_PREFIX = "Relay source setup "
private const val SOURCE_WINDOW_MS = 300_000L

internal fun parseSourceSetupLink(raw: String): WaitingScreen? {
    val uri = Uri.parse(raw)
    if (uri.scheme != "relay" || uri.host != "sources") return null
    val ip = uri.getQueryParameter("ip") ?: return null
    val parts = ip.split('.').map { it.toIntOrNull()?.takeIf { n -> n in 0..255 } ?: return null }
    if (parts.size != 4 || parts.joinToString(".") != ip) return null
    val (a, b) = parts
    if (a != 10 && !(a == 172 && b in 16..31) && !(a == 192 && b == 168)) return null
    val port = uri.getQueryParameter("port")?.toIntOrNull()?.takeIf { it in 1024..65535 } ?: return null
    return WaitingScreen("Relay TV", ip, port)
}

@Composable
internal fun SourceSetupLinkHost() {
    val app = RelayApp.instance
    val pending by app.pendingSourcesSetup.collectAsState()
    val target = pending ?: return
    val profile = app.session.profile ?: return
    val gate = rememberParentGate()
    var approved by remember(target, profile.id) { mutableStateOf(false) }
    LaunchedEffect(target, profile.id) {
        if (profile.kids || app.session.profileSwitchLock(app.store) != null) {
            app.pendingSourcesSetup.value = null
        } else {
            gate.run("Parent PIN to send source settings") { approved = true }
        }
    }
    if (approved && !profile.kids) SendSourcesDialog(target) { app.pendingSourcesSetup.value = null }
}

@Composable
internal fun ReceiveSourcesDialog(onDismiss: () -> Unit) {
    val app = RelayApp.instance
    val profileId = app.session.profileId
    val account = app.store.account
    val deadline = remember { SystemClock.elapsedRealtime() + SOURCE_WINDOW_MS }
    val gate = remember { PairGate(clock = SystemClock::elapsedRealtime) }
    var link by remember { mutableStateOf<String?>(null) }
    var code by remember { mutableStateOf<String?>(null) }
    var offer by remember { mutableStateOf<SourceCredentials?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val active = remember { AtomicBoolean(true) }
    val accepted = remember { AtomicBoolean(false) }

    DisposableEffect(Unit) {
        val main = Handler(Looper.getMainLooper())
        val server = CompanionServer(scope = CompanionScope.SOURCES, pair = object : PairHost {
            override fun hello(theirPublic: String): String? = synchronized(gate) {
                if (!active.get() || accepted.get() || SystemClock.elapsedRealtime() >= deadline ||
                    theirPublic.length > 512
                ) return@synchronized null
                val reply = gate.hello(theirPublic) ?: return@synchronized null
                main.post { if (active.get()) code = reply.code }
                reply.replyPublicKey
            }

            override fun bundle(sealed: ByteArray): Boolean = synchronized(gate) {
                if (!active.get() || accepted.get() || SystemClock.elapsedRealtime() >= deadline ||
                    sealed.size > 100_000
                ) return@synchronized false
                val plain = gate.openPayload(sealed) ?: return@synchronized false
                try {
                    val payload = Jsons.json.decodeFromString(SourceCredentials.serializer(), plain.decodeToString()).checked()
                    if (payload.isEmpty()) return@synchronized false
                    accepted.set(true)
                    main.post { if (active.get()) offer = payload }
                    true
                } catch (_: Exception) {
                    false
                } finally {
                    plain.fill(0)
                }
            }
        })
        val url = runCatching { server.start() }.getOrNull()
        val port = server.port
        val host = url?.let { Uri.parse(it).host }
        if (port != null && host != null) link = "relay://sources?ip=$host&port=$port"
        else message = "Connect this TV and your phone to the same network and reopen setup."
        val stop = if (port != null) PairDiscovery.advertiseAs(
            app, SOURCE_SERVICE, SOURCE_PREFIX + app.sync.screenName(), port,
            emptyMap(), "Sources", "Waiting for phone setup",
        ) else ({})
        onDispose {
            active.set(false)
            gate.reset()
            stop()
            server.stop()
        }
    }
    LaunchedEffect(Unit) {
        delay(SOURCE_WINDOW_MS)
        active.set(false)
        onDismiss()
    }

    TvDialog(onDismiss, width = 640.dp) {
        Text("Set up sources with a phone", fontSize = Type.title, color = Palette.text)
        val payload = offer
        if (payload == null) {
            Text("Scan with your phone camera, or open this same setting in Relay on your phone and select this TV.", color = Palette.dim)
            link?.let {
                QrCode(it, 150.dp)
                val endpoint = parseSourceSetupLink(it)
                if (endpoint != null) Text("Manual address ${endpoint.host}:${endpoint.port}", color = Palette.dim)
            }
            code?.let { Text("Compare this code on your phone\n$it", fontSize = Type.title, color = Palette.accent) }
        } else {
            val items = listOfNotNull(
                "TMDB".takeIf { payload.tmdb != null },
                "MDBList".takeIf { payload.ratings != null },
                "TorBox".takeIf { payload.torbox != null },
                payload.addons?.let { "${it.size} add-on link(s)" },
            )
            Text("Ready to apply ${items.joinToString(", ")}", color = Palette.text)
            Text("Selected keys replace their current values. Add-on links are added to this TV.", color = Palette.dim)
            PillButton("Apply to this TV", {
                if (!active.get() || SystemClock.elapsedRealtime() >= deadline ||
                    app.session.profileId != profileId || app.store.account != account ||
                    app.session.profile?.kids != false || app.session.profileSwitchLock(app.store) != null
                ) {
                    onDismiss()
                } else {
                    try {
                        app.store.settings = payload.applyTo(app.store.settings, replaceAddons = false)
                        onDismiss()
                    } catch (e: IllegalArgumentException) {
                        message = e.message
                    }
                }
            }, primary = true)
        }
        message?.let { Text(it, color = Palette.danger) }
        PillButton("Cancel", onDismiss)
    }
}

@Composable
internal fun SendSourcesDialog(initial: WaitingScreen? = null, onDismiss: () -> Unit) {
    val app = RelayApp.instance
    val scope = rememberCoroutineScope()
    var manualAddress by remember { mutableStateOf("") }
    var devices by remember { mutableStateOf(emptyList<WaitingScreen>()) }
    var target by remember(initial) { mutableStateOf(initial) }
    var agreement by remember { mutableStateOf<PairAgreement?>(null) }
    var checkedCode by remember { mutableStateOf(false) }
    var tmdb by remember { mutableStateOf("") }
    var ratings by remember { mutableStateOf("") }
    var torbox by remember { mutableStateOf("") }
    var addons by remember { mutableStateOf("") }
    var verified by remember { mutableStateOf<SourceCredentials?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var sent by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        val stop = PairDiscovery.discoverAs(app, SOURCE_SERVICE, SOURCE_PREFIX, "Sources") {
            devices = it.map { device -> WaitingScreen(device.name, device.host, device.port) }
        }
        onDispose { stop() }
    }

    LaunchedEffect(target) {
        val device = target ?: return@LaunchedEffect
        busy = true
        try {
            val session = PairSession.create()
            val peer = withContext(Dispatchers.IO) { PairClient.hello(app.http, device, session.publicText) }
            agreement = session.agree(peer) ?: error("The TV sent an invalid pairing response.")
            note = null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            note = "Couldn’t reach the TV. Reopen source setup on both devices."
            target = null
        } finally {
            busy = false
        }
    }
    LaunchedEffect(agreement) {
        if (agreement != null) {
            delay(SOURCE_WINDOW_MS)
            onDismiss()
        }
    }

    TvDialog(onDismiss, width = 640.dp) {
        Text("Send source settings to your TV", fontSize = Type.title, color = Palette.text)
        val paired = agreement
        val device = target
        when {
            sent -> Text("Sent. Select Apply to this TV on the receiving screen.", color = Palette.accent)
            device == null -> {
                Text("Open Set up sources with a phone on your TV.", color = Palette.dim)
                if (devices.isEmpty()) Text("Looking for TVs on this network…", color = Palette.dim)
                devices.forEach { found -> ListRow(found.name, { target = found }) }
                TvTextField(manualAddress, { manualAddress = it.take(32) }, "TV address (IP:port)")
                PillButton("Connect by address", {
                    val raw = manualAddress.trim()
                    val endpoint = if (raw.count { it == ':' } == 1) parseSourceSetupLink(
                        "relay://sources?ip=${Uri.encode(raw.substringBefore(':'))}&port=${Uri.encode(raw.substringAfter(':'))}",
                    ) else null
                    if (endpoint == null) note = "Enter the address shown on the TV."
                    else target = endpoint
                })
            }
            paired == null -> Text("Connecting to ${device.name}…", color = Palette.dim)
            !checkedCode -> {
                Text("Check that the TV shows the same six digits.", color = Palette.text)
                Text(paired.code, fontSize = Type.title, color = Palette.accent)
                PillButton("Codes match", { checkedCode = true }, primary = true)
            }
            else -> {
                Text("Fill in only the settings you want to send. Add one manifest link per line.", color = Palette.dim)
                val settings = app.store.settings
                if (verified == null && !busy) {
                    TvTextField(tmdb, { tmdb = it.take(4096) }, "TMDB key", password = true)
                    if (settings.tmdbKey.isNotBlank()) ListRow("Use saved TMDB key", { tmdb = settings.tmdbKey })
                    TvTextField(ratings, { ratings = it.take(4096) }, "MDBList key", password = true)
                    if (settings.ratingsKey.isNotBlank()) ListRow("Use saved MDBList key", { ratings = settings.ratingsKey })
                    TvTextField(torbox, { torbox = it.take(4096) }, "TorBox key", password = true)
                    if (settings.torboxKey.isNotBlank()) ListRow("Use saved TorBox key", { torbox = settings.torboxKey })
                    TvTextField(addons, { addons = it.take(82_000) }, "Add-on manifest links", password = true, singleLine = false)
                    if (settings.addonUrls.isNotEmpty()) ListRow("Use saved add-ons", { addons = settings.addonUrls.joinToString("\n") })
                    PillButton("Test connections", {
                        val urls = addons.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
                        val candidate = runCatching {
                            SourceCredentials(
                                tmdb.takeIf(String::isNotBlank), ratings.takeIf(String::isNotBlank),
                                torbox.takeIf(String::isNotBlank), urls.takeIf { it.isNotEmpty() },
                            ).checked()
                        }.getOrNull()
                        if (candidate == null || candidate.isEmpty()) {
                            note = "Enter at least one valid key or manifest link."
                        } else {
                            busy = true
                            note = null
                            scope.launch {
                                try {
                                    val problems = mutableListOf<String>()
                                    val names = mutableListOf<String>()
                                    if (candidate.tmdb != null && !app.tmdb.validate(candidate.tmdb)) problems += "TMDB"
                                    if (candidate.ratings != null && !app.ratings.validate(candidate.ratings)) problems += "MDBList"
                                    if (candidate.torbox != null && app.torbox.account(candidate.torbox) !is dev.relay.tv.data.TorBoxClient.Result.Ok) problems += "TorBox"
                                    candidate.addons.orEmpty().forEachIndexed { index, url ->
                                        val result = app.addons.manifest(url)
                                        if (result is AddonClient.ManifestCheck.Ok && !result.manifest.configurationRequired) {
                                            names += result.manifest.name.take(80)
                                        } else problems += "Add-on ${index + 1}"
                                    }
                                    if (problems.isEmpty()) {
                                        verified = candidate
                                        val duplicateCount = urls.size - candidate.addons.orEmpty().size
                                        note = ("Connections verified. " + names.joinToString(", ") +
                                            if (duplicateCount > 0) " ($duplicateCount duplicate link(s) skipped)" else "").trim()
                                    } else note = "Couldn’t verify ${problems.joinToString(", ")}. Check the settings and try again."
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    note = "Couldn’t test the connections."
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    }, primary = true)
                }
                if (busy) Text("Working…", color = Palette.dim)
                verified?.let { payload ->
                    PillButton("Send to TV", {
                        if (!busy) {
                            busy = true
                            scope.launch {
                                try {
                                    val raw = Jsons.json.encodeToString(SourceCredentials.serializer(), payload).toByteArray()
                                    val sealed = try { paired.seal(raw) } finally { raw.fill(0) }
                                    if (!SourceCredentials.fitsPairingRequest(sealed)) {
                                        note = "These settings exceed the TV’s 16 KB limit. Send smaller groups of add-ons."
                                        return@launch
                                    }
                                    withContext(Dispatchers.IO) { PairClient.send(app.http, device, sealed) }
                                    tmdb = ""; ratings = ""; torbox = ""; addons = ""
                                    verified = null
                                    note = null
                                    sent = true
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    note = "Couldn’t send. Reopen setup on both devices if the session expired."
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    }, primary = true)
                    PillButton("Edit settings", { if (!busy) { verified = null; note = null } })
                }
            }
        }
        note?.let { Text(it, color = Palette.dim) }
        PillButton(if (sent) "Done" else "Cancel", onDismiss)
    }
}
