package dev.relay.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.relay.tv.RelayApp
import dev.relay.tv.data.Download
import dev.relay.tv.data.toSavedSource
import dev.relay.tv.data.DownloadCenter
import dev.relay.tv.data.Episode
import dev.relay.tv.data.DownloadPlaces
import dev.relay.tv.player.Playback

/** The words under a download's title. */
/** The status line, with where the file comes from when it is a chosen source ("… · Torrentio RD · 4K DV"). */
internal fun downloadStatus(d: Download): String = downloadState(d) + (d.sourceLabel?.let { " · $it" } ?: "")

private fun downloadState(d: Download): String = when (d.state) {
    Download.DONE -> "Ready to watch · " + sizeWords(d.total.coerceAtLeast(d.bytes))
    Download.RUNNING -> if (d.total > 0) "Downloading ${(d.fraction * 100).toInt()}% · ${sizeWords(d.bytes)} of ${sizeWords(d.total)}" else "Downloading · ${sizeWords(d.bytes)}"
    Download.QUEUED -> "Waiting in line"
    Download.PAUSED -> "Paused at ${(d.fraction * 100).toInt()}%" + d.error?.let { " · $it" }.orEmpty()
    else -> "Didn't finish: ${d.error ?: "something went wrong"}"
}

internal fun sizeWords(b: Long): String = if (b >= 1_000_000_000L) String.format(java.util.Locale.US, "%.1f GB", b / 1e9) else "${b / 1_000_000} MB"

/** What shows beside a title's name: "S1 E2 · Title" for an episode, the year for a film. */
private fun downloadName(d: Download): String = if (d.kind == "episode") "${d.title}  ${d.subtitle.orEmpty()}" else d.title + (d.year?.let { " ($it)" } ?: "")

/**
 * Downloads: what is saved on this device for watching later, and what is still coming. OK plays a finished
 * one (downloaded episodes of a show play on in order, with no network); for the rest OK offers pause, resume or remove.
 */
@Composable
fun DownloadsTab() {
    val app = RelayApp.instance
    val store = app.store
    val ctx = LocalContext.current
    DownloadCenter.tick.intValue
    store.historyVersion.intValue
    val pid = app.session.profileId.orEmpty()
    val restrict = app.session.restrict(store.settings)
    val access = remember(restrict, app.catalog.libraryVersion, app.catalog.kidsGate()) { app.catalog.restrictions(restrict) }
    var acting by remember { mutableStateOf<Download?>(null) }
    var storageOpen by remember { mutableStateOf(false) }
    if (storageOpen) DownloadStorageDialog({ storageOpen = false })
    val driveVersion = DownloadCenter.driveVersion.intValue
    LaunchedEffect(driveVersion) {
        // A drive that was out and is back: its downloads carry on.
        withContext(Dispatchers.IO) { DownloadCenter.resumeWaiting(ctx) }
        if (DownloadCenter.next() != null) dev.relay.tv.DownloadService.start(ctx)
    }

    val isKids = app.session.profile?.kids != false
    // Kids see only downloads of titles they may open.
    val all = DownloadCenter.list().filter { d ->
        if (d.kind == "episode") d.seriesId?.let { access.allowsTitle(true, it) } ?: false
        else d.key.removePrefix("movie:").toIntOrNull()?.let { access.allowsTitle(false, it) } ?: false
    }.sortedWith(compareBy<Download>({ it.kind }, { it.title.lowercase() }, { it.season ?: 0 }, { it.episode ?: 0 }))

    val previous = if (!isKids) DownloadCenter.previous() else emptyList()

    val phone = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 520
    Column(Modifier.fillMaxSize().padding(start = if (phone) 16.dp else 40.dp, end = if (phone) 16.dp else 24.dp)) {
        Text("Downloads", color = Palette.text, fontSize = Type.heading, fontWeight = FontWeight.Bold)
        if (!isKids && rememberIsTv()) {
            PillButton("Download storage", { storageOpen = true }, key = "downloads:storage")
        }
        val used = all.sumOf { if (it.done) it.total.coerceAtLeast(it.bytes) else it.bytes }
        Text(
            if (all.isEmpty()) "Saved on this device for watching later, with or without a connection."
            else "${all.size} title${if (all.size == 1) "" else "s"} · ${sizeWords(used)} on this device",
            color = Palette.dim, fontSize = Type.small,
        )
        Spacer(Modifier.height(12.dp))
        if (all.isEmpty() && previous.isEmpty()) {
            EmptyState("Nothing downloaded yet. Open a film or an episode and choose Download.")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxSize()) {
                val groups = all.groupBy { d ->
                    if (d.kind == "episode") Pair(d.seriesId ?: d.title, d.season) else null
                }
                for ((group, downloads) in groups) {
                    item(key = "downloads-section:$group") {
                        val heading = if (group == null) "Movies" else {
                            val title = downloads.first().title
                            val season = group.second
                            if (season == null) title else "$title · Season $season"
                        }
                        Text(heading, color = Palette.text, fontSize = Type.bodyLarge, fontWeight = FontWeight.Bold)
                    }
                    items(downloads, key = { it.localId }) { d ->
                        DownloadRow(d, onClick = {
                            if (d.done) {
                                val h = store.entry(pid, d.key)
                                Playback.downloaded(ctx, d, if (h?.inProgress == true) h.position else 0L)
                            } else if (!isKids) {
                                acting = d
                            }
                        }, onLong = { if (!isKids) acting = d })
                    }
                }
                if (previous.isNotEmpty()) {
                    item { Text("Previous downloads", color = Palette.text, fontWeight = FontWeight.Bold) }
                    items(previous, key = { it.localId }) { d ->
                        PillButton(downloadName(d), { acting = d }, key = "legacy:${d.localId}", fill = true)
                    }
                }
            }
        }
    }
    acting?.let { d -> if (!isKids) DownloadActions(d) { acting = null } else acting = null }
}

