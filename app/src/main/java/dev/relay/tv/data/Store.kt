package dev.relay.tv.data

import android.content.Context
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Small on-device store: account, profiles, settings, and per-profile favourites and history.
 * [version] bumps on every write so Compose screens that read it recompose.
 */
class Store(ctx: Context) {
    private val appCtx = ctx.applicationContext
    internal val smbCredentials by lazy {
        dev.relay.tv.data.smb.SmbCredentialStore(appCtx.noBackupFilesDir.resolve("smb"))
    }
    private val prefs = ctx.getSharedPreferences("relay", Context.MODE_PRIVATE)
    private val cache = ConcurrentHashMap<String, Any>()

    /**
     * When each stored item was last written in this run, so a change can be given the time it was made
     * when it is synced a little later. Not saved: after a restart, sync falls back to its own clock.
     */
    private val touched = ConcurrentHashMap<String, Long>()
    /** Changes to settings, profiles, favourites and the like. */
    val version = mutableIntStateOf(0)

    /** Changes to the watch history, kept apart so saving playback progress doesn't redraw every screen. */
    val historyVersion = mutableIntStateOf(0)

    private inline fun <reified T> read(key: String, def: T): T {
        val cached = cache[key]
        if (cached === CORRUPT) return def
        (cached as? T)?.let { return it }
        val raw = prefs.getString(key, null) ?: return def
        val v: T = try {
            Jsons.json.decodeFromString<T>(raw)
        } catch (e: Exception) {
            AppLog.w("Store", "Corrupt stored value for $key; using default", e)
            cache.putIfAbsent(key, CORRUPT)
            return def
        }
        if (v != null) {
            val existing = cache.putIfAbsent(key, v as Any)
            if (existing != null && existing !== CORRUPT) (existing as? T)?.let { return it }
        }
        return v
    }

    /**
     * Saving to disk happens in the background, newest value per key (see [WriteBehind]); the value
     * and the version counters change at once so screens see it immediately. [flush] makes sure
     * everything is on disk.
     */
    private inline fun <reified T> write(key: String, v: T, history: Boolean = false, sync: Boolean = !history) {
        touched[key] = System.currentTimeMillis()
        if (v == null) {
            cache.remove(key)
            behind.put(key, null)
            // Removals are rare (a deleted profile); settle them now so nothing can read the old value back.
            behind.flush()
        } else {
            cache[key] = v as Any
            val serializer = kotlinx.serialization.serializer<T>()
            behind.put(key) { Jsons.json.encodeToString(serializer, v) }
        }
        if (history) historyVersion.intValue++ else version.intValue++
        if (sync && !quiet) onSyncChange?.invoke()
    }

    /** Set by the app: told when something that syncs was changed here (it waits a little, then syncs). */
    @Volatile var onSyncChange: (() -> Unit)? = null

    /** True while a sync is writing its result, so that is not mistaken for a change made here. */
    @Volatile private var quiet = false

