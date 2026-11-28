package dev.relay.tv.trakt

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import dev.relay.tv.RelayApp
import dev.relay.tv.data.AppLog
import dev.relay.tv.data.PlayItem
import dev.relay.tv.data.Tmdb
import dev.relay.tv.data.TmdbDiskCache
import dev.relay.tv.data.Trakt
import dev.relay.tv.data.TraktLink
import dev.relay.tv.data.TraktLinks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Relay's side of Trakt: whether it's set up, each profile's sign-in (shared between screens through sync,
 * renewed by one screen only, see [TraktLinks]), scrobbling, mirroring My list to the Trakt watchlist,
 * and what Trakt knows (watched, watchlist, lists, recommendations, trending), kept for a while.
 * Kids profiles never use Trakt.
 */
class TraktService(private val app: RelayApp) {
    val client = Trakt(app.http)
    private val disk = TmdbDiskCache(File(app.cacheDir, "trakt"), ttlMs = 6 * 3_600_000L, maxFiles = 200)
    private val renewLock = Mutex()
    private val memory = ConcurrentHashMap<String, Pair<Long, Any>>()

    /** Profiles whose sign-in Trakt no longer accepts (shown in Settings). */
    val needsSignIn = mutableStateMapOf<String, Boolean>()

    /** Goes up when a sign-in or Trakt's data changes, for screens that show them. */
    var version by mutableIntStateOf(0)
        private set

    private val s get() = app.store.settings
    /** The Trakt app is set up. Its Client Secret is optional: newer Trakt apps have none. */
    val configured: Boolean get() = s.traktClientId.isNotBlank()

    private fun kids(pid: String) = app.store.profiles.firstOrNull { it.id == pid }?.kids == true

    fun link(pid: String): TraktLink? = if (kids(pid)) null else app.store.traktLink(pid)

    fun linked(pid: String?): Boolean = pid != null && configured && link(pid) != null

    /** Stores a new sign-in made on this screen and sends it to the other screens. */
    fun saveSignIn(pid: String, tokens: Trakt.Tokens, username: String) {
        app.store.setTraktLink(pid, TraktLinks.signedIn(app.store.traktLink(pid), tokens, username, app.store.deviceId))
        needsSignIn.remove(pid)
        clearCaches(pid)
        version++
        AppLog.i("Trakt", "Signed in for a profile; sharing with the other screens")
        if (app.sync.enabled) app.sync.runNow()
    }

    /**
     * Saves (or, with blanks, removes) the Trakt app. Sign-ins belong to one app, so changing it or
     * removing it signs every profile out first, while the old app can still revoke their tokens.
     */
    fun setApp(id: String, secret: String) {
        val old = s.traktClientId
        if (old.isNotBlank() && old != id) app.store.profiles.forEach { disconnect(it.id) }
        app.store.settings = app.store.settings.copy(traktClientId = id, traktClientSecret = secret)
        version++
        AppLog.i("Trakt", if (id.isBlank()) "Trakt app removed" else "Trakt app saved")
    }

    /** Forgets what was read from Trakt, so lists and history are read again. */
    fun refresh() {
        memory.clear()
        app.appScope.launch(Dispatchers.IO) { disk.clear() }
        version++
    }

    fun disconnect(pid: String) {
        val l = app.store.traktLink(pid) ?: return
        app.store.setTraktLink(pid, null)
        needsSignIn.remove(pid)
        clearCaches(pid)
        version++
        val id = s.traktClientId
        val secret = s.traktClientSecret
        app.appScope.launch(Dispatchers.IO) { runCatching { client.revoke(id, secret, l.access) } }
        if (app.sync.enabled) app.sync.runNow()
        AppLog.i("Trakt", "Signed out for a profile")
    }

    private fun clearCaches(pid: String) {
        memory.keys.filter { it.startsWith("$pid|") }.forEach { memory.remove(it) }
        // Another Trakt account may sign in on this profile: nothing read for the last one is kept.
        app.appScope.launch(Dispatchers.IO) { disk.clear() }
    }

