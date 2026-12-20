package dev.relay.tv.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import dev.relay.tv.RelayApp
import dev.relay.tv.data.DownloadCenter
import dev.relay.tv.data.smb.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class SmbDraft(
    val label: String = "", val host: String = "", val share: String = "",
    val username: String = "", val password: String = "", val domain: String = "",
    val folder: String = "", val encryption: Boolean = false,
) {
    constructor(t: SmbTarget) : this(t.label, t.host, t.share, t.username, t.password, t.domain, t.subfolder, t.requireEncryption)

    fun target(): SmbTarget? = runCatching {
        SmbTarget(host.trim(), share.trim(), username.trim(), password, domain.trim(), folder, encryption, label.trim())
    }.getOrNull()

    fun child(name: String): SmbDraft? {
        if (!safeSegment(name)) return null
        val next = if (folder.isEmpty()) name else "$folder/$name"
        return copy(folder = next).takeIf { next.length <= 1024 && next.count { c -> c == '/' } < 32 }
    }

    fun parent() = copy(folder = folder.substringBeforeLast('/', ""))
    override fun toString() = "SmbDraft(redacted)"
}

internal fun smbExplanation(error: Throwable): String = when (classifySmb(error)) {
    SmbError.UNSUPPORTED_CRYPTO -> "This device lacks a required SMB security algorithm. SMB3 signing needs AES-CMAC. Check for an Android update."
    SmbError.AUTH -> "Sign-in failed. Check the username, password and domain."
    SmbError.DENIED -> "Permission denied. Check the folder’s read, write and delete permissions."
    SmbError.SECURITY -> "Check the LAN address and share permissions. If the server requires encryption, turn on SMB3 encryption."
    SmbError.OFFLINE -> "Server unavailable. Check the network and address."
    SmbError.SPACE -> "The share is full or over quota."
    SmbError.CONFLICT -> "That name is already in use or the folder changed."
    SmbError.IO -> "Couldn’t access this folder. Check the share name and try again."
}

@Composable
internal fun SmbFields(d: SmbDraft, update: (SmbDraft) -> Unit) {
    val width = Modifier.fillMaxWidth()
    TvTextField(d.label, { update(d.copy(label = it)) }, "Connection name", width)
    TvTextField(d.host, { update(d.copy(host = it, folder = "", password = "")) }, "Server IP or local hostname", width)
    Text("If local DNS returns a global IPv6 address, enter the server’s LAN IPv4 address.", color = Palette.dim, fontSize = Type.small)
    TvTextField(d.share, { update(d.copy(share = it, folder = "")) }, "Share", width)
    TvTextField(d.username, { update(d.copy(username = it)) }, "Username", width)
    TvTextField(d.password, { update(d.copy(password = it)) }, "Password", width, password = true)
    TvTextField(d.domain, { update(d.copy(domain = it)) }, "Domain (optional)", width)
    PillButton("Require SMB3 encryption · " + if (d.encryption) "On" else "Off", {
        update(d.copy(encryption = !d.encryption))
    }, fill = true)
    Text("Signing is required by default. Turn on encryption for shares that require it or the server may refuse access.",
        color = Palette.dim, fontSize = Type.small)
}

