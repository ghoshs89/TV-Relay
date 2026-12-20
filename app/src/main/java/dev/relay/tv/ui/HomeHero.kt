package dev.relay.tv.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.painter.Painter
import coil.compose.AsyncImage
import coil.request.ImageRequest
import dev.relay.tv.RelayApp
import dev.relay.tv.data.Channel
import dev.relay.tv.data.Langs
import dev.relay.tv.data.PlotText
import dev.relay.tv.data.ProviderNames
import dev.relay.tv.data.TitleParts
import dev.relay.tv.data.TitleRef
import dev.relay.tv.data.Tmdb
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Only the focused TV card borrows these already decoded painters. A new target owns a new
// slot, so an old crossfade or slow response cannot publish into the next card.
internal class HeroArt(val key: String?) {
    var backdrop by mutableStateOf<Pair<Tmdb.Info, Painter>?>(null)
    var logo by mutableStateOf<Painter?>(null)

    fun loaded(info: Tmdb.Info?, rawUrl: String, painter: Painter) {
        if (info != null && info.backdrop == rawUrl) backdrop = info to painter
    }
}

@Composable
internal fun rememberHeroArt(target: HeroFocus?, pid: String, generation: Long): HeroArt {
    val titleKey = (target as? HeroFocus.Title)?.ref?.key
    return remember(titleKey, pid, generation) { HeroArt(titleKey) }
}

internal fun heroImageSource(url: String, featured: Boolean, portrait: Boolean, pixels: Int): String =
    if (featured && portrait && pixels > 500 && url.startsWith("https://image.tmdb.org/t/p/") &&
        Regex("/w(342|500)/") in url
    ) dev.relay.tv.data.TmdbImages.posterAt(url, "w780") else url

internal val LocalHeroArt = androidx.compose.runtime.compositionLocalOf<HeroArt?> { null }

/** What the hero at the top of Home describes: the card that has focus. */
sealed interface HeroFocus {
    /** A film or series ([ref] when it is in the library), with the card's own picture and line. */
    data class Title(
        val name: String,
        val image: String?,
        val ref: TitleRef? = null,
        val subtitle: String? = null,
        val reason: String? = null,
        /** A wide picture of its own (an episode still), used before the poster. */
        val wide: String? = null,
    ) : HeroFocus

    data class Live(val channel: Channel) : HeroFocus
}

/**
 * The top of Home: a still picture of the focused card with its name (or TMDB logo), a line of details
 * and a short summary. Waits until focus has settled before loading anything, so holding a direction
 * key across a row costs nothing; one picture at a time, sized for the screen.
 */