    /**
     * A token that works now, renewing it first when it is due and this screen may (see
     * [TraktLinks.mayRenew]). Null when the profile isn't signed in or the sign-in has run out.
     */
    suspend fun token(pid: String): String? {
        if (!configured) return null
        val l = link(pid) ?: return null
        val now = System.currentTimeMillis() / 1000
        if (!TraktLinks.due(l, now)) return l.access
        val seen = app.sync.status.screens.firstOrNull { it.id == l.renewer }?.seen?.div(1000)
        if (!TraktLinks.mayRenew(l, app.store.deviceId, now, seen)) {
            // Another screen renews; until its new token arrives by sync, the current one still works.
            if (app.sync.enabled) app.sync.runNow()
            return if (TraktLinks.expired(l, now)) null else l.access
        }
        return renewLock.withLock { renew(pid) }
    }

    private suspend fun renew(pid: String): String? {
        val l = link(pid) ?: return null
        val now = System.currentTimeMillis() / 1000
        if (!TraktLinks.due(l, now)) return l.access
        return when (val r = client.renew(s.traktClientId, s.traktClientSecret, l.refresh)) {
            is Trakt.Renewal.Ok -> {
                app.store.setTraktLink(pid, TraktLinks.renewed(l, r.tokens, app.store.deviceId))
                AppLog.i("Trakt", "Sign-in renewed; sharing with the other screens")
                if (app.sync.enabled) app.sync.runNow()
                r.tokens.access
            }
            Trakt.Renewal.Rejected -> {
                // Most likely another screen used this refresh token first: take its newer sign-in from sync.
                if (app.sync.enabled) {
                    app.sync.runNow()
                    delay(10_000)
                    val after = app.store.traktLink(pid)
                    if (after != null && after.gen > l.gen) return after.access
                }
                needsSignIn[pid] = true
                version++
                AppLog.w("Trakt", "Trakt no longer accepts this profile's sign-in")
                null
            }
            Trakt.Renewal.Failed -> if (TraktLinks.expired(l, now)) null else l.access
        }
    }

    // ---------- Scrobbling ----------

    private val lastScrobble = ConcurrentHashMap<String, Pair<String, Long>>()

    /** What Trakt should call a film or episode being played, with the TMDB ids that link them. */
    fun itemFor(p: PlayItem): Trakt.Item? {
        val c = app.catalog
        return when (p.kind) {
            "movie" -> {
                val m = p.streamId.toIntOrNull()?.let { c.movieById[it] } ?: return null
                val tmdb = Tmdb.validTmdbId(m.tmdbId) ?: app.tmdb.cached(false, m.tmdbId, m.name)?.id
                Trakt.Item(false, Tmdb.cleanTitle(m.name), m.year, tmdb)
            }
            "episode" -> {
                val sr = p.seriesId?.let { c.seriesById[it] } ?: return null
                val tmdb = Tmdb.validTmdbId(sr.tmdbId) ?: app.tmdb.cached(true, sr.tmdbId, sr.name)?.id
                Trakt.Item(true, Tmdb.cleanTitle(sr.name), sr.year, tmdb)
            }
            else -> null
        }
    }

    /**
     * start, pause or stop for a film or episode, off the screen thread. Repeats of the same action for the
     * same item within a few seconds are dropped; nothing is sent from kids profiles or when it's switched off.
     */
    fun scrobble(pid: String, p: PlayItem, action: String, progress: Float) {
        if (!s.traktScrobble || !linked(pid)) return
        if (p.kind != "movie" && p.kind != "episode") return
        if (p.kind == "episode" && (p.season == null || p.episode == null)) return
        val now = System.currentTimeMillis()
        val last = lastScrobble[p.key]
        if (last != null && last.first == action && now - last.second < 5_000) return
        lastScrobble[p.key] = action to now
        val item = itemFor(p) ?: return
        app.appScope.launch(Dispatchers.IO) {
            try {
                val t = token(pid) ?: return@launch
                val code = client.scrobble(s.traktClientId, t, action, item, p.season, p.episode, progress)
                AppLog.d("Trakt", "Scrobble $action ${p.kind} at ${progress.toInt()}%: $code")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.d("Trakt", "Scrobble skipped: ${e.message}")
            }
        }
    }

