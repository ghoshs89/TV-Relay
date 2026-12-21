package dev.relay.tv.ui

import androidx.compose.runtime.derivedStateOf
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import kotlinx.coroutines.withContext
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.relay.tv.RelayApp
import dev.relay.tv.data.HomeLayout
import dev.relay.tv.data.Episode
import dev.relay.tv.data.WatchEntry
import dev.relay.tv.player.Playback
import dev.relay.tv.update.UpdateState
import dev.relay.tv.update.Updater
import kotlinx.coroutines.delay
import dev.relay.tv.data.AppLog
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import dev.relay.tv.tv.WatchNext
import dev.relay.tv.data.ContinueItem
import dev.relay.tv.data.MarkActions
import dev.relay.tv.data.ProviderNames
import dev.relay.tv.data.SourceParser
import dev.relay.tv.data.SourcesLookup
import dev.relay.tv.data.toSavedSource


@Composable
fun HomeScreen() {
    val app = RelayApp.instance
    val ui = app.ui
    val catalog = app.catalog
    val nav = LocalNav.current

    // In the app's scope: opening another screen mustn't cancel a load halfway.
    LaunchedEffect(Unit) { app.appScope.launch { catalog.load() } }
    LaunchedEffect(catalog.libraryVersion, app.store.settings.tmdbKey, app.store.settings.ratingsKey) {
        if (!catalog.isEmpty) app.enricher.enrichPriority()
    }
    LaunchedEffect(ui.tab) {
        val active = Dest.active(ui)
        AppLog.d("Nav", "Tab: ${active.label}")
        if (active == Dest.HOME) app.sync.refreshIfStale()
    }
    // Once, after updating from a version without years of birth: walk a parent through each kids profile.
    KidsSetupPrompt()

    // While Relay is in front, refresh the library once it's 6 hours old (the external guide
    // looks after its own 12 hours). Nothing runs while the player is open on top.
    val activity = LocalContext.current as? androidx.activity.ComponentActivity
    LaunchedEffect(Unit) {
        var minutes = 0
        while (true) {
            delay(60_000)
            catalog.tickMinute()
            if (++minutes % 30 != 0) continue
            val inFront = activity?.lifecycle?.currentState?.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) ?: true
            if (!inFront || catalog.loading) continue
            if (catalog.libraryDue()) {
                AppLog.i("Catalog", "Library is over 6 hours old; refreshing")
                app.appScope.launch { catalog.load() }
            } else {
                catalog.refreshGuideIfNeeded(force = false)
            }
        }
    }

    // A restore can remove or change the current profile: pick up the change, or go back to the picker.

    // "Continue watching" on the TV home screen: resume that title if it belongs to this profile.
    val resumeCtx = LocalContext.current
    val watchNextScope = rememberCoroutineScope()
    var watchNextRecovery by remember { mutableStateOf<Playback.ResumeResult.Failed?>(null) }
    var watchNextSourceEntry by remember { mutableStateOf<WatchEntry?>(null) }
    LaunchedEffect(app.pendingResume, app.session.profileId) {
        val (p, k) = app.pendingResume ?: return@LaunchedEffect
        app.pendingResume = null
        if (p != app.session.profileId) {
            AppLog.i("WatchNext", "Home screen link is for another profile; not resuming")
            return@LaunchedEffect
        }
        val e = app.store.entry(p, k) ?: return@LaunchedEffect
        AppLog.i("WatchNext", "Resuming from the home screen: ${e.title}")
        val res = Playback.resumeWithSavedSource(resumeCtx, e, waitForCatalog = true)
        if (res is Playback.ResumeResult.Failed) {
            watchNextRecovery = res
        }
    }
    watchNextRecovery?.let { fail ->
        val pos = if (fail.entry.inProgress) fail.entry.position else 0L
        ResumeSourceRecoveryDialog(
            title = fail.entry.title,
            reason = fail.reason,
            onTryAgain = {
                watchNextScope.launch {
                    val res = Playback.resumeWithSavedSource(resumeCtx, fail.entry, positionMs = pos)
                    if (res is Playback.ResumeResult.Failed) watchNextRecovery = res
                }
            },
            onChooseAnother = { watchNextSourceEntry = fail.entry },
            onPlayIptv = { playIptvForEntry(app, watchNextScope, resumeCtx, fail.entry, pos) },
            onDismiss = { watchNextRecovery = null },
        )
    }
    watchNextSourceEntry?.let { entry ->
        val pos = if (entry.inProgress) entry.position else 0L
        EntrySourcesSheet(app, resumeCtx, watchNextScope, entry, pos) { watchNextSourceEntry = null }
    }

    // Offer library setup once (not on kids profiles). Then honour the chosen start screen.
    LaunchedEffect(Unit) {
        val st = app.store.settings
        // Once per app start: Home is composed again after each detail page, and Back out of setup must stay out.
        if (!st.setupDone && app.session.profile?.kids != true) {
            if (app.session.setupOffered) return@LaunchedEffect
            app.session.setupOffered = true
            nav.push(Route.Setup)
        } else if (!app.session.autoStartDone) {
            when (st.startScreen) {
                "live" -> Dest.LIVE.open(app.ui)
                "guide" -> { app.ui.tab = Tabs.LIVE; app.ui.liveGrid = true }
            }
        }
    }
    LaunchedEffect(app.store.version.intValue) {
        val current = app.session.profile ?: return@LaunchedEffect
        val now = app.store.profiles.firstOrNull { it.id == current.id }
        if (now == null) {
            app.session.profile = null
            app.ui = UiState()
            nav.reset(Route.Profiles)
        } else if (now != current) {
            app.session.profile = now
        }
    }

    // New builds are polled in AppRoot (Home is unmounted under detail pages).
    if (Updater.dialogOpen) UpdateDialog()

    var crashPrompt by remember { mutableStateOf(false) }
    LaunchedEffect(app.session.profileId) {
        if (!crashPrompt && !app.session.crashChecked && app.telemetry.configured && app.session.profile?.kids != true) {
            app.session.crashChecked = true
            val crashAt = AppLog.lastCrash()
            if (crashAt != null && crashAt > app.telemetry.lastPromptedCrashAt) {
                crashPrompt = true
            }
        }
    }
    if (crashPrompt) CrashReportDialog(onDismiss = { crashPrompt = false })

    // Expiry warning: only within 7 days of the end date, only for 5 s after the app starts.
    var expiryNote by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        if (app.session.expiryChecked) return@LaunchedEffect
        val info = try {
            app.api.authenticate()
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (_: Exception) {
            null
        } ?: return@LaunchedEffect
        app.session.expiryChecked = true
        val exp = info.expires ?: return@LaunchedEffect
        val msLeft = exp * 1000 - System.currentTimeMillis()
        if (msLeft > 7 * 86_400_000L) return@LaunchedEffect
        val days = (msLeft / 86_400_000L).toInt()
        val date = SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(exp * 1000))
        expiryNote = when {
            msLeft <= 0 -> "Your IPTV subscription has expired ($date)"
            days == 0 -> "Your IPTV subscription expires today ($date)"
            else -> "Your IPTV subscription expires in $days day${if (days == 1) "" else "s"} ($date)"
        }
        AppLog.i("App", expiryNote ?: "")
        delay(5_000)
        expiryNote = null
    }

    // Optional: go straight to the last live channel when the app starts (unless opened from a TV Home resume card).
    val ctx = LocalContext.current
    var resumingDeepLink by remember { mutableStateOf(app.pendingResume != null) }
    LaunchedEffect(app.pendingResume) {
        if (app.pendingResume != null) resumingDeepLink = true
    }
    val startupInput = remember { NavigationInput.version }
    val startupTab = ui.tab
    LaunchedEffect(Unit) {
        if (app.session.autoStartDone) return@LaunchedEffect
        app.session.autoStartDone = true
        if (resumingDeepLink || app.pendingResume != null) return@LaunchedEffect
        if (!app.store.settings.startOnLastChannel) return@LaunchedEffect
        val last = app.store.history(app.session.profileId).firstOrNull { it.kind == "live" } ?: return@LaunchedEffect
        val id = last.streamId.toIntOrNull() ?: return@LaunchedEffect
        withTimeoutOrNull(30_000) { snapshotFlow { catalog.channels.isNotEmpty() }.first { it } }
        if (resumingDeepLink || app.pendingResume != null || NavigationInput.version != startupInput ||
            app.ui !== ui || ui.tab != startupTab || nav.stack.lastOrNull() != Route.Home) return@LaunchedEffect
        val ch = catalog.channelById[id] ?: return@LaunchedEffect
        // The same limits as browsing: a restricted profile can't reach a category this way that it can't open.
        val access = catalog.restrictions(app.session.restrict(app.store.settings))
        if (!access.allowsChannel(ch.id)) return@LaunchedEffect
        val list = catalog.channelsByCat[ch.categoryId].orEmpty().ifEmpty { listOf(ch) }
        AppLog.i("App", "Starting on last channel ${ch.name}")
        Playback.live(ctx, list, list.indexOfFirst { it.id == id }.coerceAtLeast(0))
    }

    // Back: an open panel or dialog closes first (their own handlers come later in composition). Then, on a
    // TV, Back from anywhere in a page goes to the sidebar on Home (switching to Home if needed), and Back
    // from the sidebar on Home asks Close Relay? (MainActivity): never more than two presses. On a phone,
    // Back goes to Home, then asks.
    val tv = rememberIsTv()
    val requesters = remember { Dest.entries.associateWith { FocusRequester() } }
    val profileRequester = remember { FocusRequester() }
    var sidebarFocused by remember { mutableStateOf(false) }
    val gate = rememberParentGate()
    val switchProfile: () -> Unit = {
        val leave = {
            val approval = app.session.profileSwitchLock(app.store)
            app.session.profile = null
            app.ui = UiState()
            nav.openProfilePicker(approval)
        }
        if (app.session.profileSwitchLock(app.store) != null) gate.run("Parent PIN to leave the kids profile", leave) else leave()
    }
    // A kids profile without a year of birth shows only the blocker until a parent sets it. The minute is read
    // inside derivedStateOf, so its tick re-runs only this check, not the whole of HomeScreen, and HomeScreen
    // recomposes only when the answer changes. Keyed on the profile, so a switch never keeps the old one.
    val currentProfile = app.session.profile
    val blockedKid by remember(currentProfile) {
        derivedStateOf {
            catalog.minute
            currentProfile?.takeIf { catalog.kidsGate() == dev.relay.tv.data.KidsAge.BLOCKED }
        }
    }
    val onTop = LocalFocusEnabled.current && blockedKid == null
    val activeDest = Dest.active(ui)
    androidx.activity.compose.BackHandler(enabled = onTop && (if (tv) !sidebarFocused || activeDest != Dest.HOME else activeDest != Dest.HOME)) {
        if (activeDest != Dest.HOME) Dest.HOME.open(ui)
        if (tv) runCatching { requesters.getValue(Dest.HOME).requestFocus() }
    }
    // Moves focus into the current page: its remembered item, else its first. Used at start-up (Relay opens
    // straight into Home's content with the sidebar collapsed) and after choosing a sidebar item. A page with
    // nothing to focus (an empty list) leaves focus on its sidebar item.
    var focusContentTick by remember { mutableIntStateOf(0) }
    if (tv && blockedKid == null) {
        // Start-up opens on the first thing on screen: a card remembered from before Relay was restarted may be
        // rows further down, where the list (whose position isn't kept) no longer shows it.
        var startUp by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            if (!ui.startFocusDone) {
                ui.startFocusDone = true
                startUp = true
                focusContentTick++
            }
        }
        DisposableEffect(requesters) {
            FocusRescue.sidebar = {
                runCatching { requesters.getValue(Dest.active(ui)).requestFocus() }.isSuccess
            }
            onDispose { FocusRescue.sidebar = null }
        }
        LaunchedEffect(focusContentTick) {
            if (focusContentTick == 0 || !onTop) return@LaunchedEffect
            val input = NavigationInput.version
            // A page can take a few seconds to fill (Live TV's lists are built off the screen thread), so this
            // waits for its controls, moving in as soon as one can take focus.
            val placed = withTimeoutOrNull(5_000) {
                snapshotFlow { ui.activeFocus().registrationVersion }.first {
                    androidx.compose.runtime.withFrameNanos { }
                    NavigationInput.version != input ||
                        (if (startUp) ui.activeFocus().focusFirstMatching { true } else ui.activeFocus().restoreOrFirst())
                }
            }
            startUp = false
            when {
                NavigationInput.version != input -> Unit
                placed == null -> {
                    dev.relay.tv.data.AppLog.d("Focus", "Tab ${ui.tab}: nothing to focus yet; focus stays on its sidebar item")
                    runCatching { requesters.getValue(Dest.active(ui)).requestFocus() }
                }
                else -> dev.relay.tv.data.AppLog.d("Focus", "Tab ${ui.tab}: focus moved into ${ui.activeFocus().describe()}")
            }
        }
        var lastTab by remember { mutableStateOf(ui.tab) }
        LaunchedEffect(ui.tab, onTop, blockedKid) {
            if (!onTop || blockedKid != null) return@LaunchedEffect
            if (ui.tab == lastTab) return@LaunchedEffect
            lastTab = ui.tab
            // A switch made from inside a page (a "See all" link, a shortcut) moves focus into the new page.
            // Back's switch to Home keeps focus on the sidebar, and the sidebar's own choice has its tick.
            if (sidebarFocused) return@LaunchedEffect
            focusContentTick++
        }
    }

    blockedKid?.let { kid ->
        KidsBlocker(kid, switchProfile)
        return
    }

    NavFrame(
        tv = tv,
        sidebar = {
            TvSidebar(requesters, profileRequester, { sidebarFocused = it }, switchProfile, onChoose = { d ->
                d.open(ui)
                focusContentTick++
            })
        },
        onProfile = switchProfile,
        fullBleed = ui.tab == Tabs.HOME,
    ) {
        Column(Modifier.fillMaxSize()) {
          Box(Modifier.weight(1f).fillMaxWidth()) {
            val tabMemory = ui.tabFocus(ui.tab)
            CompositionLocalProvider(LocalFocusMemory provides tabMemory) {
                DisposableEffect(tabMemory, activeDest, tv) {
                    if (tv && ui.tab == Tabs.HOME) tabMemory.onRestoreMissing = {
                        runCatching { requesters.getValue(activeDest).requestFocus() }
                    }
                    onDispose { tabMemory.onRestoreMissing = null }
                }
                key(ui.tab) { FocusRestorer() }
                when (ui.tab) {
                    Tabs.HOME -> HomeTab()
                    Tabs.LIVE -> Padded { LiveTab() }
                    Tabs.MOVIES -> Padded { MoviesTab() }
                    Tabs.SERIES -> Padded { SeriesTab() }
                    Tabs.SEARCH -> Padded { SearchTab() }
                    Tabs.MY_LIST -> Padded { MyListTab() }
                    Tabs.DOWNLOADS -> Padded { DownloadsTab() }
                    else -> Padded { SettingsTab() }
                }
            }
            if (catalog.isEmpty && catalog.loading && ui.tab != Tabs.SETTINGS) {
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = Palette.accent)
                    Spacer(Modifier.height(16.dp))
                    Text("Loading your channels and library…", color = Palette.dim)
                    catalog.progress?.let { Text(it.text, color = Palette.text, fontSize = Type.subtitle) }
                    Text("Large playlists can take a few minutes on a TV the first time.", color = Palette.dim, fontSize = Type.caption)
                }
            }
            expiryNote?.let { note ->
                Text(
                    note,
                    Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 8.dp)
                        .background(Palette.alertBg, RoundedCornerShape(10.dp))
                        .padding(horizontal = 22.dp, vertical = 12.dp),
                    color = Color.White, fontSize = Type.bodyLarge, fontWeight = FontWeight.SemiBold,
                )
            }
          }
          // Below the content (not on top of it) so D-pad down from the last row reaches the buttons.
          catalog.error?.let { msg ->
              ErrorBar(
                  msg,
                  onRetry = { app.appScope.launch { catalog.load(force = true) } },
                  onDismiss = { catalog.error = null },
              )
          }
        }
    }
}


