package dev.relay.tv.data

import dev.relay.tv.RelayApp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * What the Watched and thumbs buttons do: keep the mark, make history follow (a title marked watched
 * leaves Continue watching), and queue the change for the MDBList account when this profile is the
 * one that syncs. The queue is sent a few seconds later, in one batch, and retried when it fails.
 */
object MarkActions {
    private var job: Job? = null
    private var failures = 0
    private val sender = Mutex()

    /** True when this profile's marks go to MDBList. */
    fun syncs(pid: String): Boolean {
        val app = RelayApp.instance
        val s = app.store.settings
        return s.ratingsKey.isNotBlank() && MdbProfile.pick(app.store.profiles, s.mdbSyncProfile) == pid
    }

    /**
     * Marks one movie, a whole show, one season or one episode watched or not. [entry] is the history
     * line to finish (movies and episodes); [tmdb] is the title's TMDB id (the show's, for an episode).
     */
    fun setWatched(
        pid: String, key: String, watched: Boolean, tv: Boolean, tmdb: Int?, season: Int? = null, episode: Int? = null,
        entry: WatchEntry? = null, queue: Boolean = true,
    ) {
        val store = RelayApp.instance.store
        store.setMark(pid, key) { it.copy(watched = watched, tmdb = tmdb ?: it.tmdb, season = season, episode = episode) }
        if (entry != null) {
            if (watched) {
                val existing = store.entry(pid, entry.key)
                val duration = existing?.duration?.takeIf { it > 0 } ?: 1_000L
                store.record(pid, (existing ?: entry).copy(position = duration, duration = duration, updated = System.currentTimeMillis()))
            } else {
                store.removeHistory(pid, entry.key)
            }
        }
        if (queue && tmdb != null && syncs(pid)) {
            store.mdbQueue(pid, MdbOp(if (watched) "watch" else "unwatch", tv, tmdb, season, episode, at = System.currentTimeMillis()))
            kick()
        }
    }

    /** The history line for an episode, so marking it watched can finish it. */
    fun episodeEntry(s: Series, e: Episode) = WatchEntry(
        key = "ep:${e.id}", kind = "episode", title = s.name, subtitle = "S${e.season} E${e.number} · ${e.title}",
        image = e.image ?: s.cover, streamId = e.id, ext = e.ext, seriesId = s.id,
    )

    fun movieEntry(m: Movie, ext: String) = WatchEntry(
        key = "movie:${m.id}", kind = "movie", title = m.name, subtitle = m.year, image = m.poster, streamId = m.id.toString(), ext = ext,
    )

    /**
     * Marks [eps] watched or not as one action. [season] is the season number when these are one season, null for
     * the whole show; MDBList is told once for the season or show, not once per episode.
     */
    fun setEpisodesWatched(pid: String, s: Series, eps: List<Episode>, watched: Boolean, tmdb: Int?, season: Int?) {
        if (eps.isEmpty()) return
        val store = RelayApp.instance.store
        val now = System.currentTimeMillis()
        val validTmdb = tmdb?.takeIf { it > 0 }
        store.setMarks(pid) { current ->
            var next = current
            for (e in eps) {
                val key = Marks.episodeKey(e.id)
                val cur = next[key] ?: Mark()
                next = Marks.put(next, key, cur.copy(watched = watched, tmdb = validTmdb ?: cur.tmdb, season = e.season, episode = e.number, at = now))
            }
            if (season == null) {
                val sKey = Marks.seriesKey(s.id)
                val cur = next[sKey] ?: Mark()
                next = Marks.put(next, sKey, cur.copy(watched = watched, tmdb = validTmdb ?: cur.tmdb, season = null, episode = null, at = now))
            }
            next
        }
        val epHistoryKeys = eps.mapTo(HashSet(eps.size)) { "ep:${it.id}" }
        store.updateHistory(pid) { current ->
            val withoutEps = current.filterNot { it.key in epHistoryKeys }
            if (!watched) {
                withoutEps
            } else {
                // Keep Continue Watching clear and preserve existing watch history; record at most one
                // finished anchor on the last episode so Details' next-episode pointer advances naturally.
                val anchor = eps.last()
                val anchorKey = "ep:${anchor.id}"
                val existing = current.firstOrNull { it.key == anchorKey }
                val duration = existing?.duration?.takeIf { it > 0 } ?: 1_000L
                val entry = (existing ?: episodeEntry(s, anchor)).copy(position = duration, duration = duration, updated = now)
                listOf(entry) + withoutEps
            }
        }
        if (validTmdb != null && syncs(pid)) {
            store.mdbQueue(pid, MdbOp(if (watched) "watch" else "unwatch", true, validTmdb, season, null, at = now))
            kick()
        }
    }

    private val episodeNumbers = Regex("""^S(\d+) E(\d+)""")

