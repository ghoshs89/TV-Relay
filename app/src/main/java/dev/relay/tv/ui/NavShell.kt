@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package dev.relay.tv.ui

import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.relay.tv.RelayApp
import dev.relay.tv.update.Updater

/** Tab numbers kept in [UiState.tab]. Guide is Live TV with the grid shown. */
object Tabs {
    const val HOME = 0
    const val LIVE = 1
    const val MOVIES = 2
    const val SERIES = 3
    const val SEARCH = 4
    const val SETTINGS = 5
    const val MY_LIST = 6
    const val DOWNLOADS = 7
}

/** Where the sidebar (TV) and the bottom bar (phone) can take you. */
enum class Dest(val label: String, val icon: ImageVector) {
    SEARCH("Search", Icons.Filled.Search),
    HOME("Home", Icons.Filled.Home),
    LIVE("Live TV", RelayIcons.Tv),
    MOVIES("Movies", Icons.Filled.PlayArrow),
    SERIES("Series", Icons.Filled.List),
    MY_LIST("My list", Icons.Filled.Favorite),
    DOWNLOADS("Downloads", RelayIcons.Download),
    SETTINGS("Settings", Icons.Filled.Settings),
    ;

    fun isActive(ui: UiState): Boolean = when (this) {
        HOME -> ui.tab == Tabs.HOME
        LIVE -> ui.tab == Tabs.LIVE
        MOVIES -> ui.tab == Tabs.MOVIES
        SERIES -> ui.tab == Tabs.SERIES
        SEARCH -> ui.tab == Tabs.SEARCH
        SETTINGS -> ui.tab == Tabs.SETTINGS
        MY_LIST -> ui.tab == Tabs.MY_LIST
        DOWNLOADS -> ui.tab == Tabs.DOWNLOADS
    }

    fun open(ui: UiState) {
        when (this) {
            HOME -> ui.tab = Tabs.HOME
            LIVE -> ui.tab = Tabs.LIVE
            MOVIES -> ui.tab = Tabs.MOVIES
            SERIES -> ui.tab = Tabs.SERIES
            SEARCH -> ui.tab = Tabs.SEARCH
            SETTINGS -> ui.tab = Tabs.SETTINGS
            MY_LIST -> ui.tab = Tabs.MY_LIST
            DOWNLOADS -> ui.tab = Tabs.DOWNLOADS
        }
    }

    companion object {
        /** The bottom bar on phones; Settings is the top bar's gear, My list and Downloads are in the profile sheet. */
        val PHONE_BAR = listOf(HOME, LIVE, MOVIES, SERIES, SEARCH)

        fun active(ui: UiState): Dest = entries.firstOrNull { it.isActive(ui) } ?: HOME
    }
}

/** Sizes of the TV sidebar. Content leaves [COLLAPSED] free on its left. */
object Sidebar {
    val COLLAPSED = 48.dp
    val EXPANDED = 220.dp
}

/**
 * The TV sidebar: icons only until it has focus, then it widens over the content to show labels.
 * [requesters] let the caller put focus on the current destination (Back from the content).
 * Right goes back to where focus was in the content. Choosing an item switches to it, and [onChoose] then
 * collapses the sidebar by moving focus into that page.
 */