/** Every tab but Home starts a little below the top edge, where the old tab bar was. */
@Composable
private fun Padded(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().padding(top = 14.dp)) { content() }
}

/** What a long press on a Home card offers: [action] is the title, [title] the item, [run] does it. */
private data class ContinueRemovalAnchor(
    val prefix: String,
    val row: String,
    val index: Int,
    val removed: Set<String>,
    val inputVersion: Int,
)

internal fun continueRemovalIndex(previousIndex: Int, size: Int): Int? =
    if (size == 0) null else previousIndex.coerceIn(0, size - 1)

private class Removal(val action: String, val title: String, val confirm: String = "Remove", val run: () -> Unit)

/** A load problem you can act on: try again, or put the message away. */
@Composable
private fun ErrorBar(message: String, onRetry: () -> Unit, onDismiss: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 8.dp)
            .background(Palette.dangerBg, RoundedCornerShape(10.dp))
            .padding(start = 18.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(message, Modifier.weight(1f), color = Palette.text, fontSize = Type.small, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.width(12.dp))
        PillButton("Retry", onRetry, key = "err:retry", icon = Icons.Filled.Refresh, compact = true)
        Spacer(Modifier.width(8.dp))
        PillButton("Dismiss", onDismiss, key = "err:dismiss", compact = true)
    }
}