@Composable
fun HomeHero(focus: HeroFocus?, height: Dp, compact: Boolean, featured: Boolean = false, active: Boolean = true, cinematic: Boolean = false) {
    val app = RelayApp.instance
    val key = app.store.settings.tmdbKey
    val profileId = app.session.profileId
    var info by remember(focus, profileId) {
        mutableStateOf(
            (focus as? HeroFocus.Title)?.ref?.let { r -> app.tmdb.cached(r.tv, r.tmdbId, r.name, r.year) },
        )
    }
    LaunchedEffect(focus, profileId, key, active) {
        if (!active) return@LaunchedEffect
        val t = focus as? HeroFocus.Title ?: return@LaunchedEffect
        val r = t.ref ?: return@LaunchedEffect
        kotlinx.coroutines.delay(150)
        if (info == null) info = app.tmdb.cachedOrDisk(r.tv, r.tmdbId, r.name, r.year)
        if (info == null && key.isNotBlank()) info = app.tmdb.lookup(key, r.tv, r.tmdbId, r.name, r.year)
        // Keep what TMDB said (certificate, genres, language) with the title, as the detail page does, so a
        // kids profile can still open it after TMDB's memory cache has moved on.
        info?.let { i ->
            app.catalog.learnTitleMeta(
                key = (if (r.tv) "s:" else "m:") + r.id,
                isoCode = i.language,
                region = i.country,
                cert = i.certification,
                genres = i.genres,
                deferNotify = true,
            )
        }
    }
    val ratingsKey = app.store.settings.ratingsKey
    LaunchedEffect(focus, profileId, ratingsKey, active) {
        val r = (focus as? HeroFocus.Title)?.ref ?: return@LaunchedEffect
        if (!active || ratingsKey.isBlank()) return@LaunchedEffect
        kotlinx.coroutines.delay(450)
        app.ratings.lookup(ratingsKey, (if (r.tv) "s:" else "m:") + r.id, r.tv, info?.id ?: r.tmdbId, r.name, r.year)
    }
    // The device test reads which title the hero describes from this tag.
    val shared = LocalHeroArt.current
    val heroTag = "hero:" + ((focus as? HeroFocus.Title)?.ref?.id ?: "none")
    BoxWithConstraints(Modifier.fillMaxWidth().height(height).testTag(heroTag)) {
        val portrait = maxWidth < 520.dp
        val picture = when (val f = focus) {
            is HeroFocus.Title -> if (featured && portrait) info?.poster ?: f.image ?: info?.backdrop else info?.backdrop ?: f.wide ?: f.image
            is HeroFocus.Live -> null
            null -> null
        }
        val wide = focus is HeroFocus.Title && (info?.backdrop != null || focus.wide != null)
        androidx.compose.runtime.key(focus, profileId) {
            Crossfade(picture, animationSpec = tween(180), label = "hero", modifier = Modifier.fillMaxSize()) { url ->
                if (url != null) {
                    val ctx = LocalContext.current
                    val pixels = constraints.maxWidth.coerceIn(480, 1280)
                    val source = heroImageSource(url, featured, portrait, pixels)
                    val req = remember(source, pixels, portrait) {
                        ImageRequest.Builder(ctx).data(source).size(pixels, if (portrait) pixels * 3 / 2 else pixels * 9 / 16).build()
                    }
                    val cropAlignment = if ((featured && portrait) || !wide) {
                        androidx.compose.ui.BiasAlignment(0f, -0.55f)
                    } else {
                        Alignment.Center
                    }
                    Box(Modifier.fillMaxSize(), contentAlignment = if (portrait) Alignment.Center else Alignment.CenterEnd) {
                        if (!portrait && !wide) {
                            AsyncImage(
                                req,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                alignment = cropAlignment,
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(0.72f)
                                    .graphicsLayer { alpha = if (featured) 0.30f else 0.18f },
                            )
                            AsyncImage(
                                req,
                                contentDescription = null,
                                contentScale = ContentScale.Fit,
                                alignment = Alignment.CenterEnd,
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(0.42f)
                                    .padding(end = 36.dp, top = 8.dp, bottom = 8.dp)
                                    .graphicsLayer { alpha = if (featured) 1f else 0.72f },
                            )
                        } else {
                            AsyncImage(
                                req,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                alignment = cropAlignment,
                                onSuccess = { result ->
                                    // Crossfade's key is the raw picture URL, before portrait resizing.
                                    shared?.loaded(info, url, result.painter)
                                },
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(if (portrait || cinematic) 1f else 0.72f)
                                    .graphicsLayer { alpha = if (featured) 1f else if (wide) (if (portrait) 0.55f else 0.9f) else 0.35f },
                            )
                        }
                    }
                }
            }
        }
        Box(
            Modifier.fillMaxSize().background(
                if (featured && portrait) Brush.verticalGradient(0f to Palette.bg.copy(alpha = 0.72f), 0.14f to Color.Transparent, 0.90f to Palette.bg)
                else if (portrait) Brush.horizontalGradient(0f to Palette.bg.copy(alpha = 0.85f), 1f to Palette.bg.copy(alpha = 0.25f))
                else Brush.horizontalGradient(0f to Palette.bg, 0.3f to Palette.bg, 0.55f to Palette.bg.copy(alpha = 0.55f), 1f to Color.Transparent),
            ),
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(0f to Palette.bg.copy(alpha = 0.65f), 0.14f to Color.Transparent, 0.58f to Color.Transparent, 1f to Palette.bg),
            ),
        )
        Column(
            Modifier
                .align(if (featured && portrait) Alignment.BottomCenter else if (portrait) Alignment.BottomStart else Alignment.CenterStart)
                .padding(
                    start = if (cinematic) Sidebar.COLLAPSED + 20.dp else if (portrait) 16.dp else 48.dp,
                    end = if (portrait) 16.dp else 24.dp,
                    top = 4.dp,
                    bottom = if (featured) (if (height < 260.dp) 68.dp else 78.dp) else 4.dp,
                )
                .widthIn(max = if (cinematic) 410.dp else if (compact) 440.dp else 640.dp),
            horizontalAlignment = if (featured && portrait) Alignment.CenterHorizontally else Alignment.Start,
        ) {
            when (val f = focus) {
                is HeroFocus.Title -> TitleText(f, info, compact, featured, height, cinematic)
                is HeroFocus.Live -> LiveText(f.channel)
                null -> Text("Relay", color = Palette.accent, fontSize = Type.hero, fontWeight = FontWeight.ExtraBold)
            }
        }
    }
}

