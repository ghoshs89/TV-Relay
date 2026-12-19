package dev.relay.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import dev.relay.tv.RelayApp
import dev.relay.tv.data.AppLog
import dev.relay.tv.data.Episode
import dev.relay.tv.data.DownloadCenter
import dev.relay.tv.data.Download
import dev.relay.tv.data.FavItem
import dev.relay.tv.data.Movie
import dev.relay.tv.data.MovieInfo
import dev.relay.tv.data.SavedSource
import dev.relay.tv.data.Series
import dev.relay.tv.data.SeriesInfo
import dev.relay.tv.data.Source
import dev.relay.tv.data.SourceParser
import dev.relay.tv.data.SourcesLookup
import dev.relay.tv.data.Tmdb
import dev.relay.tv.data.TitleParts
import dev.relay.tv.data.Trailers
import dev.relay.tv.data.toSavedSource
import dev.relay.tv.player.Playback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun MovieDetailScreen(m: Movie) {
    val app = RelayApp.instance
    val store = app.store
    val nav = LocalNav.current
    val ctx = LocalContext.current
    store.version.intValue
    store.historyVersion.intValue
    val pid = app.session.profileId
    val access = app.catalog.restrictions(app.session.restrict(store.settings))
    if (!access.allowsTitle(false, m.id)) {
        LaunchedEffect(Unit) {
            val why = access.whyNot(false, m.id) ?: "not allowed"
            dev.relay.tv.data.AppLog.i("Kids", "Refused m:${m.id} \"${m.name}\": $why")
            android.widget.Toast.makeText(ctx, "Not available on this profile ($why)", android.widget.Toast.LENGTH_LONG).show()
            nav.pop(app.ui.focus)
        }
        return
    }

    var info by remember { mutableStateOf<MovieInfo?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var tmdb by remember { mutableStateOf<Tmdb.Info?>(null) }
    var score by remember { mutableStateOf(app.ratings.saved("m:${m.id}")) }
    // True once the provider's and TMDB's answers are in, so "Find a trailer" never flashes up before a real trailer.
    var detailsDone by remember { mutableStateOf(false) }
    var trailerFallback by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(m.id, attempt) {
        failed = false
        detailsDone = false
        info = try {
            app.api.vodInfo(m.id)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            null
        }
        failed = info == null
        val key = store.settings.tmdbKey
        if (key.isNotBlank()) tmdb = app.tmdb.lookup(key, false, info?.tmdbId ?: m.tmdbId, m.name, info?.year ?: m.year)
        tmdb?.let {
            app.catalog.learnTitleMeta(
                key = "m:${m.id}",
                isoCode = it.language,
                region = it.country,
                cert = it.certification,
                genres = it.genres,
                categoryName = app.catalog.vodCatName(m.categoryId),
            )
        }
        detailsDone = true
        val rk = store.settings.ratingsKey
        if (rk.isNotBlank()) {
            val validTmdb = Tmdb.validTmdbId(info?.tmdbId) ?: Tmdb.validTmdbId(m.tmdbId) ?: Tmdb.validTmdbId(tmdb?.id)
            score = app.ratings.lookup(rk, "m:${m.id}", false, validTmdb, m.name, info?.year ?: m.year)
        }
    }

    val entry = store.entry(pid, "movie:${m.id}")
    val resumable = entry?.inProgress == true
    // Phones that sync can start the film on a TV of the household instead, at the same place.
    val playOnTv = playOnTvAvailable()
    var playOnTvOpen by remember { mutableStateOf(false) }
    val sentToTv = rememberPlayOnTvToast()
    if (playOnTvOpen) {
        PlayOnTvDialog(
            command = {
                dev.relay.tv.sync.PlayCommand(
                    from = store.deviceId, nonce = dev.relay.tv.sync.PlayCommand.newNonce(), sentAt = System.currentTimeMillis(),
                    kind = dev.relay.tv.sync.PlayCommand.MOVIE, id = m.id.toString(),
                    positionMs = if (resumable && entry != null) entry.position else 0, title = m.name.take(300),
                )
            },
            onSent = { playOnTvOpen = false; sentToTv(it) },
            onDismiss = { playOnTvOpen = false },
        )
    }
    val fav = store.isFav(pid, "movie", m.id)
    // Watched and thumbs (see Marks): the page re-reads them whenever the store changes.
    store.version.intValue
    val mKey = dev.relay.tv.data.Marks.movieKey(m.id)
    val mWatched = dev.relay.tv.data.MarkActions.isWatched(pid, mKey)
    val mThumb = store.mark(pid, mKey)?.thumb ?: 0
    val mTmdb = (Tmdb.validTmdbId(info?.tmdbId) ?: Tmdb.validTmdbId(m.tmdbId) ?: Tmdb.validTmdbId(tmdb?.id))?.toIntOrNull()
    val canDownload = app.session.profile?.kids == false
    val startDownload = rememberDownloadStarter()
    val owner = remember(m.id, pid) { DownloadCenter.accountId() }
    fun canQueue() = owner != null && owner == DownloadCenter.accountId() &&
        pid == app.session.profileId && app.session.profile?.kids == false
    var downloadActions by remember { mutableStateOf<Download?>(null) }
    downloadActions?.let { DownloadActions(it) { downloadActions = null } }
    var thumbOpen by remember { mutableStateOf(false) }
    if (thumbOpen) {
        ThumbDialog(displayTitle(m.name), mThumb, { v -> dev.relay.tv.data.MarkActions.setThumb(pid, mKey, v, false, mTmdb) }, { thumbOpen = false })
    }
    val ext = info?.ext?.ifBlank { null } ?: m.ext
    val playScope = rememberCoroutineScope()
    val resumeAt = if (resumable && entry != null) entry.position else 0L
    // Other copies (TorBox, add-ons): looked for only when the household set them up, once the details are in.
    val sources = rememberSources(if (detailsDone) "m:${m.id}" else null, info?.durationSecs) {
        SourcesLookup.Query(
            tv = false, title = m.name, year = info?.year ?: m.year,
            imdbId = app.tmdb.imdbId(store.settings.tmdbKey, false, tmdb),
            iptv = iptvSource("m:${m.id}", m.id.toString(), m.name + " " + app.catalog.vodCatName(m.categoryId)),
            altTitles = app.tmdb.titles(store.settings.tmdbKey, false, tmdb),
        )
    }
    var movieRecovery by remember(m.id, pid) { mutableStateOf<Pair<Playback.ResumeResult.Failed, Long>?>(null) }
    fun playMovie(pos: Long, restartWithoutSource: Boolean = false) {
        val saved = entry?.source
        if (saved != null && saved.kind != "iptv" && entry != null) {
            playScope.launch {
                val loaded = matchLoadedSource(sources.ranked, saved)
                if (loaded != null && (loaded.readiness == Source.Readiness.READY || loaded.readiness == Source.Readiness.UNVERIFIED)) {
                    val r = app.sourcesLookup.resolve(loaded, store.settings.torboxKey, null, null)
                    if (r is SourcesLookup.Resolved.Play) {
                        val imdbId = saved.imdbId ?: app.tmdb.imdbId(store.settings.tmdbKey, false, tmdb)
                        val label = "${loaded.originName} · ${SourceParser.badge(loaded.traits)}"
                        Playback.movieFromSource(ctx, m, ext, pos, r.url, r.headers, label, sourceChoice = loaded.toSavedSource(imdbId), imdbId = imdbId)
                        return@launch
                    }
                }
                val res = Playback.resumeWithSavedSource(ctx, entry, positionMs = pos)
                if (res is Playback.ResumeResult.Failed) {
                    movieRecovery = res to pos
                }
            }
            return
        }
        if (restartWithoutSource) Playback.movie(ctx, m, ext, pos)
        else playWithSources(sources, playScope) { Playback.movie(ctx, m, ext, pos) }
    }
    movieRecovery?.let { (fail, pos) ->
        ResumeSourceRecoveryDialog(
            title = fail.entry.title,
            reason = fail.reason,
            onTryAgain = {
                playScope.launch {
                    val res = Playback.resumeWithSavedSource(ctx, fail.entry, positionMs = pos)
                    if (res is Playback.ResumeResult.Failed) movieRecovery = res to pos
                }
            },
            onChooseAnother = { sources.open = true },
            onPlayIptv = { Playback.movie(ctx, m, ext, pos) },
            onDismiss = { movieRecovery = null },
        )
    }
    // Download: the provider's copy, or one picked in the same sheet (then queued instead of played).
    var askDownloadFrom by remember { mutableStateOf(false) }
    var pickingForDownload by remember { mutableStateOf(false) }
    fun queueMovie(saved: dev.relay.tv.data.SavedSource?, label: String?) {
        if (!canQueue()) return
        val d = movieDownload(m, ext)
        startDownload(listOf(if (saved == null) d else d.copy(source = saved, sourceLabel = label, ext = dev.relay.tv.data.DownloadNames.extensionOf(saved.fileName, "mkv"))))
    }
    fun askToDownload() {
        if (!canQueue()) return
        if (sourcesOffered() && sourcesEnabled()) askDownloadFrom = true else queueMovie(null, null)
    }
    if (askDownloadFrom) {
        DownloadFromDialog(
            season = false,
            onProvider = { queueMovie(null, null) },
            onChoose = { pickingForDownload = true; sources.open = true },
            onDismiss = { askDownloadFrom = false },
        )
    }
    SourcesSheet(
        sources, season = null, episode = null,
        playIptv = { if (pickingForDownload) { pickingForDownload = false; queueMovie(null, null) } else Playback.movie(ctx, m, ext, resumeAt) },
        playResolved = { url, headers, label -> Playback.movieFromSource(ctx, m, ext, resumeAt, url, headers, label) },
        onClose = { pickingForDownload = false },
        onlyChosen = pickingForDownload,
        titleOverride = if (pickingForDownload) "Download from" else null,
        onSourcePicked = { chosen, url, headers, label ->
            val imdbId = sources.imdbId
            if (pickingForDownload) {
                pickingForDownload = false
                sources.open = false
                queueMovie(chosen.toSavedSource(imdbId).takeIf { it.kind != "iptv" }, label)
            } else {
                Playback.movieFromSource(ctx, m, ext, resumeAt, url, headers, label, sourceChoice = chosen.toSavedSource(imdbId), imdbId = imdbId)
            }
        },
    )
    val playFocus = remember { FocusRequester() }
    InitialFocus(playFocus, onlyIfNoMemory = true)
    val trailerId = remember(info, tmdb) { Trailers.pick(info?.trailer, tmdb?.videos.orEmpty(), tmdb?.language) }
    val trailerAllowed = app.session.profile?.kids != true

    val tp = remember(m.name) { TitleParts.parse(m.name) }
    val cert = tmdb?.certification ?: app.catalog.movieMeta(m.id)?.cert
    val isDub = app.catalog.isDubbedMovie(m)
    val meta = listOfNotNull(
        tmdb?.year ?: info?.year ?: m.year,
        if (isDub) "Hindi dubbed" else null,
        tp.tag, tp.region,
        info?.durationSecs?.takeIf { it > 0 }?.let { fmtDuration(it * 1000L) },
        tmdb?.genres?.takeIf { it.isNotEmpty() }?.take(3)?.joinToString(", ") ?: info?.genre,
    )
    val shownScore = if (store.settings.ratingsKey.isNotBlank()) score else null
    val hasRatings = ratingsToShow(shownScore, tmdb?.rating).isNotEmpty()

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Phones in landscape are short; phones in portrait are narrow: adapt padding and wrap buttons.
        val portrait = maxWidth < 520.dp
        val narrow = maxWidth < 400.dp
        val compact = maxHeight < 480.dp
        val side = when {
            portrait -> 16.dp
            compact -> 28.dp
            else -> 64.dp
        }
        val topPad = when {
            portrait -> 0.dp
            compact -> 20.dp
            else -> maxHeight * 0.22f
        }
        val headerHeight = maxHeight * 0.40f
        if (!portrait) {
            FullBackdrop(tmdb?.backdrop ?: info?.backdrop ?: m.poster, wide = tmdb?.backdrop != null || info?.backdrop != null)
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = topPad, bottom = 32.dp),
        ) {
            if (portrait) {
                item(key = "md:poster", contentType = "poster-header") {
                    PortraitPosterHeader(m.poster, tmdb?.backdrop ?: info?.backdrop, headerHeight)
                }
            }
            item(key = "md:info", contentType = "info") {
                Column(Modifier.padding(horizontal = side).widthIn(max = 760.dp)) {
                    TitleOrLogo(m.name, tmdb?.logo, compact || portrait)
                    Spacer(Modifier.height(10.dp))
                    MetaLine(meta, cert)
                    if (hasRatings) {
                        Spacer(Modifier.height(10.dp))
                        RatingsRow(shownScore, tmdb?.rating, badges = portrait)
                    }
                    Spacer(Modifier.height(if (compact || portrait) 14.dp else 20.dp))
                    if (portrait) {
                        val showSources = sourcesOffered()
                        if (showSources && narrow) {
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                PillButton(
                                    if (resumable && entry != null) "Resume ${fmtDuration(entry.position)}" else "Play",
                                    { playMovie(resumeAt) },
                                    modifier = Modifier.fillMaxWidth(),
                                    icon = Icons.Filled.PlayArrow, focusRequester = playFocus, primary = true, key = "md:play", fill = true,
                                )
                                SourcesButton(sources, "md:sources", modifier = Modifier.fillMaxWidth(), compact = true, fill = true)
                            }
                        } else {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                PillButton(
                                    if (resumable && entry != null) "Resume ${fmtDuration(entry.position)}" else "Play",
                                    { playMovie(resumeAt) },
                                    modifier = Modifier.weight(1f),
                                    icon = Icons.Filled.PlayArrow, focusRequester = playFocus, primary = true, key = "md:play", fill = true,
                                )
                                if (showSources) SourcesButton(sources, "md:sources", compact = true)
                                if (resumable && !showSources) {
                                    PillButton("Restart", { playMovie(0L, restartWithoutSource = true) }, icon = Icons.Filled.Refresh, key = "md:restart", compact = true)
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        val trailerGo: (String) -> Unit = { url ->
                            if (!TrailerLauncher.open(ctx, url, displayTitle(m.name))) trailerFallback = url
                        }
                        val compactActions = buildList {
                            if (resumable && showSources) {
                                add(CompactAction("Restart", Icons.Filled.Refresh, key = "md:restart") { playMovie(0L, restartWithoutSource = true) })
                            }
                            if (trailerAllowed) {
                                if (trailerId != null) {
                                    add(CompactAction("Trailer", Icons.Filled.PlayArrow, key = "md:trailer") { trailerGo(Trailers.watchUrl(trailerId)) })
                                } else if (detailsDone && Trailers.SEARCH_ENABLED) {
                                    val searchUrl = Trailers.searchUrl(Tmdb.cleanTitle(m.name), info?.year ?: m.year)
                                    add(CompactAction("Trailer", Icons.Filled.Search, key = "md:trailer") { trailerGo(searchUrl) })
                                }
                            }
                            add(CompactAction(if (fav) "Listed" else "My list", if (fav) Icons.Filled.Check else Icons.Filled.Add, active = fav, key = "md:fav") {
                                store.toggleFav(pid, FavItem("movie", m.id, m.name, m.poster))
                            })
                            if (playOnTv) {
                                add(CompactAction("On TV", RelayIcons.Tv, key = "md:tv") { playOnTvOpen = true })
                            }
                            add(CompactAction(if (mWatched) "Mark unwatched" else "Mark watched", Icons.Filled.Check, active = mWatched, key = "md:watched") {
                                dev.relay.tv.data.MarkActions.setWatched(pid, mKey, !mWatched, false, mTmdb, entry = dev.relay.tv.data.MarkActions.movieEntry(m, ext))
                            })
                            add(CompactAction(if (mThumb == 0) "Rate" else dev.relay.tv.data.Marks.label(mThumb), RelayIcons.ThumbUp, active = mThumb != 0, key = "md:thumb") {
                                thumbOpen = true
                            })
                            if (canDownload) {
                                DownloadCenter.tick.intValue
                                val currentDl = DownloadCenter.get(mKey)
                                if (currentDl?.state == Download.RUNNING) DownloadCenter.progress.intValue
                                val dl = DownloadCenter.get(mKey)
                                add(CompactAction(compactDownloadLabel(dl), RelayIcons.Download, active = dl?.done == true, key = "md:download") {
                                    if (dl == null) {
                                        askToDownload()
                                    } else {
                                        downloadActions = dl
                                    }
                                })
                            }
                        }
                        CompactActionBar(compactActions)
                    } else {
                        @OptIn(ExperimentalLayoutApi::class)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            PillButton(
                                if (resumable && entry != null) "Resume  ${fmtDuration(entry.position)}" else "Play",
                                { playMovie(resumeAt) },
                                icon = Icons.Filled.PlayArrow, focusRequester = playFocus, primary = true, key = "md:play",
                            )
                            if (sourcesOffered()) SourcesButton(sources, "md:sources")
                            if (resumable) {
                                PillButton("Start over", { playMovie(0L, restartWithoutSource = true) }, icon = Icons.Filled.Refresh, key = "md:restart")
                            }
                            // Last in the row, so it appearing later moves nothing that is already there.
                            TrailerButton(
                                ctx, trailerAllowed, trailerId, detailsDone, m.name, info?.year ?: m.year,
                                "md:trailer", { trailerFallback = it },
                            )
                            PillButton(
                                if (fav) "In my list" else "My list",
                                { store.toggleFav(pid, FavItem("movie", m.id, m.name, m.poster)) },
                                icon = if (fav) Icons.Filled.Check else Icons.Filled.Add, key = "md:fav",
                            )
                            if (playOnTv) {
                                PillButton("Play on TV", { playOnTvOpen = true }, icon = RelayIcons.Tv, key = "md:tv")
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        @OptIn(ExperimentalLayoutApi::class)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            PillButton(
                                if (mWatched) "Mark unwatched" else "Mark watched",
                                { dev.relay.tv.data.MarkActions.setWatched(pid, mKey, !mWatched, false, mTmdb, entry = dev.relay.tv.data.MarkActions.movieEntry(m, ext)) },
                                icon = Icons.Filled.Check, key = "md:watched",
                            )
                            PillButton(
                                if (mThumb == 0) "Rate" else dev.relay.tv.data.Marks.label(mThumb),
                                { thumbOpen = true }, icon = RelayIcons.ThumbUp, key = "md:thumb",
                            )
                            if (canDownload) {
                                DownloadPill(
                                    mKey, "md:download", { askToDownload() }, { downloadActions = it },
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(if (compact) 14.dp else 20.dp))
                    val plot = dev.relay.tv.data.PlotText.clean(tmdb?.overview ?: info?.plot)
                    if (failed) {
                        // Play still works from the list's information; only the extra details are missing.
                        LoadFailed("Couldn't load details.", key = "md:retry") { attempt++ }
                    } else if (info == null) {
                        CircularProgressIndicator(Modifier.size(22.dp), color = Palette.accent, strokeWidth = 2.dp)
                    } else if (plot != null) {
                        PlotBlock(
                            plot, m.name, maxLines = if (compact) 3 else 4,
                            fontSize = if (compact) Type.body else Type.subtitle, lineHeight = if (compact) 22.sp else 25.sp, key = "md:plot",
                        )
                    }
                    info?.director?.let { Text("Director: $it", color = Palette.dim, fontSize = Type.small, modifier = Modifier.padding(top = 12.dp)) }
                }
            }
            item(key = "md:cast", contentType = "rail") {
                Spacer(Modifier.height(20.dp))
                CastRow(tmdb?.people.orEmpty(), info?.cast, "md", sidePadding = side)
            }
            item(key = "md:more", contentType = "rail") {
                MoreLikeThis(app.suggestions.ref(false, m.id), "md", sidePadding = side)
            }
        }
    }
    trailerFallback?.let { TrailerQrDialog(it) { trailerFallback = null } }
}

@Composable
fun SeriesDetailScreen(s: Series) {
    val app = RelayApp.instance
    val store = app.store
    val nav = LocalNav.current
    val ctx = LocalContext.current
    store.version.intValue
    store.historyVersion.intValue
    val pid = app.session.profileId
    val access = app.catalog.restrictions(app.session.restrict(store.settings))
    if (!access.allowsTitle(true, s.id)) {
        LaunchedEffect(Unit) {
            val why = access.whyNot(true, s.id) ?: "not allowed"
            dev.relay.tv.data.AppLog.i("Kids", "Refused s:${s.id} \"${s.name}\": $why")
            android.widget.Toast.makeText(ctx, "Not available on this profile ($why)", android.widget.Toast.LENGTH_LONG).show()
            nav.pop(app.ui.focus)
        }
        return
    }

    var info by remember { mutableStateOf<SeriesInfo?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var tmdb by remember { mutableStateOf<Tmdb.Info?>(null) }
    var score by remember { mutableStateOf(app.ratings.saved("s:${s.id}")) }
    var season by androidx.compose.runtime.saveable.rememberSaveable(s.id, pid) { mutableStateOf<Int?>(null) }
    var detailsDone by remember { mutableStateOf(false) }
    var thumbFor by remember { mutableStateOf<Pair<String, String>?>(null) } // item key to the title shown in the dialog
    var episodeMenu by remember { mutableStateOf<Episode?>(null) }
    var seasonPicker by remember { mutableStateOf(false) }
    var downloadActions by remember { mutableStateOf<Download?>(null) }
    var trailerFallback by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(s.id, attempt) {
        failed = false
        detailsDone = false
        val generation = app.suggestions.providerGeneration()
        info = try {
            val result = app.api.seriesInfo(s.id)
            if (generation != app.suggestions.providerGeneration()) return@LaunchedEffect
            app.suggestions.rememberEpisodes(generation, s.id, result.seasons.values.flatten())
            result
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            null
        }
        failed = info == null
        val key = store.settings.tmdbKey
        if (key.isNotBlank()) tmdb = app.tmdb.lookup(key, true, info?.tmdbId ?: s.tmdbId, s.name, info?.year ?: s.year)
        tmdb?.let {
            app.catalog.learnTitleMeta(
                key = "s:${s.id}",
                isoCode = it.language,
                region = it.country,
                cert = it.certification,
                genres = it.genres,
                categoryName = app.catalog.seriesCatName(s.categoryId),
            )
        }
        detailsDone = true
        val rk = store.settings.ratingsKey
        if (rk.isNotBlank()) {
            val validTmdb = Tmdb.validTmdbId(info?.tmdbId) ?: Tmdb.validTmdbId(s.tmdbId) ?: Tmdb.validTmdbId(tmdb?.id)
            score = app.ratings.lookup(rk, "s:${s.id}", true, validTmdb, s.name, info?.year ?: s.year)
        }
    }

    val seasons = info?.seasons.orEmpty()
    val seasonKeys = seasons.keys.sortedWith(compareBy { if (it <= 0) Int.MAX_VALUE else it })
    val all: List<Episode> = dev.relay.tv.data.UpNext.ordered(seasons.values.flatten())
    val history = store.history(pid)

    // Next up: the most recent episode in progress, or the one after the last finished episode.
    val last = history.firstOrNull { it.seriesId == s.id && it.kind == "episode" }
    val lastIdx = last?.let { l -> all.indexOfFirst { "ep:${it.id}" == l.key } } ?: -1
    val nextIdx = when {
        lastIdx < 0 -> 0
        last?.finished == true -> (lastIdx + 1).coerceAtMost(all.lastIndex)
        else -> lastIdx
    }
    val nextEp = all.getOrNull(nextIdx)
    val nextResume = if (lastIdx == nextIdx && last?.inProgress == true) (last?.position ?: 0L) else 0L
    val playScope = rememberCoroutineScope()
    var episodeSourceId by remember(s.id, pid) { mutableStateOf<String?>(null) }
    // Download from a chosen source: the episodes being downloaded (the sheet picks for the first), and the callback.
    var downloadPick by remember(s.id, pid) { mutableStateOf<List<Episode>?>(null) }
    var onEpisodesPicked: ((List<Episode>, dev.relay.tv.data.SavedSource?, String?) -> Unit)? = null
    val chosenEpisode = all.firstOrNull { it.id == episodeSourceId }
    val chosenSources = rememberSources(chosenEpisode?.id, chosenEpisode?.durationSecs, initiallyOpen = true) {
        val ep = chosenEpisode ?: return@rememberSources null
        dev.relay.tv.data.SourcesLookup.Query(
            tv = true, title = s.name, year = info?.year ?: s.year,
            imdbId = app.tmdb.imdbId(store.settings.tmdbKey, true, tmdb),
            season = ep.season, episode = ep.number,
            iptv = iptvSource("e:${ep.id}", ep.id, "${s.name} ${ep.title}"),
            altTitles = app.tmdb.titles(store.settings.tmdbKey, true, tmdb),
        )
    }
    chosenEpisode?.let { ep ->
        val index = all.indexOf(ep)
        val at = history.firstOrNull { it.key == "ep:${ep.id}" && it.inProgress }?.position ?: 0L
        SourcesSheet(chosenSources, ep.season, ep.number,
            playIptv = {
                val pending = downloadPick
                if (pending != null) {
                    downloadPick = null
                    episodeSourceId = null
                    onEpisodesPicked?.invoke(pending, null, null)
                } else {
                    Playback.episodes(ctx, s, all, index, at)
                }
            },
            playResolved = { url, headers, label -> Playback.episodesFromSource(ctx, s, all, index, at, url, headers, label) },
            onClose = { episodeSourceId = null; downloadPick = null }, onlyChosen = true,
            titleOverride = if (downloadPick != null) "Download from" else null,
            onSourcePicked = { chosen, url, headers, label ->
                val imdbId = chosenSources.imdbId
                val saved = chosen.toSavedSource(imdbId)
                val pending = downloadPick
                if (pending != null) {
                    downloadPick = null
                    chosenSources.open = false
                    episodeSourceId = null
                    onEpisodesPicked?.invoke(pending, saved.takeIf { it.kind != "iptv" }, label)
                    return@SourcesSheet
                }
                Playback.episodesFromSource(
                    ctx, s, all, index, at, url, headers, label,
                    sourceChoice = saved, bingeMatch = saved.takeIf { !it.bingeGroup.isNullOrBlank() }, imdbId = imdbId,
                )
            },
        )
    }
    val sources = rememberSources(if (detailsDone && nextEp != null) "e:${nextEp.id}" else null, nextEp?.durationSecs) {
        val ep = nextEp ?: return@rememberSources null
        SourcesLookup.Query(
            tv = true, title = s.name, year = info?.year ?: s.year,
            imdbId = app.tmdb.imdbId(store.settings.tmdbKey, true, tmdb),
            season = ep.season, episode = ep.number,
            iptv = iptvSource("e:${ep.id}", ep.id, "${s.name} ${ep.title} " + app.catalog.seriesCatName(s.categoryId)),
            altTitles = app.tmdb.titles(store.settings.tmdbKey, true, tmdb),
        )
    }
    if (nextEp != null) {
        SourcesSheet(
            sources, season = nextEp.season, episode = nextEp.number,
            playIptv = { Playback.episodes(ctx, s, all, nextIdx, nextResume) },
            playResolved = { url, headers, label -> Playback.episodesFromSource(ctx, s, all, nextIdx, nextResume, url, headers, label) },
            onSourcePicked = { chosen, url, headers, label ->
                val imdbId = sources.imdbId
                val saved = chosen.toSavedSource(imdbId)
                Playback.episodesFromSource(
                    ctx, s, all, nextIdx, nextResume, url, headers, label,
                    sourceChoice = saved, bingeMatch = saved.takeIf { !it.bingeGroup.isNullOrBlank() }, imdbId = imdbId,
                )
            },
        )
    }
    var seriesRecovery by remember(s.id, pid) { mutableStateOf<Triple<Playback.ResumeResult.Failed, Long, Episode?>?>(null) }
    seriesRecovery?.let { (fail, pos, epForPicker) ->
        ResumeSourceRecoveryDialog(
            title = fail.entry.title,
            reason = fail.reason,
            onTryAgain = {
                playScope.launch {
                    val res = Playback.resumeWithSavedSource(ctx, fail.entry, positionMs = pos)
                    if (res is Playback.ResumeResult.Failed) seriesRecovery = Triple(res, pos, epForPicker)
                }
            },
            onChooseAnother = {
                if (epForPicker != null && epForPicker.id != nextEp?.id) episodeSourceId = epForPicker.id
                else sources.open = true
            },
            onPlayIptv = {
                val idx = epForPicker?.let { all.indexOf(it) }?.takeIf { it >= 0 } ?: nextIdx
                Playback.episodes(ctx, s, all, idx, pos)
            },
            onDismiss = { seriesRecovery = null },
        )
    }
    fun playNextEpisode(pos: Long, restartWithoutSource: Boolean = false) {
        if (last?.inProgress == true && last.source != null && last.source.kind != "iptv" && nextIdx == lastIdx) {
            playScope.launch {
                val res = Playback.resumeWithSavedSource(ctx, last, pos)
                if (res is Playback.ResumeResult.Failed) {
                    seriesRecovery = Triple(res, pos, nextEp)
                }
            }
            return
        }
        val prevSource = last?.source
        if (!restartWithoutSource && prevSource?.bingeGroup != null && prevSource.addonId != null && sourcesEnabled() && nextEp != null) {
            playScope.launch {
                val tmdbKey = store.settings.tmdbKey
                val imdbId = prevSource.imdbId ?: app.tmdb.imdbId(tmdbKey, true, tmdb)
                val query = SourcesLookup.Query(
                    tv = true, title = s.name, year = info?.year ?: s.year, imdbId = imdbId,
                    season = nextEp.season, episode = nextEp.number,
                    altTitles = app.tmdb.titles(tmdbKey, true, tmdb),
                )
                val resolved = app.sourcesLookup.resolveBingeNext(
                    prev = prevSource, query = query, torboxKey = store.settings.torboxKey,
                    addonUrls = store.settings.addonUrls, disabledAddonIds = store.settings.disabledAddonIds,
                )
                if (resolved != null) {
                    val (src, play) = resolved
                    val label = "${src.originName} · ${SourceParser.badge(src.traits)}"
                    Playback.episodesFromSource(
                        ctx, s, all, nextIdx, pos, play.url, play.headers, label,
                        sourceChoice = src.toSavedSource(imdbId), bingeMatch = prevSource.copy(imdbId = imdbId ?: src.resolvedImdbId),
                        imdbId = imdbId ?: src.resolvedImdbId,
                    )
                    return@launch
                }
                playWithSources(sources, playScope) { Playback.episodes(ctx, s, all, nextIdx, pos) }
            }
            return
        }
        if (restartWithoutSource) Playback.episodes(ctx, s, all, nextIdx, pos)
        else playWithSources(sources, playScope) { Playback.episodes(ctx, s, all, nextIdx, pos) }
    }
    LaunchedEffect(seasonKeys) {
        if (season == null && seasonKeys.isNotEmpty()) season = nextEp?.season ?: seasonKeys.first()
    }

    // Phones that sync can send an episode to a TV of the household: the button for the next one, or hold a card.
    val playOnTv = playOnTvAvailable()
    var sendEpisode by remember { mutableStateOf<Pair<Episode, Long>?>(null) }
    store.version.intValue
    val sTmdb = (Tmdb.validTmdbId(info?.tmdbId) ?: Tmdb.validTmdbId(s.tmdbId) ?: Tmdb.validTmdbId(tmdb?.id))?.toIntOrNull()
    val sKey = dev.relay.tv.data.Marks.seriesKey(s.id)
    val seasonNow = season ?: seasonKeys.firstOrNull()
    val seasonEps = seasonNow?.let { seasons[it] }.orEmpty()
    // Built once per change of marks or history: a long show (236 episodes) is not re-checked per redraw.
    store.historyVersion.intValue
    val watchedSet = remember(pid, store.version.intValue, store.historyVersion.intValue) { dev.relay.tv.data.MarkActions.watchedSet(pid) }
    val allWatched = all.isNotEmpty() && all.all { dev.relay.tv.data.Marks.episodeKey(it.id) in watchedSet }
    val seasonWatched = seasonEps.isNotEmpty() && seasonEps.all { dev.relay.tv.data.Marks.episodeKey(it.id) in watchedSet }
    val sThumb = store.mark(pid, sKey)?.thumb ?: 0
    val canDownload = app.session.profile?.kids == false
    val startDownload = rememberDownloadStarter(retryExisting = false)
    var choosing by remember(s.id, pid) { mutableStateOf(false) }
    var bulkMark by remember(s.id, pid) { mutableStateOf<Pair<Int?, Boolean>?>(null) }
    bulkMark?.let { (markSeason, watched) ->
        val cancelFocus = remember { FocusRequester() }
        val scopeLabel = markSeason?.let { "season $it" } ?: "the entire series"
        val status = if (watched) "watched" else "unwatched"
        TvDialog({ bulkMark = null }) {
            InitialFocus(cancelFocus)
            Text("Mark $scopeLabel as $status?", color = Palette.text, fontSize = Type.title)
            PillButton("Cancel", { bulkMark = null }, focusRequester = cancelFocus)
            PillButton("Mark $status", {
                if (app.session.profileId == pid) {
                    val episodes = if (markSeason == null) all else seasons[markSeason].orEmpty()
                    dev.relay.tv.data.MarkActions.setEpisodesWatched(pid, s, episodes, watched, sTmdb, markSeason)
                }
                bulkMark = null
            })
        }
    }

    val owner = remember(s.id, pid) { DownloadCenter.accountId() }
    fun canQueue() = owner != null && owner == DownloadCenter.accountId() &&
        pid == app.session.profileId && app.session.profile?.kids == false
    // Asked first on a grown-up profile with sources set up: the provider's copy, or a source picked for the first episode.
    var askDownloadFor by remember(s.id, pid) { mutableStateOf<List<Episode>?>(null) }
    fun queueEpisodes(episodes: List<Episode>, saved: dev.relay.tv.data.SavedSource?, label: String?) {
        if (!canQueue() || episodes.isEmpty()) return
        val ext = dev.relay.tv.data.DownloadNames.extensionOf(saved?.fileName, "mkv")
        startDownload(episodes.mapIndexed { i, e ->
            val d = episodeDownload(s, e)
            when {
                saved == null -> d
                i == 0 -> d.copy(source = saved, sourceLabel = label, ext = ext)
                // The rest of the season: the copy from the same add-on and release, found when its turn comes.
                else -> d.copy(match = saved, sourceLabel = label?.let { "$it (matched)" }, ext = ext)
            }
        })
    }
    onEpisodesPicked = { episodes, saved, label -> queueEpisodes(episodes, saved, label) }
    fun askToDownload(episodes: List<Episode>) {
        if (!canQueue() || episodes.isEmpty()) return
        if (sourcesOffered() && sourcesEnabled()) askDownloadFor = episodes else queueEpisodes(episodes, null, null)
    }
    askDownloadFor?.let { episodes ->
        DownloadFromDialog(
            season = episodes.size > 1,
            onProvider = { queueEpisodes(episodes, null, null) },
            onChoose = { downloadPick = episodes; episodeSourceId = episodes.first().id },
            onDismiss = { askDownloadFor = null },
        )
    }
    fun downloadEpisode(e: Episode) {
        if (!canQueue()) return
        val existing = DownloadCenter.get("ep:${e.id}")
        if (existing == null) askToDownload(listOf(e)) else downloadActions = existing
    }
    if (choosing && canDownload && seasonNow != null) {
        SeriesDownloadDialog(seasons, seasonNow, onDismiss = { choosing = false }, onEpisode = {
            choosing = false
            downloadEpisode(it)
        }, onSeason = { episodes ->
            choosing = false
            askToDownload(episodes)
        }, onView = {
            choosing = false
            nav.pop(app.ui.focus)
            Dest.DOWNLOADS.open(app.ui)
        })
    }
    downloadActions?.let { DownloadActions(it) { downloadActions = null } }
    thumbFor?.let { (k, label) ->
        val ep = all.firstOrNull { dev.relay.tv.data.Marks.episodeKey(it.id) == k }
        ThumbDialog(
            label, store.mark(pid, k)?.thumb ?: 0,
            { v -> dev.relay.tv.data.MarkActions.setThumb(pid, k, v, true, sTmdb, ep?.season, ep?.number) },
            { thumbFor = null },
        )
    }
    episodeMenu?.let { e ->
        val ek = dev.relay.tv.data.Marks.episodeKey(e.id)
        val eWatched = ek in watchedSet
        val h = history.firstOrNull { it.key == ek }
        EpisodeMenuDialog(
            "S${e.season} E${e.number}  ${e.title}", eWatched, store.mark(pid, ek)?.thumb ?: 0,
            onWatched = {
                dev.relay.tv.data.MarkActions.setWatched(
                    pid, ek, !eWatched, true, sTmdb, e.season, e.number, dev.relay.tv.data.MarkActions.episodeEntry(s, e),
                )
            },
            onSources = if (sourcesOffered() && detailsDone) ({ episodeSourceId = e.id }) else null,
            onRate = { thumbFor = ek to "${displayTitle(s.name)} S${e.season} E${e.number}" },
            onPlayOnTv = if (playOnTv) ({ sendEpisode = e to (if (h?.inProgress == true) h.position else 0L) }) else null,
            onDownload = if (canDownload) ({ downloadEpisode(e) }) else null,
            onDismiss = { episodeMenu = null },
        )
    }
    val sentToTv = rememberPlayOnTvToast()
    sendEpisode?.let { (ep, at) ->
        PlayOnTvDialog(
            command = {
                dev.relay.tv.sync.PlayOnTvClient.episodeCommand(
                    ep.id, s.id, ep.ext, "${s.name} S${ep.season} E${ep.number}", at, store.deviceId,
                )
            },
            onSent = { sendEpisode = null; sentToTv(it) },
            onDismiss = { sendEpisode = null },
        )
    }

    val fav = store.isFav(pid, "series", s.id)
    val playFocus = remember { FocusRequester() }
    InitialFocus(playFocus, nextEp != null || info != null, onlyIfNoMemory = true)
    val trailerId = remember(info, tmdb) { Trailers.pick(info?.trailer, tmdb?.videos.orEmpty(), tmdb?.language) }
    val trailerAllowed = app.session.profile?.kids != true

    val tp = remember(s.name) { TitleParts.parse(s.name) }
    val cert = tmdb?.certification ?: app.catalog.seriesMeta(s.id)?.cert
    val isDub = app.catalog.isDubbedSeries(s)
    val meta = listOfNotNull(
        tmdb?.year ?: info?.year ?: s.year,
        if (isDub) "Hindi dubbed" else null,
        tp.tag, tp.region,
        if (seasonKeys.isNotEmpty()) "${seasonKeys.size} season${if (seasonKeys.size == 1) "" else "s"}" else null,
        tmdb?.genres?.takeIf { it.isNotEmpty() }?.take(3)?.joinToString(", ") ?: info?.genre,
    )
    val shownScore = if (store.settings.ratingsKey.isNotBlank()) score else null
    val hasRatings = ratingsToShow(shownScore, tmdb?.rating).isNotEmpty()

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val portrait = maxWidth < 520.dp
        val narrow = maxWidth < 400.dp
        val compact = maxHeight < 480.dp
        val side = when {
            portrait -> 16.dp
            compact -> 28.dp
            else -> 64.dp
        }
        val topPad = when {
            portrait -> 0.dp
            compact -> 20.dp
            else -> maxHeight * 0.18f
        }
        val headerHeight = maxHeight * 0.40f
        if (!portrait) {
            FullBackdrop(tmdb?.backdrop ?: info?.backdrop ?: s.cover, wide = tmdb?.backdrop != null || info?.backdrop != null)
        }
        LazyColumn(
            Modifier.fillMaxSize().testTag("series-details"),
            contentPadding = PaddingValues(top = topPad, bottom = 32.dp),
        ) {
            if (portrait) {
                item(key = "sd:poster", contentType = "poster-header") {
                    PortraitPosterHeader(s.cover, tmdb?.backdrop ?: info?.backdrop, headerHeight)
                }
            }
            item(key = "sd:info", contentType = "info") {
                Column(Modifier.padding(horizontal = side).widthIn(max = 760.dp)) {
                    TitleOrLogo(s.name, tmdb?.logo, compact || portrait)
                    Spacer(Modifier.height(10.dp))
                    MetaLine(meta, cert)
                    if (hasRatings) {
                        Spacer(Modifier.height(10.dp))
                        RatingsRow(shownScore, tmdb?.rating, badges = portrait)
                    }
                    Spacer(Modifier.height(if (compact || portrait) 12.dp else 18.dp))
                    if (portrait) {
                        val showSources = sourcesOffered()
                        if (nextEp != null) {
                            val label = if (lastIdx >= 0) (if (nextResume > 0) "Resume S${nextEp.season} E${nextEp.number}" else "Continue S${nextEp.season} E${nextEp.number}")
                            else "Play S${nextEp.season} E${nextEp.number}"
                            if (showSources && narrow) {
                                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    PillButton(
                                        label, { playNextEpisode(nextResume) },
                                        modifier = Modifier.fillMaxWidth(),
                                        icon = Icons.Filled.PlayArrow, focusRequester = playFocus, primary = true, key = "sd:play", fill = true,
                                    )
                                    SourcesButton(sources, "sd:sources", modifier = Modifier.fillMaxWidth(), compact = true, fill = true)
                                }
                            } else {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    PillButton(
                                        label, { playNextEpisode(nextResume) },
                                        modifier = Modifier.weight(1f),
                                        icon = Icons.Filled.PlayArrow, focusRequester = playFocus, primary = true, key = "sd:play", fill = true,
                                    )
                                    if (showSources) SourcesButton(sources, "sd:sources", compact = true)
                                    if (nextResume > 0 && !showSources) {
                                        PillButton("Restart", { playNextEpisode(0L, restartWithoutSource = true) }, icon = Icons.Filled.Refresh, key = "sd:restart", compact = true)
                                    }
                                }
                            }
                        } else if (info == null && !failed) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(28.dp), color = Palette.accent, strokeWidth = 2.dp)
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        val trailerGo: (String) -> Unit = { url ->
                            if (!TrailerLauncher.open(ctx, url, displayTitle(s.name))) trailerFallback = url
                        }
                        val compactActions = buildList {
                            if (nextEp != null && nextResume > 0 && showSources) {
                                add(CompactAction("Restart", Icons.Filled.Refresh, key = "sd:restart") { playNextEpisode(0L, restartWithoutSource = true) })
                            }
                            if (trailerAllowed) {
                                if (trailerId != null) {
                                    add(CompactAction("Trailer", Icons.Filled.PlayArrow, key = "sd:trailer") { trailerGo(Trailers.watchUrl(trailerId)) })
                                } else if (detailsDone && Trailers.SEARCH_ENABLED) {
                                    val searchUrl = Trailers.searchUrl(Tmdb.cleanTitle(s.name), info?.year ?: s.year)
                                    add(CompactAction("Trailer", Icons.Filled.Search, key = "sd:trailer") { trailerGo(searchUrl) })
                                }
                            }
                            add(CompactAction(if (fav) "Listed" else "My list", if (fav) Icons.Filled.Check else Icons.Filled.Add, active = fav, key = "sd:fav") {
                                store.toggleFav(pid, FavItem("series", s.id, s.name, s.cover))
                            })
                            if (nextEp != null && playOnTv) {
                                add(CompactAction("On TV", RelayIcons.Tv, key = "sd:tv") { sendEpisode = nextEp to nextResume })
                            }
                            add(CompactAction(if (allWatched) "Mark series unwatched" else "Mark series watched", Icons.Filled.Check, active = allWatched, key = "sd:watched") {
                                bulkMark = null to !allWatched
                            })
                            if (seasonKeys.size > 1 && seasonNow != null) {
                                add(CompactAction(if (seasonWatched) "Mark season $seasonNow unwatched" else "Mark season $seasonNow watched", Icons.Filled.Check, active = seasonWatched, key = "sd:watched:season") {
                                    bulkMark = seasonNow to !seasonWatched
                                })
                            }
                            add(CompactAction(if (sThumb == 0) "Rate" else dev.relay.tv.data.Marks.label(sThumb), RelayIcons.ThumbUp, active = sThumb != 0, key = "sd:thumb") {
                                thumbFor = sKey to displayTitle(s.name)
                            })
                            if (canDownload && all.isNotEmpty()) {
                                add(CompactAction("Download…", RelayIcons.Download, key = "sd:download") { choosing = true })
                            }
                        }
                        CompactActionBar(compactActions)
                    } else {
                        @OptIn(ExperimentalLayoutApi::class)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (nextEp != null) {
                                val label = if (lastIdx >= 0) (if (nextResume > 0) "Resume S${nextEp.season} E${nextEp.number}" else "Continue S${nextEp.season} E${nextEp.number}")
                                else "Play S${nextEp.season} E${nextEp.number}"
                                PillButton(
                                    label, { playNextEpisode(nextResume) },
                                    icon = Icons.Filled.PlayArrow, focusRequester = playFocus, primary = true, key = "sd:play",
                                )
                                if (sourcesOffered()) SourcesButton(sources, "sd:sources")
                                if (nextResume > 0) {
                                    PillButton("Start over", { playNextEpisode(0L, restartWithoutSource = true) }, icon = Icons.Filled.Refresh, key = "sd:restart")
                                }
                            } else if (info == null && !failed) {
                                CircularProgressIndicator(Modifier.size(28.dp), color = Palette.accent, strokeWidth = 2.dp)
                            }
                            TrailerButton(
                                ctx, trailerAllowed, trailerId, detailsDone, s.name, info?.year ?: s.year,
                                "sd:trailer", { trailerFallback = it },
                            )
                            PillButton(
                                if (fav) "In my list" else "My list",
                                { store.toggleFav(pid, FavItem("series", s.id, s.name, s.cover)) },
                                icon = if (fav) Icons.Filled.Check else Icons.Filled.Add, key = "sd:fav",
                                focusRequester = if (nextEp == null) playFocus else null,
                            )
                            if (nextEp != null && playOnTv) {
                                PillButton("Play on TV", { sendEpisode = nextEp to nextResume }, icon = RelayIcons.Tv, key = "sd:tv")
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        @OptIn(ExperimentalLayoutApi::class)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            PillButton(
                                if (allWatched) "Mark series unwatched" else "Mark series watched",
                                { bulkMark = null to !allWatched },
                                icon = Icons.Filled.Check, key = "sd:watched",
                            )
                            if (seasonKeys.size > 1 && seasonNow != null) {
                                PillButton(
                                    if (seasonWatched) "Mark season $seasonNow unwatched" else "Mark season $seasonNow watched",
                                    { bulkMark = seasonNow to !seasonWatched },
                                    icon = Icons.Filled.Check, key = "sd:watched:season",
                                )
                            }
                            PillButton(
                                if (sThumb == 0) "Rate" else dev.relay.tv.data.Marks.label(sThumb),
                                { thumbFor = sKey to displayTitle(s.name) }, icon = RelayIcons.ThumbUp, key = "sd:thumb",
                            )
                            if (canDownload && all.isNotEmpty()) {
                                PillButton("Download…", { choosing = true }, icon = RelayIcons.Download, key = "sd:download")
                            }
                        }
                    }
                    if (failed) {
                        Spacer(Modifier.height(10.dp))
                        LoadFailed("Couldn't load episodes.", key = "sd:retry") { attempt++ }
                    }
                    Spacer(Modifier.height(if (compact) 12.dp else 16.dp))
                    val plot = dev.relay.tv.data.PlotText.clean(tmdb?.overview ?: info?.plot)
                    if (plot != null) {
                        PlotBlock(
                            plot, s.name, maxLines = if (compact) 3 else 4,
                            fontSize = if (compact) Type.small else Type.bodyLarge, lineHeight = if (compact) 20.sp else 23.sp, key = "sd:plot",
                        )
                    }
                }
            }
            item(key = "sd:episodes", contentType = "episodes") {
                Spacer(Modifier.height(if (compact) 16.dp else 22.dp))
                if (seasonKeys.size > 1) {
                    Box(Modifier.padding(horizontal = side)) {
                        PillButton("Season ${seasonNow ?: seasonKeys.first()} ▾", { seasonPicker = true }, key = "sd:choose-season")
                    }
                    Spacer(Modifier.height(12.dp))
                }
                val eps = (season ?: seasonKeys.firstOrNull())?.let { seasons[it] }.orEmpty()
                val episodeCardOnly = rememberIsTv()
                if (episodeCardOnly && eps.isNotEmpty()) {
                    Text("Hold OK on an episode for sources, watched and download", Modifier.padding(horizontal = side), color = Palette.dim, fontSize = Type.caption)
                }
                LazyRow(
                    modifier = Modifier.testTag("episode-row"),
                    contentPadding = PaddingValues(horizontal = side, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    items(eps, key = { it.id }) { e ->
                        val h = history.firstOrNull { it.key == "ep:${e.id}" }
                        val idx = all.indexOf(e)
                        Column(Modifier.width(if (compact) 210.dp else 250.dp)) {
                            PosterCard(
                                title = "S${e.season} E${e.number} · ${e.title}",
                                image = e.image ?: s.cover,
                                onClick = {
                                    if (h?.inProgress == true && h.source != null && h.source.kind != "iptv") {
                                        playScope.launch {
                                            val res = Playback.resumeWithSavedSource(ctx, h, h.position)
                                            if (res is Playback.ResumeResult.Failed) {
                                                seriesRecovery = Triple(res, h.position, e)
                                            }
                                        }
                                    } else {
                                        Playback.episodes(ctx, s, all, idx, if (h?.inProgress == true) (h?.position ?: 0L) else 0L)
                                    }
                                },
                                onLongClick = { episodeMenu = e },
                                key = "ep:${e.id}",
                                parseTitle = false,
                                width = if (compact) 210.dp else 250.dp,
                                aspect = 16f / 9f,
                                subtitle = when {
                                    dev.relay.tv.data.Marks.episodeKey(e.id) in watchedSet -> "Watched"
                                    h?.inProgress == true -> "${fmtDuration((h?.duration ?: 0L) - (h?.position ?: 0L))} left"
                                    e.durationSecs != null && e.durationSecs > 0 -> fmtDuration(e.durationSecs * 1000L)
                                    else -> null
                                },
                                progress = h?.takeIf { it.duration > 0 }?.let { it.position.toFloat() / it.duration },
                                showCaption = true,
                            )
                            // TV: the card is the only stop (hold OK or press Menu for Sources, Watched and
                            // Download), so Down from an episode reaches the cast in one press.
                            if (!episodeCardOnly) {
                                if (sourcesOffered() && detailsDone) {
                                    PillButton("Sources", { episodeSourceId = e.id },
                                        modifier = Modifier.testTag("episode-sources:${e.number}"),
                                        key = "ep:sources:${e.id}", compact = true)
                                }
                                PillButton("Episode options", { episodeMenu = e }, key = "ep:options:${e.id}", compact = true)
                            }
                        }
                    }
                }
            }
            item(key = "sd:cast", contentType = "rail") {
                Spacer(Modifier.height(16.dp))
                CastRow(tmdb?.people.orEmpty(), info?.cast, "sd", sidePadding = side)
            }
            item(key = "sd:more", contentType = "rail") {
                MoreLikeThis(app.suggestions.ref(true, s.id), "sd", sidePadding = side)
            }
        }
    }
    if (seasonPicker) {
        TvDialog({ seasonPicker = false }, scrollContent = false) {
            val seasonList = androidx.compose.foundation.lazy.rememberLazyListState()
            FocusOnOpen(selected = "season:$seasonNow") {
                val index = seasonKeys.indexOf(seasonNow)
                if (index >= 0) seasonList.scrollToItem(index)
            }
            Text("Choose season", color = Palette.text, fontSize = Type.title)
            LazyColumn(Modifier.weight(1f, fill = false), state = seasonList) {
                items(seasonKeys, key = { it }) { key ->
                    ListRow("Season $key", { season = key; seasonPicker = false }, selected = seasonNow == key, key = "season:$key")
                }
            }
            PillButton("Cancel", { seasonPicker = false })
        }
    }
    trailerFallback?.let { TrailerQrDialog(it) { trailerFallback = null } }
}

/**
 * **Trailer** when one is known, otherwise a quieter **Find a trailer** once the details have
 * loaded. Hidden on kids profiles: YouTube is outside Relay's kids limits and parent PIN.
 * Both open the best installed YouTube app ([TrailerLauncher]); [showQr] is used only when there is none.
 */
@Composable
private fun TrailerButton(
    ctx: android.content.Context,
    allowed: Boolean,
    trailerId: String?,
    detailsDone: Boolean,
    name: String,
    year: String?,
    key: String,
    showQr: (String) -> Unit,
) {
    if (!allowed) return
    val go: (String) -> Unit = { url ->
        if (!TrailerLauncher.open(ctx, url, displayTitle(name))) showQr(url)
    }
    if (trailerId != null) {
        val url = Trailers.watchUrl(trailerId)
        PillButton("Trailer", { go(url) }, icon = Icons.Filled.PlayArrow, key = key)
    } else if (detailsDone && Trailers.SEARCH_ENABLED) {
        val url = remember(name, year) { Trailers.searchUrl(Tmdb.cleanTitle(name), year) }
        PillButton("Find a trailer", { go(url) }, icon = Icons.Filled.Search, key = key)
    }
}

/** Failure text with a Retry button, used instead of a spinner that never ends. */
@Composable
fun LoadFailed(text: String, key: String? = null, onRetry: () -> Unit) {
    Column {
        Text(text, color = Palette.danger, fontSize = Type.body)
        Spacer(Modifier.height(8.dp))
        PillButton("Retry", onRetry, icon = Icons.Filled.Refresh, key = key)
    }
}



/** Provider names often carry a language tag, year and region, e.g. "IN - Title (2026) (US)". */
fun displayTitle(raw: String): String = TitleParts.parse(raw).title

private class CompactAction(
    val label: String,
    val icon: ImageVector,
    val active: Boolean = false,
    val key: String,
    val onClick: () -> Unit,
)

@Composable
private fun CompactActionBar(actions: List<CompactAction>) {
    if (actions.isEmpty()) return
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        actions.forEach { a ->
            Focusable(
                a.onClick,
                Modifier.defaultMinSize(minWidth = 66.dp, minHeight = 56.dp),
                key = a.key,
                shape = RoundedCornerShape(10.dp),
                scaleOnFocus = 1.03f,
            ) { f ->
                Column(
                    Modifier
                        .background(if (f) Palette.surface2 else Palette.surface)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        a.icon,
                        contentDescription = a.label,
                        tint = if (a.active) Palette.accent else Palette.text,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        a.label,
                        color = if (a.active) Palette.accent else Palette.dim,
                        fontSize = Type.label,
                        fontWeight = if (a.active) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

private fun compactDownloadLabel(d: Download?): String = when {
    d == null -> "Download"
    d.done -> "Saved"
    d.state == Download.FAILED -> "Retry"
    d.state == Download.PAUSED -> "Paused"
    d.total > 0 -> "${(d.fraction * 100).toInt()}%"
    else -> "Saving"
}

/**
 * Portrait header taking ~40% of the viewport height: soft ambient backdrop fading into the page
 * background behind a crisp centered 2:3 poster, or a top-aligned backdrop crop when no poster exists.
 */
@Composable
private fun PortraitPosterHeader(posterUrl: String?, backdropUrl: String?, height: Dp) {
    val ctx = LocalContext.current
    val bgUrl = backdropUrl ?: posterUrl
    Box(Modifier.fillMaxWidth().height(height), contentAlignment = Alignment.Center) {
        if (!bgUrl.isNullOrBlank()) {
            val bgReq = remember(bgUrl) { ImageRequest.Builder(ctx).data(bgUrl).size(900, 600).crossfade(true).build() }
            AsyncImage(
                model = bgReq,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = if (posterUrl.isNullOrBlank()) 0.85f else 0.35f },
            )
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to Palette.bg.copy(alpha = 0.25f),
                    0.55f to Color.Transparent,
                    1f to Palette.bg,
                ),
            ),
        )
        if (!posterUrl.isNullOrBlank()) {
            val posterReq = remember(posterUrl) { ImageRequest.Builder(ctx).data(posterUrl).size(400, 600).crossfade(false).build() }
            AsyncImage(
                model = posterReq,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxHeight(0.84f)
                    .aspectRatio(2f / 3f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Palette.surface),
            )
        }
    }
}

/** The page's backdrop across the whole screen, fading into the background on the left and at the bottom. */
@Composable
private fun FullBackdrop(url: String?, wide: Boolean) {
    Box(Modifier.fillMaxSize()) {
        if (!url.isNullOrBlank()) {
            val ctx = LocalContext.current
            val request = remember(url) { coil.request.ImageRequest.Builder(ctx).data(url).size(1280, 720).crossfade(true).build() }
            AsyncImage(
                model = request, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = if (wide) 0.7f else 0.3f },
            )
        }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Palette.bg, 0.4f to Palette.bg.copy(alpha = 0.8f), 1f to Color.Transparent)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, 0.45f to Palette.bg.copy(alpha = 0.4f), 0.75f to Palette.bg)))
    }
}