@Composable
fun HomeTab() {
    val app = RelayApp.instance
    val store = app.store
    val catalog = app.catalog
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    store.version.intValue
    store.historyVersion.intValue
    val pid = app.session.profileId
    val restrict = app.session.restrict(store.settings)
    val profile = app.session.profile
    val isKids = profile?.kids == true
    // Kids profiles: the child's age from the year of birth (re-read each minute, so it changes on 1 January).
    // Scoped like blockedKid above: the minute's tick reaches HomeScreen only when the age itself changes.
    val kidsAge by remember(profile) {
        derivedStateOf {
            catalog.minute
            catalog.kidsGate()
        }
    }
    val kidsApprovals = catalog.kidsApprovals()
    val kidsChannels = catalog.kidsChannels()
    val restrictions = remember(pid, restrict, kidsAge, kidsApprovals, catalog.adultCats, catalog.libraryVersion, catalog.langVersion) { catalog.restrictions(restrict) }

    // The store hands back the same list until something is written, so these are worked out
    // again only when the history, favourites or channels really change.
    val suggestions = app.suggestions
    val allowsRef: (dev.relay.tv.data.TitleRef?) -> Boolean = { ref ->
        ref != null && restrictions.allowsTitle(ref.tv, ref.id)
    }
    val history = store.history(pid)
    val eligibleHistory = remember(history, restrict, isKids, kidsAge, kidsApprovals, catalog.adultCats, catalog.libraryVersion, catalog.langVersion) {
        history.filter { e ->
            when (e.kind) {
                "movie" -> e.streamId.toIntOrNull()?.let { allowsRef(suggestions.ref(false, it)) } == true
                "episode" -> e.seriesId?.let { allowsRef(suggestions.ref(true, it)) } == true
                else -> false
            }
        }.distinctBy { it.key }
    }
    val recentChannels = remember(history, catalog.channels, restrict, catalog.adultCats, kidsAge, kidsChannels) {
        history.filter { it.kind == "live" }
            .mapNotNull { e -> e.streamId.toIntOrNull()?.let { catalog.channelById[it] } }
            .filter { restrictions.allowsChannel(it.id) }
            .distinctBy { it.id }.take(20)
    }
    val favs = store.favs(pid)
    val favChannels = remember(favs, catalog.channels, restrict, catalog.adultCats, kidsAge, kidsChannels) {
        favs.filter { it.kind == "live" }
            .mapNotNull { catalog.channelById[it.id] }
            .filter { restrictions.allowsChannel(it.id) }
            .distinctBy { it.id }
    }
    val myList = remember(favs, restrict, isKids, kidsAge, kidsApprovals, catalog.adultCats, catalog.libraryVersion, catalog.langVersion) {
        favs.filter { f ->
            f.kind != "live" && when (f.kind) {
                "movie" -> allowsRef(suggestions.ref(false, f.id))
                "series" -> allowsRef(suggestions.ref(true, f.id))
                else -> false
            }
        }.distinctBy { it.kind to it.id }
    }

    // Watch next: worked out off the screen thread whenever history, favourites, dismissals or the library change.
    val dismissed = store.dismissed(pid)
    val stamp = Suggestions.stamp(app, favs)
    LaunchedEffect(stamp) { suggestions.refresh(stamp) }
    // While the rows are worked out again, this profile's last ones stay up (from this session or saved from the
    // last), so rows never vanish and return, pushing what is under them (and the focused card) down.
    val watchNext = suggestions.shown(stamp)
    val upNext = watchNext?.upNext.orEmpty().filter { allowsRef(suggestions.ref(true, it.seriesId)) }
    val layout = profile?.homeRows
    val combine = (profile?.combineContinue ?: (layout == null)) &&
        (layout == null || HomeLayout.CONTINUE in layout && HomeLayout.UP_NEXT in layout)
    val combined = remember(eligibleHistory, upNext, dismissed, combine, catalog.libraryVersion) {
        val next = if (!combine) emptyList() else upNext.mapNotNull { u ->
            catalog.seriesById[u.seriesId]?.let { ContinueItem(MarkActions.episodeEntry(it, u.episode), u) }
        }
        ContinueItem.build(eligibleHistory, next, dismissed)
    }
    val continueWatching = combined.take(20)
    val ranked = watchNext?.rows ?: dev.relay.tv.data.Recommendations.Rows.EMPTY
    val kidsByAge = watchNext?.kidsByAge.orEmpty()

    // The hero follows the focused card; before anything has focus it shows the first thing worth watching.
    val homeMemory = LocalFocusMemory.current
    val generation = suggestions.providerGeneration()
    var hero by remember(pid, generation) { mutableStateOf<HeroFocus?>(null) }
    val heroKey = homeMemory.currentFocusKey ?: homeMemory.lastKey
    val browsingPicks = heroKey?.substringBefore(':') in listOf("rec", HomeLayout.BECAUSE_1, HomeLayout.BECAUSE_2)
    val displayed = remember(pid, generation) { arrayOf(emptyList<String>()) }
    val recs = remember(ranked, browsingPicks, generation, pid) {
        if (!browsingPicks) ranked else ranked.copy(
            forYou = dev.relay.tv.data.Recommendations.retainOrder(ranked.forYou, displayed[0]),
        )
    }
    androidx.compose.runtime.SideEffect { displayed[0] = recs.forYou.map { it.title.key } }
    fun recommendationRail(row: String) = app.ui.railState("home:$pid:$row")
    val firstHero = remember(continueWatching, upNext, recs, kidsByAge, catalog.libraryVersion) {
        continueWatching.firstOrNull()?.let { heroOf(app, it.entry) }
            ?: upNext.firstOrNull()?.let { heroOfUpNext(app, it) }
            ?: recs.forYou.firstOrNull()?.let { pick ->
                val img = if (pick.title.tv) catalog.seriesById[pick.title.id]?.cover else catalog.movieById[pick.title.id]?.poster
                HeroFocus.Title(pick.title.name, img, pick.title, reason = pick.reason)
            }
            ?: kidsByAge.values.firstOrNull()?.firstOrNull()?.let { kt ->
                val img = if (kt.tv) catalog.seriesById[kt.id]?.cover else catalog.movieById[kt.id]?.poster
                HeroFocus.Title(kt.name, img, kt)
            }
    }

    val rememberedTv = rememberIsTv()
    val removalMemory = LocalFocusMemory.current
    var pendingRowRemoval by remember(pid) { mutableStateOf<String?>(null) }
    var removalAnchor by remember(pid) { mutableStateOf<ContinueRemovalAnchor?>(null) }
    // Long press (or the Menu key) on a card offers to take it off its row.
    var removal by remember(pid, kidsApprovals, restrictions) { mutableStateOf<Removal?>(null) }
    removal?.let { r ->
        val first = remember { FocusRequester() }
        val confirmed = remember(r) { booleanArrayOf(false) }
        val confirm = {
            confirmed[0] = rememberedTv
            r.run()
            if (rememberedTv && removalAnchor == null) pendingRowRemoval = removalMemory.lastRow as? String
            removal = null
        }
        TvDialog(
            { removal = null },
            restoreOnClose = { !confirmed[0] },
        ) {
            InitialFocus(first)
            Text(r.action, fontSize = Type.title, fontWeight = FontWeight.Bold, color = Palette.text)
            Text(r.title, fontSize = Type.bodyLarge, color = Palette.dim, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PillButton(r.confirm, confirm, danger = true, key = "rm:ok")
                PillButton("Cancel", { removal = null }, focusRequester = first, key = "rm:cancel")
            }
        }
    }

    var recoveryFailed by remember(pid) { mutableStateOf<Pair<Playback.ResumeResult.Failed, Long>?>(null) }
    var sourcePickerEntry by remember(pid) { mutableStateOf<Pair<WatchEntry, Long>?>(null) }
    recoveryFailed?.let { (fail, pos) ->
        ResumeSourceRecoveryDialog(
            title = fail.entry.title,
            reason = fail.reason,
            onTryAgain = {
                scope.launch {
                    val res = Playback.resumeWithSavedSource(ctx, fail.entry, positionMs = pos)
                    if (res is Playback.ResumeResult.Failed) recoveryFailed = res to pos
                }
            },
            onChooseAnother = { sourcePickerEntry = fail.entry to pos },
            onPlayIptv = { playIptvForEntry(app, scope, ctx, fail.entry, pos) },
            onDismiss = { recoveryFailed = null },
        )
    }
    sourcePickerEntry?.let { (entry, pos) ->
        EntrySourcesSheet(app, ctx, scope, entry, pos) { sourcePickerEntry = null }
    }

    val resume: (WatchEntry, Long?) -> Unit = { e, overridePos ->
        val pos = overridePos ?: if (e.inProgress) e.position else 0L
        scope.launch {
            val res = Playback.resumeWithSavedSource(ctx, e, positionMs = pos)
            if (res is Playback.ResumeResult.Failed) {
                recoveryFailed = res to pos
            }
        }
    }

    if (catalog.isEmpty && history.isEmpty() && !catalog.loading) {
        EmptyState("Nothing here yet. Check Settings if your playlist didn't load.")
        return
    }

    val st = store.settings
    val featured = app.session.langFeatured(st)
    var selected by remember(pid, kidsApprovals) { mutableStateOf<String?>(null) }
    var seeAll by remember(pid, kidsApprovals) { mutableStateOf(false) }
    val download = rememberDownloadStarter(false)
    fun play(item: ContinueItem) {
        val e = item.entry
        if (app.session.profileId != pid || !allowsRef(heroOf(app, e).ref)) return
        if (item.next == null) {
            resume(e, null)
        } else {
            scope.launch {
                val series = catalog.seriesById[item.next.seriesId] ?: return@launch
                val generation = suggestions.providerGeneration()
                fun stillAllowed() = generation == suggestions.providerGeneration() && app.session.profileId == pid &&
                    allowsRef(heroOf(app, e).ref)
                val (all, i) = dev.relay.tv.data.UpNext.playback(item.next) { id, episode ->
                    suggestions.loadEpisodesFor(id, episode)
                }
                if (!stillAllowed()) return@launch
                val prevSource = history.firstOrNull { it.seriesId == series.id && it.kind == "episode" && it.key != e.key }?.source
                if (prevSource?.bingeGroup != null && prevSource.addonId != null && sourcesEnabled()) {
                    val ep = all[i]
                    val tmdbKey = st.tmdbKey
                    val tmdbInfo = app.tmdb.cachedOrDisk(true, series.tmdbId, series.name, series.year)
                        ?: tmdbKey.takeIf { it.isNotBlank() }?.let { app.tmdb.lookup(it, true, series.tmdbId, series.name, series.year) }
                    val imdbId = prevSource.imdbId ?: app.tmdb.imdbId(tmdbKey, true, tmdbInfo)
                    val query = SourcesLookup.Query(
                        tv = true, title = series.name, year = series.year, imdbId = imdbId,
                        season = ep.season, episode = ep.number,
                        altTitles = app.tmdb.titles(tmdbKey, true, tmdbInfo),
                    )
                    val resolved = app.sourcesLookup.resolveBingeNext(
                        prev = prevSource, query = query, torboxKey = st.torboxKey,
                        addonUrls = st.addonUrls, disabledAddonIds = st.disabledAddonIds,
                    )
                    if (!stillAllowed()) return@launch
                    if (resolved != null) {
                        val (src, play) = resolved
                        val label = "${src.originName} · ${SourceParser.badge(src.traits)}"
                        Playback.episodesFromSource(
                            ctx, series, all, i, 0L, play.url, play.headers, label,
                            sourceChoice = src.toSavedSource(imdbId), bingeMatch = prevSource, imdbId = imdbId,
                        )
                        return@launch
                    }
                }
                Playback.episodes(ctx, series, all, i, 0)
            }
        }
    }
    val tv = rememberIsTv()
    val continueRail = app.ui.railState("home:$pid:${HomeLayout.CONTINUE}")
    val nextRail = app.ui.railState("home:$pid:${HomeLayout.UP_NEXT}")
    fun restoreAfterRemoval(prefix: String, row: String, index: Int, removed: Set<String>) {
        if (tv) {
            removalAnchor = ContinueRemovalAnchor(prefix, row, index, removed, NavigationInput.version)
        }
    }
    fun dismiss(item: ContinueItem) {
        store.dismiss(pid, item.dismissal)
        app.sync.afterPlayback()
        app.appScope.launch(Dispatchers.IO) { WatchNext.remove(ctx, pid, item.entry.key) }
    }
    fun details(ref: dev.relay.tv.data.TitleRef) {
        if (!allowsRef(ref)) return
        if (ref.tv) catalog.seriesById[ref.id]?.let { nav.push(Route.SeriesDetail(it)) }
        else catalog.movieById[ref.id]?.let { nav.push(Route.MovieDetail(it)) }
    }
    if (seeAll) TvDialog({ seeAll = false }, scrollContent = false) {
        FocusOnOpen(selected = selected?.let { "all:$it" }, skip = { !it.startsWith("all:") })
        Text("Continue watching", color = Palette.text, fontSize = Type.heading)
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
            items(combined.size, key = { combined[it].key }) { i ->
                val item = combined[i]
                ListRow(listOfNotNull(item.entry.title, item.entry.subtitle).joinToString(" · "),
                    { seeAll = false; selected = item.key }, key = "all:${item.key}")
            }
        }
        PillButton("Close", { seeAll = false })
    }
    val separateUpNextItems = remember(upNext, combine, catalog.libraryVersion) {
        if (combine) emptyList()
        else upNext.mapNotNull { u -> catalog.seriesById[u.seriesId]?.let { ContinueItem(MarkActions.episodeEntry(it, u.episode), u) } }
    }
    (combined + separateUpNextItems).firstOrNull { it.key == selected }?.let { item ->
        val e = item.entry
        val ref = heroOf(app, e).ref ?: return@let
        val ep = item.next?.episode ?: e.seriesId?.let { id -> suggestions.episodesOf(id)?.find { it.id == e.streamId } }
        val first = remember(item.key) { FocusRequester() }
        val lastSourceText = e.source?.let { src ->
            val lbl = src.sourceLabel?.takeIf { it.isNotBlank() }
                ?: src.originName.takeIf { it.isNotBlank() }
                ?: src.label.takeIf { it.isNotBlank() }
            lbl?.let { "Last source: $it" }
        }
        val openingRemoval = remember(item.key) { booleanArrayOf(false) }
        TvDialog({ selected = null }, restoreOnClose = { !openingRemoval[0] }) {
            InitialFocus(first, item.key)
            Text(e.title, color = Palette.text, fontSize = Type.title)
            e.subtitle?.let { Text(it, color = Palette.dim) }
            lastSourceText?.let { Text(it, color = Palette.dim, fontSize = Type.small) }
            ListRow(if (item.next == null) "Resume" else "Play next episode", { selected = null; play(item) }, focusRequester = first)
            if (item.next == null) ListRow("Start from beginning", { selected = null; resume(e, 0L) })
            if (sourcesEnabled() && (e.kind == "movie" || e.kind == "episode")) {
                ListRow("Choose source", {
                    selected = null
                    sourcePickerEntry = e to (if (item.next == null && e.inProgress) e.position else 0L)
                })
            }
            ListRow(if (ref.tv) "View episodes" else "View details", { selected = null; details(ref) })
            ListRow(if (ref.tv) "Mark episode as watched" else "Mark movie as watched", {
                selected = null
                MarkActions.setWatched(pid, e.key, true, ref.tv, ref.tmdbId?.toIntOrNull()?.takeIf { !ref.tv || ep != null },
                    ep?.season, ep?.number, e)
            })
            if (profile?.kids == false && (!ref.tv || ep != null)) {
                ListRow(if (ref.tv) "Download episode" else "Download movie", {
                    selected = null
                    if (app.session.profileId == pid && app.session.profile?.kids == false && allowsRef(ref)) {
                        val wanted = if (ref.tv && ep != null) catalog.seriesById[ref.id]?.let { episodeDownload(it, ep) }
                            else catalog.movieById[ref.id]?.let { movieDownload(it, e.ext) }
                        if (wanted != null) download(listOf(wanted))
                    }
                })
            }
            if (item.next != null && !combine) {
                ListRow("Remove from Up next", {
                    openingRemoval[0] = true
                    selected = null
                    removal = Removal("Remove from Up next", e.title) {
                        val next = item.next
                        restoreAfterRemoval("un", HomeLayout.UP_NEXT, upNext.indexOf(next), setOf(next.key))
                        suggestions.hideUpNext(next.seriesId)
                    }
                }, textColor = Palette.dim)
            } else {
                ListRow("Remove from Continue watching", {
                    openingRemoval[0] = true
                    selected = null
                    removal = Removal("Remove from Continue watching", e.title) {
                        restoreAfterRemoval("cw", HomeLayout.CONTINUE, combined.indexOf(item), setOf(item.key))
                        dismiss(item)
                    }
                }, textColor = Palette.dim)
            }
            ListRow("Cancel", { selected = null })
        }
    }
    val baseRows = HomeLayout.resolve(layout, featured).filterNot { combine && it == HomeLayout.UP_NEXT }.let { saved ->
        if (layout != null) saved else {
            val first = listOf(HomeLayout.CONTINUE, HomeLayout.UP_NEXT, HomeLayout.RECENT_CHANNELS,
                HomeLayout.RECOMMENDED, HomeLayout.TOP_MOVIES, HomeLayout.TOP_SERIES, HomeLayout.NEW_MOVIES,
                HomeLayout.NEW_SERIES, HomeLayout.MY_LIST)
            first.filter { it in saved } + (saved - first.toSet())
        }
    }
    val addonRails = remember(isKids, watchNext) {
        if (isKids) emptyList() else watchNext?.addonRails.orEmpty()
    }
    val addonRailsByKey = remember(addonRails) {
        addonRails.associateBy { "${HomeLayout.ADDON_CATALOG_PREFIX}${it.key}" }
    }
    val rows = remember(baseRows, isKids, kidsByAge, addonRailsByKey) {
        val core = if (!isKids || kidsByAge.isEmpty()) baseRows
        else buildList {
            val ageRows = kidsByAge.keys.map { "${HomeLayout.KIDS_AGE_PREFIX}$it" }
            var placed = false
            for (r in baseRows) {
                add(r)
                if (r == HomeLayout.BECAUSE_2 || (r == HomeLayout.RECOMMENDED && HomeLayout.BECAUSE_2 !in baseRows)) {
                    addAll(ageRows)
                    placed = true
                }
            }
            if (!placed) addAll(0, ageRows)
        }.distinct()
        // Append async add-on catalog rails below built-in rows so late arrival never shifts viewport or steals TV focus.
        if (isKids || addonRailsByKey.isEmpty()) core else (core + addonRailsByKey.keys).distinct()
    }
    // Capture a focused card before Compose unregisters it when a sync changes the shelf.
    val previousContinueKeys = remember(pid) { arrayOf(emptyList<String>()) }
    val continueKeys = continueWatching.map { it.key }
    val disappeared = homeMemory.currentFocusKey?.removePrefix("cw:")?.takeIf {
        it in previousContinueKeys[0] && it !in continueKeys
    }
    androidx.compose.runtime.SideEffect {
        val old = previousContinueKeys[0]
        previousContinueKeys[0] = continueKeys
        if (tv && removalAnchor == null && disappeared != null) {
            restoreAfterRemoval("cw", HomeLayout.CONTINUE, old.indexOf(disappeared), setOf(disappeared))
        }
    }
    if (tv) LaunchedEffect(removalAnchor, continueWatching, upNext) {
        val anchor = removalAnchor ?: return@LaunchedEffect
        val keys = if (anchor.prefix == "cw") continueWatching.map { it.key } else upNext.map { it.key }
        if (anchor.inputVersion != NavigationInput.version) {
            removalAnchor = null
            return@LaunchedEffect
        }
        if (anchor.removed.any { it in keys }) return@LaunchedEffect
        hero = null
        val index = continueRemovalIndex(anchor.index, keys.size)
        if (index != null) {
            val rail = if (anchor.prefix == "cw") continueRail else nextRail
            if (rail.layoutInfo.visibleItemsInfo.none { it.key == keys[index] }) rail.scrollToItem(index)
            if (anchor.inputVersion == NavigationInput.version) {
                homeMemory.scheduleRestore("${anchor.prefix}:${keys[index]}", "${anchor.prefix}:")
            }
        } else {
            hero = null
            homeMemory.scheduleRestoreNearestRow(anchor.row, rows)
        }
        removalAnchor = null
    }
    LaunchedEffect(pendingRowRemoval) {
        val row = pendingRowRemoval ?: return@LaunchedEffect
        val input = NavigationInput.version
        repeat(2) { androidx.compose.runtime.withFrameNanos { } }
        if (NavigationInput.version == input) {
            hero = null
            homeMemory.scheduleRestoreNearestRow(row, rows, includeCurrent = true)
        }
        pendingRowRemoval = null
    }
    val hidden = st.hiddenCats

    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
    val availWidthDp = maxWidth.value
    val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
    val minHero = (190.dp * fontScale).coerceAtMost(maxHeight * 0.62f)
    val portraitBudget = maxHeight * 0.61f - (40.dp * fontScale + 20.dp)
    val posterWidth = if (tv) minOf(160.dp, portraitBudget * (2f / 3f)).coerceAtLeast(100.dp) else 150.dp
    val heroHeight = if (tv) {
        val roomForHero = maxHeight - posterWidth * 1.5f - (40.dp * fontScale + 20.dp)
        minOf(maxHeight * 0.39f, roomForHero.coerceAtLeast(maxHeight * 0.22f))
    } else {
        // Reserve room for the top bar, featured slide, and the first Continue Watching card + title above the bottom nav.
        minOf(maxHeight * 0.50f, maxHeight - 195.dp).coerceIn(minHero, maxOf(minHero, 460.dp))
    }
    Column(Modifier.fillMaxSize()) {
    // Resolve a stable card key against the latest rows, even if Compose reused the focused node.
    val currentHero = when (heroKey?.substringBefore(':')) {
        "cw" -> continueWatching.firstOrNull { "cw:${it.key}" == heroKey }?.let { heroOf(app, it.entry) }
        "un" -> upNext.firstOrNull { "un:${it.key}" == heroKey }?.let { heroOfUpNext(app, it) }
        "rec", HomeLayout.BECAUSE_1, HomeLayout.BECAUSE_2 -> {
            val picks = when (heroKey.substringBefore(':')) {
                "rec" -> recs.forYou
                HomeLayout.BECAUSE_1 -> recs.because.getOrNull(0)?.second
                else -> recs.because.getOrNull(1)?.second
            }
            picks?.firstOrNull { it.title.key == heroKey.substringAfter(':') }?.let { pick ->
                val t = pick.title
                val image = if (t.tv) catalog.seriesById[t.id]?.cover else catalog.movieById[t.id]?.poster
                HeroFocus.Title(t.name, image, t, reason = pick.reason)
            }
        }
        "addonCat" -> {
            val rowKey = heroKey.substringBefore('|')
            val itemKey = heroKey.substringAfter('|', "")
            addonRailsByKey[rowKey]?.let { ext ->
                ext.items.firstOrNull { it.key == itemKey }?.let { t ->
                    val image = if (t.tv) catalog.seriesById[t.id]?.cover else catalog.movieById[t.id]?.poster
                    HeroFocus.Title(t.name, image, t, reason = ext.addonName)
                }
            }
        }
        else -> hero
    }
    val visibleHero = currentHero?.takeIf {
        when (it) {
            is HeroFocus.Title -> allowsRef(it.ref)
            is HeroFocus.Live -> restrictions.allowsChannel(it.channel.id)
        }
    }
    val target = visibleHero ?: firstHero
    val shared = if (tv) rememberHeroArt(target, pid, generation) else null
    CompositionLocalProvider(LocalHeroArt provides shared) {
    if (tv) HomeHero(target, heroHeight, compact = false, cinematic = true)
    TvTopRowPivot(enabled = tv, topInset = 6.dp) {
    LazyColumn(
        Modifier.weight(1f).fillMaxWidth().tvRowListKeyNav(tv, app.ui.homeList).fadeEdges(
            top = if (tv) 6.dp else 20.dp,
            bottom = if (tv) 12.dp else 28.dp,
        ),
        state = app.ui.homeList,
        contentPadding = PaddingValues(top = if (tv) 6.dp else 4.dp, bottom = if (tv) 180.dp else 48.dp),
    ) {
        if (!tv) {
            item(key = "home-featured") {
                val slides = remember(firstHero, combined, recs, kidsByAge, restrictions, hidden, catalog.libraryVersion) {
                    buildList<HeroFocus.Title> {
                        firstHero?.let { add(it) }
                        for (t in recs.forYou.map { it.title } + kidsByAge.values.flatten().take(8)) {
                            val image = if (t.tv) catalog.seriesById[t.id]?.cover else catalog.movieById[t.id]?.poster
                            add(HeroFocus.Title(t.name, image, t))
                        }
                        combined.take(8).forEach { add(heroOf(app, it.entry)) }
                        if (!isKids) for (i in 0 until 16) {
                            val m = catalog.moviesByRating.getOrNull(i)
                            if (m != null && "vod:${m.categoryId}" !in hidden) add(HeroFocus.Title(m.name, m.poster, suggestions.ref(false, m.id)))
                            val x = catalog.seriesByRating.getOrNull(i)
                            if (x != null && "series:${x.categoryId}" !in hidden) add(HeroFocus.Title(x.name, x.cover, suggestions.ref(true, x.id)))
                        }
                    }.filter { allowsRef(it.ref) }.distinctBy { it.ref?.key }.take(8)
                }
                val resumeByKey = remember(combined) {
                    buildMap<String, ContinueItem> {
                        for (c in combined) {
                            val e = c.entry
                            val k = when {
                                e.seriesId != null -> "series:${e.seriesId}"
                                e.kind == "movie" -> e.streamId.toIntOrNull()?.let { "movie:$it" }
                                else -> null
                            }
                            if (k != null && k !in this) put(k, c)
                        }
                    }
                }
                key(pid) {
                    PhoneFeatured(
                        slides,
                        heroHeight,
                        st.rotateFeatured,
                        ::details,
                        canResume = { it.key in resumeByKey },
                        onResume = { ref -> resumeByKey[ref.key]?.let(::play) },
                    )
                }
                Spacer(Modifier.height(10.dp))
            }
        }

        rows.forEach { row ->
            val rowType = when (row) {
                HomeLayout.UP_NEXT, HomeLayout.CONTINUE -> "wide-rail"
                HomeLayout.FAV_CHANNELS, HomeLayout.RECENT_CHANNELS -> "channel-rail"
                else -> "poster-rail"
            }
            item(key = row, contentType = rowType) {
                CompositionLocalProvider(LocalRowPivotKey provides row, LocalCinematicHome provides tv) {
                when {
                    row.startsWith(HomeLayout.ADDON_CATALOG_PREFIX) -> {
                        val ext = addonRailsByKey[row]
                        if (!isKids && ext != null && ext.items.isNotEmpty()) {
                            Rail(ext.title, ext.items, key = { it.key }, state = app.ui.railState("home:$pid:$row")) { t ->
                                val img = if (t.tv) catalog.seriesById[t.id]?.cover else catalog.movieById[t.id]?.poster
                                val rt = posterScore(if (t.tv) "s" else "m", t.id)
                                PosterCard(
                                    t.name, img,
                                    {
                                        if (t.tv) catalog.seriesById[t.id]?.let { nav.push(Route.SeriesDetail(it)) }
                                        else catalog.movieById[t.id]?.let { nav.push(Route.MovieDetail(it)) }
                                    },
                                    key = "$row|${t.key}", width = posterWidth, subtitle = t.year,
                                    badge = rt?.first, badgeColor = rt?.second ?: Palette.accent,
                                    onFocused = { hero = HeroFocus.Title(t.name, img, t, reason = ext.addonName) },
                                    wide = if (tv) t else null,
                                )
                            }
                        }
                    }
                    row.startsWith(HomeLayout.KIDS_AGE_PREFIX) -> {
                        val band = row.removePrefix(HomeLayout.KIDS_AGE_PREFIX)
                        val list = kidsByAge[band].orEmpty()
                        Rail(HomeLayout.label(row), list, key = { it.key }) { t ->
                            val img = if (t.tv) catalog.seriesById[t.id]?.cover else catalog.movieById[t.id]?.poster
                            val rt = posterScore(if (t.tv) "s" else "m", t.id)
                            PosterCard(
                                t.name, img,
                                {
                                    if (t.tv) catalog.seriesById[t.id]?.let { nav.push(Route.SeriesDetail(it)) }
                                    else catalog.movieById[t.id]?.let { nav.push(Route.MovieDetail(it)) }
                                },
                                key = "kids:$band:${t.key}", width = posterWidth, subtitle = t.year,
                                badge = rt?.first, badgeColor = rt?.second ?: Palette.accent,
                                onFocused = { hero = HeroFocus.Title(t.name, img, t) },
                                wide = if (tv) t else null,
                            )
                        }
                    }
                    row == HomeLayout.UP_NEXT -> Rail(HomeLayout.label(row), upNext, key = { it.key }, state = nextRail, hint = if (tv) "Hold OK: options" else null) { u ->
                        val series = catalog.seriesById[u.seriesId] ?: return@Rail
                        val item = ContinueItem(MarkActions.episodeEntry(series, u.episode), u)
                        val focus = heroOfUpNext(app, u)
                        ContinueCard(item, focus, tv, "un:${u.key}", { play(item) }, {
                            selected = item.key
                        }, { hero = focus }, availableWidthDp = availWidthDp)
                    }
                    row == HomeLayout.RECOMMENDED -> Rail(HomeLayout.label(row), recs.forYou, key = { it.title.key }, state = recommendationRail(row), hint = if (tv) "Hold OK: not interested" else null) { pick ->
                        RecCard(pick, "rec", width = posterWidth, onFocused = { hero = it }) { removal = it }
                    }
                    row == HomeLayout.BECAUSE_1 || row == HomeLayout.BECAUSE_2 -> {
                        val group = recs.because.getOrNull(if (row == HomeLayout.BECAUSE_1) 0 else 1)
                        if (group != null) {
                            Rail(group.first.becauseLabel, group.second, key = { it.title.key }, state = recommendationRail(row)) { pick ->
                                RecCard(pick, row, width = posterWidth, onFocused = { hero = it }) { removal = it }
                            }
                        }
                    }
                    row == HomeLayout.CONTINUE -> Rail(
                        HomeLayout.label(row), continueWatching, key = { it.key }, state = continueRail,
                        headerAction = if (combined.size > 20) ({
                            if (tv) {
                                Focusable({ seeAll = true }, Modifier.padding(horizontal = 6.dp, vertical = 4.dp), key = "cw:all") { focused ->
                                    Text("See all ›", color = if (focused) Palette.accent else Palette.dim, fontSize = Type.caption)
                                }
                            } else PillButton("See all", { seeAll = true }, compact = true, key = "cw:all")
                        }) else null,
                        footer = {
                            PillButton("Clear all", {
                                removal = Removal("Clear Continue watching", "Hide ${combined.size} titles and keep playback history?") {
                                    restoreAfterRemoval("cw", HomeLayout.CONTINUE, 0, continueWatching.map { it.key }.toSet())
                                    store.dismissAll(pid, combined.map { it.dismissal })
                                    app.sync.afterPlayback()
                                    app.appScope.launch(Dispatchers.IO) {
                                        combined.forEach { WatchNext.remove(ctx, pid, it.entry.key) }
                                    }
                                }
                            }, key = "cw:clear")
                        },
                    ) { item ->
                        val focus = heroOf(app, item.entry)
                        ContinueCard(item, focus, tv, "cw:${item.key}", { play(item) }, { selected = item.key }, { hero = focus }, availableWidthDp = availWidthDp)
                    }
                    row == HomeLayout.FAV_CHANNELS -> Rail(HomeLayout.label(row), favChannels, key = { it.id }) { ch ->
                        ChannelTile(
                            ch, { Playback.live(ctx, favChannels, favChannels.indexOf(ch)) },
                            key = "fc:${ch.id}", nowPlaying = catalog.nowPlaying(ch.id),
                            onFocused = { hero = HeroFocus.Live(ch) },
                        )
                    }
                    row == HomeLayout.RECENT_CHANNELS -> Rail(
                        HomeLayout.label(row),
                        recentChannels,
                        key = { it.id },
                        hint = if (tv) "Hold OK to remove" else null,
                        footer = {
                            PillButton("Clear all", {
                                removal = Removal("Clear Recently watched", "Remove ${recentChannels.size} channels from Recently watched?") {
                                    pendingRowRemoval = HomeLayout.RECENT_CHANNELS
                                    store.clearChannelHistory(pid)
                                }
                            }, key = "rc:clear")
                        },
                    ) { ch ->
                        ChannelTile(
                            ch, { Playback.live(ctx, recentChannels, recentChannels.indexOf(ch)) },
                            key = "rc:${ch.id}", nowPlaying = catalog.nowPlaying(ch.id),
                            onFocused = { hero = HeroFocus.Live(ch) },
                            onLongClick = {
                                removal = Removal("Remove from Recently watched", ProviderNames.clean(ch.name)) {
                                    if (recentChannels.size <= 1) pendingRowRemoval = HomeLayout.RECENT_CHANNELS
                                    store.removeChannelHistory(pid, ch.id.toString())
                                }
                            },
                        )
                    }
                    row == HomeLayout.MY_LIST -> Rail(HomeLayout.label(row), myList, key = { "${it.kind}:${it.id}" }) { f ->
                        PosterCard(f.name, f.image, {
                            if (f.kind == "movie") catalog.movieById[f.id]?.takeIf { restrictions.allowsTitle(false, it.id) }?.let { nav.push(Route.MovieDetail(it)) }
                            else catalog.seriesById[f.id]?.takeIf { restrictions.allowsTitle(true, it.id) }?.let { nav.push(Route.SeriesDetail(it)) }
                        }, key = "ml:${f.kind}:${f.id}", width = posterWidth, onFocused = {
                            hero = HeroFocus.Title(f.name, f.image, suggestions.ref(f.kind == "series", f.id))
                        })
                    }
                    row.startsWith(HomeLayout.LANG) -> {
                        val lang = row.removePrefix(HomeLayout.LANG)
                        // Background TMDB enrichment updates langVersion continuously; omit it here so focused cards never vanish mid-browse.
                        val inputs = listOf(catalog.libraryVersion, restrict, isKids, kidsAge ?: -2, hidden, kidsApprovals)
                        val cache = app.ui.homeLangRows
                        var list by remember(lang) { mutableStateOf(cache[lang]?.second ?: emptyList()) }
                        LaunchedEffect(lang, inputs) {
                            val kept = cache[lang]?.takeIf { it.first == inputs }?.second
                            val built = kept ?: withContext(Dispatchers.Default) {
                                newIn(catalog, lang, restrict, hidden) { t ->
                                    !isKids || when (t) {
                                        is HomeTitle.M -> allowsRef(suggestions.ref(false, t.movie.id))
                                        is HomeTitle.S -> allowsRef(suggestions.ref(true, t.series.id))
                                    }
                                }
                            }
                            if (kept == null) cache[lang] = inputs to built
                            list = built
                        }
                        Rail(HomeLayout.label(row), list, key = { it.railKey }) { t -> TitleCard(t, "nl:$lang", width = posterWidth) { hero = it } }
                    }
                    row == HomeLayout.NEW_MOVIES -> {
                        val list = rememberLibraryRow("moviesByAdded", listOf(catalog.libraryVersion, restrict, isKids, kidsAge ?: -2, hidden, kidsApprovals)) {
                            libraryRow(catalog.moviesByAdded, { it.id }) { catalog.allowed(it.categoryId, restrict) && "vod:${it.categoryId}" !in hidden && (!isKids || allowsRef(suggestions.ref(false, it.id))) }
                        }
                        Rail(HomeLayout.label(row), list, key = { it.id }) { m -> TitleCard(HomeTitle.M(m), "ram", width = posterWidth) { hero = it } }
                    }
                    row == HomeLayout.NEW_SERIES -> {
                        val list = rememberLibraryRow("seriesByAdded", listOf(catalog.libraryVersion, restrict, isKids, kidsAge ?: -2, hidden, kidsApprovals)) {
                            libraryRow(catalog.seriesByAdded, { it.id }) { catalog.allowed(it.categoryId, restrict) && "series:${it.categoryId}" !in hidden && (!isKids || allowsRef(suggestions.ref(true, it.id))) }
                        }
                        Rail(HomeLayout.label(row), list, key = { it.id }) { x -> TitleCard(HomeTitle.S(x), "ras", width = posterWidth) { hero = it } }
                    }
                    row == HomeLayout.TOP_MOVIES -> {
                        val list = rememberLibraryRow("moviesByRating", listOf(catalog.libraryVersion, restrict, isKids, kidsAge ?: -2, hidden, kidsApprovals)) {
                            libraryRow(catalog.moviesByRating, { it.id }) { catalog.allowed(it.categoryId, restrict) && "vod:${it.categoryId}" !in hidden && (!isKids || allowsRef(suggestions.ref(false, it.id))) }
                        }
                        Rail(HomeLayout.label(row), list, key = { it.id }) { m ->
                            PosterCard(
                                m.name, m.poster, { nav.push(Route.MovieDetail(m)) }, key = "trm:${m.id}", width = posterWidth, badge = "%.1f".format(m.rating), badgeStar = true,
                                onFocused = { hero = HeroFocus.Title(m.name, m.poster, suggestions.ref(false, m.id)) },
                                wide = if (tv) suggestions.ref(false, m.id) else null,
                            )
                        }
                    }
                    row == HomeLayout.TOP_SERIES -> {
                        val list = rememberLibraryRow("seriesByRating", listOf(catalog.libraryVersion, restrict, isKids, kidsAge ?: -2, hidden, kidsApprovals)) {
                            libraryRow(catalog.seriesByRating, { it.id }) { catalog.allowed(it.categoryId, restrict) && "series:${it.categoryId}" !in hidden && (!isKids || allowsRef(suggestions.ref(true, it.id))) }
                        }
                        Rail(HomeLayout.label(row), list, key = { it.id }) { x ->
                            PosterCard(
                                x.name, x.cover, { nav.push(Route.SeriesDetail(x)) }, key = "trs:${x.id}", width = posterWidth, badge = "%.1f".format(x.rating), badgeStar = true,
                                onFocused = { hero = HeroFocus.Title(x.name, x.cover, suggestions.ref(true, x.id)) },
                                wide = if (tv) suggestions.ref(true, x.id) else null,
                            )
                        }
                    }
                }
                }
            }
        }
    }
    }
    }
    }
    }
}

