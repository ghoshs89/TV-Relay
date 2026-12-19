package dev.relay.tv.sync

import android.content.Context
import dev.relay.tv.data.AppLog
import dev.relay.tv.data.Jsons
import dev.relay.tv.data.SyncSeal
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.io.File

/**
 * Where this screen keeps its sync set-up: the repository, the token and the household key (held like
 * the provider password, never in a backup or the log), and, in a file of its own, what it last agreed
 * with the sync file. Nothing here exists until sync is set up from the phone page or by joining.
 */
class SyncSettings internal constructor(
    private val prefs: android.content.SharedPreferences,
    private val stateFile: File,
) {
    constructor(ctx: Context) : this(ctx.getSharedPreferences("relay_sync", Context.MODE_PRIVATE), File(ctx.filesDir, "sync-state.json"))

    class Config(val repo: Repo, val token: String, val key: ByteArray)

    var config: Config?
        get() {
            val repo = prefs.getString("repo", null)?.let { Repo.parse(it) } ?: return null
            val token = prefs.getString("token", null)?.takeIf { it.isNotBlank() } ?: return null
            val key = prefs.getString("key", null)?.let { SyncSeal.keyFromText(it) } ?: return null
            return Config(repo, token, key)
        }
        set(c) {
            val e = prefs.edit()
            if (c == null) {
                e.remove("repo").remove("token").remove("key").remove("pending_changes")
            } else {
                e.putString("repo", c.repo.toString()).putString("token", c.token).putString("key", SyncSeal.keyToText(c.key))
            }
            // commit(): the set-up must be on disk before the first run starts.
            if (!e.commit()) throw java.io.IOException("Could not save sync settings")
        }

    var pendingChanges: Boolean
        get() = prefs.getBoolean("pending_changes", false)
        set(value) {
            prefs.edit().putBoolean("pending_changes", value).apply()
        }

    /** Replaces only the token (it expired, or was remade); the repository and key stay. */
    fun replaceToken(token: String) {
        prefs.edit().putString("token", token).commit()
    }

    val enabled: Boolean get() = config != null

    /** Values that must never reach a log line. */
    fun secrets(): List<String> {
        val t = prefs.getString("token", null)
        val k = prefs.getString("key", null)
        return listOfNotNull(t?.takeIf { it.length >= 8 }, k?.takeIf { it.length >= 8 })
    }

    val stateStore = object : SyncStateStore {
        @Synchronized
        override fun load(): SyncState = try {
            if (stateFile.exists()) Jsons.json.decodeFromString<SyncState>(stateFile.readText()) else SyncState()
        } catch (e: Exception) {
            AppLog.w("Sync", "The sync state could not be read; starting it again", e)
            SyncState()
        }

        @Synchronized
        override fun save(state: SyncState) {
            dev.relay.tv.data.replaceText(stateFile, Jsons.json.encodeToString(state))
        }
    }

    /** Apply returns the undo action. Never activate a merged base over the old profile ids. */
    internal fun installJoin(next: Config, state: SyncState, apply: () -> (() -> Unit)) {
        val previous = config
        val pending = previous == null && pendingChanges
        val oldState = if (stateFile.exists()) stateFile.readText() else null
        val undo = apply()
        var saved = false
        try {
            stateStore.save(state)
            saved = true
            config = next
        } catch (e: Exception) {
            // A failed preferences commit may already have changed the in-memory config.
            // A failed atomic rename, on the other hand, leaves the previous state intact.
            if (saved) {
                runCatching {
                    config = previous
                    if (pending) pendingChanges = true
                }.onFailure(e::addSuppressed)
                runCatching {
                    if (oldState != null) dev.relay.tv.data.replaceText(stateFile, oldState)
                    else if (stateFile.exists() && !stateFile.delete()) throw java.io.IOException("Cannot restore sync state")
                }.onFailure(e::addSuppressed)
            }
            runCatching(undo).onFailure(e::addSuppressed)
            throw e
        }
    }

    /** Forgets the set-up on this screen. The data stays, only the connection goes. */
    fun clear() {
        config = null
        stateFile.delete()
        File(stateFile.parentFile, "sync-state.json.tmp").delete()
    }
}