@Composable
private fun DownloadRow(first: Download, onClick: () -> Unit, onLong: () -> Unit) {
    // Only this row follows the bytes: the page and the other rows stay as they are.
    if (first.state == Download.RUNNING) DownloadCenter.progress.intValue
    val d = if (first.state == Download.RUNNING) DownloadCenter.get(first.key) ?: first else first
    var present by remember(d.localId, d.uri) { mutableStateOf<Boolean?>(null) }
    val drive = if (d.done) DownloadCenter.driveVersion.intValue else 0
    LaunchedEffect(d.localId, d.uri, d.done, drive) {
        if (d.done) {
            do {
                present = DownloadCenter.available(d)
                if (present == false) kotlinx.coroutines.delay(15_000)
            } while (present == false)
        }
    }
    Focusable(onClick, Modifier.fillMaxWidth(), key = "dl:${d.key}", shape = RoundedCornerShape(8.dp), scaleOnFocus = 1.01f, onLongClick = onLong) { f ->
        Column(Modifier.fillMaxWidth().background(if (f) Palette.surface2 else Color.Transparent).padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(downloadName(d), color = Palette.text, fontSize = Type.body, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                when {
                    !d.done || present == true -> downloadStatus(d)
                    present == null -> "Checking drive…"
                    else -> "Drive unavailable"
                },
                color = if (d.state == Download.FAILED || present == false) Palette.danger else Palette.dim,
                fontSize = Type.small, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (!d.done) {
                Spacer(Modifier.height(6.dp))
                Box(Modifier.fillMaxWidth().height(4.dp).background(Palette.surface2, RoundedCornerShape(2.dp))) {
                    Box(Modifier.fillMaxWidth(d.fraction).height(4.dp).background(Palette.accent, RoundedCornerShape(2.dp)))
                }
            }
        }
    }
}

@Composable
internal fun DownloadActions(snapshot: Download, onDismiss: () -> Unit) {
    DownloadCenter.tick.intValue
    val d = DownloadCenter.get(snapshot.key)?.takeIf { it.localId == snapshot.localId } ?: snapshot
    val ctx = LocalContext.current
    val app = RelayApp.instance
    val isKids = app.session.profile?.kids != false
    val ownerProfile = remember(d.localId) { app.session.profileId }
    val isEpisode = d.kind == "episode"
    val movie = if (isEpisode) null else d.streamId.toIntOrNull()?.let { app.catalog.movieById[it] }
    val series = if (isEpisode) d.seriesId?.let { app.catalog.seriesById[it] } else null
    var replacing by remember(d.localId) { mutableStateOf(false) }
    val picker = rememberSources(d.localId.takeIf { replacing }, null, initiallyOpen = true) {
        dev.relay.tv.data.SourceQueries.forTitle(
            app, isEpisode, series?.name ?: movie?.name ?: d.title, series?.year ?: movie?.year ?: d.year,
            series?.tmdbId ?: movie?.tmdbId, d.season, d.episode,
            knownImdbId = (d.source ?: d.match)?.imdbId,
        ).copy(iptv = iptvSource(d.key, d.streamId, d.title))
    }
    fun replace(source: dev.relay.tv.data.SavedSource?, label: String?) {
        if (app.session.profileId != ownerProfile || app.session.profile?.kids != false ||
            DownloadCenter.accountId() != d.accountId || DownloadCenter.get(d.key)?.localId != d.localId ||
            DownloadCenter.get(d.key)?.state != Download.FAILED
        ) return
        // Only a container the library confirms is saved as the provider's; otherwise the request uses what the
        // download has and nothing is saved, so a later lookup can still correct it.
        val known = d.providerExt.ifBlank {
            movie?.ext ?: series?.let { app.suggestions.episodesOf(it.id) }?.firstOrNull { it.id == d.streamId }?.ext.orEmpty()
        }
        val replacement = d.copy(
            source = source, match = null, sourceLabel = label, providerExt = known,
            ext = if (source == null) known.ifBlank { d.ext } else dev.relay.tv.data.DownloadNames.extensionOf(source.fileName, "mkv"),
        )
        if (DownloadCenter.enqueue(ctx, listOf(replacement), retryExisting = true) == DownloadCenter.Start.QUEUED) onDismiss()
        else android.widget.Toast.makeText(ctx, "Reconnect the download drive and try again.", android.widget.Toast.LENGTH_LONG).show()
    }
    if (replacing) {
        SourcesSheet(
            picker, d.season, d.episode, onlyChosen = true,
            titleOverride = if (isEpisode) "Replace source · S${d.season} E${d.episode}" else "Replace source",
            playIptv = { replace(null, null) }, playResolved = { _, _, _ -> },
            onSourcePicked = { source, _, _, label -> replace(source.toSavedSource(picker.imdbId), label) },
            onClose = { replacing = false },
        )
        return
    }
    val first = remember { FocusRequester() }
    InitialFocus(first)
    TvDialog(onDismiss, width = 520.dp) {
        Text(downloadName(d).clip(80), fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        if (isKids) {
            if (d.done) {
                PillButton("Play", { onDismiss(); Playback.downloaded(ctx, d) }, icon = Icons.Filled.PlayArrow, key = "dla:play", focusRequester = first, fill = true)
            }
            PillButton("Back", onDismiss, key = "dla:back", focusRequester = if (!d.done) first else null, fill = true)
            return@TvDialog
        }
        if (d.accountId.isEmpty()) {
            Text("This entry predates download ownership tracking. Forgetting it leaves the media file in place.", fontSize = Type.small, color = Palette.dim)
            PillButton("Forget entry", { DownloadCenter.removeId(d.localId); onDismiss() }, key = "dla:forget", focusRequester = first)
            return@TvDialog
        }
        Text(downloadStatus(d), fontSize = Type.small, color = if (d.error != null) Palette.danger else Palette.dim)
        val drive = DownloadCenter.driveVersion.intValue
        var location by remember(d.localId, drive) { mutableStateOf("Checking storage…") }
        LaunchedEffect(d.localId, d.dir, drive) {
            location = withContext(Dispatchers.IO) {
                val path = d.dir.ifEmpty { app.store.settings.downloadDir }
                if (dev.relay.tv.data.DownloadDestination.smb(path) != null) {
                    return@withContext runCatching {
                        val dest = requireNotNull(dev.relay.tv.data.DownloadDestination.smb(path))
                        val target = requireNotNull(app.store.smbCredentials.validated(dest.id))
                        dev.relay.tv.data.smb.SmbClient.use(target) { disk, _ ->
                            target.label + " · " + d.file + " · " + sizeWords(disk.shareInformation.callerFreeSpace) + " free"
                        }
                    }.getOrDefault("Network folder unavailable. Check the connection.")
                }
                val tree = dev.relay.tv.data.DownloadSinks.isTree(path)
                val label = if (tree) dev.relay.tv.data.DownloadSinks.treeLabel(ctx, path) else path
                val sink = dev.relay.tv.data.DownloadSink(ctx, path)
                val status = when {
                    path.isEmpty() || !sink.present() -> "Reconnect the original drive and refresh storage."
                    tree -> "Free space unknown"
                    else -> sizeWords(sink.freeBytes()) + " free"
                }
                listOf(label, d.file, status).filter { it.isNotBlank() }.joinToString(" · ")
            }
        }
        Text(location, fontSize = Type.small, color = Palette.dim)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                d.done -> PillButton("Play", { onDismiss(); Playback.downloaded(ctx, d) }, icon = Icons.Filled.PlayArrow, key = "dla:play", focusRequester = first, fill = true)
                d.active -> PillButton("Pause", { if (DownloadCenter.get(d.key)?.localId == d.localId) DownloadCenter.pause(d.key); onDismiss() }, icon = Icons.Filled.Close, key = "dla:pause", focusRequester = first, fill = true)
                else -> PillButton(if (d.state == Download.FAILED) "Try again" else "Resume", { if (DownloadCenter.get(d.key)?.localId == d.localId) DownloadCenter.resume(ctx, d.key); onDismiss() }, icon = Icons.Filled.Refresh, key = "dla:resume", focusRequester = first, fill = true)
            }
            // A chosen source that can't be found any more: the provider's copy instead, or back to the title to pick again.
            if (d.state == Download.FAILED && (d.source != null || d.match != null)) {
                PillButton("Use provider copy", { replace(null, null) }, key = "dla:provider", fill = true)
                PillButton("Choose another source", {
                    if (movie == null && (series == null || d.season == null || d.episode == null)) {
                        android.widget.Toast.makeText(ctx, "This title is no longer in your library.", android.widget.Toast.LENGTH_SHORT).show()
                    } else {
                        replacing = true
                    }
                }, key = "dla:another", fill = true)
            }
            PillButton("Refresh storage", { DownloadCenter.driveChanged() }, key = "dla:refresh", fill = true)
            PillButton(if (d.done) "Delete download" else "Remove", { DownloadCenter.removeId(d.localId); onDismiss() }, icon = Icons.Filled.Delete, key = "dla:remove", danger = true, fill = true)
            PillButton("Back", onDismiss, key = "dla:back", fill = true)
        }
    }
}