/** TMDB's title logo when there is one, otherwise the title in large type. */
@Composable
private fun TitleOrLogo(name: String, logo: String?, compact: Boolean) {
    var logoFailed by remember(logo) { mutableStateOf(false) }
    if (logo != null && !logoFailed) {
        val ctx = LocalContext.current
        val req = remember(logo) { coil.request.ImageRequest.Builder(ctx).data(logo).size(500, 200).build() }
        AsyncImage(
            req, contentDescription = displayTitle(name), contentScale = ContentScale.Fit, alignment = Alignment.CenterStart,
            onError = { logoFailed = true },
            modifier = Modifier.heightIn(max = if (compact) 64.dp else 110.dp).widthIn(max = if (compact) 280.dp else 420.dp),
        )
    } else {
        Text(
            displayTitle(name), fontSize = if (compact) Type.headline else Type.display, fontWeight = FontWeight.ExtraBold,
            color = Palette.text, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = if (compact) 30.sp else 46.sp,
        )
    }
}

/** A cast member's key in the row: TMDB's number when known, otherwise the name. */
internal fun castKey(p: Tmdb.Person): String = p.id?.let { "id:$it" } ?: "n:" + p.name.trim().lowercase()

/**
 * The people for the Cast row, each once. TMDB lists an actor once per role, and a provider's cast text can
 * repeat a name; two cards with the same key in one row crash the page.
 */