/**
 * The first 30 titles of [source] that pass [keep], each id once (a provider can list one twice, and two
 * cards with the same key crash a row). At most [scanCap] titles are looked at: on a kids profile few titles
 * pass, and a whole 166,000-title library must not be walked for one row.
 */
internal fun <T> libraryRow(source: List<T>, id: (T) -> Int, scanCap: Int = 20_000, keep: (T) -> Boolean): List<T> {
    val seen = HashSet<Int>()
    val out = ArrayList<T>(30)
    var scanned = 0
    for (t in source) {
        if (out.size >= 30 || ++scanned > scanCap) break
        if (keep(t) && seen.add(id(t))) out += t
    }
    return out
}

/**
 * A Home row built off the screen thread and kept in [dev.relay.tv.ui.UiState.homeLibraryRows] while its
 * [inputs] stay the same; until it is ready the previous list (or nothing) shows.
 */
@Composable
private fun <T> rememberLibraryRow(name: String, inputs: List<Any?>, build: () -> List<T>): List<T> {
    val cache = RelayApp.instance.ui.homeLibraryRows
    @Suppress("UNCHECKED_CAST")
    var list by remember(name) { mutableStateOf((cache[name]?.takeIf { it.first == inputs }?.second as List<T>?) ?: emptyList()) }
    LaunchedEffect(name, inputs) {
        @Suppress("UNCHECKED_CAST")
        val kept = cache[name]?.takeIf { it.first == inputs }?.second as List<T>?
        val built = kept ?: withContext(Dispatchers.Default) { build() }
        if (kept == null) cache[name] = inputs to built
        list = built
    }
    return list
}

