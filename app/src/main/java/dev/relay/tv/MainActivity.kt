package dev.relay.tv

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import dev.relay.tv.data.AddonClient
import dev.relay.tv.data.AddonInstallIntent
import dev.relay.tv.data.AppLog
import dev.relay.tv.tv.WatchNext
import dev.relay.tv.ui.ExitDialog
import dev.relay.tv.ui.FocusRestorer
import dev.relay.tv.ui.HomeScreen
import dev.relay.tv.ui.InitialFocus
import dev.relay.tv.ui.LocalFocusEnabled
import dev.relay.tv.ui.LocalFocusMemory
import dev.relay.tv.ui.LocalNav
import dev.relay.tv.ui.LoginScreen
import dev.relay.tv.ui.LongPressGuard
import dev.relay.tv.ui.MovieDetailScreen
import dev.relay.tv.ui.Nav
import dev.relay.tv.ui.Palette
import dev.relay.tv.ui.PersonDetailScreen
import dev.relay.tv.ui.PillButton
import dev.relay.tv.ui.ProfilesScreen
import dev.relay.tv.ui.RelayTheme
import dev.relay.tv.ui.ReminderCenter
import dev.relay.tv.ui.ReminderDialog
import dev.relay.tv.ui.Route
import dev.relay.tv.ui.SeriesDetailScreen
import dev.relay.tv.ui.SetupScreen
import dev.relay.tv.ui.SplashScreen
import dev.relay.tv.ui.TvDialog
import dev.relay.tv.ui.Type
import dev.relay.tv.ui.UiState
import dev.relay.tv.ui.relayTestTags
import dev.relay.tv.ui.rememberParentGate
import kotlinx.coroutines.launch

class RelayNavigationModel(private val saved: androidx.lifecycle.SavedStateHandle) : androidx.lifecycle.ViewModel() {
    private val app = RelayApp.instance
    val nav = Nav(if (app.store.account == null) Route.Login else Route.Profiles)
    private var pending = saved.get<Bundle>("browse")

    init {
        saved.setSavedStateProvider("browse") {
            val profile = app.session.profile
            val accountId = app.store.downloadAccountId()
            if (profile == null || accountId == null) Bundle() else app.ui.saveBrowseState().apply {
                putString("account", accountId)
                putString("profile", profile.id)
            }
        }
    }

