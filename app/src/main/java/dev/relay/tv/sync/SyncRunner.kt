package dev.relay.tv.sync

import android.app.Activity
import android.app.Application
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import dev.relay.tv.BuildConfig
import dev.relay.tv.RelayApp
import dev.relay.tv.data.AppLog
import dev.relay.tv.data.Profile
import dev.relay.tv.data.ProfileFold
import dev.relay.tv.data.SyncApplied
import dev.relay.tv.data.SyncCodec
import dev.relay.tv.data.SyncDoc
import dev.relay.tv.data.SyncSeal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Decides when to sync and keeps the result for Settings. Syncing is off until it is set up from the
 * phone page (or by joining from another screen), so a fresh install changes nothing. One run at a time;
 * runs happen on a background thread at low priority; a slow TV that is still reading its library waits.
 */
class SyncRunner(private val app: RelayApp) : Application.ActivityLifecycleCallbacks {
    val settings = SyncSettings(app)

    class Status(
        val result: SyncResult? = null,
        val message: String = "",
        val lastOk: Long = 0L,
        val running: Boolean = false,
        val screens: List<ScreenInfo> = emptyList(),
        /** What the last run changed, in words. */
        val note: String = "",
    )

    var status by mutableStateOf(Status(lastOk = settings.stateStore.load().lastOk))
        private set

    private fun updateStatus(next: Status) {
        Snapshot.withMutableSnapshot { status = next }
    }

    val enabled: Boolean get() = settings.enabled
    val migrationNotice: String? get() = settings.config?.repo?.let(::repositoryProblem)

    private fun repositoryProblem(repo: Repo) = SyncInput.repositoryProblem(repo, BuildConfig.UPDATE_REPO)

    /** Serialises background syncs with set-up, joining, stopping and key rotation. */
    private val opLock = Mutex()
    var pendingChanges by mutableStateOf(settings.pendingChanges)
        private set

    private var localRevision = 0L
    private var running = false
    private var rerun = false
    private var rateLimitedUntil = 0L
    private var cachedRemote: GitHubTransport.ReadCache? = null
    private var failures = 0
    private var lastFailAt = 0L
    private var lastEnd: Long? = null
    private var foreground = 0
    private var debounce: Job? = null
    private var retry: Job? = null
    private var foregroundSync: Job? = null

