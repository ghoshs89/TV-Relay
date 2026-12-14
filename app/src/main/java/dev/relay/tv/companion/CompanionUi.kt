package dev.relay.tv.companion

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import dev.relay.tv.RelayApp
import dev.relay.tv.data.Account
import dev.relay.tv.data.AppLog
import dev.relay.tv.ui.InitialFocus
import dev.relay.tv.ui.Palette
import dev.relay.tv.ui.PillButton
import dev.relay.tv.ui.TvDialog
import kotlinx.coroutines.launch
import dev.relay.tv.ui.Type

@Composable
fun QrCode(text: String, size: Dp) {
    if (text.isBlank()) return
    val matrix = remember(text) {
        runCatching {
            QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 1))
        }.getOrNull()
    } ?: return
    Box(Modifier.background(Color.White, RoundedCornerShape(10.dp)).padding(8.dp)) {
        Canvas(Modifier.size(size)) {
            val n = matrix.width
            val cell = this.size.width / n
            for (y in 0 until n) {
                for (x in 0 until n) {
                    if (matrix.get(x, y)) {
                        drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
                    }
                }
            }
        }
    }
}

/** Panel with the QR code and the address, for screens that host the phone page. */
@Composable
fun CompanionPanel(url: String?, title: String, subtitle: String) {
    val narrow = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 520
    val info: @Composable (androidx.compose.ui.Modifier) -> Unit = { mod ->
        Column(mod) {
            Text(title, color = Palette.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = Palette.dim, fontSize = Type.caption, lineHeight = 19.sp)
            Spacer(Modifier.size(6.dp))
            Text(
                url ?: "Not available: connect this device to Wi-Fi or Ethernet first.",
                color = if (url != null) Palette.accent2 else Palette.danger, fontSize = Type.caption,
            )
        }
    }
    if (narrow) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (url != null) QrCode(url, 132.dp)
            info(Modifier.fillMaxWidth())
        }
    } else {
        Row {
            if (url != null) {
                QrCode(url, 132.dp)
                Spacer(Modifier.width(18.dp))
            }
            info(Modifier.width(300.dp))
        }
    }
}

object Accounts {
    /** Turns phone form input into an account (paste box wins for anything it contains). */
    /** Checks the login and saves it. Returns null on success or an error message. */
    suspend fun signIn(acc: Account, editing: Boolean = false): String? {
        val app = RelayApp.instance
        val prevAcc = app.api.account
        val prevHost = app.api.host
        app.api.account = acc
        app.api.host = null
        return try {
            app.api.authenticate()
            AppLog.i("Login", "Signed in via ${app.api.host} (${acc.hosts.size} server(s) saved)")
            // Only a different login (or a different set of servers) needs the library again; new server marks don't.
            val changed = !acc.sameLogin(prevAcc)
            if (editing) app.store.editAccount(acc) else app.store.account = acc
            app.store.activeHost = app.api.host
            if (changed) app.catalog.clear()
            null
        } catch (e: kotlinx.coroutines.CancellationException) {
            app.api.account = prevAcc
            app.api.host = prevHost
            throw e
        } catch (e: Exception) {
            AppLog.w("Login", "Sign-in failed", e)
            app.api.account = prevAcc
            app.api.host = prevHost
            e.message ?: "Couldn't reach any of the servers."
        }
    }
}

/** Settings → Phone companion. Restores are staged until this screen confirms them. */
@Composable
fun CompanionDialog(onDismiss: () -> Unit) {
    val app = RelayApp.instance
    val tasks = rememberCoroutineScope()
    var url by remember { mutableStateOf<String?>(null) }
    var backup by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var preparing by remember { mutableStateOf(false) }
    var protectedDownload by remember { mutableStateOf<String?>(null) }
    var unlocked by remember { mutableStateOf<dev.relay.tv.data.ProtectedBackup?>(null) }
    var restoring by remember { mutableStateOf(false) }
    val close = remember { FocusRequester() }
    InitialFocus(close)
    DisposableEffect(Unit) {
        var open = true
        val server = CompanionServer(
            onRestoreRequested = { if (open && !restoring && backup == null && unlocked == null) backup = it },
            takeProtectedBackup = {
                if (!open) null else protectedDownload.also { protectedDownload = null }
            },
        )
        url = runCatching { server.start() }.getOrNull()
        onDispose {
            open = false
            server.stop()
        }
    }
    TvDialog(onDismiss, width = 640.dp) {
        Text("Phone companion", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        CompanionPanel(url, "Scan with your phone", "On the same Wi-Fi, manage your library, download logs or transfer a backup.")
        PillButton("Prepare encrypted backup", { preparing = true })
        if (protectedDownload != null) {
            Text("Encrypted backup ready. Open the phone page and choose Download prepared encrypted backup.", color = Palette.accent)
        }
        val currentBackup = backup
        if (currentBackup != null && !dev.relay.tv.data.BackupProtection.isProtected(currentBackup)) {
            Text("Restore the backup sent from your phone? It replaces this screen's profiles, history and settings. If sync is on, restored data will sync.", color = Palette.dim, fontSize = Type.small)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PillButton("Restore backup", {
                    val payload = backup
                    backup = null
                    if (payload != null && !restoring) {
                        restoring = true
                        tasks.launch {
                            try {
                                val result = app.store.importJson(payload, fromPhone = true)
                                app.catalog.applyCustom()
                                Palette.neutral = app.store.settings.neutralTheme
                                status = result.summary()
                            } catch (_: Exception) {
                                status = "Couldn't restore the backup."
                            } finally {
                                restoring = false
                            }
                        }
                    }
                }, danger = true)
                PillButton("Discard backup", { backup = null })
            }
        }
        status?.let { Text(it, color = Palette.accent, fontSize = Type.small) }
        PillButton("Close", onDismiss, focusRequester = close)
    }

    if (preparing) dev.relay.tv.ui.ExportBackupDialog(
        onDismiss = { preparing = false },
        onCreate = { text, _ ->
            protectedDownload = text
            preparing = false
        },
        requireEncryption = true,
    )
    backup?.takeIf(dev.relay.tv.data.BackupProtection::isProtected)?.let { text ->
        dev.relay.tv.ui.UnlockBackupDialog(text, { backup = null }) {
            backup = null
            unlocked = it
        }
    }
    unlocked?.let { value ->
        dev.relay.tv.ui.RestoreCredentialsDialog(value.credentials, { unlocked = null }) { selected ->
            unlocked = null
            status = try {
                val result = app.store.importJson(value.backup, fromPhone = true, credentials = selected)
                app.catalog.applyCustom()
                Palette.neutral = app.store.settings.neutralTheme
                result.summary()
            } catch (e: Exception) {
                e.message ?: "Couldn't restore the backup."
            }
        }
    }
}