    private val saver = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "relay-store").apply { isDaemon = true } }
    private val behind = WriteBehind(
        post = { task -> saver.schedule(task, SAVE_DELAY_MS, TimeUnit.MILLISECONDS) },
        save = { batch ->
            val t = System.nanoTime()
            val edit = prefs.edit()
            for ((k, text) in batch) if (text == null) edit.remove(k) else edit.putString(k, text)
            edit.apply()
            val ms = (System.nanoTime() - t) / 1_000_000
            if (ms > 8) AppLog.d("Store", "Saved ${batch.size} item(s) in $ms ms: ${batch.keys.joinToString()}")
        },
    )

    /** Saves anything still waiting. Called when the app stops, and before a backup is read or restored. */
    fun flush() = behind.flush()

    private val accountLock = Any()
    private var downloadAccountIds: Map<String, String>? = null
    private var activeDownloadAccount: Pair<Account, String>? = null
    @Volatile var onDownloadAccountChanged: (() -> Unit)? = null

    var account: Account?
        get() = read<Account?>("account", null)
        set(value) { setAccount(value, editing = false) }

    fun editAccount(value: Account) = setAccount(value, editing = true)

    private fun downloadAccountKey(account: Account): String {
        val hosts = account.hosts.map { XtreamApi.normalizeHost(it, allowLoopback = true) }.distinct().sorted()
        val text = Jsons.json.encodeToString(listOf(account.username) + hosts)
        return java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
            .joinToString("") { "%02x".format(java.util.Locale.ROOT, it) }
    }

    private fun downloadId(value: Account, preserve: String? = null, staged: MutableMap<String, String>? = null): String {
        val cached = activeDownloadAccount
        if (staged == null && preserve == null && cached != null && cached.first == value) return cached.second
        val ids = staged ?: downloadAccountIds ?: read<Map<String, String>>("download_account_ids", emptyMap())
        val key = downloadAccountKey(value)
        val id = preserve ?: ids[key] ?: java.util.UUID.randomUUID().toString()
        if (staged != null) {
            staged[key] = id
            return id
        }
        if (ids[key] != id) {
            val next = ids + (key to id)
            check(prefs.edit().putString("download_account_ids", Jsons.json.encodeToString(next)).commit())
            downloadAccountIds = next
        }
        activeDownloadAccount = value to id
        return id
    }

    fun downloadAccountId(): String? = synchronized(accountLock) { account?.let { downloadId(it) } }

    private fun updateDownloadOwner(old: Account?, value: Account?, staged: MutableMap<String, String>? = null): Boolean {
        val previousId = old?.let { downloadId(it, staged = staged) }
        val canPreserve = old != null && value != null && old.username == value.username &&
            old.hosts.map { XtreamApi.normalizeHost(it, allowLoopback = true) }.intersect(
                value.hosts.map { XtreamApi.normalizeHost(it, allowLoopback = true) }.toSet(),
            ).isNotEmpty()
        val nextId = value?.let { downloadId(it, previousId.takeIf { canPreserve }, staged) }
        return previousId != nextId
    }

    private fun setAccount(value: Account?, editing: Boolean) {
        val changed = synchronized(accountLock) {
            val ownerChanged = updateDownloadOwner(account, value)
            write("account", value)
            ownerChanged
        }
        if (changed) onDownloadAccountChanged?.invoke()
    }

    var profiles: List<Profile>
        get() = read<List<Profile>>("profiles", emptyList())
        set(v) { withMdbConsent { write("profiles", v) } }

    var onSourcesConfigChanged: (() -> Unit)? = null

    var settings: Settings
        get() = read("settings", Settings())
        set(v) {
            // Remember when each setting that syncs was changed, so the latest change wins between screens.
            val old = read("settings", Settings())
            val stamps = read<Map<String, Long>>("settings_at", emptyMap())
            val updated = SettingsSplit.stamp(old, v, stamps, System.currentTimeMillis())
            val shared = updated !== stamps
            if (shared) write("settings_at", updated, sync = false)
            withMdbConsent { write("settings", v, sync = shared) }
            if (old.torboxKey != v.torboxKey || old.addonUrls != v.addonUrls || old.disabledAddonIds != v.disabledAddonIds) {
                onSourcesConfigChanged?.invoke()
            }
        }

    /** A random name for this screen in the sync file; made once and kept. */
    val deviceId: String by lazy {
        prefs.getString("device_id", null) ?: java.util.UUID.randomUUID().toString().replace("-", "").take(10)
            .also { prefs.edit().putString("device_id", it).apply() }
    }

    var activeHost: String?
        get() = prefs.getString("active_host", null)
        set(v) { prefs.edit().putString("active_host", v).apply() }

    var lastProfileId: String?
        get() = prefs.getString("last_profile", null)
        set(v) { prefs.edit().putString("last_profile", v).apply() }

    /** Salted hash of the parent PIN (see [ParentPin]); null when none is set. Never backed up. */
    var parentPin: String?
        get() = prefs.getString(PARENT_PIN, null)
        set(v) {
            touched[PARENT_PIN] = System.currentTimeMillis()
            if (v == null) prefs.edit().remove(PARENT_PIN).apply() else prefs.edit().putString(PARENT_PIN, v).apply()
            version.intValue++
            if (!quiet) onSyncChange?.invoke()
        }

    val hasParentPin: Boolean get() = !parentPin.isNullOrEmpty()

    // ---------- Device-local storage & add-on metadata ----------

    private val storagePrefs by lazy { appCtx.getSharedPreferences("relay_storage", Context.MODE_PRIVATE) }

    val lastCleanedVersionCode: Int
        get() = storagePrefs.getInt("last_cleaned_version_code", 0)

    fun setLastCleanedVersionCode(code: Int) {
        storagePrefs.edit().putInt("last_cleaned_version_code", code).apply()
    }

    fun addonMeta(): Map<String, AddonMeta> = read<Map<String, AddonMeta>>("addon_meta", emptyMap())

    fun setAddonMeta(id: String, meta: AddonMeta) {
        val cur = addonMeta()
        if (cur[id] == meta) return
        write("addon_meta", cur + (id to meta), sync = false)
    }

    fun setAddonMetas(updates: Map<String, AddonMeta>) {
        if (updates.isEmpty()) return
        val cur = addonMeta()
        val next = cur + updates
        if (next == cur) return
        write("addon_meta", next, sync = false)
    }

    fun pruneAddonMeta(keepIds: Set<String>) {
        val cur = addonMeta()
        val next = cur.filterKeys { it in keepIds }
        if (next.size != cur.size) write("addon_meta", next, sync = false)
    }

    init {
        migrateAddonsOnInit()
    }

    /**
     * One-time normalization and duplicate cleanup at Store startup (never inside a Compose getter):
     * collapses exact canonical duplicates, preserves enabled state when any duplicate copy was enabled,
     * and remaps legacy raw-URL `addon_meta` keys to canonical hashes before pruning orphans.
     */
    private fun migrateAddonsOnInit() {
        val curSettings = read("settings", Settings())
        val curMeta = read<Map<String, AddonMeta>>("addon_meta", emptyMap())
        if (curSettings.addonUrls.isEmpty() && curSettings.disabledAddonIds.isEmpty() && curMeta.isEmpty()) return
        val res = AddonUrls.dedupe(curSettings.addonUrls, curSettings.disabledAddonIds, curMeta)
        if (!res.changed) return
        val nextSettings = curSettings.copy(addonUrls = res.urls, disabledAddonIds = res.disabledIds)
        cache["settings"] = nextSettings
        cache["addon_meta"] = res.metas
        prefs.edit()
            .putString("settings", Jsons.json.encodeToString(nextSettings))
            .putString("addon_meta", Jsons.json.encodeToString(res.metas))
            .apply()
    }

    // ---------- Favourites ----------

    fun favs(pid: String): List<FavItem> = read<List<FavItem>>("fav_$pid", emptyList())

    fun setFavs(pid: String, list: List<FavItem>) = write("fav_$pid", list)

    fun isFav(pid: String, kind: String, id: Int) = favs(pid).any { it.kind == kind && it.id == id }

    fun toggleFav(pid: String, item: FavItem) {
        val list = favs(pid)
        val exists = list.any { it.kind == item.kind && it.id == item.id }
        write(
            "fav_$pid",
            if (exists) list.filterNot { it.kind == item.kind && it.id == item.id } else listOf(item.copy(at = System.currentTimeMillis())) + list,
        )
    }

    /**
     * Once per screen: profiles with their own Home layout get the Watch next rows (see
     * [HomeLayout.withWatchNext]). Profiles on the default layout get them with the new defaults.
     */
    /**
     * Whether the one-time "Set up kids profiles" prompt (after updating from a version without years of birth)
     * still has something to offer. Decided once at the first start of a version that has it: a household
     * whose kids profiles all have a year of birth and channels never sees it.
     */
    fun kidsSetupDue(): Boolean = !prefs.getBoolean(KIDS_SETUP_OFFERED, false) &&
        profiles.any { it.kids && (it.birthYear == 0 || it.kidsChannels.isEmpty()) }

    fun kidsSetupOffered() {
        prefs.edit().putBoolean(KIDS_SETUP_OFFERED, true).apply()
    }

    /** At start-up: nothing to set up now means the prompt is never needed on this screen. */
    fun settleKidsSetup() {
        if (!prefs.getBoolean(KIDS_SETUP_OFFERED, false) && !kidsSetupDue()) kidsSetupOffered()
    }

    fun addWatchNextRows() {
        if (prefs.getBoolean(WATCH_NEXT_ROWS, false)) return
        val ps = profiles
        val next = ps.map { p -> p.homeRows?.let { p.copy(homeRows = HomeLayout.withWatchNext(it)) } ?: p }
        if (next != ps) {
            profiles = next
            // Not a viewer's edit: sync dates it just after the copy it replaces (see SyncDiff.export), so a row
            // hidden on another screen since, or a kids set-up made there, isn't undone by a screen updating later.
            touched["profiles"] = 1L
        }
        prefs.edit().putBoolean(WATCH_NEXT_ROWS, true).apply()
    }

    /**
     * Once per screen: Trakt was removed (it couldn't sign in). Deletes what an earlier version saved
     * for it on this screen: each profile's sign-in tokens, the Trakt app settings, and the Home row flag.
     */
    fun purgeTrakt() {
        if (prefs.getBoolean(TRAKT_PURGED, false)) return
        val e = prefs.edit()
        prefs.all.keys.filter { it.startsWith("trakt_") }.forEach { e.remove(it) }
        e.remove("home_rows_trakt").putBoolean(TRAKT_PURGED, true).apply()
        // Saving the settings again leaves out the old Trakt fields, which this version no longer has
        // (only when they are there, so an upgrade otherwise leaves the saved settings exactly as they were).
        if (prefs.getString("settings", null)?.contains("trakt", ignoreCase = true) == true) settings = settings
    }

    // ---------- Dismissals ("Not interested", Up next) ----------

    /** What this profile dismissed, item key to when (see [Dismissals]). */
    fun dismissed(pid: String): Map<String, Long> = read<Map<String, Long>>("dis_$pid", emptyMap())

    fun dismissAll(pid: String, items: List<String>) {
        val now = System.currentTimeMillis()
        write("dis_$pid", Dismissals.merge(dismissed(pid), items.associateWith { now }))
    }

    fun dismiss(pid: String, item: String) {
        write("dis_$pid", Dismissals.add(dismissed(pid), item, System.currentTimeMillis()))
    }

    // ---------- Watched marks and thumbs ----------

    /** What this profile said about titles and episodes, item key to [Mark] (see [Marks]). */
    fun marks(pid: String): Map<String, Mark> = read<Map<String, Mark>>("marks_$pid", emptyMap())

    fun mark(pid: String, key: String): Mark? = marks(pid)[key]

    /** Changes one mark; [change] gets the current one (or an empty one) and returns the new one, stamped now. */
    fun setMark(pid: String, key: String, change: (Mark) -> Mark): Mark {
        val next = change(mark(pid, key) ?: Mark()).copy(at = System.currentTimeMillis())
        write("marks_$pid", Marks.put(marks(pid), key, next))
        return next
    }

    /** Replaces or updates multiple marks for [pid] in one serialization/sync step. */
    fun setMarks(pid: String, change: (Map<String, Mark>) -> Map<String, Mark>) {
        val cur = marks(pid)
        val next = change(cur)
        if (next != cur) write("marks_$pid", next)
    }

    // ---------- Waiting for MDBList (this screen only) ----------

    private val mdbLock = Any()
    private var mdbGeneration = 0L
    private var mdbCall: okhttp3.Call? = null
    var onMdbConsentChanged: (() -> Unit)? = null

    private val mdbSecret: ByteArray by lazy {
        val saved = prefs.getString("mdb_destination_secret", null)
        if (saved != null) android.util.Base64.decode(saved, android.util.Base64.NO_WRAP)
        else ByteArray(32).also { bytes ->
            java.security.SecureRandom().nextBytes(bytes)
            check(prefs.edit().putString("mdb_destination_secret", android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)).commit())
        }
    }

    class MdbConsent(val profileId: String, val destinationId: String, val key: String, val generation: Long) {
        fun matches(op: MdbOp) = op.opId.isNotEmpty() && op.profileId == profileId && op.destinationId == destinationId
    }

    private fun mdbConsent(): MdbConsent? {
        val s = settings
        val profile = MdbProfile.pick(profiles, s.mdbSyncProfile) ?: return null
        if (s.ratingsKey.isBlank()) return null
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(javax.crypto.spec.SecretKeySpec(mdbSecret, "HmacSHA256"))
        val destination = android.util.Base64.encodeToString(mac.doFinal(s.ratingsKey.encodeToByteArray()), android.util.Base64.NO_WRAP)
        return MdbConsent(profile, destination, s.ratingsKey, mdbGeneration)
    }

    private fun withMdbConsent(change: () -> Unit) {
        val changed = synchronized(mdbLock) {
            val old = mdbConsent()
            change()
            val next = mdbConsent()
            val changed = old?.profileId != next?.profileId || old?.destinationId != next?.destinationId
            if (changed) {
                mdbGeneration++
                mdbCall?.cancel()
                val pending = read<List<MdbOp>>("mdb_out", emptyList())
                if (pending.isNotEmpty()) write("mdb_out", emptyList<MdbOp>(), sync = false)
                flush()
            }
            changed
        }
        if (changed) onMdbConsentChanged?.invoke()
    }

    private fun currentMdbOps(consent: MdbConsent?): List<MdbOp> {
        val all = read<List<MdbOp>>("mdb_out", emptyList())
        val ready = if (consent == null) emptyList() else all.filter(consent::matches)
        if (ready.size != all.size) write("mdb_out", ready, sync = false)
        return ready
    }

    fun mdbOutbox(): List<MdbOp> = synchronized(mdbLock) { currentMdbOps(mdbConsent()) }

    fun mdbBatch(): Pair<MdbConsent, List<MdbOp>>? = synchronized(mdbLock) {
        val consent = mdbConsent()
        val ops = currentMdbOps(consent)
        if (consent == null || ops.isEmpty()) null else consent to ops
    }

    fun mdbQueue(profile: String, op: MdbOp) {
        synchronized(mdbLock) {
            val consent = mdbConsent() ?: return
            if (profile != consent.profileId) return
            val next = op.copy(opId = java.util.UUID.randomUUID().toString(), profileId = profile, destinationId = consent.destinationId)
            write("mdb_out", (currentMdbOps(consent).filterNot { it.family == op.family } + next).takeLast(2000), sync = false)
        }
    }

    fun mdbStart(consent: MdbConsent, call: okhttp3.Call, callback: okhttp3.Callback): Boolean = synchronized(mdbLock) {
        if (consent.generation != mdbGeneration) return@synchronized false
        mdbCall = call
        call.enqueue(callback)
        true
    }

    fun mdbDone(sent: Collection<MdbOp>) {
        if (sent.isEmpty()) return
        synchronized(mdbLock) {
            val ids = sent.mapTo(HashSet()) { it.opId }
            androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot {
                write("mdb_out", currentMdbOps(mdbConsent()).filterNot { it.opId in ids }, sync = false)
            }
        }
    }

    // ---------- History / resume ----------

    fun history(pid: String): List<WatchEntry> = read<List<WatchEntry>>("hist_$pid", emptyList())

    fun entry(pid: String, key: String): WatchEntry? = history(pid).firstOrNull { it.key == key }

    fun record(pid: String, e: WatchEntry) {
        write("hist_$pid", (listOf(e) + history(pid).filterNot { it.key == e.key }).take(400), history = true)
    }

    /** Updates [pid]'s watch history in one write, preserving the 400-entry cap. */
    fun updateHistory(pid: String, change: (List<WatchEntry>) -> List<WatchEntry>) {
        val cur = history(pid)
        val next = change(cur).take(400)
        if (next != cur) write("hist_$pid", next, history = true)
    }

    fun removeHistory(pid: String, key: String) {
        write("hist_$pid", HistoryEdits.without(history(pid), key), history = true, sync = true)
    }

    /** Empties "Continue watching": every movie and episode in progress goes; finished titles and channels stay. */
    fun clearContinue(pid: String) {
        write("hist_$pid", HistoryEdits.withoutContinue(history(pid)), history = true, sync = true)
    }

    /** Takes a channel out of "Recently watched". */
    fun removeChannelHistory(pid: String, streamId: String) {
        write("hist_$pid", HistoryEdits.withoutChannel(history(pid), streamId), history = true, sync = true)
    }

    /** Empties "Recently watched" channels; films and series stay. */
    fun clearChannelHistory(pid: String) {
        write("hist_$pid", HistoryEdits.withoutAllChannels(history(pid)), history = true, sync = true)
    }

    // ---------- Live TV browsing ----------

    /** Sort choice per category (index into LiveBrowse.SORTS). */
    fun liveSort(cat: String): Int = read<Map<String, Int>>("livesort", emptyMap())[cat] ?: 0

    fun setLiveSort(cat: String, sort: Int) {
        write("livesort", read<Map<String, Int>>("livesort", emptyMap()) + (cat to sort))
    }

    var pinnedCats: List<String>
        get() = read<List<String>>("pincats", emptyList())
        set(v) = write("pincats", v)

    /** Plain prefs: saving the last category must not trigger recomposition. */
    fun lastLiveCat(pid: String): String? = prefs.getString("lastcat_$pid", null)

    fun setLastLiveCat(pid: String, cat: String) {
        prefs.edit().putString("lastcat_$pid", cat).apply()
    }

    // ---------- Reminders ----------

    var reminders: List<Reminder>
        get() = read<List<Reminder>>("reminders", emptyList())
        set(v) = write("reminders", v)

    // ---------- Per-series tracks ----------

    fun trackPref(seriesId: Int): TrackPref? = read<TrackPref?>("trk_$seriesId", null)

    fun setTrackPref(seriesId: Int, p: TrackPref) = write("trk_$seriesId", p)

    // ---------- Kids viewing time ----------
    // Plain prefs, not write(): the player adds to this every half minute and nothing on screen
    // needs to redraw for it.

    fun today(): String = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())

    /**
     * Milliseconds watched today on a profile, on this screen and (once sync has told us) on the others,
     * so a daily limit means the same time in total wherever the child watches.
     */
    fun usedToday(pid: String): Long =
        DailyUsage.total(prefs.getString("use_$pid", null), read<Map<String, String>>("usx_$pid", emptyMap()), today())

    fun addUsage(pid: String, ms: Long) {
        if (ms <= 0) return
        val day = today()
        prefs.edit().putString("use_$pid", DailyUsage.format(day, DailyUsage.ms(prefs.getString("use_$pid", null), day) + ms)).apply()
    }

    fun allowUntil(pid: String): Long = prefs.getLong("allow_$pid", 0L)

    /** A parent's extra time: [minutes] from now, lifting the daily limit and bedtime. */
    fun allowExtra(pid: String, minutes: Int) {
        touched["allow_$pid"] = System.currentTimeMillis()
        prefs.edit().putLong("allow_$pid", System.currentTimeMillis() + minutes * 60_000L).apply()
        version.intValue++
        if (!quiet) onSyncChange?.invoke()
    }

    fun viewingVerdict(pid: String): KidsLimits.Verdict {
        val p = profiles.firstOrNull { it.id == pid } ?: return KidsLimits.Verdict.Allowed(null)
        val cal = java.util.Calendar.getInstance()
        val nowMin = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
        return KidsLimits.check(p.kids, p.dailyLimitMin, p.bedtime, p.wakeTime, usedToday(pid), nowMin, System.currentTimeMillis(), allowUntil(pid))
    }

    // ---------- Channel customisation ----------

    var channelCustom: ChannelCustom
        get() = read("chcustom", ChannelCustom())
        set(v) = write("chcustom", v)

    // ---------- Backup ----------

    /** Captures an immutable snapshot of backup data on the caller's thread so encoding can run off the UI thread. */
    fun snapshotBackup(appVersion: String): BackupFile {
        flush()
        val ps = profiles
        return BackupFile(
            appVersion = appVersion,
            created = System.currentTimeMillis(),
            profiles = ps,
            lockedProfiles = ps.filter { !it.pin.isNullOrEmpty() }.map { it.id },
            favourites = ps.associate { it.id to favs(it.id) }.filterValues { it.isNotEmpty() },
            history = ps.associate { it.id to history(it.id) }.filterValues { it.isNotEmpty() },
            settings = settings,
            channels = channelCustom,
            pinnedCategories = pinnedCats,
            liveSort = read<Map<String, Int>>("livesort", emptyMap()),
            seriesTracks = prefs.all.keys.filter { it.startsWith("trk_") }
                .mapNotNull { k -> k.removePrefix("trk_").toIntOrNull()?.let { id -> trackPref(id)?.let { id to it } } }
                .toMap(),
            reminders = reminders,
            dismissed = ps.associate { it.id to dismissed(it.id) }.filterValues { it.isNotEmpty() },
            marks = ps.associate { it.id to marks(it.id) }.filterValues { it.isNotEmpty() },
        )
    }

    /** Everything a backup holds (format 2), without the login, PINs or keys. */
    fun exportJson(appVersion: String, forPhone: Boolean = false): String =
        Backups.encode(snapshotBackup(appVersion))

    /**
     * Restores a backup, replacing profiles, favourites, history, channel groups, sort choices,
     * series tracks, reminders and settings. The file is fully read and checked first; if it's
     * not valid nothing changes. PINs stay for profiles that already exist on this device; the
     * login, the parent PIN and API keys on this device are kept.
     */
    fun importJson(text: String, fromPhone: Boolean = false, credentials: SourceCredentials? = null): RestoreResult {
        flush()
        val b = Backups.decode(text)
        val oldPins = profiles.associate { it.id to it.pin }
        val newProfiles = b.profiles.map { it.copy(pin = oldPins[it.id]) }
        val ids = newProfiles.map { it.id }.toSet()
        val local = settings
        val restoredSettings = b.settings.copy(
            tmdbKey = local.tmdbKey, ratingsKey = local.ratingsKey, torboxKey = local.torboxKey, addonUrls = local.addonUrls,
            disabledAddonIds = local.disabledAddonIds,
            cacheProfile = local.cacheProfile,
            timeshiftMaxMb = local.timeshiftMaxMb,
            logUntil = local.logUntil,
            // A drive that was on the other device's list isn't on this one.
            downloadDir = local.downloadDir,
            xmltvUrl = local.xmltvUrl,
        )
        val newSettings = credentials?.checked()?.applyTo(restoredSettings, replaceAddons = true) ?: restoredSettings
        // Shared settings from a restore are changes made on this screen.
        val t = System.currentTimeMillis()
        val newStamps = SettingsSplit.restored(read<Map<String, Long>>("settings_at", emptyMap()), t, emptySet())

        val edit = prefs.edit()
        prefs.all.keys
            .filter { k ->
                k in REPLACED || REPLACED_PREFIXES.any { p -> k.startsWith(p) }
            }
            .forEach { edit.remove(it) }
        fun put(key: String, json: String) = edit.putString(key, json)
        val j = Jsons.json
        put("profiles", j.encodeToString(newProfiles))
        put("settings", j.encodeToString(newSettings))
        put("settings_at", j.encodeToString(newStamps))
        put("chcustom", j.encodeToString(b.channels))
        put("pincats", j.encodeToString(b.pinnedCategories))
        put("livesort", j.encodeToString(b.liveSort))
        put("reminders", j.encodeToString(b.reminders))
        b.favourites.filterKeys { it in ids }.forEach { (pid, list) -> put("fav_$pid", j.encodeToString(list)) }
        b.history.filterKeys { it in ids }.forEach { (pid, list) -> put("hist_$pid", j.encodeToString(list)) }
        b.seriesTracks.forEach { (sid, t) -> put("trk_$sid", j.encodeToString(t)) }
        b.dismissed.filterKeys { it in ids }.forEach { (pid, m) -> put("dis_$pid", j.encodeToString(m)) }
        b.marks.filterKeys { it in ids }.forEach { (pid, m) -> put("marks_$pid", j.encodeToString(m)) }
        if (lastProfileId !in ids) edit.remove("last_profile")
        // Applied in one write so a restore can't stop halfway.
        withMdbConsent {
            if (!edit.commit()) throw java.io.IOException("Couldn't save the restored data")
            cache.clear()
        }
        if (local.torboxKey != newSettings.torboxKey || local.addonUrls != newSettings.addonUrls ||
            local.disabledAddonIds != newSettings.disabledAddonIds
        ) onSourcesConfigChanged?.invoke()
        // A restore is a change made now, so with sync on it spreads to the other screens.
        listOf("profiles", "settings", "chcustom", "pincats", "livesort", "reminders").forEach { touched[it] = t }
        ids.forEach { touched["fav_$it"] = t; touched["hist_$it"] = t; touched["dis_$it"] = t; touched["marks_$it"] = t }
        b.seriesTracks.keys.forEach { touched["trk_$it"] = t }
        version.intValue++
        historyVersion.intValue++
        onSyncChange?.invoke()

        return RestoreResult(
            profiles = newProfiles.size,
            favourites = b.favourites.filterKeys { it in ids }.values.sumOf { it.size },
            history = b.history.filterKeys { it in ids }.values.sumOf { it.size },
            groups = b.channels.groups.size,
            needPin = newProfiles.filter { it.id in b.lockedProfiles && it.pin.isNullOrEmpty() }.map { it.name },
        )
    }

    companion object {
        const val PARENT_PIN = "parent_pin"
        private const val WATCH_NEXT_ROWS = "home_rows_watch_next"
        private const val KIDS_SETUP_OFFERED = "kids_setup_offered"
        private const val TRAKT_PURGED = "trakt_removed"
        private val CORRUPT = Any()

        /** Writes wait this long so quick repeats of one key are saved once. */
        private const val SAVE_DELAY_MS = 400L

        /** Keys a restore replaces as a whole; anything else (login, parent PIN) is left alone. */
        private val REPLACED = setOf("profiles", "settings", "settings_at", "chcustom", "pincats", "livesort", "reminders")
        private val REPLACED_PREFIXES = listOf("fav_", "hist_", "trk_", "lastcat_", "dis_", "marks_")

        /**
         * Applies incoming shared settings field-by-field onto [current], leaving per-screen settings and
         * any shared field changed locally since [snapshot] untouched.
         */
        internal fun mergeSharedSettings(snapshot: Settings, target: Settings, current: Settings): Settings {
            val snapObj = SettingsSplit.toObject(snapshot)
            val targetObj = SettingsSplit.toObject(target)
            val curObj = SettingsSplit.toObject(current)
            val accepted = LinkedHashMap<String, JsonElement>()
            for (f in SettingsSplit.SHARED) {
                val t = targetObj[f]
                if (t != null && t != snapObj[f] && curObj[f] == snapObj[f]) accepted[f] = t
            }
            return if (accepted.isEmpty()) current else SettingsSplit.withShared(current, accepted)
        }

        internal fun sumTodayUsage(intoRaw: String?, fromRaw: String?, today: String): String? {
            val sum = DailyUsage.ms(intoRaw, today) + DailyUsage.ms(fromRaw, today)
            return if (sum > 0L) DailyUsage.format(today, sum) else intoRaw?.takeIf { DailyUsage.ms(it, today) > 0L }
        }
    }

    // ---------- Sync ----------

    /** Everything that syncs, as plain values. The screens list is filled in by the caller. */
    fun syncSnapshot(): SyncData {
        val ps = profiles
        val trkKeys = (prefs.all.keys + cache.keys).filter { it.startsWith("trk_") }
        return SyncData(
            profiles = ps,
            favs = ps.associate { it.id to favs(it.id) }.filterValues { it.isNotEmpty() },
            history = ps.associate { it.id to history(it.id) }.filterValues { it.isNotEmpty() },
            settings = settings,
            settingsAt = read<Map<String, Long>>("settings_at", emptyMap()),
            tracks = trkKeys
                .mapNotNull { k -> k.removePrefix("trk_").toIntOrNull()?.let { id -> trackPref(id)?.let { id to it } } }
                .toMap(),
            reminders = reminders,
            liveSort = read<Map<String, Int>>("livesort", emptyMap()),
            pinnedCats = pinnedCats,
            channels = channelCustom,
            parentPin = parentPin?.takeIf { it.isNotEmpty() },
            account = account,
            useOwn = ps.mapNotNull { p -> prefs.getString("use_${p.id}", null)?.let { p.id to it } }.toMap(),
            useOthers = ps.associate { it.id to read<Map<String, String>>("usx_${it.id}", emptyMap()) }.filterValues { it.isNotEmpty() },
            allow = ps.mapNotNull { p -> prefs.getLong("allow_${p.id}", 0L).takeIf { it > 0 }?.let { p.id to it } }.toMap(),
            dismissed = ps.associate { it.id to dismissed(it.id) }.filterValues { it.isNotEmpty() },
            marks = ps.associate { it.id to marks(it.id) }.filterValues { it.isNotEmpty() },
        )
    }

    /**
     * Writes what sync decided. Each kind of data is written only if it is still what [snapshot] saw and
     * differs from [target], so something the viewer changed while the sync was running is never
     * overwritten; the next run picks it up as a normal change. Call on the main thread.
     */
    fun syncApply(snapshot: SyncData, target: SyncData): SyncApplied {
        quiet = true
        try {
            return applyUnquiet(snapshot, target)
        } finally {
            quiet = false
        }
    }

    /** Apply the remote change to each item that the viewer left untouched during this run. */
    private fun <T, K> mergeSyncList(before: List<T>, remote: List<T>, current: List<T>, key: (T) -> K): List<T> {
        if (before == current) return remote
        if (before == remote) return current
        val was = before.associateBy(key)
        val now = current.associateBy(key)
        val incoming = remote.associateBy(key)
        val common = was.keys.intersect(now.keys)
        val localOrderChanged = now.keys.any { it !in was } ||
            was.keys.filter { it in common } != now.keys.filter { it in common }
        val order = if (localOrderChanged) now.keys + incoming.keys else incoming.keys + now.keys
        return order.mapNotNull { id -> if (now[id] != was[id]) now[id] else incoming[id] }
    }

    private fun applyUnquiet(snapshot: SyncData, target: SyncData): SyncApplied {
        val cur = syncSnapshot()
        var changes = 0
        fun <T> go(was: T, new: T, now: T, apply: () -> Unit): Boolean {
            if (new == was || now != was) return false
            apply()
            changes++
            return true
        }

        val profilesChanged = go(snapshot.profiles, target.profiles, cur.profiles) { profiles = target.profiles }
        val appliedProfiles = if (profilesChanged) target.profiles else cur.profiles
        val ids = appliedProfiles.map { it.id }.toSet()
        val gone = cur.profiles.map { it.id }.toSet() - ids
        for (pid in gone) {
            removeProfileKeys(pid)
            changes++
        }
        val targetIds = target.profiles.map { it.id }.toSet()
        for (pid in ids.intersect(targetIds)) {
            val favs = cur.favs[pid].orEmpty()
            val mergedFavs = mergeSyncList(snapshot.favs[pid].orEmpty(), target.favs[pid].orEmpty(), favs) {
                it.kind to it.id
            }
            if (mergedFavs != favs) {
                write("fav_$pid", mergedFavs)
                changes++
            }
            val history = cur.history[pid].orEmpty()
            val mergedHistory = mergeSyncList(snapshot.history[pid].orEmpty(), target.history[pid].orEmpty(), history, WatchEntry::key)
                .sortedWith(compareByDescending<WatchEntry> { it.updated }.thenBy { it.key })
                .take(SyncMerge.HISTORY_CAP)
            if (mergedHistory != history) {
                write("hist_$pid", mergedHistory, history = true)
                changes++
            }
            go(snapshot.dismissed[pid].orEmpty(), target.dismissed[pid].orEmpty(), cur.dismissed[pid].orEmpty()) {
                write("dis_$pid", target.dismissed[pid].orEmpty())
            }
            go(snapshot.marks[pid].orEmpty(), target.marks[pid].orEmpty(), cur.marks[pid].orEmpty()) {
                write("marks_$pid", target.marks[pid].orEmpty())
            }
            go(snapshot.useOthers[pid].orEmpty(), target.useOthers[pid].orEmpty(), cur.useOthers[pid].orEmpty()) {
                write("usx_$pid", target.useOthers[pid].orEmpty())
            }
            go(snapshot.allow[pid], target.allow[pid], cur.allow[pid]) {
                val until = target.allow[pid]
                if (until == null) prefs.edit().remove("allow_$pid").apply()
                else prefs.edit().putLong("allow_$pid", until).apply()
                version.intValue++
            }
        }
        val mergedSettings = mergeSharedSettings(snapshot.settings, target.settings, cur.settings)
        val settingsChanged = if (mergedSettings != cur.settings) {
            // Not through the setter: a change that came from another screen is not a change made here.
            withMdbConsent { write("settings", mergedSettings) }
            if (cur.settings.torboxKey != mergedSettings.torboxKey ||
                cur.settings.addonUrls != mergedSettings.addonUrls ||
                cur.settings.disabledAddonIds != mergedSettings.disabledAddonIds
            ) {
                onSourcesConfigChanged?.invoke()
            }
            changes++
            true
        } else false
        for (sid in snapshot.tracks.keys + target.tracks.keys) {
            go(snapshot.tracks[sid], target.tracks[sid], cur.tracks[sid]) {
                val t = target.tracks[sid]
                if (t == null) write<TrackPref?>("trk_$sid", null) else write("trk_$sid", t)
            }
        }
        go(snapshot.reminders, target.reminders, cur.reminders) { reminders = target.reminders }
        go(snapshot.liveSort, target.liveSort, cur.liveSort) { write("livesort", target.liveSort) }
        val pinsChanged = go(snapshot.pinnedCats, target.pinnedCats, cur.pinnedCats) { pinnedCats = target.pinnedCats }
        val channelsChanged = go(snapshot.channels, target.channels, cur.channels) { channelCustom = target.channels }
        go(snapshot.parentPin, target.parentPin, cur.parentPin) { parentPin = target.parentPin }
        val accountChanged = go(snapshot.account, target.account, cur.account) { account = target.account }
        return SyncApplied(changes, accountChanged, profilesChanged, libraryChanged = settingsChanged || pinsChanged || channelsChanged)
    }

    /**
     * When the item behind a sync record was last changed here, if known: the time in the value itself for
     * history and favourites, otherwise the time of the last write to the store key it lives in.
     */
    fun syncChangedAt(recKey: String, v: JsonElement?): Long? {
        fun num(field: String): Long? = ((v as? JsonObject)?.get(field) as? JsonPrimitive)?.content?.toLongOrNull()?.takeIf { it > 0 }
        fun owner(prefix: String) = recKey.removePrefix(prefix).substringBefore(':')
        return when {
            recKey.startsWith("hist:") -> num("updated") ?: touched["hist_${owner("hist:")}"]
            recKey.startsWith("fav:") -> num("at") ?: touched["fav_${owner("fav:")}"]
            recKey.startsWith("favorder:") -> touched["fav_${owner("favorder:")}"]
            recKey.startsWith("set:") -> SettingsSplit.changedAt(read<Map<String, Long>>("settings_at", emptyMap()), recKey.removePrefix("set:"))
            recKey.startsWith("profile:") || recKey.startsWith("kids:") || recKey == "order:profiles" -> touched["profiles"]
            recKey.startsWith("trk:") -> touched["trk_${recKey.removePrefix("trk:")}"]
            recKey.startsWith("rem:") -> touched["reminders"]
            recKey.startsWith("livesort:") -> touched["livesort"]
            recKey == "pincats" -> touched["pincats"]
            recKey == "chcustom" -> touched["chcustom"]
            recKey == "parentpin" -> touched[PARENT_PIN]
            recKey == "account" -> touched["account"]
            recKey.startsWith("allow:") -> touched["allow_${owner("allow:")}"]
            recKey.startsWith("mark:") -> num("at") ?: touched["marks_${owner("mark:")}"]
            recKey.startsWith("dis:") -> (v as? JsonPrimitive)?.content?.toLongOrNull() ?: touched["dis_${owner("dis:")}"]
            else -> null
        }
    }

    /** A join commits one complete preference batch, including device-only profile pointers. */
    internal fun commitJoin(before: SyncData, next: SyncData, plan: Map<String, Profile>): () -> Unit {
        flush()
        if (syncSnapshot() != before) throw java.io.IOException("Local data changed during join")
        val old = prefs.all
        val changes = mutableMapOf<String, Any?>()
        val j = Jsons.json
        changes["profiles"] = j.encodeToString(next.profiles)
        changes["settings"] = j.encodeToString(next.settings)
        changes["livesort"] = j.encodeToString(next.liveSort)
        changes["pincats"] = j.encodeToString(next.pinnedCats)
        changes["chcustom"] = j.encodeToString(next.channels)
        changes["reminders"] = j.encodeToString(next.reminders)
        changes[PARENT_PIN] = next.parentPin
        changes["account"] = next.account?.let { j.encodeToString(it) }
        for (id in before.tracks.keys + next.tracks.keys) {
            changes["trk_$id"] = next.tracks[id]?.let { j.encodeToString(it) }
        }
        val retained = next.profiles.map { it.id }.toSet()
        for (id in before.profiles.map { it.id }.toSet() + retained) {
            changes["fav_$id"] = next.favs[id]?.let { j.encodeToString(it) }
            changes["hist_$id"] = next.history[id]?.let { j.encodeToString(it) }
            changes["dis_$id"] = next.dismissed[id]?.let { j.encodeToString(it) }
            changes["marks_$id"] = next.marks[id]?.let { j.encodeToString(it) }
            changes["usx_$id"] = next.useOthers[id]?.let { j.encodeToString(it) }
            changes["use_$id"] = next.useOwn[id]?.takeIf { id in retained }
            changes["allow_$id"] = next.allow[id]
        }
        for (from in before.profiles.map { it.id } - retained) {
            val into = plan[from]?.takeIf { it.id in retained }
            if (into != null) old["lastcat_$from"]?.let { changes["lastcat_${into.id}"] = it }
            changes["lastcat_$from"] = null
            if (lastProfileId == from) changes["last_profile"] = into?.id
        }
        fun save(values: Map<String, *>, keys: Collection<String>) {
            val edit = prefs.edit()
            for (key in keys) when (val value = values[key]) {
                is Long -> edit.putLong(key, value)
                is String -> edit.putString(key, value)
                else -> edit.remove(key)
            }
            try {
                if (!edit.commit()) throw java.io.IOException("Could not save joined profiles")
            } finally {
                // Even a failed commit may have changed the in-memory preferences.
                keys.forEach { cache.remove(it) }
                if ("download_account_ids" in keys) {
                    downloadAccountIds = null
                    activeDownloadAccount = null
                }
            }
        }
        // A consent change can also clear the local MDBList outbox.
        val undo = {
            synchronized(mdbLock) {
                synchronized(accountLock) { save(old, changes.keys + "mdb_out") }
            }
        }
        try {
            withMdbConsent {
                synchronized(accountLock) {
                    if (before.account != next.account) {
                        val ids = (downloadAccountIds ?: read<Map<String, String>>("download_account_ids", emptyMap())).toMutableMap()
                        updateDownloadOwner(before.account, next.account, ids)
                        changes["download_account_ids"] = j.encodeToString(ids)
                    }
                    save(changes, changes.keys)
                }
            }
        } catch (e: Exception) {
            runCatching(undo).onFailure(e::addSuppressed)
            throw e
        }
        return undo
    }

    /** Publish changes and perform irreversible cleanup only after sync activation. */
    internal fun finishJoin(before: SyncData, next: SyncData) {
        version.intValue++
        historyVersion.intValue++
        runCatching {
            if (before.account != next.account) onDownloadAccountChanged?.invoke()
            if (before.settings != next.settings) onSourcesConfigChanged?.invoke()
            for (from in before.profiles.map { it.id } - next.profiles.map { it.id }.toSet()) {
                saver.execute { dev.relay.tv.tv.WatchNext.clearProfile(appCtx, from) }
            }
        }.onFailure { AppLog.w("Sync", "Could not refresh after joining", it) }
    }

    private fun removeProfileKeys(pid: String) {
        write<Map<String, Long>?>("dis_$pid", null)
        write<Map<String, Mark>?>("marks_$pid", null)
        write<List<FavItem>?>("fav_$pid", null)
        write<List<WatchEntry>?>("hist_$pid", null)
        write<Map<String, String>?>("usx_$pid", null)
        val e = prefs.edit().remove("use_$pid").remove("allow_$pid").remove("lastcat_$pid")
        if (prefs.getString("last_profile", null) == pid) e.remove("last_profile")
        e.apply()
        saver.execute { dev.relay.tv.tv.WatchNext.clearProfile(appCtx, pid) }
    }

    fun deleteProfile(pid: String) {
        profiles = profiles.filterNot { it.id == pid }
        removeProfileKeys(pid)
    }
}
