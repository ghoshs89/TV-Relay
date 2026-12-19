package dev.relay.tv.sync

import dev.relay.tv.data.AppLog
import dev.relay.tv.data.Profile
import dev.relay.tv.data.ProfileFold
import dev.relay.tv.data.Screen
import dev.relay.tv.data.SyncCodec
import dev.relay.tv.data.SyncData
import dev.relay.tv.data.BaseRec
import dev.relay.tv.data.SealException
import dev.relay.tv.data.SyncApplied
import dev.relay.tv.data.SyncClock
import dev.relay.tv.data.SyncDiff
import dev.relay.tv.data.SyncDoc
import dev.relay.tv.data.SyncDocException
import dev.relay.tv.data.SyncMerge
import dev.relay.tv.data.SyncRec
import dev.relay.tv.data.SyncSeal
import dev.relay.tv.data.WrongAccountException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/** What this screen remembers between runs. Never holds the key, the token or any content. */
@Serializable
data class SyncState(
    /** Per item, what this screen last agreed with the file. */
    val base: Map<String, BaseRec> = emptyMap(),
    /** The latest change time issued or seen (see [SyncClock]). */
    val clock: Long = 0L,
    /** Tag of the file as this screen last saw it. */
    val version: String? = null,
    /** When this screen last told the file it exists; refreshed rarely so it does not cause writes. */
    val screenSeen: Long = 0L,
    val lastOk: Long = 0L,
    /** False until the first run has completed on this screen. */
    val synced: Boolean = false,
    val lastBackup: Long = 0L,
)

interface SyncStateStore {
    fun load(): SyncState
    fun save(state: SyncState)
}

/** What applying the merged file to the store gave. */
class Applied(
    /** The items as the store holds them after writing. */
    val after: Map<String, JsonElement>,
    /** The items the merge meant the store to hold. */
    val intended: Map<String, JsonElement>,
    val summary: SyncApplied? = null,
)

/**
 * The screen's own data, as seen by the engine. The real one reads and writes [dev.relay.tv.data.Store];
 * tests use a plain map, so the whole loop is tested without a device.
 */
interface SyncLocal {
    val deviceId: String

    /** Tag of this screen's provider login, or "" when it has none yet. */
    fun accountTag(): String

    /** The current state as items, including this screen's own entry (seen at [screenSeen]). */
    fun items(screenSeen: Long): Map<String, JsonElement>

    /** When the item was last changed here, if known (see [dev.relay.tv.data.SyncDiff.export]). */
    fun changedAt(key: String, v: JsonElement?): Long?

    /** True for a setting that still has its factory value. */
    fun isDefault(key: String, v: JsonElement): Boolean

    /** Writes what the merge decided. Only items still as [items] saw them are touched. */
    fun apply(merged: Map<String, SyncRec>): Applied

    /** Keeps a copy of the data before sync changes it. */
    fun backup(reason: String)
}