    /** My list changed: do the same on the Trakt watchlist (films and series). */
    fun mirrorMyList(pid: String, kind: String, id: Int, added: Boolean) {
        if (!s.traktWatchlist || !linked(pid)) return
        val c = app.catalog
        val item = when (kind) {
            "movie" -> c.movieById[id]?.let { Trakt.Item(false, Tmdb.cleanTitle(it.name), it.year, Tmdb.validTmdbId(it.tmdbId) ?: app.tmdb.cached(false, it.tmdbId, it.name)?.id) }
            "series" -> c.seriesById[id]?.let { Trakt.Item(true, Tmdb.cleanTitle(it.name), it.year, Tmdb.validTmdbId(it.tmdbId) ?: app.tmdb.cached(true, it.tmdbId, it.name)?.id) }
            else -> null
        } ?: return
        memory.remove("$pid|watchlist")
        app.appScope.launch(Dispatchers.IO) {
            val t = token(pid) ?: return@launch
            val code = client.watchlistChange(s.traktClientId, t, item, added)
            AppLog.d("Trakt", "Watchlist ${if (added) "add" else "remove"}: $code")
            version++
        }
    }

    // ---------- What Trakt knows (cached) ----------

    @Suppress("UNCHECKED_CAST")
    private suspend fun <T : Any> cached(key: String, maxAgeMs: Long, load: suspend () -> T?): T? {
        val now = System.currentTimeMillis()
        memory[key]?.let { (at, v) -> if (now - at < maxAgeMs) return v as T }
        val v = load() ?: return (memory[key]?.second as? T)
        memory[key] = now to v
        return v
    }

    private suspend fun itemsOnDisk(key: String, load: suspend () -> List<Trakt.Item>?): List<Trakt.Item>? {
        val ser = ListSerializer(Trakt.Item.serializer())
        disk.read(key, ser)?.let { return it }
        val v = load() ?: return null
        disk.write(key, v, ser)
        return v
    }

    /** TMDB ids ("m:123", "s:456") of what the profile watched on Trakt, kept 30 minutes. */
    /** Everything the profile has watched on Trakt (films, and series with an episode watched), at most 1,500. */
    suspend fun watched(pid: String): List<Trakt.Item> = cached("$pid|watched", 30 * 60_000L) {
        val t = token(pid) ?: return@cached null
        itemsOnDisk("watched:$pid") {
            val m = client.watched(s.traktClientId, t, false) ?: return@itemsOnDisk null
            val sh = client.watched(s.traktClientId, t, true) ?: return@itemsOnDisk null
            (m.take(1_000) + sh.take(500))
        }
    } ?: emptyList()

    /** The most recently watched films and shows on Trakt, as items, for seeding recommendations. */
    /** What the profile watched most recently on Trakt, on any screen or app, newest first. */
    suspend fun recentlyWatched(pid: String): List<Trakt.Item> = cached("$pid|recent", 30 * 60_000L) {
        val t = token(pid) ?: return@cached null
        client.history(s.traktClientId, t)
    } ?: emptyList()

    suspend fun watchlist(pid: String): List<Trakt.Item> = cached("$pid|watchlist", 30 * 60_000L) {
        val t = token(pid) ?: return@cached null
        val m = client.watchlist(s.traktClientId, t, false) ?: return@cached null
        val sh = client.watchlist(s.traktClientId, t, true) ?: return@cached null
        m + sh
    } ?: emptyList()

    /** The profile's own Trakt lists (up to six), with their films and shows. */
    suspend fun lists(pid: String): List<Pair<Trakt.UserList, List<Trakt.Item>>> = cached("$pid|lists", 6 * 3_600_000L) {
        val t = token(pid) ?: return@cached null
        val lists = client.lists(s.traktClientId, t) ?: return@cached null
        lists.filter { it.count > 0 }.take(6).map { l ->
            l to (itemsOnDisk("list:$pid:${l.id}") { client.listItems(s.traktClientId, t, l.id) } ?: emptyList())
        }
    } ?: emptyList()

    suspend fun recommendations(pid: String, tv: Boolean): List<Trakt.Item> {
        val t = token(pid) ?: return emptyList()
        return itemsOnDisk("recs:$pid:$tv") { client.recommendations(s.traktClientId, t, tv) } ?: emptyList()
    }

    /** Trending on Trakt (needs only the app ID). */
    suspend fun trending(tv: Boolean): List<Trakt.Item> {
        if (s.traktClientId.isBlank()) return emptyList()
        return itemsOnDisk("trending:$tv") { client.trending(s.traktClientId, tv) } ?: emptyList()
    }
}