@Composable
private fun TitleText(f: HeroFocus.Title, info: Tmdb.Info?, compact: Boolean, featured: Boolean, height: Dp, cinematic: Boolean) {
    val parts = remember(f.name) { TitleParts.parse(f.name) }
    val logoHeight = if (cinematic) minOf(height * 0.44f, 92.dp)
    else (height * 0.23f).coerceAtMost(if (featured && height < 310.dp) 34.dp else 72.dp)
    val shared = LocalHeroArt.current
    val logo = info?.logo
    var logoLoaded by remember(logo) { mutableStateOf(false) }
    var logoFailed by remember(logo) { mutableStateOf(false) }
    if (logo != null && !logoFailed && (!compact || featured)) {
        val ctx = LocalContext.current
        val req = remember(logo) { ImageRequest.Builder(ctx).data(logo).size(500, 200).build() }
        Box(contentAlignment = if (featured) Alignment.Center else Alignment.CenterStart) {
            if (!logoLoaded) {
                Text(
                    parts.title.clip(160), color = Palette.text, fontSize = if (compact) Type.heading else Type.hero, fontWeight = FontWeight.ExtraBold,
                    maxLines = if (featured && height >= 310.dp) 2 else 1, overflow = TextOverflow.Ellipsis, lineHeight = if (compact) 26.sp else 34.sp,
                )
            }
            AsyncImage(
                req,
                contentDescription = parts.title,
                contentScale = ContentScale.Fit,
                alignment = if (featured) Alignment.Center else Alignment.CenterStart,
                modifier = Modifier.heightIn(max = logoHeight).widthIn(max = 320.dp),
                onSuccess = { logoLoaded = true; shared?.logo = it.painter },
                onError = { logoFailed = true },
            )
        }
    } else {
        Text(
            parts.title.clip(160), color = Palette.text, fontSize = if (compact) Type.heading else Type.hero, fontWeight = FontWeight.ExtraBold,
            maxLines = if (featured && height >= 310.dp) 2 else 1, overflow = TextOverflow.Ellipsis, lineHeight = if (compact) 26.sp else 34.sp,
        )
    }
    Spacer(Modifier.height(6.dp))
    val r = f.ref
    val app = RelayApp.instance
    val cert = info?.certification ?: r?.let { if (it.tv) app.catalog.seriesMeta(it.id)?.cert else app.catalog.movieMeta(it.id)?.cert }
    val isDub = r?.let {
        if (it.tv) app.catalog.seriesById[it.id]?.let { sr -> app.catalog.isDubbedSeries(sr) }
        else app.catalog.movieById[it.id]?.let { mv -> app.catalog.isDubbedMovie(mv) }
    } == true
    val lines = heroMetaLine(
        kind = r?.let { if (it.tv) "Series" else "Movie" },
        genres = info?.genres?.take(if (compact) 1 else 2)?.joinToString(", "),
        minutes = info?.minutes,
        year = info?.year ?: r?.year,
        certification = cert,
        status = info?.seriesStatus,
        language = if (isDub) "Hindi dubbed" else r?.lang?.takeIf { it in Langs.GROUPS }?.let { Langs.label(it) } ?: info?.language?.uppercase(),
        tag = parts.tag,
        subtitle = f.subtitle?.takeIf { !featured && !compact },
    )
    val meta = if (cinematic) {
        listOfNotNull(
            f.subtitle?.takeIf { r?.tv == true },
            info?.genres?.firstOrNull(),
            info?.year ?: r?.year,
            info?.minutes?.takeIf { r?.tv != true }?.let { "${it}m" },
        ).joinToString(" · ")
    } else lines.first
    val secondary = if (cinematic && r?.tv == true) "" else lines.second
    val saved = if (r != null && app.store.settings.ratingsKey.isNotBlank())
        app.ratings.saved((if (r.tv) "s:" else "m:") + r.id) else null
    val hasRatings = ratingsToShow(saved, info?.rating).isNotEmpty()
    if (!compact && !featured && !cinematic) {
        // The TV hero is 30% of the screen: two lines under the title, the ratings on the first beside the facts
        // (as many as fit, whole), so the first row of cards and the start of the next show below it.
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (meta.isNotEmpty()) Text(meta, color = Palette.text, fontSize = Type.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (hasRatings) {
                if (meta.isNotEmpty()) Spacer(Modifier.width(16.dp))
                RatingsRow(saved, info?.rating, Modifier.weight(1f, fill = false), compact = true, maxLines = 1)
            }
        }
        if (secondary.isNotEmpty()) Text(secondary, color = Palette.dim, fontSize = Type.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
    } else {
        if (meta.isNotEmpty()) Text(meta, color = Palette.text, fontSize = Type.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (secondary.isNotEmpty()) Text(secondary, color = Palette.dim, fontSize = Type.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (hasRatings) {
            Spacer(Modifier.height(4.dp))
            RatingsRow(saved, info?.rating, compact = true, homeScores = cinematic)
        }
    }
    val plot = info?.overview?.let { PlotText.clean(it) }?.takeIf { it.isNotBlank() }
    if (plot != null && !compact) {
        BoxWithConstraints(Modifier.padding(top = 5.dp).fillMaxWidth()) {
            val lines = with(LocalDensity.current) { (constraints.maxHeight / 20.sp.toPx()).toInt().coerceIn(0, 3) }
            if (lines > 0) Text(plot, color = Palette.text.copy(alpha = 0.9f), fontSize = Type.body,
                maxLines = lines, overflow = TextOverflow.Ellipsis, lineHeight = 20.sp)
        }
    }
}

@Composable
private fun LiveText(ch: Channel) {
    val app = RelayApp.instance
    val name = remember(ch.name) { ProviderNames.clean(splitChannelName(ch.name).second) }
    var epgLoaded by remember(ch.id) { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(ch.id) {
        if (app.catalog.shortEpgOrNull(ch.id) != null) epgLoaded++
    }
    epgLoaded
    val nn = app.catalog.nowNext(ch.id)
    val fmt = remember { SimpleDateFormat("h:mm", Locale.getDefault()) }
    Text(name.clip(160), color = Palette.text, fontSize = Type.hero, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Spacer(Modifier.height(6.dp))
    val now = nn?.first
    val next = nn?.second
    if (now != null) {
        Text("Now  ${now.title}", color = Palette.text, fontSize = Type.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("${fmt.format(Date(now.start * 1000))} – ${fmt.format(Date(now.end * 1000))}", color = Palette.dim, fontSize = Type.small)
    } else {
        Text(app.catalog.liveCatNameOf(ch.categoryId).ifEmpty { "Live TV" }, color = Palette.dim, fontSize = Type.body, maxLines = 1)
    }
    if (next != null) Text("Next  ${next.title} at ${fmt.format(Date(next.start * 1000))}", color = Palette.dim, fontSize = Type.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun PhoneFeatured(
    slides: List<HeroFocus.Title>,
    height: Dp,
    rotate: Boolean,
    details: (TitleRef) -> Unit,
    canResume: (TitleRef) -> Boolean = { false },
    onResume: ((TitleRef) -> Unit)? = null,
) {
    if (slides.isEmpty()) return
    val ui = RelayApp.instance.ui
    val pager = rememberPagerState(initialPage = slides.indexOfFirst { it.ref?.key == ui.featuredKey }.coerceAtLeast(0),
        pageCount = { slides.size })
    LaunchedEffect(pager.settledPage, slides) {
        ui.featuredKey = slides.getOrNull(pager.settledPage)?.ref?.key
    }
    val dragged by pager.interactionSource.collectIsDraggedAsState()
    val context = LocalContext.current
    val visible = LocalWindowInfo.current.isWindowFocused
    val accessibility = context.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE) as android.view.accessibility.AccessibilityManager
    val idle = visible && !dragged && !pager.isScrollInProgress && !RelayApp.instance.ui.homeList.isScrollInProgress
    LaunchedEffect(rotate, idle, slides.size, pager.settledPage) {
        if (!rotate || !idle || slides.size < 2 || accessibility.isEnabled ||
            android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f) return@LaunchedEffect
        kotlinx.coroutines.delay(8000)
        val next = (pager.settledPage + 1) % slides.size
        if (next == 0) pager.scrollToPage(0) else pager.animateScrollToPage(next, animationSpec = tween(260))
    }
    Box(Modifier.fillMaxWidth().height(height)) {
        HorizontalPager(state = pager, key = { slides[it].ref!!.key }) { i ->
            HomeHero(slides[i], height, compact = true, featured = true, active = pager.settledPage == i)
        }
        Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val activeRef = slides.getOrNull(pager.currentPage)?.ref
            val resumable = activeRef != null && onResume != null && canResume(activeRef)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (resumable && activeRef != null && onResume != null) {
                    PillButton("Resume", { onResume(activeRef) }, primary = true, compact = true)
                    PillButton("View details", { details(activeRef) }, primary = false, compact = true)
                } else {
                    PillButton("View details", { activeRef?.let(details) }, primary = true, compact = true)
                }
            }
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(slides.size) { index ->
                    val current = pager.currentPage == index
                    Box(Modifier.size(if (current) 22.dp else 6.dp, 6.dp)
                        .background(if (current) Palette.accent else Palette.dim, RoundedCornerShape(4.dp)))
                }
            }
        }
    }
}
