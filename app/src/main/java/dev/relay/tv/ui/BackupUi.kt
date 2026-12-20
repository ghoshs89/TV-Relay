package dev.relay.tv.ui

import android.os.Build
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import dev.relay.tv.BuildConfig
import dev.relay.tv.RelayApp
import dev.relay.tv.data.BackupProtection
import dev.relay.tv.data.ProtectedBackup
import dev.relay.tv.data.SourceCredentials
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class CredentialField(val label: String) {
    TMDB("TMDB"), RATINGS("MDBList"), TORBOX("TorBox"), ADDONS("Configured add-on links"), XMLTV("External guide URL"),
    SMB("SMB folders and sign-in details")
}

private fun SourceCredentials.available(): Set<CredentialField> = buildSet {
    if (tmdb != null) add(CredentialField.TMDB)
    if (ratings != null) add(CredentialField.RATINGS)
    if (torbox != null) add(CredentialField.TORBOX)
    if (addons != null) add(CredentialField.ADDONS)
    if (xmltvUrl != null) add(CredentialField.XMLTV)
}

private fun SourceCredentials.select(fields: Set<CredentialField>) = SourceCredentials(
    tmdb.takeIf { CredentialField.TMDB in fields },
    ratings.takeIf { CredentialField.RATINGS in fields },
    torbox.takeIf { CredentialField.TORBOX in fields },
    addons.takeIf { CredentialField.ADDONS in fields },
    xmltvUrl.takeIf { CredentialField.XMLTV in fields },
)

@Composable
private fun ColumnScope.CredentialChoices(
    available: Set<CredentialField>,
    selected: Set<CredentialField>,
    update: (Set<CredentialField>) -> Unit,
) {
    available.forEach { field ->
        ListRow("${if (field in selected) "☑" else "☐"} ${field.label}", {
            update(if (field in selected) selected - field else selected + field)
        })
    }
}

@Composable
internal fun ExportBackupDialog(
    onDismiss: () -> Unit,
    onCreate: (String, Boolean) -> Unit,
    requireEncryption: Boolean = false,
) {
    val store = RelayApp.instance.store
    val settings = store.settings
    val credentials = SourceCredentials(
        settings.tmdbKey.takeIf(String::isNotBlank),
        settings.ratingsKey.takeIf(String::isNotBlank),
        settings.torboxKey.takeIf(String::isNotBlank),
        settings.addonUrls.takeIf { it.isNotEmpty() },
        settings.xmltvUrl.takeIf(String::isNotBlank),
    )
    var hasSmb by remember(store) { mutableStateOf(false) }
    LaunchedEffect(store) {
        hasSmb = withContext(Dispatchers.IO) { store.smbCredentials.ids().isNotEmpty() }
    }
    val available = if (hasSmb) credentials.available() + CredentialField.SMB else credentials.available()
    val scope = rememberCoroutineScope()
    var include by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<CredentialField>()) }
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }

    TvDialog(onDismiss) {
        Text("Create backup", fontSize = Type.title, color = Palette.text)
        Text("Saves profiles, favourites, viewing history and settings.", color = Palette.dim)
        if (available.isNotEmpty() && Build.VERSION.SDK_INT >= 26) {
            ListRow("${if (include) "☑" else "☐"} Include credentials in a password-protected backup", {
                include = !include
                selected = if (include) available - CredentialField.SMB else emptySet()
                if (!include) {
                    password = ""
                    confirmation = ""
                }
            })
        }
        if (include) {
            CredentialChoices(available, selected) { selected = it }
            TvTextField(password, { password = it.take(256) }, "Backup password (8 or more characters)", password = true)
            TvTextField(confirmation, { confirmation = it.take(256) }, "Confirm password", password = true)
        }
        note?.let { Text(it, color = Palette.danger) }
        if (requireEncryption && (available.isEmpty() || Build.VERSION.SDK_INT < 26)) {
            Text("Encrypted export requires saved credentials and Android 8 or later.", color = Palette.dim)
        }
        if (!requireEncryption || include) PillButton(if (busy) "Preparing…" else "Save backup", {
            if (!busy) {
                if (include && (selected.isEmpty() || password.length < 8 || password != confirmation)) {
                    note = "Choose credentials and enter a matching password of at least 8 characters."
                } else {
                    val encrypted = include
                    val picked = credentials.select(selected)
                    val includeSmb = encrypted && CredentialField.SMB in selected
                    val secret = password.toCharArray()
                    password = ""
                    confirmation = ""
                    busy = true
                    scope.launch {
                        try {
                            val snapshot = store.snapshotBackup(BuildConfig.VERSION_NAME)
                            val smb = if (includeSmb) withContext(Dispatchers.IO) { store.smbCredentials.export() } else emptyList()
                            val contents = withContext(Dispatchers.Default) {
                                val plain = dev.relay.tv.data.Backups.encode(snapshot)
                                if (encrypted) BackupProtection.encrypt(plain, picked, secret, smb) else plain
                            }
                            onCreate(contents, encrypted)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            note = "Couldn't prepare the backup."
                        } finally {
                            secret.fill('\u0000')
                            busy = false
                        }
                    }
                }
            }
        }, primary = true)
        PillButton("Cancel", onDismiss)
    }
}

