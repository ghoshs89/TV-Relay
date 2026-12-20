package dev.relay.tv.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import dev.relay.tv.RelayApp
import dev.relay.tv.data.DownloadCenter
import dev.relay.tv.data.DownloadDestination
import dev.relay.tv.data.DownloadPlace
import dev.relay.tv.data.DownloadSink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class FolderListing(
    val roots: List<DownloadPlace>,
    val current: DownloadDestination.Local?,
    val parent: DownloadDestination.Local?,
    val children: List<DownloadDestination.Local>,
    val error: String? = null,
    val connections: List<dev.relay.tv.data.smb.SmbCredentialStore.Summary> = emptyList(),
)

/** The TV never leaves Relay to choose storage. All paths are relative to a mounted app directory. */
@Composable
internal fun DownloadStorageDialog(onDismiss: () -> Unit, onSelected: () -> Unit = {}) {
    val ctx = LocalContext.current
    val app = RelayApp.instance
    val profile = app.session.profileId
    if (app.session.profile?.kids != false) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    var network by remember(profile) { mutableStateOf<String?>(null) }
    var phone by remember(profile) { mutableStateOf(false) }
    var received by remember(profile) { mutableStateOf<dev.relay.tv.data.smb.SmbTarget?>(null) }
    var path by remember(profile) { mutableStateOf("") }
    var listing by remember { mutableStateOf<FolderListing?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf(false) }
    var create by remember { mutableStateOf<String?>(null) }
    var selection by remember { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }
    val store = app.store
    val configured = store.settings.downloadDir
    LaunchedEffect(refresh, profile) {
        val requested = selection
        val name = create
        val currentPath = path
        listing = null
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val roots = DownloadCenter.places(ctx, configured)
                fun resolve(p: String) = DownloadDestination.resolve(roots, p)
                val dir = currentPath.takeIf { it.isNotEmpty() }?.let { resolve(it) as? DownloadDestination.Local }
                val child = name?.let { dir?.child(it, create = true) }
                val active = child ?: dir
                val error = when {
                    requested != null && (resolve(requested) == null || (DownloadDestination.smb(requested) == null && !DownloadSink(ctx, requested).present())) ->
                        "This folder is unavailable. Reconnect the drive and refresh storage."
                    name != null && child == null -> "Couldn’t create that folder. Check the name and drive permissions."
                    currentPath.isNotEmpty() && dir == null -> "Drive disconnected or folder no longer writable."
                    else -> null
                }
                FolderListing(roots, active, active?.parent(), active?.children().orEmpty(), error, store.smbCredentials.listSummaries())
            }.getOrElse { FolderListing(emptyList(), null, null, emptyList(), "Can’t read the drive. Reconnect it and refresh storage.") }
        }
        if (profile != app.session.profileId || app.session.profile?.kids != false) return@LaunchedEffect
        if (requested != null && result.error == null) {
            store.settings = store.settings.copy(downloadDir = requested)
            DownloadCenter.driveChanged()
            onDismiss()
            onSelected()
        } else {
            create = null
            selection = null
            listing = result
            path = result.current?.path.orEmpty()
        }
    }
    if (phone) {
        ReceiveSmbDialog({ phone = false }) {
            phone = false
            received = it
            network = ""
        }
        return
    }
    network?.let { id ->
        SmbEditor(id.ifEmpty { null }, received = received, onDismiss = { received = null; network = null; refresh++ },
            onUse = { onDismiss(); onSelected() }, onPhone = { phone = true })
        return
    }
    if (editing) {
        TextEditDialog("New folder", "", { editing = false }, {
            editing = false
            create = it
            refresh++
        })
        return
    }
    fun navigate(to: String = "") {
        create = null
        selection = null
        path = to
        refresh++
    }
    val result = listing
    val dir = result?.current
    TvDialog(onDismiss) {
        InitialFocus(first, path)
        Text("Download storage", color = Palette.text, fontSize = Type.heading)
        Text("TV downloads require a USB drive or a validated SMB network folder.",
            color = Palette.dim, fontSize = Type.small)
        if (result == null) Text("Checking storage…", color = Palette.dim)
        result?.error?.let { Text(it, color = Palette.danger) }
        PillButton("Refresh storage", { DownloadCenter.driveChanged(); navigate(path) },
            key = "storage:refresh", focusRequester = first, fill = true)
        if (dir != null) {
            Text("${dir.path} · ${sizeWords(dir.root.freeBytes)} free", color = Palette.text, fontSize = Type.small)
            PillButton("Use this folder", { selection = dir.path; refresh++ }, key = "storage:use", fill = true)
            PillButton("Create folder", { editing = true }, key = "storage:create", fill = true)
            PillButton("Up one level", { navigate(result.parent?.path.orEmpty()) }, key = "storage:up", fill = true)
            result.children.forEachIndexed { index, child ->
                PillButton(child.directory.name, { navigate(child.path) }, key = "storage:child:$index", fill = true)
            }
        } else if (result != null) {
            PillButton("Add SMB network folder", { network = "" }, key = "storage:smb", fill = true)
            PillButton("Set up with phone", { phone = true }, key = "storage:phone", fill = true)
            result.connections.forEach { item ->
                val status = when {
                    item.damaged -> " · Delete"
                    !item.validated -> " · Requires local validation"
                    else -> " · Edit or test"
                }
                PillButton(item.label + status, { network = item.id }, key = "storage:manage:${item.id}", fill = true)
            }
            if (result.roots.isEmpty()) Text("No writable external drive found.", color = Palette.text)
            result.roots.forEachIndexed { index, root ->
                val free = if (root.freeBytes >= 0) " · ${sizeWords(root.freeBytes)} free" else ""
                PillButton(root.label + free, {
                    if (root.isFolderPick || root.isSmb) { selection = root.path; refresh++ } else navigate(root.path)
                }, key = "storage:drive:$index", fill = true)
            }
        }
        PillButton("Cancel", onDismiss, key = "storage:cancel", fill = true)
    }
}