/** A movie or a series in a mixed row. */
sealed interface HomeTitle {
    val added: Long

    /** Unique within a row (a movie and a series can share a number). */
    val railKey: String

    data class M(val movie: dev.relay.tv.data.Movie) : HomeTitle {
        override val added get() = movie.added
        override val railKey get() = "m${movie.id}"
    }

    data class S(val series: dev.relay.tv.data.Series) : HomeTitle {
        override val added get() = series.added
        override val railKey get() = "s${series.id}"
    }
}

/** Newest movies and series in one language group, mixed by date. */
fun newIn(
    catalog: dev.relay.tv.data.Catalog,
    lang: String,
    restrict: Boolean,
    hidden: Set<String>,
    allows: ((HomeTitle) -> Boolean)? = null,
): List<HomeTitle> {
    val m = catalog.moviesByAdded.asSequence()
        .filter { catalog.movieLang(it.id) == lang && catalog.allowed(it.categoryId, restrict) && "vod:${it.categoryId}" !in hidden }
        .distinctBy { it.id }
        .map { HomeTitle.M(it) }
        .filter { allows == null || allows(it) }
        .take(30)
    val s = catalog.seriesByAdded.asSequence()
        .filter { catalog.seriesLang(it.id) == lang && catalog.allowed(it.categoryId, restrict) && "series:${it.categoryId}" !in hidden }
        .distinctBy { it.id }
        .map { HomeTitle.S(it) }
        .filter { allows == null || allows(it) }
        .take(30)
    return (m + s).sortedByDescending { it.added }.take(30).toList()
}