@Composable
fun TvSidebar(
    requesters: Map<Dest, FocusRequester>,
    profileRequester: FocusRequester,
    onFocusChanged: (Boolean) -> Unit,
    onProfile: () -> Unit,
    onChoose: (Dest) -> Unit = { it.open(RelayApp.instance.ui) },
) {
    val app = RelayApp.instance
    val ui = app.ui
    var open by remember { mutableStateOf(false) }
    val width by animateDpAsState(if (open) Sidebar.EXPANDED else Sidebar.COLLAPSED, tween(180), label = "sidebar")
    Column(
        Modifier
            .zIndex(2f)
            .fillMaxHeight()
            .width(width)
            .background(
                if (open) Brush.horizontalGradient(0f to Palette.bg, 0.8f to Palette.bg.copy(alpha = 0.97f), 1f to Palette.bg.copy(alpha = 0.9f))
                else Brush.horizontalGradient(0f to Palette.bg.copy(alpha = 0.55f), 1f to Palette.bg.copy(alpha = 0.12f)),
            )
            // Only Left (or a direct request: Back, a test) brings focus in. Up, Down and Right from the page,
            // and a page whose focused card was replaced, no longer land here by geometry and then turn
            // Back or OK into a jump to another tab.
            .focusProperties {
                enter = { dir -> if (dir == FocusDirection.Left || dir == FocusDirection.Enter) FocusRequester.Default else FocusRequester.Cancel }
                // Only Right (or OK on an item) leaves: Up past the top or Down past the bottom must not drop
                // focus into whatever part of the page happens to lie in that direction.
                exit = { dir -> if (dir == FocusDirection.Up || dir == FocusDirection.Down || dir == FocusDirection.Left) FocusRequester.Cancel else FocusRequester.Default }
            }
            .focusGroup()
            .onFocusChanged {
                open = it.hasFocus
                onFocusChanged(it.hasFocus)
            }
            .onPreviewKeyEvent { e ->
                // Right leaves the sidebar for the item that had focus in the content, or its first item
                // so the expanded sidebar never makes Compose's geometric search skip the first column.
                e.type == KeyEventType.KeyDown && e.key == Key.DirectionRight && ui.activeFocus().restoreOrFirst()
            }
            .padding(horizontal = if (open) 6.dp else 0.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        app.session.profile?.let { p ->
            SidebarItem(p.name, null, false, open, profileRequester, onProfile) {
                Box(
                    Modifier.size(28.dp).background(Palette.avatars[p.color.coerceAtLeast(0) % Palette.avatars.size], CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Text(initials(p.name).take(1), color = Color.Black, fontSize = Type.small, fontWeight = FontWeight.Bold) }
            }
            Spacer(Modifier.height(10.dp))
        }
        Dest.entries.forEach { d ->
            SidebarItem(d.label, d.icon, d.isActive(ui), open, requesters.getValue(d), { onChoose(d) })
        }
        Spacer(Modifier.weight(1f))
        if (app.catalog.loading) {
            Row(Modifier.padding(start = 12.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), color = Palette.accent, strokeWidth = 2.dp)
                if (open) {
                    Spacer(Modifier.width(10.dp))
                    Text(app.catalog.progress?.percent?.let { "Loading $it%" } ?: "Loading", color = Palette.dim, fontSize = Type.small, maxLines = 1)
                }
            }
        }
        if (Updater.pending != null) {
            SidebarItem("Update", Icons.Filled.Refresh, false, open, remember { FocusRequester() }, { Updater.dialogOpen = true }, accent = true)
        }
    }
}

@Composable
private fun SidebarItem(
    label: String,
    icon: ImageVector?,
    active: Boolean,
    open: Boolean,
    requester: FocusRequester,
    onClick: () -> Unit,
    accent: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
) {
    // No focus-memory key: the content's last focused item stays the one Right returns to.
    Focusable(
        onClick,
        Modifier.fillMaxWidth().semantics { contentDescription = label },
        shape = RoundedCornerShape(10.dp), focusRequester = requester, scaleOnFocus = 1f,
    ) { f ->
        Row(
            Modifier
                .fillMaxWidth()
                .background(
                    when {
                        f -> Palette.accent
                        active -> Palette.surface2
                        else -> Color.Transparent
                    },
                )
                .padding(horizontal = if (open) 10.dp else 0.dp, vertical = 9.dp),
            horizontalArrangement = if (open) Arrangement.Start else Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val tint = when {
                f -> Color.Black
                accent -> Palette.accent
                active -> Palette.accent
                else -> Palette.dim
            }
            if (leading != null) leading()
            else if (icon != null) Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
            if (open) {
                Spacer(Modifier.width(14.dp))
                Text(
                    label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (f) Color.Black else if (active) Palette.text else Palette.dim,
                    fontSize = Type.bodyLarge, fontWeight = if (active || f) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
    }
}

/**
 * The phone and tablet top bar: Relay, then a Settings gear (with a dot when an update is waiting) and the
 * profile's avatar chip, which opens a bottom sheet with My list, Downloads (with its count), Switch profile
 * and Update. [rail] (tablets) already shows Settings, so the gear is left out there.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun PhoneTopBar(onProfile: () -> Unit, rail: Boolean) {
    val app = RelayApp.instance
    val ui = app.ui
    var open by remember { mutableStateOf(false) }
    val pending = Updater.pending != null
    val profile = app.session.profile
    Row(
        Modifier.fillMaxWidth().background(Palette.surface).padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Relay", Modifier.weight(1f).padding(start = 4.dp), color = Palette.accent, fontSize = Type.title, fontWeight = FontWeight.Bold)
        if (!rail) {
            Focusable(
                { Dest.SETTINGS.open(ui) },
                Modifier.size(minTouch).semantics { contentDescription = if (pending) "Settings, update available" else "Settings" },
                shape = CircleShape, scaleOnFocus = 1f,
            ) { f ->
                Box(Modifier.fillMaxSize().background(if (f) Palette.accent else Color.Transparent), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Settings, contentDescription = null, tint = if (f) Color.Black else if (Dest.SETTINGS.isActive(ui)) Palette.accent else Palette.text, modifier = Modifier.size(24.dp))
                    if (pending) Box(Modifier.align(Alignment.TopEnd).padding(9.dp).size(9.dp).background(Palette.accent, CircleShape))
                }
            }
        }
        Focusable(
            { open = true },
            Modifier.semantics { contentDescription = "Profile ${profile?.name.orEmpty()}" },
            shape = RoundedCornerShape(50), scaleOnFocus = 1f, key = "phone:profile",
        ) { f ->
            Row(
                Modifier.background(if (f) Palette.accent else Palette.surface2).heightIn(min = minTouch).padding(start = 6.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(profile)
                Spacer(Modifier.width(8.dp))
                Text(profile?.name ?: "Profile", color = if (f) Color.Black else Palette.text, fontSize = Type.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    if (open) {
        val downloads = remember(dev.relay.tv.data.DownloadCenter.tick.intValue) { dev.relay.tv.data.DownloadCenter.list().size }
        androidx.compose.material3.ModalBottomSheet(
            onDismissRequest = { open = false },
            containerColor = Palette.surface,
        ) {
            Column(Modifier.fillMaxWidth().relayTestTags().padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(profile)
                    Spacer(Modifier.width(12.dp))
                    Text(profile?.name ?: "Profile", fontSize = Type.title, fontWeight = FontWeight.Bold, color = Palette.text)
                }
                Spacer(Modifier.height(4.dp))
                ListRow("My list", { open = false; Dest.MY_LIST.open(ui) }, key = "sheet:mylist", icon = Dest.MY_LIST.icon)
                ListRow(
                    "Downloads", { open = false; Dest.DOWNLOADS.open(ui) }, key = "sheet:downloads", icon = Dest.DOWNLOADS.icon,
                    trailing = downloads.takeIf { it > 0 }?.toString(),
                )
                ListRow("Switch profile", { open = false; onProfile() }, key = "sheet:switch")
                if (pending) ListRow("Update available", { open = false; Updater.dialogOpen = true }, key = "sheet:update", icon = Icons.Filled.Refresh)
            }
        }
    }
}

@Composable
private fun Avatar(profile: dev.relay.tv.data.Profile?) {
    Box(
        Modifier.size(30.dp).background(Palette.avatars[(profile?.color ?: 0).coerceAtLeast(0) % Palette.avatars.size], CircleShape),
        contentAlignment = Alignment.Center,
    ) { Text(initials(profile?.name ?: "?").take(1), color = Color.Black, fontSize = Type.small, fontWeight = FontWeight.Bold) }
}

/** Tablets (840 dp and wider): every destination in a Material navigation rail, with the profile at its head. */
@Composable
private fun TabletRail(onProfile: () -> Unit) {
    val app = RelayApp.instance
    val ui = app.ui
    val pending = Updater.pending != null
    androidx.compose.material3.NavigationRail(
        Modifier.fillMaxHeight().testTag("phone_rail"),
        containerColor = Palette.surface,
        header = {
            Focusable(onProfile, Modifier.padding(vertical = 8.dp).semantics { contentDescription = "Switch profile" }, shape = CircleShape, scaleOnFocus = 1f) { f ->
                Box(Modifier.background(if (f) Palette.accent else Color.Transparent).padding(4.dp)) { Avatar(app.session.profile) }
            }
        },
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Dest.entries.forEach { d ->
                val label = if (d == Dest.LIVE) "Live" else d.label
                androidx.compose.material3.NavigationRailItem(
                    selected = d.isActive(ui),
                    onClick = { d.open(ui) },
                    icon = {
                        Box {
                            Icon(d.icon, contentDescription = null)
                            if (d == Dest.SETTINGS && pending) Box(Modifier.align(Alignment.TopEnd).size(8.dp).background(Palette.accent, CircleShape))
                        }
                    },
                    label = { Text(label, Modifier.testTag("phone_bar_label_$label"), maxLines = 1, fontSize = Type.label) },
                    modifier = Modifier.semantics { contentDescription = d.label },
                    colors = androidx.compose.material3.NavigationRailItemDefaults.colors(
                        selectedIconColor = Color.Black,
                        selectedTextColor = Palette.text,
                        indicatorColor = Palette.accent,
                        unselectedIconColor = Palette.dim,
                        unselectedTextColor = Palette.dim,
                    ),
                )
            }
        }
    }
}

@Composable
fun PhoneBar() {
    val ui = RelayApp.instance.ui
    Row(Modifier.fillMaxWidth().background(Palette.surface)) {
        Dest.PHONE_BAR.forEach { d ->
            val label = if (d == Dest.LIVE) "Live" else d.label
            PhoneBarItem(label, d.label, d.icon, d.isActive(ui), Modifier.weight(1f)) { d.open(ui) }
        }
    }
}

@Composable
private fun PhoneBarItem(
    label: String,
    accessibleLabel: String,
    icon: ImageVector,
    active: Boolean,
    modifier: Modifier,
    minHeight: androidx.compose.ui.unit.Dp = 56.dp,
    onClick: () -> Unit,
) {
    Focusable(
        onClick,
        modifier.semantics { contentDescription = accessibleLabel; selected = active },
        shape = RoundedCornerShape(10.dp),
        scaleOnFocus = 1f,
    ) { focused ->
        Column(
            Modifier.fillMaxWidth().heightIn(min = minHeight)
                .background(if (focused) Palette.accent else if (active) Palette.surface2 else Color.Transparent)
                .padding(vertical = if (minHeight < 56.dp) 4.dp else 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            val tint = if (focused) Color.Black else if (active) Palette.accent else Palette.dim
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
            Text(
                label,
                Modifier.testTag("phone_bar_label_$label"),
                color = if (focused) Color.Black else if (active) Palette.text else Palette.dim,
                fontSize = Type.label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                softWrap = false,
            )
        }
    }
}

/** The content area beside the sidebar: leaves room for it when collapsed. */
fun Modifier.besideSidebar(tv: Boolean): Modifier = if (tv) this.padding(start = Sidebar.COLLAPSED) else this

/** Fills the screen with [content] under the TV sidebar or above the phone bar. */
@Composable
fun NavFrame(tv: Boolean, sidebar: @Composable () -> Unit, onProfile: () -> Unit, fullBleed: Boolean = false, content: @Composable () -> Unit) {
    if (tv) {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().besideSidebar(!fullBleed)) { content() }
            sidebar()
        }
    } else {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 840.dp
            Column(Modifier.fillMaxSize()) {
                PhoneTopBar(onProfile, rail = wide)
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    if (wide) TabletRail(onProfile)
                    Box(Modifier.weight(1f).fillMaxHeight()) { content() }
                }
                if (!wide) PhoneBar()
            }
        }
    }
}