internal fun castList(people: List<Tmdb.Person>, providerCast: String?): List<Tmdb.Person> {
    val list = people.ifEmpty {
        providerCast?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.map { Tmdb.Person(it) }.orEmpty()
    }
    return list.distinctBy(::castKey).take(if (people.isEmpty()) 10 else 12)
}

/** Cast with photos from TMDB; the provider's names alone when that is all there is. */
@Composable
private fun CastRow(people: List<Tmdb.Person>, providerCast: String?, keyPrefix: String, sidePadding: Dp? = null) {
    val nav = LocalNav.current
    val list = castList(people, providerCast)
    Rail("Cast", list, key = { castKey(it) }, hint = "OK: movies & shows", sidePadding = sidePadding) { p ->
        Focusable({ nav.push(Route.PersonDetail(p)) }, Modifier.width(108.dp), key = "$keyPrefix:cast:${castKey(p)}", scaleOnFocus = 1.04f) { f ->
            Column(Modifier.fillMaxWidth().background(if (f) Palette.surface2 else Color.Transparent).padding(horizontal = 4.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(84.dp).background(Palette.surface2, CircleShape), contentAlignment = Alignment.Center) {
                    Text(initials(p.name), color = Palette.dim, fontSize = Type.heading, fontWeight = FontWeight.Bold)
                    if (p.photo != null) {
                        val ctx = LocalContext.current
                        val photoReq = remember(p.photo) {
                            ImageRequest.Builder(ctx).data(p.photo).size(200, 200).crossfade(false).build()
                        }
                        AsyncImage(photoReq, null, Modifier.fillMaxSize().clip(CircleShape), contentScale = ContentScale.Crop)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(p.name, color = Palette.text, fontSize = Type.caption, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                Text(p.character.orEmpty(), color = Palette.dim, fontSize = Type.label, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            }
        }
    }
}

/** "More like this": TMDB's recommendations found in the library, or the library's own look-alikes. */
@Composable
private fun MoreLikeThis(ref: dev.relay.tv.data.TitleRef?, keyPrefix: String, sidePadding: Dp? = null) {
    if (ref == null) return
    val app = RelayApp.instance
    val nav = LocalNav.current
    app.store.version.intValue
    val dismissed = app.store.dismissed(app.session.profileId.orEmpty())
    var list by remember(ref.key) { mutableStateOf<List<dev.relay.tv.data.TitleRef>>(emptyList()) }
    LaunchedEffect(ref.key, dismissed) { list = app.suggestions.moreLikeThis(ref) }
    var asking by remember { mutableStateOf<dev.relay.tv.data.TitleRef?>(null) }
    Rail("More like this", list, key = { it.key }, hint = "Hold OK: not interested", sidePadding = sidePadding) { t ->
        val image = if (t.tv) app.catalog.seriesById[t.id]?.cover else app.catalog.movieById[t.id]?.poster
        PosterCard(
            t.name, image,
            {
                if (t.tv) app.catalog.seriesById[t.id]?.let { nav.push(Route.SeriesDetail(it)) }
                else app.catalog.movieById[t.id]?.let { nav.push(Route.MovieDetail(it)) }
            },
            key = "$keyPrefix:more:${t.key}", subtitle = t.year, onLongClick = { asking = t },
        )
    }
    asking?.let { t ->
        val first = remember { FocusRequester() }
        InitialFocus(first)
        TvDialog({ asking = null }) {
            Text("Not interested", fontSize = Type.title, fontWeight = FontWeight.Bold, color = Palette.text)
            Text("${displayTitle(t.name)} won't be recommended to this profile again.", fontSize = Type.bodyLarge, color = Palette.dim)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PillButton("Not interested", { app.suggestions.notInterested(t); asking = null }, focusRequester = first, primary = true, key = "$keyPrefix:notint")
                PillButton("Cancel", { asking = null }, key = "$keyPrefix:notint:cancel")
            }
        }
    }
}

private fun matchLoadedSource(ranked: List<Source>, saved: SavedSource): Source? {
    if (ranked.isEmpty()) return null
    if (!saved.infoHash.isNullOrBlank()) {
        ranked.firstOrNull { s ->
            val h = when (val k = s.kind) {
                is Source.Kind.DirectUrl -> k.infoHash
                is Source.Kind.TorBoxHash -> k.infoHash
                else -> null
            }
            h != null && h.equals(saved.infoHash, ignoreCase = true)
        }?.let { return it }
    }
    if (saved.torrentId != null && saved.fileId != null) {
        ranked.firstOrNull { s ->
            val k = s.kind as? Source.Kind.TorBoxFile
            k != null && k.torrentId == saved.torrentId && k.fileId == saved.fileId
        }?.let { return it }
    }
    return ranked.firstOrNull { s ->
        s.origin != Source.Origin.IPTV &&
            s.label == saved.label &&
            s.traits.sizeBytes == saved.sizeBytes &&
            s.traits.height == saved.height &&
            s.service?.code == saved.service
    }
}

