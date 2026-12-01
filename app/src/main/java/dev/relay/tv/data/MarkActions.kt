package dev.relay.tv.data

import dev.relay.tv.RelayApp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers

/**
 * What the Watched and thumbs buttons do: keep the mark, make history follow (a title marked watched
 * leaves Continue watching), and queue the change for the MDBList account when this profile is the
 * one that syncs. The queue is sent a few seconds later, in one batch, and retried when it fails.
 */
object MarkActions {
    private var job: Job? = null
    private var failures = 0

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
            store.mdbQueue(MdbOp(if (watched) "watch" else "unwatch", tv, tmdb, season, episode, at = System.currentTimeMillis()))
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
        for (e in eps) setWatched(pid, Marks.episodeKey(e.id), watched, true, tmdb, e.season, e.number, episodeEntry(s, e), queue = false)
        // The show's own mark follows when the whole show is marked (it is what the page's button reads).
        if (season == null) setWatched(pid, Marks.seriesKey(s.id), watched, true, tmdb, queue = false)
        val store = RelayApp.instance.store
        if (tmdb != null && syncs(pid)) {
            store.mdbQueue(MdbOp(if (watched) "watch" else "unwatch", true, tmdb, season, null, at = System.currentTimeMillis()))
            kick()
        }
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
        store.setMark(pid, key) { it.copy(thumb = thumb, tmdb = tmdb ?: it.tmdb, season = season, episode = episode) }
        if (tmdb != null && syncs(pid)) {
            val now = System.currentTimeMillis()
            store.mdbQueue(if (thumb == 0) MdbOp("unrate", tv, tmdb, season, episode, at = now) else MdbOp("rate", tv, tmdb, season, episode, thumb, now))
            kick()
        }
    }

    /** Sends the waiting changes after [delayMs]; asking again meanwhile just moves the time. */
    fun kick(delayMs: Long = 4_000L) {
        val app = RelayApp.instance
        job?.cancel()
        job = app.appScope.launch(Dispatchers.IO) {
            delay(delayMs)
            flush()
        }
    }

    suspend fun flush() {
        val app = RelayApp.instance
        val key = app.store.settings.ratingsKey
        val ops = app.store.mdbOutbox()
        if (key.isBlank() || ops.isEmpty()) return
        when (val r = app.mdbSync.send(key, ops)) {
            MdbSync.Result.Sent -> {
                app.store.mdbDone(ops)
                failures = 0
                AppLog.i("MdbSync", "Sent ${ops.size} change(s) to MDBList")
            }
            is MdbSync.Result.Partial -> {
                app.store.mdbDone(r.sent)
                retry()
            }
            is MdbSync.Result.Stopped -> AppLog.w("MdbSync", "Waiting: ${r.reason}")
            MdbSync.Result.Nothing -> Unit
        }
    }

    /** Tries again later, a little longer each time (a minute, two, four ... up to an hour). */
    private fun retry() {
        failures++
        kick(minOf(60L * 60_000L, 60_000L shl (failures - 1).coerceAtMost(6)))
    }
}