    /** The title's TMDB number if Relay already knows it (a mark made on its page, or the title cache); never asks TMDB. */
    private fun knownTmdb(item: PlayItem): Int? {
        val app = RelayApp.instance
        if (item.kind == "movie") {
            val m = item.streamId.toIntOrNull()?.let { app.catalog.movieById[it] } ?: return null
            return Tmdb.validTmdbId(m.tmdbId)?.toIntOrNull() ?: app.tmdb.cached(false, m.tmdbId, m.name, m.year)?.id?.toIntOrNull()
        }
        val s = item.seriesId?.let { app.catalog.seriesById[it] } ?: return null
        return Tmdb.validTmdbId(s.tmdbId)?.toIntOrNull() ?: app.tmdb.cached(true, s.tmdbId, s.name, s.year)?.id?.toIntOrNull()
    }

    /**
     * A film or episode was watched to its end. It becomes a watched mark (so the page says so and other screens
     * learn of it) and, for the profile that sends to MDBList, a queued "watched" change. Does nothing the
     * viewer didn't already do by hand: a title already marked watched is left alone.
     */
    fun onFinished(pid: String, item: PlayItem) {
        if (item.kind != "movie" && item.kind != "episode") return
        val store = RelayApp.instance.store
        val tv = item.kind == "episode"
        val existing = store.mark(pid, item.key)
        if (existing?.watched == true) return
        val numbers = if (tv) item.subtitle?.let { episodeNumbers.find(it) } else null
        val season = numbers?.groupValues?.get(1)?.toIntOrNull()
        val episode = numbers?.groupValues?.get(2)?.toIntOrNull()
        val tmdb = existing?.tmdb ?: knownTmdb(item)
        store.setMark(pid, item.key) { it.copy(watched = true, tmdb = tmdb ?: it.tmdb, season = season, episode = episode) }
        if (tmdb != null && syncs(pid) && (!tv || (season != null && episode != null))) {
            store.mdbQueue(pid, MdbOp("watch", tv, tmdb, season, episode, at = System.currentTimeMillis()))
            kick()
        }
    }

    /**
     * Every key this profile has seen, worked out once: marked watched, or (with no mark either way) finished in
     * history. Pages with hundreds of episodes use this instead of asking per episode.
     */
    fun watchedSet(pid: String): Set<String> {
        val store = RelayApp.instance.store
        val marks = store.marks(pid)
        val out = HashSet<String>()
        for (e in store.history(pid)) if (e.finished && marks[e.key]?.watched != false) out += e.key
        for ((k, m) in marks) if (m.watched == true) out += k
        return out
    }

    /** True when the profile has seen [key], by its mark or, with no mark, by finishing it. */
    fun isWatched(pid: String, key: String): Boolean {
        val store = RelayApp.instance.store
        val m = store.mark(pid, key)
        return m?.watched ?: (store.entry(pid, key)?.finished == true)
    }

    /** Sets or clears (0) the thumb on a title, a show, a season or an episode. */
    fun setThumb(pid: String, key: String, thumb: Int, tv: Boolean, tmdb: Int?, season: Int? = null, episode: Int? = null) {
        val store = RelayApp.instance.store
        val validTmdb = tmdb?.takeIf { it > 0 }
        store.setMark(pid, key) { it.copy(thumb = thumb, tmdb = validTmdb ?: it.tmdb, season = season, episode = episode) }
        if (validTmdb != null && syncs(pid)) {
            val now = System.currentTimeMillis()
            store.mdbQueue(pid, if (thumb == 0) MdbOp("unrate", tv, validTmdb, season, episode, at = now) else MdbOp("rate", tv, validTmdb, season, episode, thumb, now))
            kick()
        }
    }

    /** Sends the waiting changes after [delayMs]; asking again meanwhile just moves the time. */
    @Synchronized
    fun kick(delayMs: Long = 4_000L) {
        val app = RelayApp.instance
        job?.cancel()
        job = app.appScope.launch(Dispatchers.IO) {
            delay(delayMs)
            app.appScope.launch(Dispatchers.IO) { flush() }
        }
    }

    @Synchronized
    fun consentChanged() {
        job?.cancel()
        failures = 0
    }

    suspend fun flush() = sender.withLock {
        val app = RelayApp.instance
        val (consent, ops) = app.store.mdbBatch() ?: return@withLock
        when (val r = app.mdbSync.send(consent.key, ops) { call, callback -> app.store.mdbStart(consent, call, callback) }) {
            MdbSync.Result.Sent -> {
                synchronized(this) { failures = 0 }
                app.store.mdbDone(ops)
                AppLog.i("MdbSync", "Sent ${ops.size} change(s) to MDBList")
            }
            is MdbSync.Result.Partial -> {
                app.store.mdbDone(r.sent)
                if (app.store.mdbBatch()?.first?.generation == consent.generation) retry()
            }
            is MdbSync.Result.Stopped -> {
                app.store.mdbDone(r.sent)
                AppLog.w("MdbSync", "Waiting: ${r.reason}")
            }
            MdbSync.Result.Nothing -> Unit
        }
    }

    /** Tries again later, a little longer each time (a minute, two, four ... up to an hour). */
    @Synchronized
    private fun retry() {
        failures++
        kick(minOf(60L * 60_000L, 60_000L shl (failures - 1).coerceAtMost(6)))
    }
}