/** A join exports folded ids, but never changes the live store while negotiating a write. */
internal class JoiningLocal(
    private val delegate: SyncLocal,
    private val name: String,
    private val snapshot: () -> SyncData,
    private val persist: (SyncData, SyncData, Map<String, Profile>, SyncState) -> Unit,
) : SyncLocal by delegate {
    private lateinit var original: SyncData
    private lateinit var folded: SyncData
    private lateinit var plan: Map<String, Profile>
    private lateinit var day: String
    private lateinit var originalIds: Map<String, String>

    fun prepare(remote: SyncDoc, today: String, account: String) {
        original = snapshot()
        if (SyncCodec.accountTag(original.account) != account) throw java.io.IOException("Account changed during join")
        day = today
        plan = ProfileFold.plan(original.profiles, SyncCodec.profilesIn(remote.recs))
        originalIds = plan.entries.associate { (from, into) -> into.id to from }
        fun <T> move(values: Map<String, T>) = values.mapKeys { plan[it.key]?.id ?: it.key }
        folded = original.copy(
            profiles = original.profiles.map { plan[it.id] ?: it },
            favs = move(original.favs), history = move(original.history), marks = move(original.marks),
            dismissed = move(original.dismissed), useOwn = move(original.useOwn),
            useOthers = move(original.useOthers), allow = move(original.allow),
        )
    }

    override fun changedAt(key: String, v: JsonElement?): Long? {
        // Only rewrite the owner segment. The rest can contain further colons and ids.
        val prefix = key.substringBefore(':')
        val localKey = when (prefix) {
            "hist", "fav", "favorder", "allow", "mark", "dis", "profile", "kids", "use" -> {
                val owner = key.substringAfter(':').substringBefore(':')
                val from = originalIds[owner]
                if (from == null) key else key.replaceFirst("$prefix:$owner", "$prefix:$from")
            }
            else -> key
        }
        return delegate.changedAt(localKey, v)
    }

    override fun items(screenSeen: Long): Map<String, JsonElement> {
        folded = folded.copy(screens = mapOf(deviceId to Screen(name, screenSeen)))
        return SyncCodec.toRecords(folded, deviceId, day, System.currentTimeMillis())
    }

    override fun apply(merged: Map<String, SyncRec>): Applied {
        val next = SyncCodec.fromRecords(merged, folded, deviceId, day).copy(screens = folded.screens)
        val items = SyncCodec.toRecords(next, deviceId, day, System.currentTimeMillis())
        folded = next
        return Applied(items, items, SyncApplied(
            1, original.account != next.account, original.profiles != next.profiles,
            original.settings != next.settings || original.channels != next.channels || original.pinnedCats != next.pinnedCats,
        ))
    }

    fun commit(state: SyncState) = persist(original, folded, plan, state)
}

/** A screen listed in the sync file. */
data class ScreenInfo(val id: String, val name: String, val seen: Long)

enum class SyncResult {
    UpToDate, Pulled, Pushed, Both,
    Offline, Refused, NotFound, WrongKey, WrongAccount, NeedsUpdate, Problem,
}

class SyncOutcome(
    val result: SyncResult,
    /** A sentence for the viewer when something went wrong. */
    val message: String = "",
    /** "3 watched titles, 1 favourite from Living room TV" */
    val pulled: String = "",
    val pushed: String = "",
    val applied: SyncApplied? = null,
    /** Size of the file written, 0 if none. */
    val bytes: Int = 0,
    /** The screens the file knows, newest first (this one included). */
    val screens: List<ScreenInfo> = emptyList(),
    val retryAt: Long = 0,
) {
    val ok: Boolean get() = result == SyncResult.UpToDate || result == SyncResult.Pulled || result == SyncResult.Pushed || result == SyncResult.Both
}

/**
 * One sync: read the file, open it, work out what changed here, merge, write back if the merge has
 * something the file lacked, and apply to this screen if the file had something it lacked. If another
 * screen wrote in between, it starts again (at most [MAX_ATTEMPTS] times). A wrong key, a damaged
 * file or another provider account stops it before anything is written or changed.
 */
