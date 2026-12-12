package dev.relay.tv

import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import dev.relay.tv.ui.ExitDialog
import dev.relay.tv.ui.FocusRestorer
import dev.relay.tv.ui.HomeScreen
import dev.relay.tv.ui.LocalFocusEnabled
import dev.relay.tv.ui.LocalFocusMemory
import dev.relay.tv.ui.LocalNav
import dev.relay.tv.ui.LongPressGuard
import dev.relay.tv.ui.LoginScreen
import dev.relay.tv.ui.MovieDetailScreen
import dev.relay.tv.ui.Nav
import dev.relay.tv.ui.Palette
import dev.relay.tv.ui.PersonDetailScreen
import dev.relay.tv.ui.ProfilesScreen
import dev.relay.tv.ui.ReminderCenter
import dev.relay.tv.ui.ReminderDialog
import dev.relay.tv.ui.RelayTheme
import dev.relay.tv.ui.Route
import dev.relay.tv.ui.SeriesDetailScreen
import dev.relay.tv.ui.SetupScreen
import dev.relay.tv.tv.WatchNext
import dev.relay.tv.ui.SplashScreen
import dev.relay.tv.ui.UiState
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
            app.ui.activeFocus().restoreTick++
        }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) takeResumeLink(intent)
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
        if (LongPressGuard.swallows(event.keyCode, event.action, event.repeatCount)) return true
        if (event.action == android.view.KeyEvent.ACTION_DOWN) dev.relay.tv.ui.NavigationInput.onKeyDown()
        return super.dispatchKeyEvent(event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeResumeLink(intent)
    }

    /** "Continue watching" on the TV home screen opens relay://resume links. */
    private fun takeResumeLink(intent: Intent?) {
        WatchNext.parse(intent?.data)?.let { RelayApp.instance.pendingResume = it }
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
                    if (!memory.hasFocus) memory.restoreTick++
                } else nav.memory(nav.stack.lastIndex, app.ui.focus).restoreTick++
            }
        }
        owner?.lifecycle?.addObserver(obs)
        onDispose { owner?.lifecycle?.removeObserver(obs) }
    }

    if (splash) {
        SplashScreen(onDone = { splash = false })
        return
    }

    BackHandler(enabled = nav.stack.size > 1) { nav.pop(ui.focus) }

    // Nothing underneath (Home, the profile picker, sign-in): Back would close the app, so ask first.
    // Back or a tap outside the question means stay; closing takes a deliberate choice.
    var confirmExit by remember { mutableStateOf(false) }
    BackHandler(enabled = nav.stack.size == 1 && (isTv || nav.stack.last() != Route.Home)) { confirmExit = true }

    CompositionLocalProvider(LocalNav provides nav) {
        // Phones draw edge to edge on Android 15: keep content clear of the status and gesture bars.
        // TVs report no insets, so nothing moves there.
        Box(Modifier.fillMaxSize().background(Palette.bg).windowInsetsPadding(WindowInsets.safeDrawing)) {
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
                                        onCancel = if (nav.stack.size > 1) ({ nav.pop(ui.focus) }) else null,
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
                                    Route.Setup -> SetupScreen(onDone = { nav.pop(ui.focus) })
                                }
                            }
                        }
                    }
                }
            }
            ReminderCenter.due?.let { ReminderDialog(it) }
            if (confirmExit) ExitDialog(onStay = { confirmExit = false }, onClose = { confirmExit = false; activity?.finish() })
        }
    }
}