@Composable
internal fun SmbEditor(
    id: String?, onDismiss: () -> Unit, onUse: () -> Unit, onPhone: () -> Unit,
    received: SmbTarget? = null,
) {
    val app = RelayApp.instance
    val store = app.store
    val credentials = store.smbCredentials
    val profile = remember { app.session.profileId }
    val account = remember { store.account }
    fun allowed() = profile == app.session.profileId && app.session.profile?.kids == false &&
        store.account == account && app.session.profileSwitchLock(store) == null
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    var original by remember { mutableStateOf<SmbTarget?>(null) }
    var form by remember { mutableStateOf(received?.let(::SmbDraft) ?: SmbDraft()) }
    var loading by remember { mutableStateOf(id != null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var folders by remember { mutableStateOf<List<String>?>(null) }
    var page by remember { mutableIntStateOf(0) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    LaunchedEffect(id) {
        if (id != null) {
            original = withContext(Dispatchers.IO) { runCatching { credentials.load(id) }.getOrNull() }
            original?.let { form = SmbDraft(it) }
            loading = false
        }
    }
    fun work(action: suspend () -> Unit) {
        if (busy || loading || !allowed()) return
        busy = true
        message = null
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = smbExplanation(e)
            } finally { busy = false }
        }
    }
    fun target(d: SmbDraft): SmbTarget? = d.target().also {
        if (it == null) message = "Enter a connection name, LAN server, share, username and password. Guest access is disabled."
    }
    fun browse(d: SmbDraft, create: String? = null) {
        val t = target(d) ?: return
        if (create != null && d.child(create) == null) {
            message = "Choose a valid folder name without slashes."
            return
        }
        work {
            val list = withContext(Dispatchers.IO) { SmbClient.folders(t, create) }
            form = d
            folders = list
            page = 0
        }
    }
    val list = folders
    if (creating) {
        TextEditDialog("New folder", "", { creating = false }, { creating = false; browse(form, it) })
        return
    }
    fun back() {
        if (busy) return
        when {
            deleting -> deleting = false
            folders != null -> folders = null
            else -> onDismiss()
        }
    }
    TvDialog(::back) {
        InitialFocus(first, listOf(loading, deleting, list != null, form.folder, page))
        Text(if (list != null) "Choose a folder" else "SMB network folder", color = Palette.text, fontSize = Type.heading)
        if (loading) {
            Text("Loading…", color = Palette.dim)
            return@TvDialog
        }
        if (deleting && id != null) {
            Text("Delete this saved connection? Files on the share will stay in place.", color = Palette.text)
            PillButton("Keep connection", ::back, focusRequester = first)
            PillButton("Delete connection", {
                if (DownloadCenter.usesTarget("smb:$id")) {
                    message = "Remove downloads using this connection first."
                } else work {
                    withContext(Dispatchers.IO) { credentials.delete(id) }
                    if (store.settings.downloadDir == "smb:$id") store.settings = store.settings.copy(downloadDir = "")
                    DownloadCenter.driveChanged()
                    onDismiss()
                }
            })
        } else if (list != null) {
            Text(form.folder.ifEmpty { "Share root" }, color = Palette.text)
            PillButton("Use this folder", ::back, focusRequester = first, fill = true)
            if (form.folder.isNotEmpty()) PillButton("Up one level", { browse(form.parent()) }, fill = true)
            PillButton("Create folder", { if (!busy) creating = true }, fill = true)
            if (page > 0) PillButton("Previous folders", { page-- })
            list.drop(page * 20).take(20).forEach { name ->
                PillButton(name, { form.child(name)?.let { browse(it) } }, fill = true)
            }
            if ((page + 1) * 20 < list.size) PillButton("More folders", { page++ })
        } else if (id != null && original == null) {
            Text("These credentials are unreadable on this device.", color = Palette.danger)
            PillButton("Delete connection", { deleting = true }, focusRequester = first)
        } else {
            if (received == null) PillButton("Set up with phone", { if (!busy) onPhone() }, focusRequester = first)
            else {
                Text("From phone · Review this connection before testing. Only Save stores credentials on this TV.", color = Palette.dim)
                PillButton("Discard", onDismiss, focusRequester = first)
            }
            SmbFields(form) { if (!busy) { form = it; message = null } }
            Text("Folder · " + form.folder.ifEmpty { "Share root" }, color = Palette.dim)
            PillButton("Test connection", {
                val t = target(form)
                if (t != null) work {
                    val result = withContext(Dispatchers.IO) { SmbClient.test(t) }
                    val s = result.security
                    val dialect = s.dialect.name.removePrefix("SMB_").replace('_', '.')
                    message = "SMB $dialect · " + (if (s.encrypted) "Encrypted · authenticated" else "Signed · encryption off") +
                        " · " + sizeWords(result.freeBytes) + " free"
                }
            }, fill = true)
            PillButton("Browse folders", { browse(form) }, fill = true)
            val old = original
            val changingPath = old != null && (old.host != form.host.trim() || old.share != form.share.trim() || old.subfolder != form.folder)
            if (changingPath && id != null && DownloadCenter.usesTarget("smb:$id"))
                Text("Existing downloads will keep the old connection. A new connection will be added.", color = Palette.dim)
            PillButton("Save & use for downloads", {
                val t = target(form)
                if (t != null) work {
                    val existing = id?.takeUnless { changingPath && DownloadCenter.usesTarget("smb:$it") }
                    val saved = withContext(Dispatchers.IO) { credentials.save(t, existing) }
                    if (allowed()) {
                        store.settings = store.settings.copy(downloadDir = "smb:$saved")
                        DownloadCenter.driveChanged()
                        onUse()
                    }
                }
            }, primary = true, fill = true)
            if (id != null) PillButton("Delete connection", { if (!busy) deleting = true })
        }
        if (busy) Text("Working…", color = Palette.dim)
        message?.let { Text(it, color = Palette.text) }
        if (!deleting && list == null) PillButton("Cancel", ::back)
    }
}