/** Keep the request only while the same account and adult profile choose storage. */
@Composable
fun rememberDownloadStarter(retryExisting: Boolean = true): (List<Download>) -> Unit {
    val ctx = LocalContext.current
    val app = RelayApp.instance
    val account = DownloadCenter.accountId()
    val pid = app.session.profileId
    var pending by remember(pid, account) { mutableStateOf<List<Download>?>(null) }
    fun start(wanted: List<Download>) {
        if (pid != app.session.profileId || account != DownloadCenter.accountId()) return
        when (DownloadCenter.enqueue(ctx, wanted, retryExisting)) {
            DownloadCenter.Start.NO_DRIVE -> if (app.session.profile?.kids == false) pending = wanted
                else android.widget.Toast.makeText(ctx, "Ask a parent to connect a drive.", android.widget.Toast.LENGTH_LONG).show()
            DownloadCenter.Start.NO_ACCOUNT -> android.widget.Toast.makeText(ctx, "Sign in to download.", android.widget.Toast.LENGTH_LONG).show()
            DownloadCenter.Start.QUEUED -> Unit
        }
    }
    pending?.let { wanted -> DownloadStorageDialog({ pending = null }) { start(wanted) } }
    return ::start
}

/**
 * Before a download on a grown-up profile with sources set up: the provider's copy as before, or a copy chosen in
 * Sources (and with it the quality). For a season, the pick is for the first episode; the others use the copy from
 * the same add-on and release, or the provider's copy where there is none.
 */