    /** Called once from [RelayApp.onCreate]. Nothing happens unless sync was set up. */
    fun start() {
        app.registerActivityLifecycleCallbacks(this)
        val network = app.getSystemService(android.net.ConnectivityManager::class.java)
        if (android.os.Build.VERSION.SDK_INT >= 24) {
            runCatching {
                network?.registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: android.net.Network) {
                        app.appScope.launch {
                            if (enabled && status.result == SyncResult.Offline) {
                                failures = 0
                                retry?.cancel()
                                retry = null
                                request(manual = false)
                            }
                        }
                    }
                })
            }.onFailure { AppLog.w("Sync", "Could not watch for network recovery", it) }
        }
        app.store.onSyncChange = { app.appScope.launch { changed() } }
        app.appScope.launch {
            delay(SyncSchedule.START_DELAY_MS)
            request(manual = false)
            while (true) {
                delay(SyncSchedule.PERIODIC_MS)
                if (foreground > 0) request(manual = false)
            }
        }
    }

    /** Something that syncs was changed here: sync a little later, once for a burst of changes. */
    fun changed() {
        if (!enabled) return
        markPending()
        debounce?.cancel()
        debounce = app.appScope.launch {
            delay(SyncSchedule.DEBOUNCE_MS)
            request(manual = false)
        }
    }

    /** Send a playback checkpoint once it has been saved locally. */
    fun afterPlayback() {
        if (!enabled) return
        markPending()
        request(manual = false)
    }

    private fun markPending() {
        localRevision++
        if (!pendingChanges) {
            pendingChanges = true
            settings.pendingChanges = true
        }
    }

    fun refreshIfStale() {
        if (pendingChanges || System.currentTimeMillis() - status.lastOk >= SyncSchedule.PERIODIC_MS) {
            request(manual = false)
        }
    }

    private fun retryAfter(waitMs: Long) {
        if (retry?.isActive == true) return
        retry = app.appScope.launch {
            delay(waitMs.coerceAtLeast(1))
            retry = null
            request(manual = false)
        }
    }

    /** "Sync now" in Settings. */
    fun runNow() = request(manual = true)

    private fun request(manual: Boolean) {
        val cfg = settings.config ?: return
        if (repositoryProblem(cfg.repo) != null) return
        val now = System.currentTimeMillis()
        if (now < rateLimitedUntil) {
            retryAfter(rateLimitedUntil - now)
            return
        }
        val sinceEnd = lastEnd?.let { SystemClock.elapsedRealtime() - it }
        if (!manual && sinceEnd != null && sinceEnd < MIN_GAP_MS) {
            retryAfter(MIN_GAP_MS - sinceEnd)
            return
        }
        when (SyncSchedule.decide(now, running || opLock.isLocked, app.catalog.loading, failures, lastFailAt, manual)) {
            SyncSchedule.Decision.Busy -> {
                if (running) rerun = true else retryAfter(MIN_GAP_MS)
                return
            }
            SyncSchedule.Decision.Parsing -> {
                retryAfter(PARSING_RETRY_MS)
                return
            }
            SyncSchedule.Decision.Backoff -> {
                retryAfter(lastFailAt + SyncSchedule.backoffMs(failures) - now)
                return
            }
            SyncSchedule.Decision.Run -> Unit
        }
        retry?.cancel()
        retry = null
        val revision = localRevision
        running = true
        updateStatus(Status(status.result, status.message, status.lastOk, running = true, screens = status.screens, note = status.note))
        app.appScope.launch {
            val t0 = SystemClock.elapsedRealtime()
            val outcome = try {
                opLock.withLock {
                    val active = settings.config ?: return@withLock null
                    if (active.repo != cfg.repo || !active.key.contentEquals(cfg.key)) return@withLock null
                    app.catalog.withBackgroundMemory { withContext(Dispatchers.IO) { execute(active) } }
                }
            } catch (ce: CancellationException) {
                running = false
                updateStatus(Status(status.result, status.message, status.lastOk, running = false, screens = status.screens, note = status.note))
                throw ce
            }
            if (outcome == null) {
                running = false
                updateStatus(Status())
            } else {
                if (outcome.ok && revision == localRevision && pendingChanges) {
                    pendingChanges = false
                    settings.pendingChanges = false
                }
                finish(outcome, SystemClock.elapsedRealtime() - t0)
            }
        }
    }

    private fun execute(cfg: SyncSettings.Config): SyncOutcome {
        repositoryProblem(cfg.repo)?.let { return SyncOutcome(SyncResult.Problem, it) }
        val tid = Process.myTid()
        val before = Process.getThreadPriority(tid)
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        try {
            val local = StoreSyncLocal(app, screenName())
            val cache = cachedRemote?.takeIf { it.repository == cfg.repo && it.token == cfg.token }
                ?: GitHubTransport.ReadCache(cfg.repo, cfg.token).also { cachedRemote = it }
            val transport = GitHubTransport(app.http, cfg.repo, cfg.token).apply { readCache = cache }
            val engine = SyncEngine(local, transport, cfg.key, settings.stateStore)
            return engine.run()
        } catch (e: Exception) {
            AppLog.w("Sync", "Sync stopped by an error", e)
            return SyncOutcome(SyncResult.Problem, "Sync stopped by an unexpected error (${e.javaClass.simpleName}).")
        } finally {
            runCatching { Process.setThreadPriority(tid, before) }
        }
    }

    private fun finish(outcome: SyncOutcome, ms: Long) {
        running = false
        val t = System.currentTimeMillis()
        lastEnd = SystemClock.elapsedRealtime()
        rateLimitedUntil = outcome.retryAt
        if (outcome.ok) {
            failures = 0
        } else if (SyncSchedule.failure(outcome.result)) {
            failures++
            lastFailAt = t
        }
        val note = listOfNotNull(
            outcome.pulled.takeIf { it.isNotEmpty() }?.let { "Received $it" },
            outcome.pushed.takeIf { it.isNotEmpty() }?.let { "Sent $it" },
        ).joinToString(". ")
        updateStatus(
            Status(
                result = outcome.result, message = outcome.message,
                lastOk = if (outcome.ok) t else status.lastOk,
                screens = outcome.screens.ifEmpty { status.screens },
                note = note,
            ),
        )
        val size = if (outcome.bytes > 0) ", wrote ${outcome.bytes / 1024} KB" else ""
        when {
            outcome.result == SyncResult.UpToDate -> AppLog.d("Sync", "Up to date ($ms ms)")
            outcome.ok -> AppLog.i("Sync", "${outcome.result} in $ms ms$size${if (note.isNotEmpty()) ". $note" else ""}")
            else -> AppLog.w("Sync", "${outcome.result} after $ms ms: ${outcome.message}")
        }
        outcome.applied?.let { afterApply(it) }
        if (rerun) {
            rerun = false
            retryAfter(MIN_GAP_MS)
        } else if (outcome.result == SyncResult.Offline || outcome.result == SyncResult.Problem) {
            retryAfter(SyncSchedule.backoffMs(failures))
        }
    }

    /** What other screens' changes mean for what is on this one. */
    private fun afterApply(a: SyncApplied) {
        val incoming = app.store.account
        if (a.accountChanged && incoming != null && incoming.sameLogin(app.api.account)) {
            // Only the server marks (or the playlist name) changed: no need to load the library again.
            AppLog.i("Sync", "Server marks came from another screen")
            app.api.account = incoming
        } else if (a.accountChanged) {
            AppLog.i("Sync", "The login came from another screen; loading the library")
            app.api.account = app.store.account
            app.api.host = null
            app.store.activeHost = null
            app.catalog.clear()
            app.appScope.launch { app.catalog.load() }
        }
        if (a.profilesChanged) {
            val cur = app.session.profile
            if (cur != null) {
                app.store.profiles.firstOrNull { it.id == cur.id }?.let { if (it != cur) app.session.profile = it }
            }
        }
        if (a.libraryChanged && !a.accountChanged) app.catalog.applyCustom()
        app.playReceiver.refresh()
    }

    // ---------- set-up and stopping ----------

    /**
     * Turns sync on from this screen as the first one: checks the repository and token, makes the
     * household key, and does the first sync. Returns a sentence for the viewer if it did not work, null if it did.
     */
    suspend fun setUp(repoText: String, tokenText: String): String? = opLock.withLock {
        withContext(Dispatchers.IO) {
            SyncInput.problem(repoText, tokenText)?.let { return@withContext it }
            val repo = Repo.parse(repoText)!!
            repositoryProblem(repo)?.let { return@withContext it }
            val token = SyncInput.token(tokenText)!!
            val transport = GitHubTransport(app.http, repo, token)
            transport.check()?.let { return@withContext it }
            val existing = try {
                transport.read()
            } catch (e: TransportException) {
                return@withContext e.message
            }
            if (existing != null) {
                return@withContext "That repository already holds a Relay sync file. To add this screen to it, use Join sync from another screen in Settings, Sync between screens, on this screen, " +
                    "and Add a screen on a screen that already syncs."
            }
            val cfg = SyncSettings.Config(repo, token, SyncSeal.newKey())
            cachedRemote = null
            settings.clear()
            settings.config = cfg
            val t0 = SystemClock.elapsedRealtime()
            val outcome = execute(cfg)
            if (!outcome.ok) {
                cachedRemote = null
            settings.clear()
                return@withContext outcome.message.ifBlank { "The first sync did not work." }
            }
            withContext(Dispatchers.Main) {
                failures = 0
                finish(outcome, SystemClock.elapsedRealtime() - t0)
                app.playReceiver.refresh()
            }
            AppLog.i("Sync", "Sync is on (first screen)")
            null
        }
    }

    /** A new token for the repository this screen already syncs with (the old one expired). */
    suspend fun replaceToken(tokenText: String): String? = opLock.withLock {
        val err = withContext(Dispatchers.IO) {
            val cfg = settings.config ?: return@withContext "Sync is not set up on this screen."
            repositoryProblem(cfg.repo)?.let { return@withContext it }
            val token = SyncInput.token(tokenText)
                ?: return@withContext "That doesn't look like a GitHub token. Copy the whole token, it starts with github_pat_."
            GitHubTransport(app.http, cfg.repo, token).check()?.let { return@withContext it }
            settings.replaceToken(token)
            null
        }
        if (err == null) {
            withContext(Dispatchers.Main) {
                failures = 0
                request(manual = true)
            }
        }
        err
    }

    /**
     * Stops syncing on this screen: takes it off the list in the file (best effort), then forgets the
     * repository, token, key and what was agreed. The data on this screen stays as it is.
     */
    suspend fun stop() {
        debounce?.cancel()
        retry?.cancel()
        foregroundSync?.cancel()
        opLock.withLock {
            val cfg = settings.config
            if (cfg != null && repositoryProblem(cfg.repo) == null) {
                withContext(Dispatchers.IO) {
                    try {
                        val local = StoreSyncLocal(app, screenName())
                        SyncEngine(local, GitHubTransport(app.http, cfg.repo, cfg.token), cfg.key, settings.stateStore).forget(onMain { app.store.deviceId })
                    } catch (e: Exception) {
                        AppLog.w("Sync", "Could not take this screen off the list", e)
                    }
                }
            }
            cachedRemote = null
            settings.clear()
            withContext(Dispatchers.Main) {
                failures = 0
                rateLimitedUntil = 0
                rerun = false
                localRevision++
                pendingChanges = false
                running = false
                updateStatus(Status())
                app.playReceiver.refresh()
            }
            AppLog.i("Sync", "Sync stopped on this screen")
        }
    }

    // ---------- adding, removing and locking out screens ----------

    /** What another screen needs to join this household, or null when sync is off here. */
    fun pairBundle(): PairBundle? {
        val cfg = settings.config ?: return null
        if (repositoryProblem(cfg.repo) != null) return null
        return PairBundle(cfg.repo.toString(), cfg.token, SyncSeal.keyToText(cfg.key))
    }

    /**
     * Joins the household in [b]: checks the repository, takes its token and key, and does the first
     * sync, which brings this screen's data together with the others'. If it does not work, what this
     * screen had before (sync on or off) is put back. Returns a sentence for the viewer on failure.
     */
    suspend fun join(b: PairBundle): String? = opLock.withLock {
        withContext(Dispatchers.IO) {
            val repo = Repo.parse(b.repo) ?: return@withContext "The pairing details are not valid."
            repositoryProblem(repo)?.let { return@withContext it }
            val token = SyncInput.token(b.token) ?: return@withContext "The pairing details are not valid."
            val key = SyncSeal.keyFromText(b.key) ?: return@withContext "The pairing details are not valid."
            GitHubTransport(app.http, repo, token).check()?.let { return@withContext it }
            foldMatchingProfiles(GitHubTransport(app.http, repo, token), key)
            val previous = settings.config
            val previousState = settings.stateStore.load()
            val cfg = SyncSettings.Config(repo, token, key)
            settings.config = cfg
            settings.stateStore.save(SyncState())
            val t0 = SystemClock.elapsedRealtime()
            val outcome = execute(cfg)
            if (!outcome.ok) {
                if (previous != null) {
                    settings.config = previous
                    settings.stateStore.save(previousState)
                } else {
                    cachedRemote = null
            settings.clear()
                }
                withContext(Dispatchers.Main) { app.playReceiver.refresh() }
                return@withContext outcome.message.ifBlank { "Joining did not work." }
            }
            withContext(Dispatchers.Main) {
                failures = 0
                finish(outcome, SystemClock.elapsedRealtime() - t0)
                app.playReceiver.refresh()
            }
            AppLog.i("Sync", "Joined sync from another screen")
            null
        }
    }

    /**
     * Before a joining screen's first sync: a profile here that is plainly one the household already
     * has (a fresh install's own "Me", say) takes that profile's id, so the household does not end up
     * with two of the same name. Anything that goes wrong here only means the profiles stay separate.
     */
    private fun foldMatchingProfiles(transport: GitHubTransport, key: ByteArray) {
        try {
            val remote = transport.read() ?: return
            val doc = SyncDoc.parse(String(SyncSeal.open(remote.bytes, key), Charsets.UTF_8))
            val theirs: List<Profile> = SyncCodec.profilesIn(doc.recs)
            val ours: List<Profile> = onMain { app.store.profiles }
            val plan: Map<String, Profile> = ProfileFold.plan(ours, theirs)
            if (plan.isEmpty()) return
            onMain {
                for ((from, into) in plan) {
                    app.store.foldProfile(from, into)
                    if (app.session.profile?.id == from) app.session.profile = into
                }
            }
            AppLog.i("Sync", "Joined ${plan.size} profile(s) here with the same profile on the other screens")
        } catch (e: Exception) {
            AppLog.w("Sync", "Could not compare profiles before joining; they stay separate", e)
        }
    }

    /**
     * Seals the sync file again with a new household key, so a screen that still has the old one (a lost
     * one) can no longer open it. The other screens must be added again.
     */
    suspend fun newHouseholdKey(): String? = opLock.withLock {
        val err = withContext(Dispatchers.IO) {
            val cfg = settings.config ?: return@withContext "Sync is not set up on this screen."
            repositoryProblem(cfg.repo)?.let { return@withContext it }
            val newKey = SyncSeal.newKey()
            val local = StoreSyncLocal(app, screenName())
            val ok = SyncEngine(local, GitHubTransport(app.http, cfg.repo, cfg.token), cfg.key, settings.stateStore).rekey(newKey)
            if (!ok) return@withContext "The sync file could not be sealed again. Check the connection and try again."
            settings.config = SyncSettings.Config(cfg.repo, cfg.token, newKey)
            AppLog.i("Sync", "New household key made; other screens must be added again")
            null
        }
        if (err == null) {
            withContext(Dispatchers.Main) {
                app.playReceiver.refresh()
                request(manual = true)
            }
        }
        err
    }

    /** Takes another screen off the list. Cosmetic: a screen that still has the key puts itself back when it syncs. */
    suspend fun removeScreen(id: String): Boolean {
        val done = opLock.withLock {
            val cfg = settings.config ?: return@withLock false
            if (repositoryProblem(cfg.repo) != null) return@withLock false
            withContext(Dispatchers.IO) {
                val local = StoreSyncLocal(app, screenName())
                SyncEngine(local, GitHubTransport(app.http, cfg.repo, cfg.token), cfg.key, settings.stateStore).forget(id)
            }
        }
        if (done) request(manual = true)
        return done
    }

    /** Name shown to the other screens. */
    fun screenName(): String {
        val model = Build.MODEL.orEmpty().trim().ifEmpty { "Android device" }
        val maker = Build.MANUFACTURER.orEmpty().trim()
        val base = if (maker.isNotEmpty() && !model.startsWith(maker, ignoreCase = true)) "${maker.replaceFirstChar { it.uppercase() }} $model" else model
        return "$base (${app.store.deviceId.take(4)})"
    }

    // ---------- when the app is in front ----------

    override fun onActivityStarted(activity: Activity) {
        foreground++
        if (foreground == 1 && enabled) {
            foregroundSync?.cancel()
            foregroundSync = app.appScope.launch {
                delay(1_500)
                refreshIfStale()
            }
        }
    }

    override fun onActivityStopped(activity: Activity) {
        foreground = (foreground - 1).coerceAtLeast(0)
        // Best effort: the process may be stopped before this finishes, and the next start picks up.
        if (foreground == 0) {
            foregroundSync?.cancel()
            if (enabled) request(manual = false)
        }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit

    companion object {
        /** Runs closer together than this are merged into one. */
        private const val MIN_GAP_MS = 10_000L
        private const val PARSING_RETRY_MS = 5_000L
    }
}
