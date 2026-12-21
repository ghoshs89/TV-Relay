package dev.relay.tv.ui

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.ui.graphics.Color
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import dev.relay.tv.companion.CompanionDialog
import dev.relay.tv.data.ChannelGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.relay.tv.BuildConfig
import dev.relay.tv.RelayApp
import dev.relay.tv.data.HomeLayout
import dev.relay.tv.data.KeyText
import dev.relay.tv.data.KidsLimits
import dev.relay.tv.tv.WatchNext
import dev.relay.tv.data.Langs
import dev.relay.tv.player.SkipSizes
import dev.relay.tv.player.SleepTimer
import dev.relay.tv.data.AccountInfo
import dev.relay.tv.data.AppLog
import dev.relay.tv.data.Catalog
import dev.relay.tv.data.Profile
import dev.relay.tv.player.Playback
import dev.relay.tv.sync.SyncResult
import dev.relay.tv.sync.SyncStatusText
import dev.relay.tv.update.Updater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// The Settings tab and its dialogs.

private enum class Edit { TMDB, RATINGS, AUDIO, SUBS, UA, XMLTV }

private enum class SettingsPage(val title: String, val subtitle: String, val icon: ImageVector) {
    PLAYBACK("Playback & subtitles", "Auto-next, audio, subtitles, rewind", Icons.Filled.PlayArrow),
    LIBRARY("Library & guide", "Languages, TMDB, MDBList, Sources & add-ons", Icons.Filled.List),
    PROFILES("Profiles & parental controls", "Profiles, kids age limits, parent PIN", Icons.Filled.Person),
    ACCOUNT("Account & sync", "Playlist status, servers, device sync", Icons.Filled.AccountCircle),
    STORAGE("Storage & downloads", "Cache, download location, and offline playback", RelayIcons.Storage),
    APPEARANCE("Appearance", "Start screen and display preferences", Icons.Filled.Star),
    BACKUP("Backup & phone", "Export, restore, library management", RelayIcons.Backup),
    ABOUT("About & diagnostics", "Updates, logs, library report", Icons.Filled.Info),
    ADVANCED("Advanced playback", "Buffer, decoder, audio delay", RelayIcons.Tune),
}