@Composable
private fun TitleCard(t: HomeTitle, keyPrefix: String, width: Dp = 150.dp, onHero: (HeroFocus) -> Unit = {}) {
    val tv = rememberIsTv()
    val nav = LocalNav.current
    val sug = RelayApp.instance.suggestions
    when (t) {
        is HomeTitle.M -> {
            val m = t.movie
            val rt = posterScore("m", m.id)
            PosterCard(
                m.name, m.poster, { nav.push(Route.MovieDetail(m)) }, key = "$keyPrefix:m:${m.id}", width = width, subtitle = m.year,
                badge = rt?.first, badgeColor = rt?.second ?: Palette.accent,
                onFocused = { onHero(HeroFocus.Title(m.name, m.poster, sug.ref(false, m.id))) },
                wide = if (tv) sug.ref(false, m.id) else null,
            )
        }
        is HomeTitle.S -> {
            val x = t.series
            val rt = posterScore("s", x.id)
            PosterCard(
                x.name, x.cover, { nav.push(Route.SeriesDetail(x)) }, key = "$keyPrefix:s:${x.id}", width = width, subtitle = x.year,
                badge = rt?.first, badgeColor = rt?.second ?: Palette.accent,
                onFocused = { onHero(HeroFocus.Title(x.name, x.cover, sug.ref(true, x.id))) },
                wide = if (tv) sug.ref(true, x.id) else null,
            )
        }
    }
}

