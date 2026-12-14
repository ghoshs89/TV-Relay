package dev.relay.tv.player

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.widget.Toast
import dev.relay.tv.RelayApp
import dev.relay.tv.data.AppLog
import dev.relay.tv.data.Channel
import dev.relay.tv.data.EpgEntry
import dev.relay.tv.data.Episode
import dev.relay.tv.data.DownloadCenter
import dev.relay.tv.data.KidsLimits
import dev.relay.tv.data.LazyItems
import dev.relay.tv.data.Movie
import dev.relay.tv.data.PlayItem
import dev.relay.tv.data.PlayRequest
import dev.relay.tv.data.SavedSource
import dev.relay.tv.data.Series
import dev.relay.tv.data.SourceParser
import dev.relay.tv.data.SourcesLookup
import dev.relay.tv.data.WatchEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Builds play requests and hands them to [PlayerActivity]. */
object Playback {
    private val app get() = RelayApp.instance
    private val pid get() = app.session.profileId
    private var launchVersion = 0L

    /** Every play request passes the profile's restrictions here; blocked items never reach the player. */
    private fun launch(ctx: Context, req: PlayRequest): Boolean {
        val lock = app.session.profileSwitchLock(app.store)
        if (lock != null && req.profileId != lock.profileId) return false
        val r = app.catalog.restrictions(app.session.restrict(app.store.settings))
        val limit = app.store.viewingVerdict(req.profileId)
        if (limit is KidsLimits.Verdict.Blocked) {
            AppLog.i("Access", "Viewing limit: ${limit.reason}")
            Toast.makeText(ctx, limit.reason + " A parent can add time in Settings.", Toast.LENGTH_LONG).show()
            return false
        }
        val ok = r.admit(req)
        if (ok == null) {
            val item = req.items.getOrNull(req.index)
            val why = when (item?.kind) {
                "movie" -> item.streamId.toIntOrNull()?.let { r.whyNot(false, it) }
                "episode" -> item.seriesId?.let { r.whyNot(true, it) }
                else -> null
            }
            AppLog.i("Access", "Blocked on this profile: ${item?.kind} ${item?.title.orEmpty()}${why?.let { " ($it)" }.orEmpty()}")
            Toast.makeText(ctx, "Not available on this profile", Toast.LENGTH_SHORT).show()
            return false
        }
        val launchId = ++launchVersion
        val owner = generateSequence(ctx) { (it as? android.content.ContextWrapper)?.baseContext }.filterIsInstance<Activity>().firstOrNull()
        if (!ok.live && ok.items.any { it.urls.isEmpty() && (it.kind == "movie" || it.kind == "episode") }) {
            val account = DownloadCenter.accountId()
            val downloads = DownloadCenter.list().filter { it.done && it.uri != null }.associateBy { it.key }
            val chosen = ok.items[ok.index].takeIf { it.urls.isEmpty() }?.let { downloads[it.key] }
            fun start(available: Boolean) {
                if (launchId != launchVersion || pid != ok.profileId || DownloadCenter.accountId() != account || owner?.isDestroyed == true || owner?.isFinishing == true) return
                val withFiles = ok.items.mapIndexed { index, item ->
                    val download = if (item.urls.isEmpty()) downloads[item.key] else null
                    if (download == null || (index == ok.index && !available)) item
                    else item.copy(
                        urls = listOf(requireNotNull(download.uri)) + app.api.streamUrls(item.kind, item.streamId, item.ext),
                        externalUrls = 1, sourceLabel = "Downloaded", downloadId = download.localId,
                        sourceChoice = null,
                    )
                }
                val access = app.catalog.restrictions(app.session.restrict(app.store.settings))
                access.admit(ok.copy(items = withFiles, downloadAccountId = account))?.let { open(ctx, it) }
            }
            if (chosen == null) {
                start(true)
            } else {
                app.appScope.launch {
                    val available = DownloadCenter.available(chosen)
                    if (launchId != launchVersion || pid != ok.profileId || DownloadCenter.accountId() != account || owner?.isDestroyed == true || owner?.isFinishing == true) return@launch
                    if (!available) Toast.makeText(ctx, "Drive unavailable. Trying your IPTV copy.", Toast.LENGTH_SHORT).show()
                    start(available)
                }
            }
            return true
        }
        open(ctx, ok)
        return true
    }