private val TOP_SETTINGS_PAGES = SettingsPage.entries.filter { it != SettingsPage.ADVANCED }

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun SettingsTab() {
    val app = RelayApp.instance
    val store = app.store
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    store.version.intValue
    val s = store.settings
    val acc = store.account
    val current = app.session.profile

    var page by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    var restore by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    fun back() {
        restore = page
        page = if (page == SettingsPage.ADVANCED) SettingsPage.PLAYBACK else null
    }
    BackHandler(enabled = LocalFocusEnabled.current && page != null) { back() }

    var info by remember { mutableStateOf<AccountInfo?>(null) }
    var infoError by remember { mutableStateOf<String?>(null) }
    var edit by remember { mutableStateOf<Edit?>(null) }
    var confirmSignOut by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Profile?>(null) }
    var pinGate by remember { mutableStateOf(false) }
    var addingProfile by remember { mutableStateOf(false) }
    var tmdbStatus by remember { mutableStateOf<String?>(null) }
    var ratingsStatus by remember { mutableStateOf<String?>(null) }
    var viewingLog by remember { mutableStateOf(false) }
    var deviceReport by remember { mutableStateOf(false) }
    var logNote by remember { mutableStateOf<String?>(null) }
    var backupNote by remember { mutableStateOf<String?>(null) }
    var companion by remember { mutableStateOf(false) }
    // The key rows first ask how the key will arrive; "Send from my phone" opens the phone page.
    var phoneSources by remember { mutableStateOf(false) }
    var torboxOpen by remember { mutableStateOf(false) }
    var sourcePrefsOpen by remember { mutableStateOf(false) }
    var lipSync by remember { mutableStateOf(false) }
    var offsetDialog by remember { mutableStateOf(false) }
    var managingGroup by remember { mutableStateOf<ChannelGroup?>(null) }
    val ctx = LocalContext.current
    val guide = app.catalog.guide
    val newGroupPrompt = remember { mutableStateOf(false) }
    val gate = rememberParentGate()
    var parentPinDialog by remember { mutableStateOf(false) }
    var reportOpen by remember { mutableStateOf(false) }
    var sendingReport by remember { mutableStateOf(false) }
    var langsOpen by remember { mutableStateOf(false) }
    var homeOpen by remember { mutableStateOf(false) }
    var catsOpen by remember { mutableStateOf(false) }
    var limitsFor by remember { mutableStateOf<Profile?>(null) }
    var pinFor by remember { mutableStateOf<Profile?>(null) }
    var yearFor by remember { mutableStateOf<Profile?>(null) }
    var channelsFor by remember { mutableStateOf<Profile?>(null) }
    var approvalsFor by remember { mutableStateOf<Profile?>(null) }
    var syncSetup by remember { mutableStateOf(false) }
    var confirmStopSync by remember { mutableStateOf(false) }
    var joinSync by remember { mutableStateOf(false) }
    var addScreen by remember { mutableStateOf(false) }
    var removeScreen by remember { mutableStateOf(false) }
    var confirmNewKey by remember { mutableStateOf(false) }
    var confirmRestore by remember { mutableStateOf(false) }
    var syncNote by remember { mutableStateOf<String?>(null) }

    // Downloads: a folder chosen with Android's picker (a network drive shown by a file manager). Only offered where
    // the device has a picker.
    var driveTick by remember { mutableIntStateOf(0) }
    var storageOpen by remember { mutableStateOf(false) }
    var sendSmb by remember(current?.id) { mutableStateOf(false) }
    if (sendSmb && current?.kids == false) SendSmbDialog { sendSmb = false }
    if (storageOpen) DownloadStorageDialog({ storageOpen = false }) { driveTick++ }
    val canPickFolder = remember {
        !app.isTv() && ctx.packageManager.resolveActivity(android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT_TREE), 0) != null
    }
    var folderNote by remember { mutableStateOf<String?>(null) }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            ctx.contentResolver.takePersistableUriPermission(
                uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            store.settings = store.settings.copy(downloadDir = uri.toString())
            AppLog.i("Downloads", "A folder was chosen for downloads")
        } catch (e: Exception) {
            folderNote = "Couldn't keep access to that folder: ${e.message}"
        }
    }

    var exportBackup by remember { mutableStateOf(false) }
    var exportContents by remember { mutableStateOf<String?>(null) }
    var lockedBackup by remember { mutableStateOf<String?>(null) }
    var unlockedBackup by remember { mutableStateOf<dev.relay.tv.data.ProtectedBackup?>(null) }
    fun restoreFile(text: String, credentials: dev.relay.tv.data.SourceCredentials? = null) {
        backupNote = try {
            val result = store.importJson(text, credentials = credentials)
            app.catalog.applyCustom()
            Palette.neutral = store.settings.neutralTheme
            result.summary()
        } catch (e: Exception) {
            e.message ?: "Couldn't restore the backup."
        }
    }
    val createDoc = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val contents = exportContents
        exportContents = null
        if (uri == null || contents == null) return@rememberLauncherForActivityResult
        scope.launch {
            backupNote = try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    checkNotNull(ctx.contentResolver.openOutputStream(uri)).use { it.write(contents.toByteArray()) }
                }
                "Backup saved."
            } catch (_: Exception) {
                "Couldn't save the backup."
            }
        }
    }
    val openDoc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val text = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    checkNotNull(ctx.contentResolver.openInputStream(uri)).use { input ->
                        val data = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (data.size() + count > 48 * 1024 * 1024) error("The backup file is too large.")
                            data.write(buffer, 0, count)
                        }
                        data.toString(Charsets.UTF_8.name())
                    }
                }
                if (dev.relay.tv.data.BackupProtection.isProtected(text)) lockedBackup = text else restoreFile(text)
            } catch (e: Exception) {
                backupNote = e.message ?: "Couldn't open the backup."
            }
        }
    }

    if (exportBackup) ExportBackupDialog(
        onDismiss = { exportBackup = false },
        onCreate = { contents, encrypted ->
            exportBackup = false
            exportContents = contents
            try {
                createDoc.launch(if (encrypted) "relay-backup.relay" else "relay-backup.json")
            } catch (_: Exception) {
                exportContents = null
                backupNote = "No file picker on this device. Use Phone companion to download a standard backup."
            }
        },
    )
    lockedBackup?.let { contents ->
        UnlockBackupDialog(contents, { lockedBackup = null }) {
            lockedBackup = null
            unlockedBackup = it
        }
    }
    unlockedBackup?.let { backup ->
        RestoreCredentialsDialog(backup, { unlockedBackup = null }) { selected ->
            unlockedBackup = null
            restoreFile(backup.backup, selected)
        }
    }

    LaunchedEffect(page, acc) {
        if (page != SettingsPage.ACCOUNT || acc == null) return@LaunchedEffect
        info = null
        infoError = null
        try {
            info = app.api.authenticate()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            infoError = e.message
        }
    }

    val dateFmt = remember { SimpleDateFormat("d MMM yyyy", Locale.getDefault()) }
    val timeFmt = remember { SimpleDateFormat("d MMM, h:mm a", Locale.getDefault()) }
    val kidsLocked = current?.kids == true

    key(page) {
        val list = rememberLazyListState()
        val focus = remember { FocusRequester() }
        val inputMode = LocalInputModeManager.current
        val isTv = rememberIsTv()
        var targetFocused by remember { mutableStateOf(false) }
        // Return focus to the opener even when the viewer tapped it before using a remote.
        val observeTarget = Modifier
            .focusProperties { canFocus = true }
            .onFocusChanged { targetFocused = it.isFocused }
        LaunchedEffect(restore) {
            val target = if (page == null) restore?.let { TOP_SETTINGS_PAGES.indexOf(it).takeIf { i -> i >= 0 }?.plus(1) } else if (restore == null) 0 else 1
            if (target == null) return@LaunchedEffect
            if (list.layoutInfo.visibleItemsInfo.none { it.index == target }) list.scrollToItem(target)
            // Only a TV is switched to remote-style focus: on a phone or tablet that is being touched, forcing it
            // drew a focus ring on the row the viewer had just tapped. A phone with a keyboard keeps its mode.
            if (isTv) inputMode.requestInputMode(InputMode.Keyboard)
            else if (inputMode.inputMode != InputMode.Keyboard) return@LaunchedEffect
            repeat(30) {
                runCatching { focus.requestFocus() }
                if (targetFocused) return@LaunchedEffect
                delay(50)
            }
        }
        val compact = LocalConfiguration.current.screenWidthDp < 600
        LazyColumn(
            Modifier.fillMaxSize().fadeEdges(),
            state = list,
            contentPadding = PaddingValues(
                horizontal = if (compact) 16.dp else 36.dp,
                vertical = if (compact) 12.dp else 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 6.dp),
        ) {
            val currentPage = page
            if (currentPage != null) {
                item {
                    ListRow(
                        "‹  ${currentPage.title}", ::back,
                        key = "settings:back:${currentPage.name}",
                        modifier = if (restore == null) observeTarget else Modifier,
                        focusRequester = if (restore == null) focus else null, scaleOnFocus = 1f,
                    )
                }
            }
            when (currentPage) {
                null -> {
                    item { Section("Settings") }
                    items(TOP_SETTINGS_PAGES.size) { index ->
                        val category = TOP_SETTINGS_PAGES[index]
                        if (compact) {
                            Focusable(
                                onClick = { restore = null; page = category },
                                modifier = Modifier.fillMaxWidth().then(if (restore == category) observeTarget else Modifier),
                                key = "settings:${category.name}",
                                shape = RoundedCornerShape(10.dp),
                                focusRequester = if (restore == category) focus else null,
                                scaleOnFocus = 1.01f,
                            ) { f ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .background(if (f) Palette.surface2 else Palette.surface)
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(category.icon, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(category.title, color = Palette.text, fontSize = Type.body, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(category.subtitle, color = Palette.dim, fontSize = Type.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Text("›", color = Palette.dim, fontSize = Type.title)
                                }
                            }
                        } else {
                            // TV: label over its summary in one readable column, instead of the summary at the far
                            // right of a screen-wide row. A 1080p TV is 960 dp wide, so the column is capped at 640 dp
                            // (about two thirds of it); the cap comes before fillMaxWidth, which would otherwise fix
                            // the row at the full width.
                            Focusable(
                                onClick = { restore = null; page = category },
                                modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth().then(if (restore == category) observeTarget else Modifier),
                                key = "settings:${category.name}",
                                shape = RoundedCornerShape(8.dp),
                                focusRequester = if (restore == category) focus else null,
                                scaleOnFocus = 1f,
                            ) { f ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .background(if (f) Palette.surface2 else Color.Transparent)
                                        .defaultMinSize(minHeight = minTouch)
                                        .padding(horizontal = 14.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(category.icon, contentDescription = null, tint = Palette.text, modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(14.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(category.title, color = Palette.text, fontSize = Type.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(category.subtitle, color = Palette.dim, fontSize = Type.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
                SettingsPage.STORAGE -> {
                    item { StorageSettings(kidsLocked) }
                    item { Section("Downloads") }
                    item {
                        val ctx = LocalContext.current
                        // Reading each drive's free space touches the disk: done off the screen thread, so moving
                        // through Settings on a slow TV stick never waits on it.
                        val places by produceState<List<dev.relay.tv.data.DownloadPlace>?>(null, s.downloadDir, driveTick) {
                            value = withContext(Dispatchers.IO) { dev.relay.tv.data.DownloadCenter.places(ctx, s.downloadDir) }
                        }
                        val list = places
                        val chosen = list?.let { dev.relay.tv.data.DownloadPlaces.pick(it, s.downloadDir) }
                        Setting(
                            "Where downloads are saved",
                            when {
                                list == null -> "Looking at the drives…"
                                chosen == null && isTv -> "Choose a USB drive or add an SMB network folder."
                                chosen == null -> "Select to connect a drive or refresh storage."
                                else -> chosen.label + (if (isTv && s.downloadDir.startsWith(chosen.path + "/")) " · " + s.downloadDir.substringAfterLast('/') else "") +
                                    (if (chosen.freeBytes >= 0) " · ${String.format(java.util.Locale.US, "%.1f", chosen.freeBytes / 1e9)} GB free" else "") +
                                    if (list.size > 1) " · Select to switch" else ""
                            },
                            kidsLocked,
                        ) {
                            if (isTv) storageOpen = true
                            else if (list != null && list.size > 1) {
                                val next = list[(list.indexOf(chosen) + 1) % list.size]
                                store.settings = store.settings.copy(downloadDir = next.path)
                            } else driveTick++
                        }
                    }
                    if (!isTv && current?.kids == false) item {
                        Setting("Set up a TV network folder", "Send SMB credentials using a matching code", kidsLocked) {
                            gate.run("Parent PIN to set up a network folder") { sendSmb = true }
                        }
                    }
                    if (canPickFolder) {
                        item {
                            Setting(
                                "Choose a folder for downloads",
                                folderNote
                                    ?: if (dev.relay.tv.data.DownloadSinks.isTree(s.downloadDir)) "Using a chosen folder · Select to choose another"
                                    else "A network drive or any folder your file manager shows",
                                kidsLocked,
                            ) {
                                if (!app.isTv()) runCatching { pickFolder.launch(null) }.onFailure {
                                    folderNote = "Folder picker unavailable. Choose a connected drive instead."
                                }
                            }
                        }
                    }
                    item {
                        Setting("Pause downloads while watching", if (s.downloadPauseWhileWatching) "On" else "Off", kidsLocked) {
                            store.settings = s.copy(downloadPauseWhileWatching = !s.downloadPauseWhileWatching)
                        }
                    }
                    item {
                        Setting("Download on Wi-Fi only", if (s.downloadWifiOnly) "On (waits on mobile data)" else "Off", kidsLocked) {
                            store.settings = s.copy(downloadWifiOnly = !s.downloadWifiOnly)
                        }
                    }
                    item {
                        Setting("Delete a download after I've watched it", if (s.downloadDeleteWatched) "On" else "Off", kidsLocked) {
                            store.settings = s.copy(downloadDeleteWatched = !s.downloadDeleteWatched)
                        }
                    }
                    item {
                        val n = dev.relay.tv.data.DownloadCenter.list().size
                        val subtitle = when {
                            current?.kids == true -> "View available downloads"
                            n == 0 -> "Nothing downloaded yet"
                            else -> "$n title${if (n == 1) "" else "s"} · ${String.format(java.util.Locale.US, "%.1f", dev.relay.tv.data.DownloadCenter.usedBytes() / 1e9)} GB"
                        }
                        Setting("Open downloads", subtitle, false) {
                            dev.relay.tv.ui.Dest.DOWNLOADS.open(app.ui)
                        }
                    }
                }
                SettingsPage.PLAYBACK -> {
                    item {
                        val returning = restore == SettingsPage.ADVANCED
                        ListRow(
                            "Advanced playback",
                            onClick = { restore = null; page = SettingsPage.ADVANCED },
                            key = "settings:${SettingsPage.ADVANCED.name}",
                            modifier = if (returning) observeTarget else Modifier,
                            focusRequester = if (returning) focus else null, scaleOnFocus = 1f,
                        )
                    }
                    item { Section("Playback") }
                    if (WatchNext.supported(ctx)) {
                        item {
                            Setting(
                                "Continue watching on the TV home screen",
                                if (s.watchNext) "On · movies and episodes in progress (not kids profiles)" else "Off",
                                kidsLocked,
                            ) {
                                val on = !s.watchNext
                                store.settings = s.copy(watchNext = on)
                                if (!on) app.appScope.launch(Dispatchers.IO) { WatchNext.clear(ctx.applicationContext) }
                            }
                        }
                    }
                    item {
                        Setting("Play next episode automatically", if (s.autoNext) "On" else "Off", false) {
                            store.settings = s.copy(autoNext = !s.autoNext)
                        }
                    }
                    item {
                        Setting(
                            "Audio language order",
                            s.audioLangs.ifBlank { "Follow my languages (" + app.session.langOrder(s).take(3).joinToString(", ") { Langs.label(it) } + ")" },
                            false,
                        ) { edit = Edit.AUDIO }
                    }
                    item { Setting("Subtitle languages", s.subtitleLang.ifBlank { "Off" }, false) { edit = Edit.SUBS } }
                    item {
                        Setting("Jump back (Left key)", SkipSizes.label(SkipSizes.clean(s.skipBackSec, SkipSizes.DEFAULT_BACK)), false) {
                            store.settings = s.copy(skipBackSec = SkipSizes.next(SkipSizes.clean(s.skipBackSec, SkipSizes.DEFAULT_BACK)))
                        }
                    }
                    item {
                        Setting("Jump forward (Right key)", SkipSizes.label(SkipSizes.clean(s.skipForwardSec, SkipSizes.DEFAULT_FORWARD)), false) {
                            store.settings = s.copy(skipForwardSec = SkipSizes.next(SkipSizes.clean(s.skipForwardSec, SkipSizes.DEFAULT_FORWARD)))
                        }
                    }
                    item {
                        val sleep = SleepTimer.clean(s.sleepMinutes)
                        Setting("Sleep timer", if (sleep == 0) "Off" else "${SleepTimer.label(sleep)} after playback starts (press a key in the last minute to add more)", false) {
                            store.settings = s.copy(sleepMinutes = SleepTimer.next(sleep))
                        }
                    }
                    item {
                        Setting("Ask \"Are you still watching?\"", if (s.askStillWatching) "On (after 3 episodes in a row or 4 hours of live TV)" else "Off", false) {
                            store.settings = s.copy(askStillWatching = !s.askStillWatching)
                        }
                    }
                    item {
                        val caps = listOf(0, 128, 256, 512, 1024)
                        val curCap = if (!s.timeshift) 0 else if (s.timeshiftMaxMb in caps) s.timeshiftMaxMb else 256
                        Setting("Pause & rewind live TV (buffer cap)", timeshiftCapLabel(curCap), false) {
                            val idx = caps.indexOf(curCap).let { if (it < 0) 2 else it }
                            val nextMb = caps[(idx + 1) % caps.size]
                            store.settings = s.copy(timeshift = nextMb > 0, timeshiftMaxMb = nextMb)
                        }
                    }
                    if (s.timeshift) {
                        item {
                            Setting("Rewind buffer window", "${s.timeshiftMinutes} minutes (deleted on exit)", false) {
                                store.settings = s.copy(
                                    timeshiftMinutes = when (s.timeshiftMinutes) {
                                        15 -> 30
                                        30 -> 60
                                        else -> 15
                                    },
                                )
                            }
                        }
                    }
                    item {
                        Setting("Start on last channel", if (s.startOnLastChannel) "On" else "Off", false) {
                            store.settings = s.copy(startOnLastChannel = !s.startOnLastChannel)
                        }
                    }
                    item {
                        Setting("Source preferences", sourcePrefsSummary(s), false) {
                            sourcePrefsOpen = true
                        }
                    }
                    item { Section("Subtitles") }
                    item {
                        Setting("OpenSubtitles v3", if (s.openSubtitlesV3)
                            "On · Sends the IMDb ID and episode numbers only when you search for subtitles"
                            else "Off · Search installed subtitle add-ons only", kidsLocked) {
                            store.settings = s.copy(openSubtitlesV3 = !s.openSubtitlesV3)
                        }
                    }
                    item {
                        Setting("Size", SUB_SIZES[s.subSize.coerceIn(0, 3)], false) {
                            store.settings = s.copy(subSize = (s.subSize + 1) % 4)
                        }
                    }
                    item {
                        Setting("Colour", if (s.subYellow) "Yellow" else "White", false) {
                            store.settings = s.copy(subYellow = !s.subYellow)
                        }
                    }
                    item {
                        Setting("Background", if (s.subBox) "Dark box" else "Outline only", false) {
                            store.settings = s.copy(subBox = !s.subBox)
                        }
                    }
                }
                SettingsPage.LIBRARY -> {
                    item {
                        Setting("My languages", app.session.langOrder(s).joinToString(" · ") { Langs.label(it) }, false) { langsOpen = true }
                    }
                    item {
                        val rows = HomeLayout.resolve(current?.homeRows, app.session.langFeatured(s))
                        Setting("Home screen", "${rows.size} rows" + if (current?.homeRows == null) " (default)" else "", false) { homeOpen = true }
                    }
                    item {
                        Setting("Manage categories", if (s.hiddenCats.isEmpty()) "Hide, show or pin categories" else "${s.hiddenCats.size} hidden", kidsLocked) {
                            catsOpen = true
                        }
                    }
                    item {
                        Setting("Set up my library again", "Languages and Live TV countries", kidsLocked) { nav.push(Route.Setup) }
                    }
                    item {
                        Setting("TMDB API key (optional)", tmdbStatus ?: if (s.tmdbKey.isBlank()) "Not set" else "Set", kidsLocked) {
                            gate.run("Parent PIN to change the TMDB key") { edit = Edit.TMDB }
                        }
                    }
                    item {
                        Setting(
                            "Ratings and MDBList sync (MDBList key)",
                            ratingsStatus ?: if (s.ratingsKey.isBlank()) "Not set" else "Set · ${app.ratings.cache.usedToday} lookups today",
                            kidsLocked,
                        ) { gate.run("Parent PIN to change the MDBList key") { edit = Edit.RATINGS } }
                    }
                    item {
                        Setting(
                            "Sources & add-ons (optional)",
                            when {
                                s.torboxKey.isBlank() && s.addonUrls.isEmpty() -> "Not set · streams, catalogs, and subtitles"
                                else -> listOfNotNull(if (s.torboxKey.isNotBlank()) "TorBox signed in" else null, if (s.addonUrls.isNotEmpty()) "${s.addonUrls.size} add-on(s)" else null).joinToString(" · ")
                            },
                            kidsLocked,
                        ) { gate.run("Parent PIN for Sources & add-ons") { torboxOpen = true } }
                    }
                    item {
                        Setting("Set up sources with a phone", "Transfer add-ons and API keys over your local network", kidsLocked) {
                            gate.run("Parent PIN to set up sources") { phoneSources = true }
                        }
                    }
                    if (s.ratingsKey.isNotBlank()) {
                        item {
                            val who = dev.relay.tv.data.MdbProfile.pick(store.profiles, s.mdbSyncProfile)
                                ?.let { id -> store.profiles.firstOrNull { it.id == id }?.name }
                            Setting(
                                "Send watched and thumbs to MDBList",
                                if (who == null) "Off" else "From $who's profile · ${store.mdbOutbox().size} waiting",
                                kidsLocked,
                            ) {
                                // Cycles through the grown-up profiles, then off: a kids profile never sends anything.
                                val options = listOf("off") + store.profiles.filter { !it.kids }.map { it.id }
                                val current = dev.relay.tv.data.MdbProfile.pick(store.profiles, s.mdbSyncProfile) ?: "off"
                                val next = options[(options.indexOf(current) + 1) % options.size]
                                store.settings = s.copy(mdbSyncProfile = next)
                                if (next != "off") dev.relay.tv.data.MarkActions.kick(2_000L)
                            }
                        }
                        item {
                            Setting("Scores on posters", if (s.posterScores) "On (titles you've opened)" else "Off", false) {
                                store.settings = s.copy(posterScores = !s.posterScores)
                            }
                        }
                    }
                    item { Section("Channels & guide") }
                    item {
                        Setting("Create a channel group", "${store.channelCustom.groups.size} group(s)", kidsLocked) {
                            edit = null
                            newGroupPrompt.value = true
                        }
                    }
                    store.channelCustom.groups.forEach { g ->
                        item { Setting("Group: ${g.name}", "${g.channelIds.size} channels", kidsLocked) { managingGroup = g } }
                    }
                    item {
                        Setting(
                            "External guide (XMLTV) URL",
                            if (s.xmltvUrl.isBlank()) "Not set (optional)" else (guide?.status ?: "Set"),
                            kidsLocked,
                        ) { edit = Edit.XMLTV }
                    }
                    if (s.xmltvUrl.isNotBlank()) {
                        item {
                            Setting("Refresh external guide", "", false) {
                                app.appScope.launch { app.catalog.refreshGuideIfNeeded(force = true) }
                            }
                        }
                    }
                    item { Setting("Guide time offset", offsetLabel(s.epgOffsetMin), false) { offsetDialog = true } }
                    item {
                        val n = app.catalog.versionGroupCount
                        Setting(
                            "Show each channel once",
                            if (s.mergeVariants) "On · $n channels have more than one version (HD, FHD, backup)" else "Off · every version listed",
                            false,
                        ) { store.settings = s.copy(mergeVariants = !s.mergeVariants) }
                    }
                    item {
                        Setting(
                            "Search the whole TV guide",
                            when {
                                s.xmltvUrl.isNotBlank() -> "Uses your external guide"
                                s.fullGuideSearch -> "On · your languages and favourites (${guide?.status ?: "downloading"})"
                                else -> "Off · finds what's on channels you've browsed"
                            },
                            kidsLocked,
                        ) {
                            if (s.xmltvUrl.isNotBlank()) return@Setting
                            val on = !s.fullGuideSearch
                            store.settings = s.copy(fullGuideSearch = on)
                            if (on) {
                                app.appScope.launch { app.catalog.refreshGuideIfNeeded(force = true) }
                            } else if (guide?.source == Catalog.PROVIDER_GUIDE) {
                                guide?.clear()
                                app.catalog.clearGuideCache()
                            }
                        }
                    }
                    item {
                        val n = store.reminders.size
                        Setting("Programme reminders", if (n == 0) "None set · set them from the guide grid" else "$n set · clear all", false) {
                            if (n > 0) store.reminders = emptyList()
                        }
                    }
                }
                SettingsPage.PROFILES -> {
                    item {
                        Setting("Switch profile", current?.name ?: "", false) {
                            val leave = {
                                val approval = app.session.profileSwitchLock(store)
                                app.session.profile = null
                                app.ui = UiState()
                                nav.openProfilePicker(approval)
                            }
                            if (app.session.profileSwitchLock(store) != null) {
                                gate.run("Parent PIN to leave the kids profile", leave)
                            } else {
                                leave()
                            }
                        }
                    }
                    item { Setting("Add a profile", "", kidsLocked) { gate.run("Parent PIN to add a profile") { addingProfile = true } } }
                    store.profiles.filter { it.id != current?.id }.forEach { p ->
                        item {
                            Setting("Remove profile \"${p.name}\"", if (p.kids) "Kids" else "", kidsLocked, danger = true) {
                                gate.run("Parent PIN to remove a profile") { deleting = p }
                            }
                        }
                    }
                    store.profiles.forEach { p ->
                        item {
                            Setting("PIN for ${p.name}", if (p.pin.isNullOrEmpty()) "None" else "Set", kidsLocked) {
                                gate.run("Parent PIN to change a profile PIN") { pinFor = p }
                            }
                        }
                    }
                    store.profiles.filter { it.kids }.forEach { p ->
                        item {
                            Setting(
                                "Year of birth for ${p.name}",
                                if (p.birthYear == 0) "Not set: this profile shows nothing until it is" else dev.relay.tv.data.KidsAge.birthYearLabel(p.birthYear),
                                kidsLocked && !store.hasParentPin,
                            ) {
                                gate.run("Parent PIN to set the year of birth") { yearFor = p }
                            }
                        }
                        item {
                            Setting(
                                "Live TV channels for ${p.name}",
                                if (p.kidsChannels.isEmpty()) "None: Live TV is empty on this profile" else "${p.kidsChannels.size / 2} allowed",
                                kidsLocked && !store.hasParentPin,
                            ) {
                                gate.run("Parent PIN to choose channels") { channelsFor = p }
                            }
                        }
                        item {
                            Setting(
                                "Approve titles for ${p.name}",
                                "Films and series without an age certificate: ${p.kidsApproved.size} approved",
                                kidsLocked && !store.hasParentPin,
                            ) {
                                gate.run("Parent PIN to approve titles") { approvalsFor = p }
                            }
                        }
                        item {
                            // On the kids profile itself this needs a parent PIN to exist, or a child could change it.
                            Setting(
                                "Viewing time for ${p.name}",
                                KidsLimits.describe(p.dailyLimitMin, p.bedtime, p.wakeTime),
                                kidsLocked && !store.hasParentPin,
                            ) { gate.run("Parent PIN for viewing time") { limitsFor = p } }
                        }
                    }
                    item {
                        Setting("Parent PIN", if (store.hasParentPin) "Set · change or remove" else "Not set", kidsLocked) {
                            gate.run("Current parent PIN") { parentPinDialog = true }
                        }
                    }
                    item {
                        Setting(
                            "Hide adult categories for all profiles",
                            if (s.hideAdult) "On" else "Off",
                            kidsLocked,
                        ) {
                            if (!s.hideAdult) {
                                store.settings = s.copy(hideAdult = true)
                            } else if (store.hasParentPin) {
                                gate.run("Parent PIN to show adult categories") {
                                    store.settings = store.settings.copy(hideAdult = false)
                                }
                            } else if (!current?.pin.isNullOrEmpty()) {
                                pinGate = true
                            } else {
                                store.settings = s.copy(hideAdult = false)
                            }
                        }
                    }
                }
                SettingsPage.ACCOUNT -> {
                    item { Info("Playlist", acc?.name ?: "Not signed in") }
                    item {
                        Info(
                            "Status",
                            info?.status ?: infoError?.let { "Unreachable ($it)" } ?: "Checking…",
                        )
                    }
                    item {
                        val exp = info?.expires
                        Info(
                            "Expires",
                            when {
                                exp == null -> if (info != null) "Unlimited" else "…"
                                else -> {
                                    val days = ((exp * 1000 - System.currentTimeMillis()) / 86_400_000L)
                                    "${dateFmt.format(Date(exp * 1000))}  (${if (days >= 0) "$days days left" else "expired"})"
                                }
                            },
                        )
                    }
                    item {
                        val i = info
                        Info("Connections", if (i?.maxConnections != null) "${i.activeConnections ?: 0} in use of ${i.maxConnections}" else "…")
                    }
                    item {
                        val inUse = app.api.host
                        Info(
                            "Server in use",
                            if (inUse != null) "$inUse (${acc?.netOf(inUse)?.label ?: dev.relay.tv.data.HostNet.ANY.label})"
                            else acc?.hosts?.firstOrNull() ?: "None",
                        )
                    }
                    item { Info("VPN", dev.relay.tv.net.VpnWatch.describe(app.vpnWatch.vpnOn).replaceFirstChar { it.uppercase() }) }
                    // One row per server, in saved order (so a row doesn't move when pressed). Pressing a row changes
                    // which network it is marked for; Relay then tries the servers that suit the network first.
                    if (acc != null) {
                        val now = app.api.health.clock()
                        val inUse = app.api.host
                        for (st in app.api.health.snapshot(acc.hosts)) {
                            item(key = "srv:${st.host}") {
                                Setting(
                                    if (st.host == inUse) "${st.host} (in use)" else st.host,
                                    "${acc.netOf(st.host).label.replaceFirstChar { it.uppercase() }} · ${dev.relay.tv.data.ServerText.status(st, now)}",
                                    kidsLocked,
                                ) {
                                    gate.run("Parent PIN to change servers") {
                                        val cur = store.account ?: return@run
                                        val next = cur.netOf(st.host).next()
                                        val nets = cur.hosts.associateWith { cur.netOf(it) } + (st.host to next)
                                        val updated = cur.copy(hostNets = dev.relay.tv.data.Account.netsFor(cur.hosts, nets))
                                        store.editAccount(updated)
                                        app.api.account = updated
                                        AppLog.i("Api", "Server ${st.host} now marked for ${next.label}")
                                    }
                                }
                            }
                        }
                    }
                    item {
                        Setting(
                            "Refresh channels and library",
                            if (app.catalog.loading) app.catalog.progress?.text ?: "Refreshing…"
                            else "Last updated ${if (app.catalog.updatedAt > 0) timeFmt.format(Date(app.catalog.updatedAt)) else "never"}" +
                                (app.catalog.error?.let { " · $it" } ?: ""),
                            locked = false,
                        ) {
                            if (app.catalog.loading) return@Setting
                            AppLog.i("Catalog", "Refresh requested from Settings")
                            // App scope: the refresh keeps going if you leave Settings.
                            app.appScope.launch { app.catalog.load(force = true) }
                        }
                    }
                    item {
                        Setting("Change servers or login", "${acc?.hosts?.size ?: 0} server(s) saved", kidsLocked) {
                            gate.run("Parent PIN to change servers") { nav.push(Route.Login) }
                        }
                    }
                    item { Section("Sync between screens") }
                    val migrationNotice = app.sync.migrationNotice
                    if (migrationNotice != null) {
                        item { Info("Sync paused", migrationNotice) }
                        item {
                            Setting("Stop syncing on this screen", "Keeps everything here", kidsLocked, danger = true) {
                                gate.run("Parent PIN to stop syncing") { confirmStopSync = true }
                            }
                        }
                    } else if (!app.sync.enabled) {
                        item {
                            Setting("Turn on sync", "Off · same favourites, history and settings on every screen", kidsLocked) {
                                gate.run("Parent PIN to set up sync") { syncSetup = true }
                            }
                        }
                        item {
                            Setting("Join sync from another screen", "Already syncing on another screen? Add this one to it", kidsLocked) {
                                gate.run("Parent PIN to join sync") { joinSync = true }
                            }
                        }
                    } else {
                        item {
                            Setting("Replace GitHub token", "Enter a new token on this device", kidsLocked) {
                                gate.run("Parent PIN to replace the sync token") { syncSetup = true }
                            }
                        }
                        val st = app.sync.status
                        item {
                            Info(
                                "Sync",
                                SyncStatusText.line(st.result, st.message, st.lastOk, System.currentTimeMillis()) + when {
                                    st.running -> " · syncing…"
                                    app.sync.pendingChanges -> " · changes pending"
                                    else -> ""
                                },
                            )
                        }
                        if (st.note.isNotEmpty()) item { Info("Last change", st.note) }
                        item {
                            Setting("Sync now", "", kidsLocked) { app.sync.runNow() }
                        }
                        item {
                            val me = store.deviceId
                            val now = System.currentTimeMillis()
                            Info(
                                "Screens",
                                if (st.screens.isEmpty()) "This screen" else st.screens.joinToString("\n") {
                                    "${it.name}${if (it.id == me) " (this screen)" else ""} · ${SyncStatusText.ago(now - it.seen)}"
                                },
                            )
                        }
                        if (st.result == SyncResult.WrongKey || st.result == SyncResult.Refused || st.result == SyncResult.NotFound) {
                            item {
                                Setting("Join again from another screen", "For a new key or a new token", kidsLocked) {
                                    gate.run("Parent PIN to join sync") { joinSync = true }
                                }
                            }
                        }
                        item {
                            Setting("Add a screen", "Another TV or phone joins this household", kidsLocked) {
                                gate.run("Parent PIN to add a screen") { addScreen = true }
                            }
                        }
                        if (st.screens.any { it.id != store.deviceId }) {
                            item {
                                Setting("Remove a screen", "Takes it off the list", kidsLocked) {
                                    gate.run("Parent PIN to remove a screen") { removeScreen = true }
                                }
                            }
                        }
                        item {
                            Setting("New household key", "Locks out a lost or sold screen", kidsLocked, danger = true) {
                                gate.run("Parent PIN to make a new household key") { confirmNewKey = true }
                            }
                        }
                        syncNote?.let { n -> item { Info("", n) } }
                        item {
                            Setting("Stop syncing on this screen", "Keeps everything here", kidsLocked, danger = true) {
                                gate.run("Parent PIN to stop syncing") { confirmStopSync = true }
                            }
                        }
                    }
                    item {
                        Setting("Sign out and remove playlist", "", kidsLocked, danger = true) {
                            gate.run("Parent PIN to sign out") { confirmSignOut = true }
                        }
                    }
                }
                SettingsPage.APPEARANCE -> {
                    item {
                        Setting("Theme", if (s.neutralTheme) "Neutral black" else "Navy", false) {
                            val next = !s.neutralTheme
                            store.settings = s.copy(neutralTheme = next)
                            Palette.neutral = next
                        }
                    }

                    item {
                        Setting(
                            "Keyboard",
                            when (s.keyboard) {
                                "relay" -> "Relay keyboard"
                                "system" -> "System keyboard"
                                else -> "Auto (Relay on TVs, system on phones)"
                            },
                            false,
                        ) {
                            store.settings = s.copy(
                                keyboard = when (s.keyboard) {
                                    "auto" -> "relay"
                                    "relay" -> "system"
                                    else -> "auto"
                                },
                            )
                        }
                    }
                    item {
                        Setting(
                            "Start screen",
                            when (s.startScreen) {
                                "live" -> "Live TV"
                                "guide" -> "Live TV guide"
                                else -> "Home"
                            },
                            false,
                        ) {
                            store.settings = s.copy(
                                startScreen = when (s.startScreen) {
                                    "home" -> "live"
                                    "live" -> "guide"
                                    else -> "home"
                                },
                            )
                        }
                    }
                }
                SettingsPage.BACKUP -> {
                    item {
                        Setting("Phone companion", "Manage the library, logs and backups from your phone", kidsLocked) {
                            gate.run("Parent PIN for the phone companion") { companion = true }
                        }
                    }
                    item {
                        Setting("Back up to a file", "API keys and add-ons are excluded by default", kidsLocked) {
                            gate.run("Parent PIN to export a backup") { exportBackup = true }
                        }
                    }
                    item {
                        Setting("Restore from a file", "", kidsLocked) {
                            gate.run("Parent PIN to restore a backup") {
                                if (app.sync.enabled) {
                                    confirmRestore = true
                                } else {
                                    try {
                                        openDoc.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                                    } catch (e: Exception) {
                                        backupNote = "No file picker on this device. Use Phone companion instead."
                                    }
                                }
                            }
                        }
                    }
                    backupNote?.let { n -> item { Info("", n) } }
                }
                SettingsPage.ABOUT -> {
                    item { Info("Version", "Relay ${BuildConfig.VERSION_NAME}") }
                    item {
                        Info(
                            "Logos and badges",
                            "Rating logos and quality badges are trademarks of their owners; Relay isn't affiliated with them. Credits are in docs/THIRD-PARTY-ASSETS.md in Relay's repository.",
                        )
                    }
                    item {
                        Setting("Check for app updates", updateStatusText(), false) {
                            Updater.dialogOpen = true
                            if (Updater.pending == null && !Updater.busy) {
                                scope.launch { Updater.check(app.http, includePrereleases = s.includePrereleases) }
                            }
                        }
                    }
                    item {
                        Setting(
                            "Update channel",
                            if (s.includePrereleases) "Stable and beta pre-releases" else "Stable only",
                            kidsLocked,
                        ) {
                            gate.run("Parent PIN to change update channel") {
                                val next = !s.includePrereleases
                                store.settings = s.copy(includePrereleases = next)
                                Updater.announcedCode = 0
                                scope.launch { Updater.check(app.http, quiet = true, includePrereleases = next) }
                            }
                        }
                    }
                    item { Section("Privacy & usage") }
                    item {
                        Setting(
                            "Share anonymous usage stats",
                            if (s.shareUsageStats) {
                                "On · sends a random ID, app version, TV/phone model, daily watch minutes & crash count"
                            } else {
                                "Off · nothing is sent automatically"
                            },
                            kidsLocked,
                        ) {
                            gate.run("Parent PIN to change usage stats") {
                                val next = !s.shareUsageStats
                                store.settings = s.copy(shareUsageStats = next)
                                app.telemetry.onOptInChanged(next)
                            }
                        }
                    }
                    item {
                        Info(
                            "Never collected",
                            "Logins, passwords, provider server URLs, IP addresses, profiles, search history, or which channels, movies or episodes you watch.",
                        )
                    }
                    item { Section("Diagnostics") }
                    if (app.telemetry.configured) {
                        item {
                            Setting(
                                "Send diagnostic report",
                                "Uploads logs directly and returns a short #code (logins and server URLs stripped)",
                                kidsLocked,
                            ) { sendingReport = true }
                        }
                    }
                    item {
                        val until = s.logUntil
                        val on = until > System.currentTimeMillis()
                        Setting(
                            "Save detailed logs",
                            if (on) "On until ${timeFmt.format(Date(until))} · ${AppLog.diskBytes() / 1024} KB"
                            else "Off · important lines are always kept (${AppLog.diskBytes() / 1024} KB)",
                            kidsLocked,
                        ) {
                            val next = if (on) 0L else System.currentTimeMillis() + AppLog.SAVE_WINDOW_MS
                            AppLog.saveUntil = next
                            store.settings = s.copy(logUntil = next)
                            AppLog.i("App", if (next > 0) "Detailed logging on for 24h" else "Detailed logging off")
                        }
                    }
                    item { Setting("View recent activity", "${AppLog.recent().size} lines", kidsLocked) { viewingLog = true } }
                    item { Setting("Library and language report", "What Relay recognised in your playlist", kidsLocked) { reportOpen = true } }
                    item {
                        val crash = AppLog.lastCrash()
                        val how = if (rememberIsTv()) "On a TV: Backup & phone → Phone companion → Download logs" else ""
                        Setting("Share logs", listOfNotNull(crash?.let { "Includes crash from ${timeFmt.format(Date(it))}" }, how.ifEmpty { null }).joinToString(" · "), kidsLocked) {
                            scope.launch { logNote = LogShare.share(ctx) }
                        }
                    }
                    item {
                        Setting("Clear logs", "", kidsLocked) {
                            AppLog.clear()
                            logNote = "Logs cleared."
                        }
                    }
                    logNote?.let { n -> item { Info("", n) } }
                    item {
                        Info(
                            "Log folder",
                            (AppLog.directory?.absolutePath ?: "unavailable") + "  (max ~1 MB; detail lines auto-off after 24 h)",
                        )
                    }
                }
                SettingsPage.ADVANCED -> {
                    item {
                        Setting("Live stream format", if (s.liveExt == "ts") "MPEG-TS (most compatible)" else "HLS (m3u8)", false) {
                            val next = if (s.liveExt == "ts") "m3u8" else "ts"
                            store.settings = s.copy(liveExt = next)
                            dev.relay.tv.data.AppLog.i("Settings", "User set liveExt=$next")
                        }
                    }
                    item { Setting("Player user agent", s.userAgent, kidsLocked) { edit = Edit.UA } }
                    item {
                        val mode = dev.relay.tv.player.FrameRateMode.of(s)
                        Setting("Match TV refresh rate to video", dev.relay.tv.player.FrameRateMode.label(mode), false) {
                            val next = dev.relay.tv.player.FrameRateMode.next(mode)
                            store.settings = s.copy(frameRateMode = next)
                            dev.relay.tv.data.AppLog.i("Settings", "User set frameRateMode=$next")
                        }
                    }
                    item {
                        Setting(
                            "Audio output",
                            when (s.audioOutput) {
                                "ffmpeg" -> "Relay's decoders first (when the TV's own sound is broken)"
                                "stereo" -> "Stereo (mix surround down to two channels)"
                                else -> "Auto (Dolby and DTS to a receiver that takes them)"
                            },
                            false,
                        ) {
                            val next = when (s.audioOutput) { "auto" -> "ffmpeg"; "ffmpeg" -> "stereo"; else -> "auto" }
                            store.settings = s.copy(audioOutput = next)
                            dev.relay.tv.data.AppLog.i("Settings", "User set audioOutput=$next")
                        }
                    }
                    item {
                        Setting("Night mode (quieter loud scenes, clearer dialogue)", if (s.nightMode) "On" else "Off", false) {
                            val next = !s.nightMode
                            store.settings = s.copy(nightMode = next)
                            dev.relay.tv.data.AppLog.i("Settings", "User set nightMode=$next")
                        }
                    }
                    item {
                        Setting("Volume boost", if (s.volumeBoostDb == 0) "Off" else "+${s.volumeBoostDb} dB", false) {
                            val next = when (s.volumeBoostDb) { 0 -> 3; 3 -> 6; 6 -> 9; else -> 0 }
                            store.settings = s.copy(volumeBoostDb = next)
                            dev.relay.tv.data.AppLog.i("Settings", "User set volumeBoostDb=$next")
                        }
                    }
                    item {
                        Setting("What this device can play", "Decoders, the screen's HDR, and the sound formats your TV or receiver takes", false) {
                            deviceReport = true
                        }
                    }
                    item {
                        Setting(
                            "Dolby Vision",
                            when (s.dolbyVision) {
                                "hevc" -> "Play as HDR10 (for TVs with faulty Dolby Vision)"
                                "off" -> "Dolby Vision decoder only"
                                else -> "Auto (HDR10 when the TV has no Dolby Vision)"
                            },
                            false,
                        ) {
                            val next = when (s.dolbyVision) { "auto" -> "hevc"; "hevc" -> "off"; else -> "auto" }
                            store.settings = s.copy(dolbyVision = next)
                            dev.relay.tv.data.AppLog.i("Settings", "User set dolbyVision=$next")
                        }
                    }
                    item {
                        Setting(
                            "Hardware tunneling",
                            if (s.tunneling) "On (TVs only; not with lip-sync, boost, night mode or stereo)" else "Off",
                            false,
                        ) {
                            val next = !s.tunneling
                            store.settings = s.copy(tunneling = next)
                            dev.relay.tv.data.AppLog.i("Settings", "User set tunneling=$next")
                        }
                    }
                    item {
                        Setting("Show stream info when playback starts", if (s.showStreamInfo) "On, 5 seconds" else "Off", false) {
                            val next = !s.showStreamInfo
                            store.settings = s.copy(showStreamInfo = next)
                            dev.relay.tv.data.AppLog.i("Settings", "User set showStreamInfo=$next")
                        }
                    }
                    item { Setting("Lip-sync adjustment", lipSyncLabel(s.audioDelayMs), false) { lipSync = true } }
                }
            }
        }
    }

    if (companion) CompanionDialog(onDismiss = { companion = false })
    if (syncSetup) SyncCredentialsDialog(onDismiss = { syncSetup = false })
    if (joinSync) {
        JoinSyncDialog(onDismiss = { joinSync = false }, onJoined = { joinSync = false; app.appScope.launch { app.catalog.load() } })
    }
    if (addScreen) AddScreenDialog(onDismiss = { addScreen = false })
    if (removeScreen) {
        RemoveScreenDialog(
            screens = app.sync.status.screens.filter { it.id != store.deviceId },
            onDismiss = { removeScreen = false },
            onPick = { sc ->
                removeScreen = false
                app.appScope.launch {
                    syncNote = if (app.sync.removeScreen(sc.id)) "${sc.name} was taken off the list." else "Couldn't reach the sync file. Try again in a moment."
                }
            },
        )
    }
    if (confirmNewKey) {
        ConfirmDialog(
            "Make a new household key?",
            "The sync file is sealed again with a new key, so a lost or sold screen that still has the old key can no longer open it. " +
                "Every other screen, including the ones you still use, stops syncing until you add it again (Settings, Sync between screens, Add a screen). " +
                "To keep a lost screen out for good, also make a new GitHub token and delete the old one in GitHub, because the old token " +
                "can still change the file even though it can't read it.",
            "Make a new key",
            onDismiss = { confirmNewKey = false },
            onConfirm = {
                confirmNewKey = false
                app.appScope.launch {
                    syncNote = app.sync.newHouseholdKey() ?: "New key made. Add your other screens again with Add a screen."
                }
            },
        )
    }
    if (confirmRestore) {
        ConfirmDialog(
            "Restore while syncing?",
            "What you restore will spread to your other screens, because sync treats it as a change made here. " +
                "To restore on this screen only, stop syncing first, restore, and join again afterwards.",
            "Choose a file",
            onDismiss = { confirmRestore = false },
            onConfirm = {
                confirmRestore = false
                try {
                    openDoc.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                } catch (e: Exception) {
                    backupNote = "No file picker on this device. Use Phone companion instead."
                }
            },
        )
    }
    if (confirmStopSync) {
        ConfirmDialog(
            "Stop syncing on this screen?",
            "Everything stays on this screen. It forgets the repository, the token and the key, and leaves the list of screens. " +
                "The other screens keep syncing with each other.",
            "Stop syncing",
            onDismiss = { confirmStopSync = false },
            onConfirm = {
                confirmStopSync = false
                app.appScope.launch { app.sync.stop() }
            },
        )
    }
    if (phoneSources) {
        if (rememberIsTv()) ReceiveSourcesDialog { phoneSources = false }
        else SendSourcesDialog(onDismiss = { phoneSources = false })
    }
    if (torboxOpen) TorBoxDialog(onDismiss = { torboxOpen = false })
    if (sourcePrefsOpen) SourcePreferencesDialog(onDismiss = { sourcePrefsOpen = false })
    if (lipSync) {
        StepperDialog(
            title = "Lip-sync adjustment",
            value = lipSyncLabel(s.audioDelayMs),
            hint = "If speech comes after lips move (common with soundbars), increase. If it comes before, decrease. " +
                "Applies from the next video you start.",
            onMinus = { store.settings = store.settings.let { it.copy(audioDelayMs = (it.audioDelayMs - 25).coerceAtLeast(-500)) } },
            onPlus = { store.settings = store.settings.let { it.copy(audioDelayMs = (it.audioDelayMs + 25).coerceAtMost(500)) } },
            onReset = { store.settings = store.settings.copy(audioDelayMs = 0) },
            onDismiss = { lipSync = false },
        )
    }
    if (offsetDialog) {
        StepperDialog(
            title = "Guide time offset",
            value = offsetLabel(s.epgOffsetMin),
            hint = "Shifts guide times if they're consistently early or late. Catch-up still uses the provider's times.",
            onMinus = {
                store.settings = store.settings.let { it.copy(epgOffsetMin = (it.epgOffsetMin - 30).coerceAtLeast(-720)) }
                app.catalog.clearGuideCache()
            },
            onPlus = {
                store.settings = store.settings.let { it.copy(epgOffsetMin = (it.epgOffsetMin + 30).coerceAtMost(720)) }
                app.catalog.clearGuideCache()
            },
            onReset = {
                store.settings = store.settings.copy(epgOffsetMin = 0)
                app.catalog.clearGuideCache()
            },
            onDismiss = { offsetDialog = false },
        )
    }
    managingGroup?.let { g -> GroupManageDialog(g, onDismiss = { managingGroup = null }) }
    if (newGroupPrompt.value) {
        TextEditDialog(
            "New channel group", "", { newGroupPrompt.value = false },
            onSave = {
                if (it.isNotBlank()) ChannelEdits.createGroup(it, null)
                newGroupPrompt.value = false
            },
            hint = "Then add channels from Live TV → a channel → Options.",
        )
    }

    when (edit) {
        Edit.XMLTV -> TextEditDialog(
            "External guide URL", s.xmltvUrl, { edit = null },
            onSave = {
                store.settings = s.copy(xmltvUrl = it.trim())
                edit = null
                if (it.isBlank()) {
                    guide?.clear()
                    app.catalog.clearGuideCache()
                } else {
                    app.appScope.launch { app.catalog.refreshGuideIfNeeded(force = true) }
                }
            },
            hint = "An XMLTV link (.xml or .xml.gz). Used only for channels your provider has no guide for.",
        )
        Edit.TMDB -> TextEditDialog(
            "TMDB API key", s.tmdbKey, { edit = null },
            onSave = { typed ->
                val k = KeyText.clean(typed)
                store.settings = s.copy(tmdbKey = k)
                edit = null
                if (k.isNotBlank()) {
                    tmdbStatus = "Checking…"
                    scope.launch { tmdbStatus = if (app.tmdb.validate(k)) "Valid" else "Key rejected" }
                } else {
                    tmdbStatus = null
                }
            },
            hint = "Free at themoviedb.org → Settings → API. Use the 32 character API key.",
        )
        Edit.RATINGS -> TextEditDialog(
            "MDBList API key", s.ratingsKey, { edit = null },
            onSave = { typed ->
                val k = KeyText.clean(typed)
                store.settings = s.copy(ratingsKey = k)
                edit = null
                if (k.isNotBlank()) {
                    ratingsStatus = "Checking…"
                    scope.launch { ratingsStatus = if (app.ratings.validate(k)) "Key works" else "Key rejected" }
                } else {
                    ratingsStatus = null
                }
            },
            hint = "Free at mdblist.com: sign in, then Preferences → API Access. Adds Rotten Tomatoes critics " +
                "and audience scores to movie and series pages (up to 1,000 lookups a day).",
        )
        Edit.AUDIO -> TextEditDialog(
            "Audio language order", s.audioLangs, { edit = null },
            onSave = { store.settings = s.copy(audioLangs = it.lowercase().trim()); edit = null },
            hint = "Codes in order, e.g. en, hi, bn. On films with several audio tracks the first one available plays. Leave empty to follow your language order.",
        )
        Edit.SUBS -> TextEditDialog(
            "Subtitle languages", s.subtitleLang, { edit = null },
            onSave = { store.settings = s.copy(subtitleLang = it.lowercase()); edit = null },
            hint = "Codes in order, e.g. en, bn, to turn subtitles on automatically. Leave empty for off.",
        )
        Edit.UA -> TextEditDialog(
            "User agent", s.userAgent, { edit = null },
            onSave = { store.settings = s.copy(userAgent = it.ifBlank { "RelayTV/1.0" }); edit = null },
            hint = "Only change this if your provider blocks unknown players.",
        )
        else -> Unit
    }

    if (pinGate && current != null) {
        PinDialog(
            "Enter ${current.name}'s PIN",
            onDismiss = { pinGate = false },
            check = { it == current.pin },
            onOk = {
                pinGate = false
                store.settings = s.copy(hideAdult = false)
            },
        )
    }

    if (addingProfile) {
        AddProfileDialog(
            nextColor = store.profiles.size,
            onDismiss = { addingProfile = false },
            onSave = {
                store.profiles = store.profiles + it
                addingProfile = false
                if (it.kids && !store.hasParentPin) parentPinDialog = true
            },
        )
    }
    if (parentPinDialog) ParentPinDialog(onDismiss = { parentPinDialog = false })
    if (reportOpen) LibraryReportDialog(onDismiss = { reportOpen = false })
    if (sendingReport) SendReportDialog(onDismiss = { sendingReport = false })
    if (langsOpen) MyLanguagesDialog(onDismiss = { langsOpen = false })
    if (homeOpen) HomeLayoutDialog(onDismiss = { homeOpen = false })
    if (catsOpen) CategoryManagerDialog(onDismiss = { catsOpen = false })
    limitsFor?.let { p -> KidsLimitsDialog(p.id, onDismiss = { limitsFor = null }) }
    channelsFor?.let { p -> KidsChannelsDialog(p.id, onDismiss = { channelsFor = null }) }
    approvalsFor?.let { p -> KidsApprovalsDialog(p.id, onDismiss = { approvalsFor = null }) }
    yearFor?.let { p ->
        YearOfBirthDialog(p.name, p.birthYear, onDismiss = { yearFor = null }) { y ->
            saveBirthYear(p, y)
            yearFor = null
        }
    }
    pinFor?.let { p ->
        TextEditDialog(
            "PIN for ${p.name}", "", { pinFor = null },
            onSave = { v ->
                val digits = v.filter(Char::isDigit).take(8)
                store.profiles = store.profiles.map { if (it.id == p.id) it.copy(pin = digits.ifBlank { null }) else it }
                pinFor = null
            },
            hint = "Digits only. Leave empty to remove the PIN.",
            password = true,
        )
    }

    deleting?.let { p ->
        ConfirmDialog(
            "Remove ${p.name}?",
            "Their favourites and watch history on this TV are deleted too.",
            "Remove",
            onDismiss = { deleting = null },
            onConfirm = {
                store.deleteProfile(p.id)
                deleting = null
            },
        )
    }

    if (deviceReport) DeviceReportDialog { deviceReport = false }
    if (viewingLog) LogViewer(onDismiss = { viewingLog = false })

    if (confirmSignOut) {
        ConfirmDialog(
            "Sign out?",
            "This removes your login, saved lists and cache from this TV. Profiles and history stay." +
                if (app.sync.enabled) " It also stops syncing on this screen, otherwise the login would come back from the other screens." else "",
            "Sign out",
            onDismiss = { confirmSignOut = false },
            onConfirm = {
                confirmSignOut = false
                if (app.sync.enabled) app.appScope.launch { app.sync.stop() }
                store.account = null
                store.activeHost = null
                app.api.account = null
                app.suggestions.clearProvider()
                app.api.host = null
                app.catalog.clear()
                app.appScope.launch(Dispatchers.IO) { WatchNext.clear(ctx.applicationContext) }
                app.session.profile = null
                app.ui = UiState()
                nav.reset(Route.Login)
            },
        )
    }
}

@Composable
private fun Section(title: String) {
    Text(
        title.uppercase(), Modifier.padding(top = 22.dp, bottom = 6.dp, start = 14.dp),
        color = Palette.accent, fontSize = Type.caption, fontWeight = FontWeight.Bold,
    )
}

@Composable
private fun Info(label: String, value: String) {
    val compact = LocalConfiguration.current.screenWidthDp < 600
    if (compact) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(Palette.surface.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Text(label, color = Palette.dim, fontSize = Type.caption)
            Spacer(Modifier.height(2.dp))
            Text(value, color = Palette.text, fontSize = Type.body)
        }
    } else {
        Row(Modifier.fillMaxWidth().widthIn(max = 900.dp).padding(horizontal = 14.dp, vertical = 8.dp)) {
            Text(label, Modifier.width(220.dp), color = Palette.dim, fontSize = Type.body)
            Text(value, Modifier.weight(1f), color = Palette.text, fontSize = Type.body)
        }
    }
}

@Composable
private fun Setting(label: String, value: String, locked: Boolean, danger: Boolean = false, onClick: () -> Unit) {
    if (locked) {
        Info(label, "Locked on kids profiles")
        return
    }
    val compact = LocalConfiguration.current.screenWidthDp < 600
    if (compact) {
        Focusable(
            onClick,
            Modifier.fillMaxWidth(),
            key = "set:$label",
            shape = RoundedCornerShape(10.dp),
            scaleOnFocus = 1.01f,
        ) { f ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(if (f) Palette.surface2 else Palette.surface)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Text(
                    label,
                    color = if (danger) Palette.danger else Palette.text,
                    fontSize = Type.body,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (value.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        value,
                        color = Palette.dim,
                        fontSize = Type.small,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    } else {
        ListRow(
            label, onClick, Modifier.fillMaxWidth().widthIn(max = 900.dp), key = "set:$label",
            trailing = value.ifBlank { null }, textColor = if (danger) Palette.danger else Palette.text, scaleOnFocus = 1f,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConfirmDialog(title: String, body: String, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    TvDialog(onDismiss) {
        Text(title, fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        Text(body, color = Palette.dim, fontSize = Type.body)
        Spacer(Modifier.height(4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("Cancel", onDismiss)
            PillButton(action, onConfirm, danger = true)
        }
    }
}


private val SUB_SIZES = listOf("Small", "Medium", "Large", "Extra large")

private fun lipSyncLabel(ms: Int): String = when {
    ms == 0 -> "Off"
    ms > 0 -> "+$ms ms (sound was late)"
    else -> "$ms ms (sound was early)"
}

private fun offsetLabel(min: Int): String = when {
    min == 0 -> "None"
    else -> {
        val sign = if (min > 0) "+" else "−"
        val a = kotlin.math.abs(min)
        "$sign${a / 60}h${if (a % 60 != 0) " ${a % 60}m" else ""}"
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StepperDialog(
    title: String,
    value: String,
    hint: String,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    val first = remember { FocusRequester() }
    InitialFocus(first)
    TvDialog(onDismiss) {
        Text(title, fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        Text(hint, fontSize = Type.small, color = Palette.dim)
        Text(value, fontSize = Type.hero, fontWeight = FontWeight.Bold, color = Palette.accent)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("−", onMinus, focusRequester = first)
            PillButton("+", onPlus)
            PillButton("Reset", onReset)
            PillButton("Done", onDismiss, primary = true)
        }
    }
}

/** Daily viewing time and bedtime for a kids profile, plus extra time for today. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KidsLimitsDialog(pid: String, onDismiss: () -> Unit) {
    val app = RelayApp.instance
    val store = app.store
    store.version.intValue
    val p = store.profiles.firstOrNull { it.id == pid } ?: return
    val save: (Profile) -> Unit = { updated ->
        store.profiles = store.profiles.map { if (it.id == pid) updated else it }
        if (app.session.profile?.id == pid) app.session.profile = updated
        AppLog.i("Access", "Viewing time for ${updated.name}: ${KidsLimits.describe(updated.dailyLimitMin, updated.bedtime, updated.wakeTime)}")
    }
    val first = remember { FocusRequester() }
    InitialFocus(first)
    val usedMin = store.usedToday(pid) / 60_000
    val extraLeft = ((store.allowUntil(pid) - System.currentTimeMillis()) / 60_000).coerceAtLeast(0)
    TvDialog(onDismiss, width = 600.dp) {
        Text("Kids controls for ${p.name}", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        Text(
            "Watched today: ${KidsLimits.label(usedMin.toInt()).let { if (it == "Off") "nothing yet" else it }}" +
                if (extraLeft > 0) " · extra time: $extraLeft min left" else "",
            fontSize = Type.small, color = Palette.dim,
        )
        var pickingYear by remember { mutableStateOf(false) }
        ListRow(
            "Year of birth",
            { pickingYear = true },
            key = "kl:age",
            trailing = if (p.birthYear == 0) "Not set" else dev.relay.tv.data.KidsAge.birthYearLabel(p.birthYear),
            focusRequester = first, scaleOnFocus = 1f,
        )
        if (pickingYear) {
            YearOfBirthDialog(p.name, p.birthYear, onDismiss = { pickingYear = false }) { y ->
                save(p.copy(birthYear = y))
                pickingYear = false
            }
        }
        ListRow(
            "Daily limit", { save(p.copy(dailyLimitMin = KidsLimits.next(KidsLimits.DAILY_CHOICES, p.dailyLimitMin))) },
            key = "kl:daily", trailing = KidsLimits.label(p.dailyLimitMin), scaleOnFocus = 1f,
        )
        ListRow(
            "Bedtime", { save(p.copy(bedtime = KidsLimits.next(KidsLimits.BEDTIME_CHOICES, p.bedtime))) },
            key = "kl:bed", trailing = p.bedtime.ifBlank { "Off" }, scaleOnFocus = 1f,
        )
        if (p.bedtime.isNotBlank()) {
            ListRow(
                "Watching opens again at", { save(p.copy(wakeTime = KidsLimits.next(KidsLimits.WAKE_CHOICES, p.wakeTime.ifBlank { KidsLimits.DEFAULT_WAKE }))) },
                key = "kl:wake", trailing = p.wakeTime.ifBlank { KidsLimits.DEFAULT_WAKE }, scaleOnFocus = 1f,
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("Done", onDismiss, primary = true)
            PillButton("Allow ${KidsLimits.EXTRA_MINUTES} more minutes now", {
                store.allowExtra(pid, KidsLimits.EXTRA_MINUTES)
                AppLog.i("Access", "Extra ${KidsLimits.EXTRA_MINUTES} minutes allowed for ${p.name}")
            })
        }
        Text("Only time spent playing counts. Grown-up profiles have no limits.", fontSize = Type.caption, color = Palette.dim)
    }
}

private fun sourcePlayPolicyLabel(policy: String): String = when (policy) {
    "ask" -> "Always ask"
    "auto" -> "Auto-play best"
    else -> "Smart (auto-play when clear)"
}

private fun sourceMaxHeightLabel(height: Int): String = when (height) {
    2160 -> "4K (2160p)"
    1080 -> "1080p"
    720 -> "720p"
    else -> "Any"
}

private fun sourcePreferLabel(prefer: String): String = when (prefer) {
    "balanced" -> "Balanced"
    "small" -> "Small file size"
    "iptv" -> "Prefer IPTV"
    else -> "Best quality"
}

private fun sourcePrefsSummary(s: dev.relay.tv.data.Settings): String =
    "${sourcePlayPolicyLabel(s.sourcePlayPolicy)} · ${sourceMaxHeightLabel(s.sourceMaxHeight)} · ${sourcePreferLabel(s.sourcePrefer)}"

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourcePreferencesDialog(onDismiss: () -> Unit) {
    val store = RelayApp.instance.store
    store.version.intValue
    val s = store.settings
    val first = remember { FocusRequester() }
    InitialFocus(first)
    val policies = listOf("smart", "ask", "auto")
    val heights = listOf(0, 2160, 1080, 720)
    val prefers = listOf("quality", "balanced", "small", "iptv")

    TvDialog(onDismiss, width = 620.dp) {
        Text("Source preferences", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        Text(
            "Choose how Relay picks between your IPTV copy and TorBox / add-on streams.",
            fontSize = Type.small,
            color = Palette.dim,
        )
        ListRow(
            "Play policy",
            onClick = {
                val idx = policies.indexOf(s.sourcePlayPolicy).let { if (it < 0) 0 else it }
                val next = policies[(idx + 1) % policies.size]
                store.settings = store.settings.copy(sourcePlayPolicy = next)
            },
            key = "sp:policy",
            trailing = sourcePlayPolicyLabel(s.sourcePlayPolicy),
            focusRequester = first,
            scaleOnFocus = 1f,
        )
        ListRow(
            "Max resolution",
            onClick = {
                val idx = heights.indexOf(s.sourceMaxHeight).let { if (it < 0) 0 else it }
                val next = heights[(idx + 1) % heights.size]
                store.settings = store.settings.copy(sourceMaxHeight = next)
            },
            key = "sp:height",
            trailing = sourceMaxHeightLabel(s.sourceMaxHeight),
            scaleOnFocus = 1f,
        )
        ListRow(
            "Prefer",
            onClick = {
                val idx = prefers.indexOf(s.sourcePrefer).let { if (it < 0) 0 else it }
                val next = prefers[(idx + 1) % prefers.size]
                store.settings = store.settings.copy(sourcePrefer = next)
            },
            key = "sp:prefer",
            trailing = sourcePreferLabel(s.sourcePrefer),
            scaleOnFocus = 1f,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("Done", onDismiss, key = "sp:done", primary = true)
        }
    }
}

/** Settings → What this device can play: decoders, the screen's HDR types and the sound route, in plain words. */
@Composable
internal fun DeviceReportDialog(onDismiss: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val rows = remember { dev.relay.tv.player.DeviceCapsProbe.report(ctx) }
    DeviceReportContent(rows, onDismiss)
}

/**
 * The rows of [DeviceReportDialog]. Close sits at the top, where focus starts, and every row takes focus, so the
 * remote moves down through all of them and the dialog scrolls with it: on a 540 dp TV the list is taller than the
 * screen, and rows that can't take focus left the top or bottom unreachable.
 */
@Composable
internal fun DeviceReportContent(rows: List<Pair<String, String>>, onDismiss: () -> Unit) {
    val close = remember { FocusRequester() }
    TvDialog(onDismiss, width = 620.dp) {
        // Inside the dialog's own content, so it runs once the dialog's window has composed Close.
        InitialFocus(close)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "What this device can play", Modifier.weight(1f).padding(end = 12.dp),
                fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text,
            )
            PillButton("Close", onDismiss, key = "device:close", focusRequester = close, compact = true)
        }
        Text(
            "Sources are ranked by this: an HDR copy your screen can't show, or Atmos your sound system won't get, counts for less.",
            fontSize = Type.small, color = Palette.dim,
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            rows.forEachIndexed { i, (k, v) ->
                Focusable({}, Modifier.fillMaxWidth(), key = "device:row:$i", scaleOnFocus = 1f) { f ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(if (f) Palette.surface2 else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(k, Modifier.width(200.dp), fontSize = Type.small, color = Palette.dim)
                        Text(v, Modifier.weight(1f), fontSize = Type.small, color = Palette.text)
                    }
                }
            }
        }
    }
}