/** A recommended title: opens its page; holding OK offers "Not interested". */
@Composable
private fun RecCard(
    pick: dev.relay.tv.data.Recommendations.Pick,
    keyPrefix: String,
    width: Dp = 150.dp,
    onFocused: (HeroFocus) -> Unit,
    onRemove: (Removal) -> Unit,
) {
    val app = RelayApp.instance
    val nav = LocalNav.current
    val tv = rememberIsTv()
    val t = pick.title
    val image = if (t.tv) app.catalog.seriesById[t.id]?.cover else app.catalog.movieById[t.id]?.poster
    PosterCard(
        t.name, image,
        {
            if (t.tv) app.catalog.seriesById[t.id]?.let { nav.push(Route.SeriesDetail(it)) }
            else app.catalog.movieById[t.id]?.let { nav.push(Route.MovieDetail(it)) }
        },
        key = "$keyPrefix:${t.key}", width = width, subtitle = t.year,
        onFocused = { onFocused(HeroFocus.Title(t.name, image, t, reason = pick.reason)) },
        wide = if (tv) t else null,
        onLongClick = {
            onRemove(Removal("Not interested", "${dev.relay.tv.data.TitleParts.parse(t.name).title} won't be recommended to this profile again.", "Not interested") {
                app.suggestions.notInterested(t)
            })
        },
    )
}

