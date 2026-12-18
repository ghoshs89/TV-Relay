package dev.relay.tv.companion

import android.os.Handler
import android.os.Looper
import dev.relay.tv.BuildConfig
import dev.relay.tv.RelayApp
import dev.relay.tv.data.AppLog
import java.io.BufferedInputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/**
 * What a screen that is waiting to join sync does when another screen contacts it (see
 * `ui/SyncUi.kt`). The calls come from the server's threads and must be quick and thread-safe.
 */
interface PairHost {
    /** Another screen sent its public key; the answer is this screen's own, or null when joining is not open. */
    fun hello(theirPublic: String): String?

    /** The sealed pairing bundle; true if it opened with the agreed key and was understood. */
    fun bundle(sealed: ByteArray): Boolean

}

/**
 * LAN page for library edits, diagnostics and backups.
 * Runs only while a screen that shows its QR code is open. Every path starts with a random
 * one-time code shown only on the TV, so other devices on the network can't use it. The [scope]
 * limits the page to what the screen that opened it is for (see [CompanionScope]), and only requests
 * addressed to this TV's own address are answered.
 */
class CompanionServer(
    private val onRestoreRequested: ((String) -> Unit)? = null,
    private val pair: PairHost? = null,
    private val takeProtectedBackup: (() -> String?)? = null,
    /** What this page may do; anything else is refused. */
    private val scope: CompanionScope = CompanionScope.FULL,
) {
    private val token: String = randomToken()
    private var socket: ServerSocket? = null
    private var acceptor: LanAcceptor? = null
    private val main = Handler(Looper.getMainLooper())

    /** The address to show as a QR code, or null if there's no network. */
    var url: String? = null
        private set

    /** The port the page is on while it is open. */
    val port: Int? get() = socket?.localPort

    fun start(): String? {
        val ip = lanAddress() ?: return null
        val server = try {
            ServerSocket(PREFERRED_PORT)
        } catch (_: Exception) {
            ServerSocket(0)
        }
        socket = server
        url = "http://$ip:${server.localPort}/$token/"
        // Up to MAX_ACTIVE requests at once; any more are closed at once instead of queueing behind them.
        val subnets = LanHttp.homeSubnets()
        var refused = 0
        acceptor = LanAcceptor(
            server, MAX_ACTIVE, "relay-companion",
            onTurnedAway = { n ->
                // 1, 2, 4, 8…: enough to see it happened without one line per connection.
                if (n and (n - 1) == 0) AppLog.w("Companion", "Busy: turned away $n connection(s) so far")
            },
            // Only devices on the home network: not over a VPN tunnel or mobile data.
            allowPeer = { LanHttp.peerAllowed(it, subnets) },
            onRefusedPeer = { if (++refused and (refused - 1) == 0) AppLog.w("Companion", "Refused $refused connection(s) from outside the home network") },
        ) { serve(it) }.also { it.start() }
        AppLog.i("Companion", "Phone page open on port ${server.localPort}")
        return url
    }

    fun stop() {
        try {
            socket?.close()
        } catch (_: Exception) {
        }
        socket = null
        acceptor?.stop()
        acceptor = null
        AppLog.i("Companion", "Phone page closed")
    }

    // ---------- HTTP ----------

    /**
     * The request line and headers must all arrive within [HEAD_TIMEOUT_MS]. Only a path this page
     * answers (its secret code, or pairing) earns the longer [BODY_TIMEOUT_MS] for the body and answer.
     */
    private fun serve(s: Socket) {
        try {
            s.use { sock ->
                sock.soTimeout = HEAD_TIMEOUT_MS
                val raw = LanHttp.Deadline(sock.getInputStream(), HEAD_TIMEOUT_MS.toLong(), socket = sock, readTimeoutMs = HEAD_TIMEOUT_MS)
                val input = BufferedInputStream(raw)
                val head = LanHttp.readHead(input) ?: return
                // Pairing paths need no code, so they get nothing unless this screen is waiting to join, and only
                // a small body; everything else needs the secret path.
                val maxBody = bodyLimit(head.path, token, pairingOpen = pair != null && scope.pairs)
                if (maxBody == null) {
                    respond(sock, 404, "text/plain", "Not found".toByteArray())
                    return
                }
                // The body gets a longer limit than the headers, but still a limit: a client can't hold a slot by
                // sending a byte just inside each read timeout.
                raw.extend(if (head.path.startsWith("/pair/")) PAIR_DEADLINE_MS else BODY_DEADLINE_MS)
                raw.readTimeoutMs = BODY_TIMEOUT_MS
                val req = LanHttp.finish(sock, input, head, maxBody) ?: return
                route(sock, req.method, req.path, req.body)
            }
        } catch (_: SocketTimeoutException) {
            AppLog.i("Companion", "Closed a connection that sent nothing in time")
        } catch (e: Exception) {
            AppLog.w("Companion", "Request failed", e)
        }
    }

    /**
     * The pairing paths sit outside the secret path so a nearby screen can find them without the code
     * on this TV's screen. They do nothing unless this screen is waiting to join, and what they accept
     * must be sealed with a key only the two screens share.
     */
    private fun handlePair(sock: Socket, method: String, path: String, body: ByteArray) {
        val host = pair
        if (host == null || !scope.pairs || method != "POST") {
            respond(sock, 404, "text/plain", "Not found".toByteArray())
            return
        }
        when (path) {
            "/pair/hello" -> {
                val mine = host.hello(String(body, Charsets.UTF_8))
                if (mine == null) respond(sock, 403, "text/plain", "No".toByteArray())
                else respond(sock, 200, "text/plain", mine.toByteArray())
            }
            "/pair/send" -> {
                if (host.bundle(body)) respond(sock, 200, "text/plain", "ok".toByteArray())
                else respond(sock, 403, "text/plain", "No".toByteArray())
            }
            else -> respond(sock, 404, "text/plain", "Not found".toByteArray())
        }
    }

    private fun route(sock: Socket, method: String, path: String, body: ByteArray) {
        if (path.startsWith("/pair/")) {
            handlePair(sock, method, path, body)
            return
        }
        val prefix = "/$token/"
        if (!path.startsWith(prefix) && path != "/$token") {
            respond(sock, 404, "text/plain", "Not found".toByteArray())
            return
        }
        val action = path.removePrefix("/$token").trim('/')
        if (!scope.allows(method, action)) {
            AppLog.i("Companion", "Refused a request this page is not for")
            respond(sock, 403, "text/plain", "This page can't do that. Open the phone companion from Settings on the TV.".toByteArray())
            return
        }
        when {
            method == "GET" && action.isEmpty() -> {
                val hosts = onMain {
                    RelayApp.instance.store.settings.addonUrls.map {
                        dev.relay.tv.data.AddonClient.displayName("", it).removePrefix(" · ")
                    }
                }
                respond(sock, 200, "text/html; charset=utf-8", page(hosts).toByteArray())
            }

            method == "POST" && action == "sources-remove" -> {
                val idx = parseForm(body.decodeToString())["index"]?.toIntOrNull()
                val removed = onMain {
                    val store = RelayApp.instance.store
                    val settings = store.settings
                    if (idx == null || idx !in settings.addonUrls.indices) false
                    else {
                        val updated = settings.addonUrls.filterIndexed { i, _ -> i != idx }
                        val keepIds = updated.map { dev.relay.tv.data.AddonClient.addonIdentity(it) }.toSet()
                        store.settings = settings.copy(
                            addonUrls = updated,
                            disabledAddonIds = settings.disabledAddonIds.intersect(keepIds),
                        )
                        store.pruneAddonMeta(keepIds)
                        true
                    }
                }
                val text = if (removed) "Add-on removed." else "Refresh this page and select an add-on."
                respond(sock, 200, "text/html; charset=utf-8", message("TorBox and add-ons", text).toByteArray())
            }

            method == "GET" && action == "backup.json" -> {
                val snapshot = onMain { RelayApp.instance.store.snapshotBackup(BuildConfig.VERSION_NAME) }
                val json = dev.relay.tv.data.Backups.encode(snapshot)
                AppLog.i("Companion", "Backup downloaded")
                respond(
                    sock, 200, "application/json", json.toByteArray(),
                    extra = "Content-Disposition: attachment; filename=\"relay-backup.json\"\r\n",
                )
            }

            method == "GET" && action == "backup.relay" -> {
                val encrypted = onMain { takeProtectedBackup?.invoke() }
                if (encrypted == null) {
                    respond(sock, 404, "text/plain", "Prepare an encrypted backup on your TV first.".toByteArray())
                } else {
                    respond(
                        sock, 200, "application/octet-stream", encrypted.toByteArray(),
                        extra = "Cache-Control: no-store\r\nContent-Disposition: attachment; filename=\"relay-backup.relay\"\r\n",
                    )
                }
            }

            method == "POST" && action == "restore" -> {
                val handler = onRestoreRequested
                if (handler == null) {
                    respond(sock, 403, "text/plain", "Open Phone companion in Settings to restore.".toByteArray())
                    return
                }
                val backup = try {
                    val raw = body.decodeToString()
                    if (dev.relay.tv.data.BackupProtection.isProtected(raw)) raw
                    else dev.relay.tv.data.Backups.encode(dev.relay.tv.data.Backups.decode(raw))
                } catch (_: Exception) {
                    respond(sock, 400, "text/plain", "Invalid Relay backup.".toByteArray())
                    return
                }
                main.post { handler(backup) }
                respond(sock, 202, "text/plain; charset=utf-8", "Review and confirm the restore on your TV.".toByteArray())
            }

            method == "GET" && action == "logs" -> {
                // Built in memory on this connection's thread: no shared file that another download or Share logs
                // could be writing at the same time, and nothing that holds up the TV's screen.
                AppLog.i("Companion", "Logs downloaded to a phone")
                val text = AppLog.bundleBytes()
                respond(
                    sock, 200, "text/plain; charset=utf-8", text,
                    extra = "Content-Disposition: attachment; filename=\"relay-logs.txt\"\r\n",
                )
            }

            method == "GET" && action == "library" -> respond(sock, 200, "text/html; charset=utf-8", LibraryPage.html(token, CSS).toByteArray())

            method == "GET" && action == "api/library" -> {
                val json = onMain { LibraryPage.snapshot() }
                respond(sock, 200, "application/json; charset=utf-8", json.toByteArray())
            }

            method == "POST" && action == "api/library" -> {
                val text = String(body, Charsets.UTF_8)
                val result = onMain {
                    try {
                        LibraryPage.apply(text)
                    } catch (e: IllegalArgumentException) {
                        "Nothing changed: ${e.message}"
                    }
                }
                AppLog.i("Companion", "Library edit from phone: $result")
                respond(sock, 200, "text/plain; charset=utf-8", result.toByteArray())
            }

            else -> respond(sock, 404, "text/plain", "Not found".toByteArray())
        }
    }

    private fun <T> onMain(block: () -> T): T {
        val task = FutureTask(Callable { block() })
        main.post(task)
        return task.get(10, TimeUnit.SECONDS)
    }

    private fun respond(sock: Socket, code: Int, type: String, bytes: ByteArray, extra: String = "") =
        LanHttp.respond(sock, code, type, bytes, extra)

    private fun parseForm(body: String): Map<String, String> =
        body.split('&').mapNotNull { pair ->
            val i = pair.indexOf('=')
            if (i <= 0) null else URLDecoder.decode(pair.substring(0, i), "UTF-8") to URLDecoder.decode(pair.substring(i + 1), "UTF-8")
        }.toMap()

    // ---------- Pages ----------

    private fun message(title: String, text: String) = """
        <!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
        <title>Relay</title><style>$CSS</style></head><body><main><h1>$title</h1><p>$text</p>
        <p><a href="/$token/">Back</a></p></main></body></html>
    """.trimIndent()

    private fun page(hosts: List<String>) = """
        <!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
        <title>Relay on your TV</title><style>$CSS</style></head><body><main>
        <h1>Relay <span>on your TV</span></h1>
        <p class="hint">Enter sign-in details, keys and sync tokens directly in Relay.</p>
        ${if (scope == CompanionScope.FULL) buildSourcesSectionHtml(token, hosts) + restSections() else ""}
        </main></body></html>
    """.trimIndent()

    private fun restSections() = """
        <section><h2>Edit your library</h2>
        <p class="hint">Hide, show or pin categories and whole countries, reorder or remove favourite channels and rename channels, with your phone's keyboard.</p>
        <a class="button" href="/$token/library">Open the editor</a></section>

        <section><h2>Logs</h2>
        <p class="hint">Save the TV's troubleshooting log on this phone, to share it. Logins, passwords and keys are removed.</p>
        <a class="button" href="/$token/logs">Download logs</a></section>

        <section><h2>Backup</h2>
        <p class="hint">Profiles, favourites, history, channel groups and settings. Your login, PINs and API keys aren't included.</p>
        <a class="button" href="/$token/backup.json" download="relay-backup.json">Download backup</a>
        <p class="hint">$TRANSFER_NOTE</p>
        <p class="hint">To include selected keys, prepare a password-protected backup in Relay on the TV first.</p>
        <a class="button" href="/$token/backup.relay" download="relay-backup.relay">Download prepared encrypted backup</a></section>

        <section><h2>Restore</h2>
        <p class="hint">Choose a Relay backup file. For an encrypted backup, enter the password on the TV. It replaces this TV's profiles, favourites, history, channel groups and settings. Relay asks you to confirm on the TV before applying the backup. PINs already set on this TV are kept. If sync is on, the restored data spreads to your other screens.</p>
        <input type="file" id="file" accept=".json,.relay,application/json,application/octet-stream">
        <button id="restore" type="button">Restore to TV</button>
        <p id="result" class="hint"></p></section>

        <script>
        document.getElementById('restore').onclick = function () {
          var f = document.getElementById('file').files[0], out = document.getElementById('result');
          if (!f) { out.textContent = 'Choose a backup file first.'; return; }
          var r = new FileReader();
          r.onload = function () {
            fetch('/$token/restore', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: r.result })
              .then(function (x) { return x.text(); }).then(function (t) { out.textContent = t; })
              .catch(function () { out.textContent = 'The TV did not answer. Is Relay still showing the QR code?'; });
          };
          r.readAsText(f);
        };
        </script>
    """

    companion object {
        private const val PREFERRED_PORT = 8787
        internal const val MAX_BODY = 4 * 1024 * 1024
        internal const val HEAD_TIMEOUT_MS = 3_000
        internal const val BODY_TIMEOUT_MS = 15_000
        internal const val MAX_ACTIVE = 8

        /** A pairing message is a public key or a sealed bundle of keys: a few kilobytes. */
        internal const val PAIR_MAX_BODY = 16 * 1024
        internal const val PAIR_DEADLINE_MS = 10_000L
        /** A 4 MB backup over home Wi-Fi takes seconds; a minute is room enough, and not for ever. */
        internal const val BODY_DEADLINE_MS = 60_000L

        /**
         * The largest body [path] may send, or null when the path is refused (404): the secret path takes a backup;
         * pairing takes [PAIR_MAX_BODY], and only while this screen is waiting to join ([pairingOpen]).
         */
        internal fun bodyLimit(path: String, token: String, pairingOpen: Boolean): Int? = when {
            !pathAllowed(path, token) -> null
            path.startsWith("/pair/") -> if (pairingOpen) PAIR_MAX_BODY else null
            else -> MAX_BODY
        }

        /** Shown beside the backup button. */
        internal const val TRANSFER_NOTE =
            "The file goes straight from the TV to this phone over your home network, as plain HTTP (not encrypted), " +
                "and only while the QR code is showing on the TV."

        /** Paths that get past the header read: this page's secret code, or pairing (which checks its own seal). */
        internal fun pathAllowed(path: String, token: String): Boolean =
            path.startsWith("/pair/") || path == "/$token" || path.startsWith("/$token/")

        internal const val CSS = """
            body{margin:0;background:#0b1220;color:#e8eef7;font:16px/1.45 system-ui,-apple-system,Roboto,sans-serif}
            main{max-width:560px;margin:0 auto;padding:20px}
            h1{color:#3ddc97;font-size:28px;margin:8px 0 18px}h1 span{color:#8a98b0;font-size:16px;font-weight:400}
            h2{font-size:18px;margin:0 0 6px}
            section{background:#141e30;border-radius:14px;padding:16px;margin:0 0 16px}
            label{display:block;font-size:13px;color:#8a98b0;margin:10px 0 0}
            input,textarea{display:block;width:100%;box-sizing:border-box;margin-top:4px;padding:11px;border-radius:9px;
              border:1px solid #1e2b45;background:#0b1220;color:#e8eef7;font-size:16px}
            button,.button{display:inline-block;margin-top:14px;padding:12px 20px;border:0;border-radius:999px;
              background:#3ddc97;color:#000;font-weight:600;font-size:16px;text-decoration:none}
            .hint{color:#8a98b0;font-size:13px;margin:4px 0}
            .state{color:#3ddc97;font-weight:600;margin-left:6px}
            label.check{display:flex;align-items:center;color:#e8eef7;margin:8px 0 4px}
            label.check input{display:inline-block;width:auto;margin:0 8px 0 0}
            a{color:#6cb4ff}
        """

        private fun randomToken(): String {
            val chars = "abcdefghjkmnpqrstuvwxyz23456789"
            val rnd = SecureRandom()
            return (1..10).map { chars[rnd.nextInt(chars.length)] }.joinToString("")
        }

        /** The TV's address on the home network (Wi-Fi or Ethernet). */
        fun lanAddress(): String? = try {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && !it.isVirtual }
                .sortedBy { if (it.name.startsWith("wlan") || it.name.startsWith("eth")) 0 else 1 }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
                ?.hostAddress
        } catch (_: Exception) {
            null
        }

        internal fun buildSourcesSectionHtml(token: String, hosts: List<String>): String = buildString {
            append("<section><h2>TorBox and add-ons</h2><p class=\"hint\">To send credentials from your phone, open Set up sources with a phone in Relay.</p>")
            hosts.forEachIndexed { index, host ->
                val escaped = host.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                append("<form method=\"post\" action=\"/$token/sources-remove\">")
                append("<input type=\"hidden\" name=\"index\" value=\"$index\"><span>$escaped</span>")
                append("<button type=\"submit\">Remove</button></form>")
            }
            append("</section>")
        }
    }
}