class SyncEngine(
    private val local: SyncLocal,
    private val transport: SyncTransport,
    private val key: ByteArray,
    private val state: SyncStateStore,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val today: () -> String = { java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()) },
) {

    fun run(): SyncOutcome {
        repeat(MAX_ATTEMPTS) {
            try {
                once()?.let { return it }
            } catch (e: java.io.IOException) {
                AppLog.w("Sync", "Sync could not complete", e)
                val message = when (e.message) {
                    "Local data changed during join", "Account changed during join" -> "${e.message}. Please try again."
                    else -> "Could not save sync data on this screen."
                }
                return SyncOutcome(SyncResult.Problem, message)
            }
        }
        return SyncOutcome(SyncResult.Problem, "Other screens kept changing the sync file. Relay will try again soon.")
    }

    private fun failed(e: TransportException) = SyncOutcome(
        when (e.problem) {
            Problem.Offline -> SyncResult.Offline
            Problem.Refused -> SyncResult.Refused
            Problem.NotFound -> SyncResult.NotFound
            else -> SyncResult.Problem
        },
        e.message.orEmpty(), retryAt = e.retryAt,
    )

    /** One attempt; null means another screen wrote meanwhile and the caller should try again. */
    private fun once(): SyncOutcome? {
        val join = local as? JoiningLocal
        val st = if (join != null) SyncState() else state.load()
        val clock = SyncClock(st.clock)
        val t = now()
        val day = today()

        val remote = try {
            transport.read()
        } catch (e: TransportException) {
            return failed(e)
        }
        val remoteDoc = if (remote == null) null else try {
            SyncDoc.parse(String(SyncSeal.open(remote.bytes, key), Charsets.UTF_8))
        } catch (e: SealException) {
            val newer = e.message.orEmpty().contains("newer Relay")
            return SyncOutcome(
                when {
                    newer -> SyncResult.NeedsUpdate
                    e.wrongKey -> SyncResult.WrongKey
                    else -> SyncResult.Problem
                },
                e.message.orEmpty(),
            )
        } catch (e: SyncDocException) {
            return SyncOutcome(SyncResult.Problem, e.message.orEmpty())
        }
        if (remoteDoc != null && remoteDoc.newer) {
            return SyncOutcome(SyncResult.NeedsUpdate, "Update Relay on this screen to keep syncing. The sync file was written by a newer version.")
        }
        val account = local.accountTag()
        if (join != null) {
            if (remoteDoc == null) return SyncOutcome(SyncResult.NotFound, "The household sync file is missing.")
            if (account.isNotBlank() && remoteDoc.account.isNotBlank() && account != remoteDoc.account) {
                return SyncOutcome(SyncResult.WrongAccount, "This screen is signed in to a different provider account than the other screens.")
            }
            join.prepare(remoteDoc, day, account)
        }
        remoteDoc?.let { clock.observe(SyncMerge.latest(it)) }

        val seen = if (!st.synced || t - st.screenSeen > SEEN_REFRESH_MS) t else st.screenSeen
        val items = local.items(seen)
        val exported = SyncDiff.export(items, st.base, local.deviceId, clock, t, local::changedAt, local::isDefault)
        val localDoc = SyncDoc(account = account, recs = exported)
        val merged = try {
            SyncMerge.merge(localDoc, remoteDoc ?: SyncDoc(), t, day)
        } catch (e: WrongAccountException) {
            return SyncOutcome(SyncResult.WrongAccount, "This screen is signed in to a different provider account than the other screens.")
        }
        clock.observe(SyncMerge.latest(merged))

        val push = remoteDoc == null || SyncMerge.differences(merged, remoteDoc) > 0
        val pull = SyncMerge.differences(merged, localDoc) > 0
        val names = { dev: String -> screenName(merged.recs, dev) }
        val pulledText = if (pull) SyncSummary.describe(merged.recs, localDoc.recs, names) else ""
        val pushedText = if (push) SyncSummary.describe(merged.recs, remoteDoc?.recs.orEmpty(), names) else ""

        var lastBackup = st.lastBackup
        if ((push || pull) && (!st.synced || (pulledText.isNotEmpty() && t - st.lastBackup > BACKUP_EVERY_MS))) {
            local.backup(if (!st.synced) "before the first sync" else "before changes from another screen")
            lastBackup = t
        }

        var version = remote?.version
        var bytes = 0
        if (push) {
            val sealed = SyncSeal.seal(merged.encode().toByteArray(Charsets.UTF_8), key)
            if (sealed.size > MAX_BYTES) {
                return SyncOutcome(SyncResult.Problem, "The sync file has grown too large (${sealed.size / 1024} KB). Remove old history on a screen and try again.")
            }
            when (val w = try {
                transport.write(sealed, remote?.version)
            } catch (e: TransportException) {
                return failed(e)
            }) {
                is WriteResult.Saved -> {
                    version = w.version
                    bytes = sealed.size
                }
                WriteResult.Changed -> {
                    if (join == null) state.save(st.copy(clock = clock.last))
                    return null
                }
            }
        }

        val applied = if (pull || join != null) local.apply(merged.recs) else null
        // These are full snapshots. Missing entries must stay missing after a deletion.
        val base = SyncDiff.rebaseChecked(
            merged.recs,
            applied?.after ?: items,
            applied?.intended ?: items,
            st.base,
        )
        val agreed = SyncState(
            base = base, clock = clock.last, version = version, screenSeen = seen, lastOk = t,
            synced = true, lastBackup = lastBackup,
        )
        if (join != null) join.commit(agreed) else state.save(agreed)

        val result = when {
            pulledText.isNotEmpty() && pushedText.isNotEmpty() -> SyncResult.Both
            pushedText.isNotEmpty() -> SyncResult.Pushed
            pulledText.isNotEmpty() -> SyncResult.Pulled
            else -> SyncResult.UpToDate
        }
        return SyncOutcome(
            result, pulled = pulledText, pushed = pushedText, applied = applied?.summary, bytes = bytes,
            screens = screensOf(merged.recs),
        )
    }

    /**
     * Takes this screen (or [id]) off the list of screens in the file. Best effort, one attempt: the data
     * stays, only the entry goes. Another screen still holding the key re-adds itself when it syncs.
     */
    fun forget(id: String): Boolean {
        return try {
            val remote = transport.read() ?: return true
            val doc = SyncDoc.parse(String(SyncSeal.open(remote.bytes, key), Charsets.UTF_8))
            if (doc.newer) return false
            val rec = doc.recs["screen:$id"] ?: return true
            if (rec.gone) return true
            val clock = SyncClock(maxOf(state.load().clock, SyncMerge.latest(doc)))
            val gone = SyncRec(clock.next(now()), local.deviceId, null)
            val next = doc.copy(recs = doc.recs + ("screen:$id" to gone))
            transport.write(SyncSeal.seal(next.encode().toByteArray(Charsets.UTF_8), key), remote.version) is WriteResult.Saved
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Seals the file again with [newKey], which is how a household locks out a lost screen: the screens
     * that still hold the old key can no longer open it. Needs the current key to work. Returns false
     * when the file could not be read, opened or written; nothing changes then.
     */
    fun rekey(newKey: ByteArray): Boolean {
        return try {
            val remote = transport.read() ?: return false
            val plain = SyncSeal.open(remote.bytes, key)
            transport.write(SyncSeal.seal(plain, newKey), remote.version) is WriteResult.Saved
        } catch (e: Exception) {
            false
        }
    }

    private fun screensOf(recs: Map<String, SyncRec>): List<ScreenInfo> = recs.entries
        .filter { it.key.startsWith("screen:") && !it.value.gone }
        .mapNotNull { (k, r) ->
            val o = r.v as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
            val name = (o["name"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: return@mapNotNull null
            val seen = (o["seen"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull() ?: 0L
            ScreenInfo(k.removePrefix("screen:"), name, seen)
        }
        .sortedWith(compareByDescending<ScreenInfo> { it.seen }.thenBy { it.id })

    private fun screenName(recs: Map<String, SyncRec>, dev: String): String? =
        ((recs["screen:$dev"]?.v as? kotlinx.serialization.json.JsonObject)?.get("name") as? kotlinx.serialization.json.JsonPrimitive)?.content

    companion object {
        const val MAX_ATTEMPTS = 3

        /** GitHub's contents API carries files up to 1 MB; base64 adds a third. */
        const val MAX_BYTES = 700_000

        /** A screen tells the file it is still here this often at most, so quiet screens do not cause writes. */
        const val SEEN_REFRESH_MS = 6L * 3_600_000L
        const val BACKUP_EVERY_MS = 6L * 3_600_000L
    }
}