@Composable
fun DownloadFromDialog(season: Boolean, onProvider: () -> Unit, onChoose: () -> Unit, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    InitialFocus(first)
    TvDialog(onDismiss, width = 560.dp) {
        Text(if (season) "Download the season from" else "Download from", fontSize = Type.heading, fontWeight = FontWeight.Bold, color = Palette.text)
        Text(
            if (season) "Choose a source for the first episode; the others use the same release where it has them."
            else "The provider's copy, or one you choose in Sources, with the quality you want.",
            fontSize = Type.small, color = Palette.dim,
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("Choose a source…", { onDismiss(); onChoose() }, key = "dlfrom:choose", focusRequester = first, fill = true)
            PillButton("Provider copy", { onDismiss(); onProvider() }, key = "dlfrom:provider", fill = true)
            PillButton("Cancel", onDismiss, key = "dlfrom:cancel", fill = true)
        }
    }
}

/** The Download button on a title's page: the only part of the page that follows the bytes. */
@Composable
fun DownloadPill(itemKey: String, pillKey: String, onStart: () -> Unit, onOpen: (Download) -> Unit) {
    DownloadCenter.tick.intValue
    val current = DownloadCenter.get(itemKey)
    if (current?.state == Download.RUNNING) DownloadCenter.progress.intValue
    val d = DownloadCenter.get(itemKey)
    PillButton(downloadButtonLabel(d), { if (d == null) onStart() else onOpen(d) }, icon = RelayIcons.Download, key = pillKey)
}

private enum class DownloadStep { CHOOSE, SEASONS, EPISODES, CONFIRM }