/** The hero for a Continue watching entry. */
private fun heroOf(app: RelayApp, e: WatchEntry): HeroFocus.Title {
    val ref = when (e.kind) {
        "movie" -> e.streamId.toIntOrNull()?.let { app.suggestions.ref(false, it) }
        "episode" -> e.seriesId?.let { app.suggestions.ref(true, it) }
        else -> null
    }
    val left = ContinueItem.remaining(e.duration, e.position)
    return HeroFocus.Title(e.title, e.image, ref, subtitle = listOfNotNull(e.subtitle.takeIf { e.kind == "episode" }, left).joinToString("  ·  ").ifBlank { null }, wide = e.image.takeIf { e.kind == "episode" })
}

/** The hero for an Up next episode. */
private fun heroOfUpNext(app: RelayApp, u: dev.relay.tv.data.UpNext.Item): HeroFocus.Title {
    val s = app.catalog.seriesById[u.seriesId]
    return HeroFocus.Title(
        s?.name ?: u.episode.title, s?.cover, app.suggestions.ref(true, u.seriesId),
        subtitle = "Up next: S${u.episode.season} E${u.episode.number} · ${u.episode.title}", wide = u.episode.image,
    )
}

private fun playIptvForEntry(
    app: RelayApp,
    scope: kotlinx.coroutines.CoroutineScope,
    ctx: android.content.Context,
    entry: WatchEntry,
    pos: Long,
) {
    when (entry.kind) {
        "episode" -> scope.launch { Playback.resumeEpisode(ctx, entry, pos) }
        "movie" -> {
            val m = entry.streamId.toIntOrNull()?.let { app.catalog.movieById[it] }
            if (m != null) Playback.movie(ctx, m, m.ext, pos) else Playback.resume(ctx, entry, pos)
        }
        else -> Playback.resume(ctx, entry, pos)
    }
}

@Composable
private fun EntrySourcesSheet(
    app: RelayApp,
    ctx: android.content.Context,
    scope: kotlinx.coroutines.CoroutineScope,
    entry: WatchEntry,
    pos: Long,
    onDismiss: () -> Unit,
) {
    val tv = entry.kind == "episode"
    val movie = if (!tv) entry.streamId.toIntOrNull()?.let { app.catalog.movieById[it] } else null
    val sid = if (tv) entry.seriesId else null
    val series = sid?.let { app.catalog.seriesById[it] }
    val coords = remember(entry.key, entry.subtitle) {
        if (!tv) null
        else entry.subtitle?.let {
            Regex("S(\\d+)\\s*E(\\d+)", RegexOption.IGNORE_CASE).find(it)?.let { m ->
                val sNum = m.groupValues[1].toIntOrNull()
                val eNum = m.groupValues[2].toIntOrNull()
                if (sNum != null && eNum != null) sNum to eNum else null
            }
        }
    }
    var resolvedImdb by remember(entry.key) { mutableStateOf(entry.source?.imdbId) }
    val sources = rememberSources(entry.key, null, initiallyOpen = true) {
        val tmdbKey = app.store.settings.tmdbKey
        val title = series?.name ?: movie?.name ?: entry.title
        val year = series?.year ?: movie?.year
        val tmdbId = series?.tmdbId ?: movie?.tmdbId
        val info = app.tmdb.cachedOrDisk(tv, tmdbId, title, year)
            ?: tmdbKey.takeIf { it.isNotBlank() }?.let { app.tmdb.lookup(it, tv, tmdbId, title, year) }
        val imdbId = entry.source?.imdbId ?: app.tmdb.imdbId(tmdbKey, tv, info)
        resolvedImdb = imdbId
        val eps = if (tv && sid != null) {
            app.suggestions.loadEpisodesFor(sid, entry.streamId).orEmpty()
        } else emptyList()
        val ep = if (tv) eps.firstOrNull { "ep:${it.id}" == entry.key } else null
        val season = coords?.first ?: ep?.season
        val number = coords?.second ?: ep?.number
        SourcesLookup.Query(
            tv = tv,
            title = title,
            year = year,
            imdbId = imdbId,
            season = season,
            episode = number,
            iptv = iptvSource(if (tv) "e:${entry.streamId}" else "m:${entry.streamId}", entry.streamId, "$title ${entry.subtitle.orEmpty()}"),
            altTitles = app.tmdb.titles(tmdbKey, tv, info),
        )
    }
    SourcesSheet(
        sources,
        season = coords?.first,
        episode = coords?.second,
        playIptv = { playIptvForEntry(app, scope, ctx, entry, pos) },
        playResolved = { url, headers, label ->
            Playback.resumeFromSource(ctx, entry, pos, url, headers, label, imdbId = resolvedImdb)
        },
        onClose = onDismiss,
        onSourcePicked = { src, url, headers, label ->
            val saved = src.toSavedSource(resolvedImdb)
            val binge = saved.takeIf { !it.bingeGroup.isNullOrBlank() }
            if (!tv) {
                if (movie != null) {
                    Playback.movieFromSource(ctx, movie, movie.ext, pos, url, headers, label, sourceChoice = saved, imdbId = resolvedImdb)
                } else {
                    Playback.resumeFromSource(ctx, entry, pos, url, headers, label, sourceChoice = saved, imdbId = resolvedImdb)
                }
            } else {
                val all = if (sid != null) dev.relay.tv.data.UpNext.ordered(app.suggestions.episodesOf(sid).orEmpty()) else emptyList()
                val idx = all.indexOfFirst { "ep:${it.id}" == entry.key }
                if (series != null && idx >= 0) {
                    Playback.episodesFromSource(ctx, series, all, idx, pos, url, headers, label, sourceChoice = saved, bingeMatch = binge, imdbId = resolvedImdb)
                } else {
                    Playback.resumeFromSource(ctx, entry, pos, url, headers, label, sourceChoice = saved, bingeMatch = binge, imdbId = resolvedImdb)
                }
            }
        },
    )
}