    fun restoreBrowseState(profileId: String) {
        val state = pending ?: return
        pending = null
        val accountId = app.store.downloadAccountId() ?: return
        if (state.getString("account") == accountId && state.getString("profile") == profileId) {
            app.ui.restoreBrowseState(state)
            app.session.autoStartDone = true
            app.ui.activeFocus().scheduleRestore()
        }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            takeResumeLink(intent)
            takeAddonInstallLink(intent)
        }
        dev.relay.tv.data.FrameWatch.attach(window)
        val navigation = androidx.lifecycle.ViewModelProvider(this)[RelayNavigationModel::class.java]
        setContent {
            RelayTheme { AppRoot(navigation) }
        }
    }

    private val storageReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context, intent: Intent) {
            dev.relay.tv.data.DownloadCenter.driveChanged()
            dev.relay.tv.data.DownloadCenter.recover()
        }
    }

    override fun onStart() {
        super.onStart()
        val filter = android.content.IntentFilter().apply {
            addAction(Intent.ACTION_MEDIA_MOUNTED)
            addAction(Intent.ACTION_MEDIA_UNMOUNTED)
            addAction(Intent.ACTION_MEDIA_REMOVED)
            addDataScheme("file")
        }
        androidx.core.content.ContextCompat.registerReceiver(
            this, storageReceiver, filter, androidx.core.content.ContextCompat.RECEIVER_EXPORTED,
        )
        dev.relay.tv.data.DownloadCenter.foreground = true
        dev.relay.tv.data.DownloadCenter.recover()
    }

    override fun onStop() {
        dev.relay.tv.data.DownloadCenter.foreground = false
        unregisterReceiver(storageReceiver)
        super.onStop()
    }

    /** Drops what is left of a long press that already acted (see [LongPressGuard]). */
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (LongPressGuard.swallows(event.keyCode, event.action, event.repeatCount, event.isCanceled)) return true
        // Only directions, OK and Back count as the viewer moving on (volume, mute and media keys don't).
        if (event.action == android.view.KeyEvent.ACTION_DOWN && dev.relay.tv.ui.NavKeyFilter.movesNavigation(event.keyCode)) {
            dev.relay.tv.ui.NavigationInput.onKeyDown()
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeResumeLink(intent)
        takeAddonInstallLink(intent)
    }

    /** "Continue watching" on the TV home screen opens relay://resume links. */
    private fun takeResumeLink(intent: Intent?) {
        WatchNext.parse(intent?.data)?.let { RelayApp.instance.pendingResume = it }
    }

    /** Captures incoming stremio:// add-on install links in memory only (never SavedStateHandle, never logged). */
    private fun takeAddonInstallLink(intent: Intent?) {
        if (intent == null) return
        if ((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return
        val raw = intent.dataString ?: return
        dev.relay.tv.ui.parseSourceSetupLink(raw)?.let {
            RelayApp.instance.pendingSourcesSetup.value = it
            return
        }
        if (raw.startsWith("stremio://", ignoreCase = true)) {
            RelayApp.instance.pendingAddonInstall.value = raw
        }
    }
}

@Composable
fun AppRoot(navigation: RelayNavigationModel) {
    val nav = navigation.nav
    val app = RelayApp.instance
    val ui = app.ui
    var splash by rememberSaveable { mutableStateOf(true) }

    // Start loading the library during the splash, on a scope navigation can't cancel.
    LaunchedEffect(Unit) {
        if (app.store.account != null) app.appScope.launch { app.catalog.load() }
    }

    // TVs stay landscape; phones follow the user's rotation setting while browsing
    // (portrait when held upright, or landscape if rotated) and switch to landscape in PlayerActivity.
    val activity = LocalContext.current as? Activity
    val isTv = dev.relay.tv.ui.rememberIsTv()
    LaunchedEffect(isTv) {
        activity?.requestedOrientation =
            if (isTv) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else ActivityInfo.SCREEN_ORIENTATION_FULL_USER
    }

    // Coming back from the player: put focus back on the channel or poster that was selected.
    val owner = LocalContext.current as? ComponentActivity
    DisposableEffect(owner) {
        var first = true
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                if (first) first = false else if (nav.stack.lastOrNull() == Route.Home) {
                    val memory = app.ui.activeFocus()
                    memory.restoreDeparture()
                } else nav.memory(nav.stack.lastIndex, app.ui.focus).restoreDeparture()
            }
        }
        owner?.lifecycle?.addObserver(obs)
        onDispose { owner?.lifecycle?.removeObserver(obs) }
    }

    if (splash) {
        SplashScreen(onDone = { splash = false })
        return
    }

    BackHandler(enabled = nav.stack.size > 1) { nav.pop(ui.focus, ui.activeFocus()) }

    // Nothing underneath (Home, the profile picker, sign-in): Back would close the app, so ask first.
    // Back or a tap outside the question means stay; closing takes a deliberate choice.
    var confirmExit by remember { mutableStateOf(false) }
    BackHandler(enabled = nav.stack.size == 1 && (isTv || nav.stack.last() != Route.Home)) { confirmExit = true }

    CompositionLocalProvider(LocalNav provides nav) {
        // Phones draw edge to edge on Android 15: keep content clear of the status and gesture bars.
        // TVs report no insets, so nothing moves there.
        Box(Modifier.fillMaxSize().relayTestTags().background(Palette.bg).windowInsetsPadding(WindowInsets.safeDrawing)) {
            val top = nav.stack.lastIndex
            nav.stack.forEachIndexed { i, route ->
                // Home and the immediate parent route stay composed underneath detail pages so scroll and focus survive "back".
                if (i >= top - 1 || route == Route.Home) {
                    key(i) {
                        CompositionLocalProvider(
                            LocalFocusEnabled provides (i == top),
                            LocalFocusMemory provides nav.memory(i, ui.focus),
                        ) {
                            Box(Modifier.fillMaxSize().background(Palette.bg)) {
                                if (route != Route.Home) FocusRestorer()
                                when (route) {
                                    Route.Login -> LoginScreen(
                                        onDone = { nav.reset(Route.Profiles) },
                                        onCancel = if (nav.stack.size > 1) ({ nav.pop(ui.focus, ui.activeFocus()) }) else null,
                                    )
                                    Route.Profiles -> ProfilesScreen(
                                        onPick = pick@{ p ->
                                            val lock = app.session.profileSwitchLock(app.store)
                                            if (lock != null && lock.profileId != p.id && lock != nav.profileSwitchApproval) {
                                                return@pick
                                            }
                                            app.session.profile = p
                                            app.store.lastProfileId = p.id
                                            app.ui = UiState()
                                            navigation.restoreBrowseState(p.id)
                                            nav.reset(Route.Home)
                                        },
                                    )
                                    Route.Home -> HomeScreen()
                                    is Route.MovieDetail -> MovieDetailScreen(route.movie)
                                    is Route.SeriesDetail -> SeriesDetailScreen(route.series)
                                    is Route.PersonDetail -> PersonDetailScreen(route.person)
                                    Route.Setup -> SetupScreen(onDone = { nav.pop(ui.focus, ui.activeFocus()) })
                                }
                            }
                        }
                    }
                }
            }
            ReminderCenter.due?.let { ReminderDialog(it) }
            if (confirmExit) ExitDialog(onStay = { confirmExit = false }, onClose = { confirmExit = false; activity?.finish() })
            AddonInstallHost()
            dev.relay.tv.ui.SourceSetupLinkHost()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddonInstallHost() {
    val app = RelayApp.instance
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val pendingRaw by app.pendingAddonInstall.collectAsState()
    val gate = rememberParentGate()
    var approvedParsed by remember { mutableStateOf<AddonInstallIntent.Parsed?>(null) }
    var inspecting by remember { mutableStateOf(false) }
    var inspectError by remember { mutableStateOf<String?>(null) }
    var manifestOk by remember { mutableStateOf<AddonClient.ManifestCheck.Ok?>(null) }

    fun clearAll() {
        approvedParsed = null
        inspecting = false
        inspectError = null
        manifestOk = null
        app.pendingAddonInstall.value = null
    }

    LaunchedEffect(pendingRaw) {
        val raw = pendingRaw ?: run {
            approvedParsed = null
            inspecting = false
            inspectError = null
            manifestOk = null
            return@LaunchedEffect
        }
        val profile = app.session.profile
        if (profile?.kids == true || app.session.profileSwitchLock(app.store) != null) {
            Toast.makeText(ctx, "Add-on installation is not available on kids profiles", Toast.LENGTH_SHORT).show()
            clearAll()
            return@LaunchedEffect
        }
        if (app.store.account == null) {
            Toast.makeText(ctx, "Sign in first to install add-ons", Toast.LENGTH_SHORT).show()
            clearAll()
            return@LaunchedEffect
        }
        val parsed = AddonInstallIntent.parse(raw)
        if (parsed == null) {
            Toast.makeText(ctx, "Unsupported or unsafe add-on link", Toast.LENGTH_SHORT).show()
            clearAll()
            return@LaunchedEffect
        }
        val existing = app.store.settings.addonUrls
        if (parsed.baseUrl in existing) {
            Toast.makeText(ctx, "Add-on already installed (${parsed.host})", Toast.LENGTH_SHORT).show()
            clearAll()
            return@LaunchedEffect
        }
        if (existing.size >= AddonClient.MAX_ADDONS) {
            Toast.makeText(ctx, "Add-on limit reached (${AddonClient.MAX_ADDONS})", Toast.LENGTH_SHORT).show()
            clearAll()
            return@LaunchedEffect
        }
        gate.run("Parent PIN to install add-on") {
            approvedParsed = parsed
        }
    }

    val parsed = approvedParsed ?: return
    val first = remember { FocusRequester() }
    InitialFocus(first, parsed)

    TvDialog(onDismiss = { clearAll() }, width = 600.dp) {
        val ok = manifestOk
        when {
            ok != null -> {
                val m = ok.manifest
                Text("Install ${m.name}?", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
                val metaLine = buildString {
                    append(parsed.host)
                    if (m.version.isNotBlank()) append(" · v${m.version}")
                }
                Text(metaLine, fontSize = Type.small, color = Palette.dim)
                val caps = listOfNotNull(
                    if (m.streams) "Streams" else null,
                    if (m.subtitles) "Subtitles" else null,
                ).joinToString(" · ")
                if (caps.isNotBlank()) {
                    Text("Capabilities: $caps", fontSize = Type.small, color = Palette.accent)
                }
                if (m.description.isNotBlank()) {
                    Text(m.description, fontSize = Type.caption, color = Palette.dim, maxLines = 3)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("Install", {
                        val cur = app.store.settings.addonUrls
                        if (parsed.baseUrl !in cur && cur.size < AddonClient.MAX_ADDONS) {
                            app.store.settings = app.store.settings.copy(addonUrls = cur + parsed.baseUrl)
                        }
                        ok.meta?.let { app.store.setAddonMeta(it.id, it) }
                        AppLog.i("Sources", "Installed add-on from link · ${parsed.host}")
                        Toast.makeText(ctx, "Installed ${m.name}", Toast.LENGTH_SHORT).show()
                        clearAll()
                    }, key = "addon_intent:install", primary = true, focusRequester = first)
                    PillButton("Cancel", { clearAll() }, key = "addon_intent:cancel2")
                }
            }
            inspecting -> {
                Text("Checking add-on…", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
                Text("Inspecting ${parsed.host} manifest…", fontSize = Type.small, color = Palette.dim)
                PillButton("Cancel", { clearAll() }, key = "addon_intent:cancel_busy", focusRequester = first)
            }
            inspectError != null -> {
                Text("Couldn't inspect add-on", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
                Text(inspectError.orEmpty(), fontSize = Type.small, color = Palette.danger)
                PillButton("Close", { clearAll() }, key = "addon_intent:close_err", focusRequester = first)
            }
            else -> {
                Text("Install Stremio add-on?", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
                Text("Host: ${parsed.host}", fontSize = Type.body, color = Palette.text)
                if (parsed.isLan) {
                    Text(
                        "LAN / Local network address — only continue if you trust this device on your home network.",
                        fontSize = Type.small,
                        color = Palette.danger,
                        modifier = Modifier
                            .background(Palette.surface2, RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
                Text(
                    "Relay will inspect the add-on manifest before installing.",
                    fontSize = Type.small,
                    color = Palette.dim,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("Inspect add-on", {
                        inspecting = true
                        inspectError = null
                        scope.launch {
                            when (val res = app.addons.manifest(parsed.baseUrl)) {
                                is AddonClient.ManifestCheck.Ok -> manifestOk = res
                                is AddonClient.ManifestCheck.Rejected -> inspectError = res.reason
                            }
                            inspecting = false
                        }
                    }, key = "addon_intent:inspect", primary = true, focusRequester = first)
                    PillButton("Cancel", { clearAll() }, key = "addon_intent:cancel1")
                }
            }
        }
    }
}