@Composable
internal fun SeriesDownloadDialog(
    seasons: Map<Int, List<Episode>>,
    initialSeason: Int,
    onDismiss: () -> Unit,
    onEpisode: (Episode) -> Unit,
    onSeason: (List<Episode>) -> Unit,
    onView: () -> Unit,
) {
    var season by remember { mutableStateOf(initialSeason) }
    val seasonOrder = remember(seasons) { seasons.keys.sortedWith(compareBy { if (it <= 0) Int.MAX_VALUE else it }) }
    var step by remember { mutableStateOf(DownloadStep.CHOOSE) }
    val episodes = remember(seasons, season) { seasons[season].orEmpty().distinctBy { it.id }.sortedBy { it.number } }
    DownloadCenter.tick.intValue
    val existing = DownloadCenter.list().associateBy { it.key }
    val missing = episodes.filter { "ep:${it.id}" !in existing }
    val first = remember(step) { FocusRequester() }
    fun back() {
        if (step == DownloadStep.CHOOSE) onDismiss() else step = DownloadStep.CHOOSE
    }
    TvDialog(::back, scrollContent = false) {
        InitialFocus(first, step)
        Text("Download series", color = Palette.text, fontSize = Type.heading, fontWeight = FontWeight.Bold)
        Text("Season $season · ${episodes.size} episodes · ${missing.size} to download", color = Palette.dim, fontSize = Type.small)
        when (step) {
            DownloadStep.CHOOSE -> {
                if (episodes.isNotEmpty()) {
                    PillButton("One episode", { step = DownloadStep.EPISODES }, focusRequester = first, fill = true)
                    PillButton("Whole season", { step = DownloadStep.CONFIRM }, fill = true)
                }
                if (seasons.size > 1) PillButton("Change season", { step = DownloadStep.SEASONS },
                    focusRequester = first.takeIf { episodes.isEmpty() }, fill = true)
            }
            DownloadStep.SEASONS -> LazyColumn(Modifier.weight(1f, fill = false)) {
                items(seasonOrder, key = { it }) { n ->
                    PillButton("Season $n", { season = n; step = DownloadStep.CHOOSE }, fill = true,
                        focusRequester = first.takeIf { n == seasonOrder.first() })
                }
            }
            DownloadStep.EPISODES -> LazyColumn(Modifier.weight(1f, fill = false)) {
                items(episodes, key = { it.id }) { e ->
                    val status = existing["ep:${e.id}"]?.let(::downloadStatus) ?: "Available to download"
                    Focusable(
                        { onEpisode(e) },
                        Modifier.fillMaxWidth(),
                        focusRequester = first.takeIf { e.id == episodes.first().id },
                    ) { focused ->
                        Column(
                            Modifier.fillMaxWidth()
                                .background(if (focused) Palette.accent else Palette.surface2)
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                        ) {
                            Text("E${e.number} · ${e.title}", color = if (focused) Color.Black else Palette.text)
                            Text(status, color = if (focused) Color.Black else Palette.dim, fontSize = Type.small)
                        }
                    }
                }
            }
            DownloadStep.CONFIRM -> {
                if (missing.isEmpty()) PillButton("View downloads", onView, focusRequester = first, fill = true)
                else PillButton("Download ${missing.size} " + if (missing.size == 1) "episode" else "episodes",
                    { onSeason(missing) }, focusRequester = first, fill = true)
            }
        }
        PillButton(if (step == DownloadStep.CHOOSE) "Cancel" else "Back", ::back, fill = true)
    }
}

/** A small status line for the Download button on a title's page. */
internal fun downloadButtonLabel(d: Download?): String = when {
    d == null -> "Download"
    d.done -> "Downloaded"
    d.state == Download.FAILED -> "Download failed · retry"
    d.state == Download.PAUSED -> "Download paused"
    d.total > 0 -> "Downloading ${(d.fraction * 100).toInt()}%"
    else -> "Downloading"
}

/** A film as a download; the history key is the same one playing it uses. */
internal fun movieDownload(m: dev.relay.tv.data.Movie, ext: String): Download = Download(
    key = "movie:${m.id}", kind = "movie", title = displayTitle(m.name), subtitle = m.year, image = m.poster,
    streamId = m.id.toString(), ext = ext.ifBlank { "mp4" }, providerExt = ext, year = m.year,
)

internal fun episodeDownload(s: dev.relay.tv.data.Series, e: dev.relay.tv.data.Episode): Download = Download(
    key = "ep:${e.id}", kind = "episode", title = displayTitle(s.name), subtitle = "S${e.season} E${e.number} · ${e.title}",
    image = e.image ?: s.cover, streamId = e.id, ext = e.ext.ifBlank { "mp4" }, providerExt = e.ext, seriesId = s.id, season = e.season, episode = e.number,
)