    private fun open(ctx: Context, request: PlayRequest) {
        app.pendingPlay = request
        val intent = Intent(ctx, PlayerActivity::class.java)
        if (ctx !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
    }

    /** Entries for live channels, created only as the player reaches them (see [LazyItems]). */
    fun liveItems(channels: List<Channel>): LazyItems {
        val ext = app.store.settings.liveExt
        return LazyItems(channels) {
            PlayItem(
                key = "live:${it.id}", kind = "live", title = it.name,
                subtitle = it.num.takeIf { n -> n > 0 }?.toString(), image = it.logo,
                streamId = it.id.toString(), ext = ext, alternatesKnown = false,
            )
        }
    }

    fun live(ctx: Context, channels: List<Channel>, index: Int) {
        if (channels.isEmpty()) return
        val t = SystemClock.elapsedRealtime()
        val chosen = channels[index.coerceIn(0, channels.lastIndex)]
        val r = app.catalog.restrictions(app.session.restrict(app.store.settings))
        // Restricted profiles lose blocked channels here, from the channels, so no play entries are built for them.
        val visible = if (r.restrict || r.kidsAge != null) channels.filter { r.allowsChannel(it.id) } else channels
        val at = if (visible === channels) index.coerceIn(0, channels.lastIndex) else visible.indexOfFirst { it.id == chosen.id }
        if (at < 0) {
            // The chosen channel is blocked: let the usual check refuse it and say so.
            launch(ctx, PlayRequest(pid, liveItems(listOf(chosen)), 0, live = true))
            return
        }
        val fallbacks: ((Int) -> List<String>)? =
            if (app.store.settings.mergeVariants) { id -> r.fallbackIds(id, app.catalog.versionsOf(id)) } else null
        launch(ctx, PlayRequest(pid, liveItems(visible), at, live = true, vetted = true, fallbacks = fallbacks))
        AppLog.d("Player", "Play request for ${visible.size} channels built in ${SystemClock.elapsedRealtime() - t} ms")
    }

    /** Plays a finished download; downloaded episodes of the same show follow it, in order. */
    fun downloaded(ctx: Context, d: dev.relay.tv.data.Download, resumeMs: Long = 0): Boolean {
        if (d.accountId.isEmpty() || d.accountId != DownloadCenter.accountId() || DownloadCenter.ready(d.key)?.localId != d.localId) return false
        val siblings = if (d.kind == "episode" && d.seriesId != null) {
            dev.relay.tv.data.DownloadCenter.list()
                .filter { it.done && it.kind == "episode" && it.seriesId == d.seriesId }
                .sortedWith(compareBy({ it.season ?: 0 }, { it.episode ?: 0 }))
        } else {
            listOf(d)
        }.ifEmpty { listOf(d) }
        val items = siblings.map {
            PlayItem(
                key = it.key, kind = it.kind, title = it.title, subtitle = it.subtitle, image = it.image,
                streamId = it.streamId, ext = it.ext, seriesId = it.seriesId, resumeMs = if (it.key == d.key) resumeMs else 0,
            )
        }
        return launch(ctx, PlayRequest(pid, items, items.indexOfFirst { it.key == d.key }.coerceAtLeast(0)))
    }

    fun movie(ctx: Context, m: Movie, ext: String, resumeMs: Long): Boolean =
        launch(
            ctx,
            PlayRequest(
                pid,
                listOf(
                    PlayItem(
                        key = "movie:${m.id}", kind = "movie", title = m.name, subtitle = m.year,
                        image = m.poster, streamId = m.id.toString(), ext = ext, resumeMs = resumeMs,
                    ),
                ),
                0,
            ),
        )

    /**
     * A film from another source ([url], already resolved): the library's own IPTV addresses follow it, so a link that
     * fails falls back to IPTV at the same position. The play request keeps the library id, so kids checks, history
     * and Play on TV are unchanged.
     */
    fun movieFromSource(
        ctx: Context,
        m: Movie,
        ext: String,
        resumeMs: Long,
        url: String,
        headers: Map<String, String>,
        label: String,
        sourceChoice: SavedSource? = null,
        bingeMatch: SavedSource? = null,
        imdbId: String? = null,
    ): Boolean =
        launch(
            ctx,
            PlayRequest(
                pid,
                listOf(
                    PlayItem(
                        key = "movie:${m.id}", kind = "movie", title = m.name, subtitle = m.year,
                        image = m.poster, streamId = m.id.toString(), ext = ext, resumeMs = resumeMs,
                        urls = listOf(url) + app.api.streamUrls("movie", m.id.toString(), ext),
                        externalUrls = 1, sourceLabel = label, urlHeaders = if (headers.isEmpty()) emptyMap() else mapOf(url to headers),
                        sourceChoice = sourceChoice, bingeMatch = bingeMatch, imdbId = imdbId,
                    ),
                ),
                0,
            ),
        )

    /** Like [episodes], with episode [index] from another source; the other episodes play from IPTV as usual. */
    fun episodesFromSource(
        ctx: Context,
        s: Series,
        all: List<Episode>,
        index: Int,
        resumeMs: Long,
        url: String,
        headers: Map<String, String>,
        label: String,
        sourceChoice: SavedSource? = null,
        bingeMatch: SavedSource? = null,
        imdbId: String? = null,
    ): Boolean {
        if (all.isEmpty()) return false
        val items = all.mapIndexed { i, e ->
            val base = PlayItem(
                key = "ep:${e.id}", kind = "episode", title = s.name,
                subtitle = "S${e.season} E${e.number} · ${e.title}", image = e.image ?: s.cover,
                streamId = e.id, ext = e.ext, seriesId = s.id, resumeMs = if (i == index) resumeMs else 0,
                bingeMatch = bingeMatch, imdbId = imdbId,
            )
            if (i != index) base
            else base.copy(
                urls = listOf(url) + app.api.streamUrls("episode", e.id, e.ext),
                externalUrls = 1, sourceLabel = label, urlHeaders = if (headers.isEmpty()) emptyMap() else mapOf(url to headers),
                sourceChoice = sourceChoice,
            )
        }
        return launch(ctx, PlayRequest(pid, items, index.coerceIn(0, items.lastIndex)))
    }

    /** Queues every episode in order so "next episode" works across seasons. */
    fun episodes(
        ctx: Context,
        s: Series,
        all: List<Episode>,
        index: Int,
        resumeMs: Long,
        sourceChoice: SavedSource? = null,
        bingeMatch: SavedSource? = null,
        imdbId: String? = null,
    ): Boolean {
        if (all.isEmpty()) return false
        val items = all.mapIndexed { i, e ->
            PlayItem(
                    key = "ep:${e.id}", kind = "episode", title = s.name,
                    subtitle = "S${e.season} E${e.number} · ${e.title}", image = e.image ?: s.cover,
                    streamId = e.id, ext = e.ext, seriesId = s.id, resumeMs = if (i == index) resumeMs else 0,
                    sourceChoice = sourceChoice, bingeMatch = bingeMatch, imdbId = imdbId,
            )
        }
        return launch(ctx, PlayRequest(pid, items, index.coerceIn(0, items.lastIndex)))
    }

    fun catchup(ctx: Context, ch: Channel, e: EpgEntry, resumeMs: Long = 0) {
        val item = PlayItem(
            key = "catchup:${ch.id}:${e.rawStart}", kind = "catchup", title = ch.name, subtitle = e.title,
            image = ch.logo, streamId = ch.id.toString(), ext = "ts",
            // Provider times, not the offset-adjusted ones shown in the guide.
            urls = app.api.catchupUrls(ch.id, e.rawStart, e.rawEnd),
            resumeMs = resumeMs, catchupStart = e.rawStart, catchupEnd = e.rawEnd,
        )
        launch(ctx, PlayRequest(pid, listOf(item), 0))
    }

    /** Resume a single history entry (used when the series episode list isn't loaded). */
    fun resume(ctx: Context, e: WatchEntry, resumeMs: Long = if (e.inProgress) e.position else 0) {
        val item = PlayItem(
            key = e.key, kind = e.kind, title = e.title, subtitle = e.subtitle, image = e.image,
            streamId = e.streamId, ext = e.ext, seriesId = e.seriesId,
            resumeMs = resumeMs,
        )
        launch(ctx, PlayRequest(pid, listOf(item), 0, live = e.kind == "live"))
    }

    /** Resume a single history entry from a resolved external source. */
    fun resumeFromSource(
        ctx: Context,
        e: WatchEntry,
        resumeMs: Long,
        url: String,
        headers: Map<String, String>,
        label: String,
        sourceChoice: SavedSource? = null,
        bingeMatch: SavedSource? = null,
        imdbId: String? = null,
    ): Boolean {
        val item = PlayItem(
            key = e.key, kind = e.kind, title = e.title, subtitle = e.subtitle, image = e.image,
            streamId = e.streamId, ext = e.ext, seriesId = e.seriesId,
            resumeMs = resumeMs,
            urls = listOf(url) + app.api.streamUrls(e.kind, e.streamId, e.ext),
            externalUrls = 1, sourceLabel = label,
            urlHeaders = if (headers.isEmpty()) emptyMap() else mapOf(url to headers),
            sourceChoice = sourceChoice, bingeMatch = bingeMatch, imdbId = imdbId,
        )
        return launch(ctx, PlayRequest(pid, listOf(item), 0, live = e.kind == "live"))
    }

    /**
     * Plays an episode at [positionMs] with the rest of its series queued after it, as Continue watching
     * does. The series has to be fetched for that: a message says so if it takes a moment, and only this
     * episode plays if it can't be fetched within 8 seconds.
     */
    suspend fun resumeEpisode(ctx: Context, e: WatchEntry, positionMs: Long) = kotlinx.coroutines.coroutineScope {
        val sid = e.seriesId ?: return@coroutineScope resume(ctx, e, positionMs)
        val series = app.catalog.seriesById[sid]
        val hint = launch {
            kotlinx.coroutines.delay(500)
            Toast.makeText(ctx, "Opening ${e.title}…", Toast.LENGTH_SHORT).show()
        }
        val info = kotlinx.coroutines.withTimeoutOrNull(8_000) {
            try {
                app.api.seriesInfo(sid)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                null
            }
        }
        hint.cancel()
        if (info == null) {
            Toast.makeText(ctx, "Couldn't load the whole series; playing just this episode", Toast.LENGTH_LONG).show()
        }
        val all: List<Episode> = info?.let { inf -> dev.relay.tv.data.UpNext.ordered(inf.seasons.values.flatten()) }.orEmpty()
        val idx = all.indexOfFirst { "ep:${it.id}" == e.key }
        if (series != null && idx >= 0) episodes(ctx, series, all, idx, positionMs) else resume(ctx, e, positionMs)
    }

    sealed interface ResumeResult {
        data object Played : ResumeResult
        data class Failed(val entry: WatchEntry, val reason: String) : ResumeResult
    }

    /**
     * Resumes [entry] using its saved [WatchEntry.source] when available and allowed, or IPTV directly
     * when `source == null` / `"iptv"` / kids / sources disabled. Never silently downgrades a failed
     * external source to IPTV; returns [ResumeResult.Failed] so the caller can offer recovery.
     */
    suspend fun resumeWithSavedSource(
        ctx: Context,
        entry: WatchEntry,
        positionMs: Long = if (entry.inProgress) entry.position else 0L,
        waitForCatalog: Boolean = false,
    ): ResumeResult {
        val startVersion = ++launchVersion
        if (waitForCatalog && app.catalog.isEmpty) {
            withTimeoutOrNull(5_000) {
                while (app.catalog.isEmpty) {
                    delay(100)
                }
            }
        }
        if (launchVersion != startVersion) return ResumeResult.Played

        val r = app.catalog.restrictions(app.session.restrict(app.store.settings))
        val allowed = when (entry.kind) {
            "live", "catchup" -> entry.streamId.toIntOrNull()?.let { r.allowsChannel(it) } == true
            "movie" -> entry.streamId.toIntOrNull()?.let { r.allowsTitle(false, it) } == true
            "episode" -> entry.seriesId?.let { r.allowsTitle(true, it) } == true
            else -> false
        }
        if (!allowed) {
            AppLog.i("Access", "Blocked on this profile: ${entry.kind} ${entry.title}")
            Toast.makeText(ctx, "Not available on this profile", Toast.LENGTH_SHORT).show()
            return ResumeResult.Failed(entry, "Not available on this profile")
        }

        val s = app.store.settings
        val isKids = app.session.profile?.kids != false
        val sourcesDisabled = s.torboxKey.isBlank() && s.addonUrls.isEmpty()
        val saved = entry.source
        if (saved == null || saved.kind == "iptv" || isKids || sourcesDisabled || (entry.kind != "movie" && entry.kind != "episode")) {
            when (entry.kind) {
                "episode" -> resumeEpisode(ctx, entry, positionMs)
                "movie" -> {
                    val m = entry.streamId.toIntOrNull()?.let { app.catalog.movieById[it] }
                    if (m != null) movie(ctx, m, m.ext, positionMs) else resume(ctx, entry, positionMs)
                }
                else -> resume(ctx, entry, positionMs)
            }
            return ResumeResult.Played
        }

        val tv = entry.kind == "episode"
        val movie = if (!tv) entry.streamId.toIntOrNull()?.let { app.catalog.movieById[it] } else null
        val sid = if (tv) entry.seriesId else null
        val series = sid?.let { app.catalog.seriesById[it] }
        val all: List<Episode> = if (tv && sid != null) {
            val cached = app.suggestions.episodesOf(sid)
            val raw = cached ?: withTimeoutOrNull(8_000) {
                try {
                    app.api.seriesInfo(sid).seasons.values.flatten().also { app.suggestions.rememberEpisodes(sid, it) }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    null
                }
            }
            dev.relay.tv.data.UpNext.ordered(raw.orEmpty())
        } else emptyList()
        if (launchVersion != startVersion) return ResumeResult.Played

        val epIdx = if (tv) all.indexOfFirst { "ep:${it.id}" == entry.key } else -1
        val ep = all.getOrNull(epIdx)
        val coords = if (tv) episodeCoordinates(entry.subtitle) else null
        val season = coords?.first ?: ep?.season
        val number = coords?.second ?: ep?.number
        val title = series?.name ?: movie?.name ?: entry.title
        val year = series?.year ?: movie?.year
        val tmdbId = series?.tmdbId ?: movie?.tmdbId
        val tmdbKey = s.tmdbKey
        val info = app.tmdb.cachedOrDisk(tv, tmdbId, title, year)
            ?: tmdbKey.takeIf { it.isNotBlank() }?.let { app.tmdb.lookup(it, tv, tmdbId, title, year) }
        val imdbId = saved.imdbId ?: app.tmdb.imdbId(tmdbKey, tv, info)
        val altTitles = app.tmdb.titles(tmdbKey, tv, info)
        val query = SourcesLookup.Query(
            tv = tv,
            title = title,
            year = year,
            imdbId = imdbId,
            season = season,
            episode = number,
            altTitles = altTitles,
        )

        val resolved = app.sourcesLookup.resolveSavedSource(
            saved = saved,
            query = query,
            torboxKey = s.torboxKey,
            addonUrls = s.addonUrls,
            disabledAddonIds = s.disabledAddonIds,
        ) ?: return ResumeResult.Failed(entry, "Saved source (${saved.originName.ifBlank { "External" }}) is unavailable")
        if (launchVersion != startVersion) return ResumeResult.Played

        val (src, play) = resolved
        val label = "${src.originName} · ${SourceParser.badge(src.traits)}"
        val binge = saved.takeIf { !it.bingeGroup.isNullOrBlank() }
        if (!tv) {
            if (movie != null) {
                movieFromSource(ctx, movie, movie.ext, positionMs, play.url, play.headers, label, sourceChoice = saved, imdbId = imdbId)
            } else {
                resumeFromSource(ctx, entry, positionMs, play.url, play.headers, label, sourceChoice = saved, imdbId = imdbId)
            }
        } else {
            if (series != null && epIdx >= 0) {
                episodesFromSource(ctx, series, all, epIdx, positionMs, play.url, play.headers, label, sourceChoice = saved, bingeMatch = binge, imdbId = imdbId)
            } else {
                resumeFromSource(ctx, entry, positionMs, play.url, play.headers, label, sourceChoice = saved, bingeMatch = binge, imdbId = imdbId)
            }
        }
        return ResumeResult.Played
    }
}