@Composable
internal fun UnlockBackupDialog(text: String, onDismiss: () -> Unit, onUnlocked: (ProtectedBackup) -> Unit) {
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    TvDialog(onDismiss) {
        Text("Unlock backup", fontSize = Type.title, color = Palette.text)
        if (Build.VERSION.SDK_INT < 26) {
            Text("Open this encrypted backup on a device with Android 8 or later.", color = Palette.dim)
        } else {
            TvTextField(password, { password = it.take(256) }, "Backup password", password = true)
            PillButton(if (busy) "Unlocking…" else "Unlock", {
                if (!busy && password.isNotEmpty()) {
                    val secret = password.toCharArray()
                    password = ""
                    busy = true
                    scope.launch {
                        try {
                            onUnlocked(withContext(Dispatchers.Default) { BackupProtection.decrypt(text, secret) })
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            note = e.message
                        } finally {
                            busy = false
                            secret.fill('\u0000')
                        }
                    }
                }
            }, primary = true)
            note?.let { Text(it, color = Palette.danger) }
        }
        PillButton("Cancel", onDismiss)
    }
}

@Composable
internal fun RestoreCredentialsDialog(
    backup: ProtectedBackup,
    onDismiss: () -> Unit,
    onRestore: (SourceCredentials) -> Unit,
) {
    val credentials = backup.credentials
    val available = if (backup.smb.isEmpty()) credentials.available() else credentials.available() + CredentialField.SMB
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<CredentialField>()) }
    TvDialog({ if (!busy) onDismiss() }) {
        Text("Restore backup", fontSize = Type.title, color = Palette.text)
        Text("This replaces profiles, favourites, viewing history and backup settings. Choose which credentials to replace on this device.", color = Palette.dim)
        CredentialChoices(available, selected) { if (!busy) selected = it }
        if (CredentialField.SMB in selected) Text("Test restored folders on this device before using them.", color = Palette.dim)
        if (error) Text("Could not securely save the folders on this device.", color = Palette.danger)
        PillButton(if (busy) "Restoring…" else "Restore", {
            if (!busy) {
                busy = true
                scope.launch {
                    try {
                        if (CredentialField.SMB in selected) withContext(Dispatchers.IO) {
                            RelayApp.instance.store.smbCredentials.restore(backup.smb)
                        }
                        onRestore(credentials.select(selected))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        error = true
                    } finally { busy = false }
                }
            }
        }, primary = true)
        if (!busy) PillButton("Cancel", onDismiss)
    }
}
