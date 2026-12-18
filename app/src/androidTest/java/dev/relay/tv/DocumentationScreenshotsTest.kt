package dev.relay.tv

import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import dev.relay.tv.ui.LocalNav
import dev.relay.tv.ui.Nav
import dev.relay.tv.ui.Route
import dev.relay.tv.ui.SeriesDetailScreen
import dev.relay.tv.ui.MovieDetailScreen
import dev.relay.tv.ui.RelayTheme
import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToKey
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import dev.relay.tv.data.Account
import dev.relay.tv.data.KidsAge
import dev.relay.tv.data.KidsApprovals
import dev.relay.tv.data.TitleVersions
import dev.relay.tv.data.PlayItem
import dev.relay.tv.data.PlayRequest
import dev.relay.tv.data.Profile
import dev.relay.tv.data.WatchEntry
import dev.relay.tv.player.Playback
import dev.relay.tv.player.PlayerActivity
import dev.relay.tv.ui.UiState
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Captures the README gallery from the current code using the local fake provider. */
@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class DocumentationScreenshotsTest {
    @get:Rule val compose = createEmptyComposeRule()
    init { NativeFocus.rule = compose }

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val app get() = RelayApp.instance
    private val profile = Profile("gallery", "Demo")
    private val provider = "http://10.0.2.2:8099"
    private val demoTitle = "The Long Way Home"

    @Test fun captureGallery() {
        val layout = InstrumentationRegistry.getArguments().getString("gallery")
        assumeTrue(layout == "tv" || layout == "phone")
        val mode = app.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager
        assertEquals("Emulator layout matches the requested capture", layout == "tv", mode.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION)
        val folder = app.filesDir.resolve("gallery-$layout").apply { mkdirs() }
        val signIn = Account("Demo library", listOf(provider), "bench", "bench")
        instrumentation.runOnMainSync {
            app.store.account = signIn
            app.api.account = signIn
            // One demo add-on (and a title catalogue on the same fake server), for the film page and Sources screens.
            app.cinemetaBase = "$provider/cinemeta/".toHttpUrl()
            app.store.settings = app.store.settings.copy(
                setupDone = true, startScreen = "home", startOnLastChannel = false, addonUrls = listOf("$provider/addon-gallery"),
            )
            app.store.profiles = listOf(profile)
            app.store.lastProfileId = profile.id
            app.store.parentPin = null
            app.session.profile = profile
            app.session.autoStartDone = true
            app.ui = UiState()
        }
        runBlocking { withTimeout(45_000) { app.catalog.load(force = true) } }
        instrumentation.runOnMainSync {
            // Made-up scores for the made-up demo films, saved as if MDBList had answered, so the ratings row shows
            // without a key and without any request. The "key" is a placeholder that is never sent anywhere.
            val saved = System.currentTimeMillis()
            app.store.settings = app.store.settings.copy(ratingsKey = "demo-placeholder")
            for (movie in app.catalog.movies.take(3000)) {
                app.ratings.cache.put(
                    "m:${movie.id}",
                    dev.relay.tv.data.Score(
                        critics = 96, audience = 90, fetched = saved, year = 2019, imdb = 7.4,
                        others = mapOf("tmdb" to 75, "trakt" to 75, "letterboxd" to 74, "metacritic" to 79),
                    ),
                )
            }
        }
        instrumentation.runOnMainSync {
            val now = System.currentTimeMillis()
            for ((index, movie) in app.catalog.movies.take(3).withIndex()) {
                app.store.record(
                    profile.id, WatchEntry(
                        "movie:${movie.id}", "movie", movie.name, movie.year, movie.poster,
                        streamId = movie.id.toString(), ext = "mp4",
                        position = (index + 1) * 720_000L, duration = 5_400_000L, updated = now - index * 1_000,
                    ),
                )
            }
            app.catalog.channels.take(6).forEach { channel ->
                app.store.record(
                    profile.id, WatchEntry(
                        "live:${channel.id}", "live", channel.name, image = channel.logo,
                        streamId = channel.id.toString(), ext = "ts", updated = now,
                    ),
                )
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val series = app.catalog.series.first { app.catalog.restrictions(app.session.restrict(app.store.settings)).allowsTitle(true, it.id) }
                app.ratings.cache.put(
                    "s:${series.id}",
                    dev.relay.tv.data.Score(
                        critics = 96, audience = 90, fetched = System.currentTimeMillis(),
                        imdb = 7.4, others = mapOf("tmdb" to 75, "letterboxd" to 74),
                    ),
                )
                val nav = Nav(Route.SeriesDetail(series))
                activity.setContent {
                    RelayTheme {
                        CompositionLocalProvider(LocalNav provides nav) { SeriesDetailScreen(series) }
                    }
                }
            }
            checkRatingsVisible()
            capture(folder, "series-ratings-$layout", settleMs = 300)
            // The phone test checks the episode picker using Compose scroll actions.
            // Preserve the TV gallery's remote navigation path without synthetic rail scrolling.
            if (layout == "phone") {
                step("opening Episode 2 sources")
                compose.onNodeWithTag("series-details").performScrollToKey("sd:episodes")
                compose.onNodeWithTag("episode-row").performScrollToIndex(1)
                compose.onNodeWithTag("episode-sources:2").performScrollTo().performClick()
                waitFor("Sources · S1 E2")
                assertUnclippedSourceHeading()
                capture(folder, "episode-sources-$layout", settleMs = 300)
                compose.onNodeWithTag("sources_list").performScrollToIndex(4)
                assertUnclippedSourceHeading()
                capture(folder, "episode-sources-scrolled-$layout", settleMs = 300)
                compose.onNodeWithText("Close").performClick()
                compose.onNodeWithTag("series-details").performScrollToKey("sd:info")
            }
            waitFor("Download…")
            compose.onNodeWithText("Download…").performScrollTo().performClick()
            waitFor("One episode")
            capture(folder, "series-download-$layout")
            compose.onNodeWithText("Whole season").performClick()
            waitFor("Back")
            compose.onNodeWithText("Back").performClick()
            compose.onNodeWithText("One episode").performClick()
            waitFor("Available to download", substring = true)
            compose.onNodeWithText("Back").performClick()
            compose.onNodeWithText("Cancel").performClick()
            assertTrue(dev.relay.tv.data.DownloadCenter.list().isEmpty())
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val access = app.catalog.restrictions(app.session.restrict(app.store.settings))
                val movie = app.catalog.movies.take(3000).first { access.allowsTitle(false, it.id) }
                val nav = Nav(Route.MovieDetail(movie))
                activity.setContent {
                    RelayTheme {
                        CompositionLocalProvider(LocalNav provides nav) { MovieDetailScreen(movie) }
                    }
                }
            }
            checkRatingsVisible()
            capture(folder, "movie-ratings-$layout", settleMs = 300)
        }
        if (layout == "phone") {
            ActivityScenario.launch(MainActivity::class.java).use {
                waitFor("View details")
                waitFor("Continue watching")
                waitFor("left", substring = true)
                capture(folder, "home-phone", settleMs = 500)
            }
        }
        if (layout == "tv") {
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                waitFor("Continue watching")
                waitFor("left", substring = true)
                compose.waitUntil(timeoutMillis = 5_000) { NativeFocus.key?.startsWith("cw:movie:") == true }
                val originalCard = NativeFocus.key
                check(originalCard?.startsWith("cw:movie:") == true) { "Expected focus on a Continue watching card" }
                val hero = "hero:" + requireNotNull(originalCard).removePrefix("cw:movie:")
                compose.onNodeWithTag(hero).assertIsDisplayed()
                val heroBeforeRail = compose.onNodeWithTag(hero).fetchSemanticsNode().boundsInRoot
                capture(folder, "home", settleMs = 300)
                device.pressDPadLeft()
                compose.waitUntil(timeoutMillis = 5_000) { NativeFocus.key != originalCard }
                waitFor("Settings")
                assertEquals("The sidebar overlay must leave the hero viewport in place", heroBeforeRail,
                    compose.onNodeWithTag(hero).fetchSemanticsNode().boundsInRoot)
                capture(folder, "home-rail-expanded", settleMs = 300)
                device.pressDPadRight()
                compose.waitUntil(timeoutMillis = 5_000) { NativeFocus.key == originalCard }
                compose.onNodeWithTag(hero).assertIsDisplayed()
                // A remote that never repeats should open the menu before release.
                val down = android.os.SystemClock.uptimeMillis()
                fun send(action: Int) = scenario.onActivity {
                    it.dispatchKeyEvent(android.view.KeyEvent(down, android.os.SystemClock.uptimeMillis(),
                        action, android.view.KeyEvent.KEYCODE_DPAD_CENTER, 0))
                }
                send(android.view.KeyEvent.ACTION_DOWN)
                try {
                    waitFor("Remove from Continue watching")
                } finally {
                    send(android.view.KeyEvent.ACTION_UP)
                }
                compose.onNodeWithText("Remove from Continue watching").performScrollTo().performClick()
                compose.waitUntil(timeoutMillis = 5_000) { NativeFocus.key == "rm:cancel" }
                device.pressDPadLeft()
                compose.waitUntil(timeoutMillis = 5_000) { NativeFocus.key == "rm:ok" }
                val removeAction = hasText("Remove") and hasClickAction() and androidx.compose.ui.test.isFocused()
                compose.onNode(removeAction).assertIsDisplayed()
                    .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { activate ->
                        check(activate()) { "The focused Remove action must accept confirmation" }
                    }
                val dismissal = "continue:${originalCard?.removePrefix("cw:")}"
                compose.waitUntil(timeoutMillis = 5_000) { app.store.dismissed(profile.id).containsKey(dismissal) }
                val previousIndex = app.catalog.movies.take(3).indexOfFirst { "cw:movie:${it.id}" == originalCard }
                check(previousIndex >= 0) { "Expected a seeded Continue watching card" }
                val remaining = app.catalog.movies.take(3).filterIndexed { index, _ -> index != previousIndex }
                val expected = "cw:movie:${remaining[previousIndex.coerceAtMost(remaining.lastIndex)].id}"
                val deadline = android.os.SystemClock.elapsedRealtime() + 5_000L
                while (NativeFocus.key != expected && android.os.SystemClock.elapsedRealtime() < deadline) {
                    Thread.sleep(50)
                }
                assertEquals("Removal must land on the neighboring Continue watching card", expected, NativeFocus.key)
                assertTrue("A visible control must hold focus after removal", device.hasObject(By.focused(true)))
                capture(folder, "home-after-removal", settleMs = 300)
                scenario.onActivity { app.ui.tab = 1 }
                // The chip row can start scrolled past its first chip ("Guide grid") on a TV.
                waitFor("All", substring = false)
                focusOn("All", substring = false)
                capture(folder, "live-tv", settleMs = 300)
                scenario.onActivity { app.ui.liveGrid = true }
                waitFor("Programme ", substring = true)
                focusOn("Programme ")
                capture(folder, "guide", settleMs = 300)
                scenario.onActivity { app.ui.tab = 2 }
                waitFor("Recently added")
                focusOn("Browse all")
                capture(folder, "movies", settleMs = 300)
                scenario.onActivity { app.ui.tab = 3 }
                waitFor("Recently added")
                focusOn("Browse all")
                capture(folder, "series", settleMs = 300)
                scenario.onActivity { app.ui.tab = 5 }
                waitFor("About & diagnostics")
                focusOn("Playback & subtitles")
                capture(folder, "settings", settleMs = 300)
                // The film page and Sources screens are extras: if one fails, the rest of the gallery still gets made.
                try {
                    captureSources(scenario, folder)
                } catch (e: Throwable) {
                    android.util.Log.w("RelayTest", "Sources screenshots skipped: $e")
                    repeat(3) { device.pressBack(); Thread.sleep(400) }
                }
                captureKidsGallery(scenario, folder)
            }
        }
        instrumentation.runOnMainSync {
            app.session.profile = profile
            app.pendingPlay = PlayRequest(
                profile.id, listOf(PlayItem("movie:100001", "movie", demoTitle, "2026", streamId = "100001", ext = "ts")), 0,
            )
        }
        ActivityScenario.launch(PlayerActivity::class.java).use { scenario ->
            var paused = false
            for (tryNumber in 0 until 150) {
                scenario.onActivity { activity ->
                    val view = checkNotNull(findPlayer(activity.window.decorView))
                    // After the stream info that flashes at the start has gone, so the controls are clear.
                    if (view.player?.isPlaying == true && (view.player?.currentPosition ?: 0) >= 7_000L) {
                        view.player?.pause()
                        view.showController()
                        paused = true
                    }
                }
                if (paused) break
                Thread.sleep(200)
            }
            assertTrue("The demo movie must play", paused)
            assertTrue("The paused title should appear", device.wait(Until.hasObject(By.textStartsWith(demoTitle)), 5_000))
            capture(folder, if (layout == "tv") "player-paused" else "phone-paused", settleMs = 400)
            try {
                captureAudioAndStats(layout.orEmpty(), folder)
            } catch (e: Throwable) {
                android.util.Log.w("RelayTest", "Audio and stats screenshots skipped: $e")
            }
        }
    }

    private fun step(message: String) {
        android.util.Log.i("RelayTest", message)
    }

    /**
     * Puts focus on the first item showing [label] (or, with no label, the first focusable item on the page), so the
     * sidebar folds away and the page isn't covered when captured. Rows are rebuilt a few seconds after a page opens
     * and that drops focus back to the sidebar, so the page is given time to settle, and focus is asked for again
     * until the focus probe shows a page item still holding it. Falls back to the remote's keys.
     */
    private fun focusOn(label: String?, substring: Boolean = true, settleMs: Long = 5_000, minTop: Float = 0f) {
        val instr = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        instr.setInTouchMode(false)
        Thread.sleep(settleMs)
        val focusableNode = androidx.compose.ui.test.SemanticsMatcher("focusable") {
            it.config.contains(androidx.compose.ui.semantics.SemanticsActions.RequestFocus)
        }
        val railWidthPx = dev.relay.tv.ui.Sidebar.COLLAPSED.value * app.resources.displayMetrics.density
        val pageItem = androidx.compose.ui.test.SemanticsMatcher("a focusable item on the page") {
            it.config.contains(androidx.compose.ui.semantics.SemanticsActions.RequestFocus) && it.boundsInRoot.left >= railWidthPx && it.boundsInRoot.top >= minTop
        }
        fun focusedOnPage(): Boolean = runCatching {
            compose.onAllNodes(androidx.compose.ui.test.isFocused()).fetchSemanticsNodes().any { it.boundsInRoot.left >= railWidthPx }
        }.getOrDefault(false)
        repeat(5) { attempt ->
            instr.setInTouchMode(false)
            try {
                val target = if (label != null) {
                    val labeled = compose.onAllNodes(hasText(label, substring = substring) and focusableNode)
                    if (labeled.fetchSemanticsNodes().isNotEmpty()) labeled.onFirst()
                    else compose.onAllNodes(hasText(label, substring = substring)).onFirst()
                } else {
                    compose.onAllNodes(pageItem).onFirst()
                }
                target.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus) { it() }
            } catch (e: Throwable) {
                try {
                    compose.onAllNodes(pageItem).onFirst()
                        .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus) { it() }
                } catch (e2: Throwable) {
                    android.util.Log.w("RelayTest", "focusOn(\"$label\"): $e2")
                    leaveSidebar()
                }
            }
            Thread.sleep(1_500)
            val first = NativeFocus.key
            if (first != null && first != NativeFocus.NO_KEY && focusedOnPage()) {
                Thread.sleep(1_500)
                if (NativeFocus.key == first && focusedOnPage()) {
                    step("focused \"$label\" ($first) after ${attempt + 1} tries")
                    return
                }
            }
            if (NativeFocus.key == NativeFocus.NO_KEY || !focusedOnPage()) {
                leaveSidebar()
            }
        }
        throw AssertionError("focusOn(\"$label\") did not hold on page (probe: ${NativeFocus.key}, focusedOnPage: ${focusedOnPage()})")
    }

    /** Moves focus out of the expanded sidebar into the page with the remote's keys (the fallback). */
    private fun leaveSidebar() {
        repeat(3) {
            // Left reaches the sidebar's current item (no key then); Right goes into the page.
            repeat(4) { device.pressDPadLeft(); Thread.sleep(150) }
            Thread.sleep(400)
            device.pressDPadRight()
            Thread.sleep(1_000)
            val key = NativeFocus.key
            if (key != null && key != NativeFocus.NO_KEY) {
                Thread.sleep(600)
                return
            }
        }
    }

    /** A film page with its Sources button, Choose a source, and one copy's details (the "i"). */
    private fun captureSources(scenario: ActivityScenario<MainActivity>, folder: java.io.File) {
        scenario.onActivity { app.ui.tab = 2 }
        waitFor("Recently added")
        focusOn("Browse all")
        // Click the first poster: the first clickable item below the chips and the "Recently added" title.
        val poster = androidx.compose.ui.test.SemanticsMatcher("a poster") {
            it.config.contains(androidx.compose.ui.semantics.SemanticsActions.OnClick) &&
                it.boundsInRoot.left > 450f && it.boundsInRoot.top >= 600f
        }
        compose.waitUntil(timeoutMillis = 15_000) { compose.onAllNodes(poster).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(poster).onFirst().performClick()
        step("poster clicked")
        waitFor("Sources", substring = true)
        // Give the film this page shows an age certificate (the demo films have none), then open it again so the page reads it.
        try {
            fun texts(n: androidx.compose.ui.semantics.SemanticsNode): List<String> =
                (if (n.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Text)) n.config[androidx.compose.ui.semantics.SemanticsProperties.Text].map { it.text } else emptyList()) +
                    n.children.flatMap { texts(it) }
            val seen = texts(compose.onRoot().fetchSemanticsNode())
            val titles = app.catalog.movies.associateBy { dev.relay.tv.data.TitleParts.parse(it.name).title.lowercase() }
            // The page's own film and the posters under it all get one, since the heading can't be told apart by text alone.
            val films = seen.mapNotNull { titles[it.lowercase()] }.distinctBy { it.id }
            if (films.isNotEmpty()) {
                instrumentation.runOnMainSync {
                    for (film in films) {
                        app.catalog.learnTitleMeta("m:${film.id}", "en", cert = "PG-13", genres = listOf("Drama"), categoryName = app.catalog.vodCatName(film.categoryId))
                    }
                }
                step("certificate set for ${films.size} film(s); opening the page again")
                device.pressBack()
                Thread.sleep(1_500)
                compose.waitUntil(timeoutMillis = 15_000) { compose.onAllNodes(poster).fetchSemanticsNodes().isNotEmpty() }
                compose.onAllNodes(poster).onFirst().performClick()
                waitFor("Sources", substring = true)
            }
        } catch (e: Throwable) {
            android.util.Log.w("RelayTest", "certificate not set: $e")
        }
        // The look-up asks the title catalogue, then the add-on (up to 20 s); the button says "Sources…" until done.
        try {
            compose.waitUntil(timeoutMillis = 40_000) { compose.onAllNodes(hasText("Sources (", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            android.util.Log.w("RelayTest", "the Sources button never showed a count")
        }
        val label = try {
            compose.onAllNodes(hasText("Sources", substring = true)).onFirst().fetchSemanticsNode()
                .config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString("")
        } catch (e: Throwable) {
            "?"
        }
        step("film page shown; Sources button says \"$label\"")
        Thread.sleep(800)
        capture(folder, "movie-detail")
        compose.onAllNodes(hasText("Sources", substring = true)).onFirst().performClick()
        waitFor("Choose a source")
        capture(folder, "sources", settleMs = 900)
        step("sources shown")
        compose.onAllNodesWithText("i").onFirst().performClick()
        waitFor("Release")
        capture(folder, "source-details", settleMs = 600)
        step("details shown")
        // Back out of the details and the list until only the film page is left.
        repeat(4) {
            if (compose.onAllNodes(hasText("Choose a source")).fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodes(hasText("Release")).fetchSemanticsNodes().isNotEmpty()
            ) {
                device.pressBack(); Thread.sleep(700)
            }
        }
        captureThumbsAndDownloads(scenario, folder)
    }

    /** The Rate choices on the film page, then a real download from the demo provider and the Downloads screen. */
    private fun captureThumbsAndDownloads(scenario: ActivityScenario<MainActivity>, folder: java.io.File) {
        // The emulator has no USB drive, and a TV saves downloads only to one: let this run use its own storage.
        dev.relay.tv.data.DownloadCenter.allowOwnStorageForTest = true
        try {
            compose.onAllNodes(hasText("Rate")).onFirst().performClick()
            waitFor("How was it?")
            capture(folder, "thumbs", settleMs = 600)
            step("thumbs shown")
            device.pressBack()
            Thread.sleep(600)
        } catch (e: Throwable) {
            android.util.Log.w("RelayTest", "Thumbs screenshot skipped: $e")
        }
        try {
            compose.onAllNodes(hasText("Download")).onFirst().performClick()
            // With sources set up, Download first asks where from (Plan 12): the provider's copy, as before.
            runCatching {
                compose.waitUntil(timeoutMillis = 3_000) { compose.onAllNodes(hasText("Provider copy")).fetchSemanticsNodes().isNotEmpty() }
                compose.onAllNodes(hasText("Provider copy")).onFirst().performClick()
            }
            step("download started")
            compose.waitUntil(timeoutMillis = 60_000) { dev.relay.tv.data.DownloadCenter.list().any { it.done } }
            step("download finished")
            device.pressBack() // the film page, back to Movies
            Thread.sleep(900)
            scenario.onActivity { app.ui.tab = 7 }
            waitFor("Ready to watch", substring = true)
            focusOn("Ready to watch", settleMs = 1_500)
            capture(folder, "downloads", settleMs = 400)
        } catch (e: Throwable) {
            android.util.Log.w("RelayTest", "Downloads screenshot skipped: $e")
            repeat(2) { device.pressBack(); Thread.sleep(400) }
        }
    }

    /** The player's Options panel (two audio tracks), then Stats for nerds over the paused picture. */
    private fun captureAudioAndStats(layout: String, folder: java.io.File) {
        val tv = layout == "tv"
        if (tv) device.pressMenu() else device.findObject(By.text("Options"))?.click()
        waitFor("Stats for nerds")
        step("audio panel shown")
        if (!tv) {
            compose.onNodeWithText("Switch source").performScrollTo().performClick()
            waitFor("Sources")
            capture(folder, "player-sources-$layout", settleMs = 300)
            compose.onNodeWithText("Close").performClick()
            waitFor("Stats for nerds")
        }
        capture(folder, if (tv) "audio-info" else "phone-audio-info", settleMs = 600)
        compose.onNodeWithText("Stats for nerds").performScrollTo().performClick()
        Thread.sleep(600)
        compose.onNodeWithText("Close").performClick() // the stats stay on
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText("Close")).fetchSemanticsNodes().isEmpty() }
        step("audio panel gone")
        Thread.sleep(1_000)
        capture(folder, if (tv) "stats-for-nerds" else "phone-stats-for-nerds", settleMs = 300)
        step("stats shown")
    }

    private fun captureKidsGallery(scenario: ActivityScenario<MainActivity>, folder: java.io.File) {
        val titles = app.catalog.movies.filter { movie ->
            movie.categoryId !in app.catalog.adultCats &&
                !KidsAge.categoryCues(app.catalog.vodCatName(movie.categoryId)).blocked
        }.take(4)
        val unrated = titles.first()
        val teen = Profile("gallery-teen", "Teen demo", kids = true, birthYear = KidsAge.currentYear() - 15)
        val approval = KidsApprovals.titleKey(TitleVersions.groupKey(false, unrated.name, unrated.year, unrated.tmdbId))
        val child = Profile("gallery-child", "Kids demo", kids = true, birthYear = KidsAge.currentYear() - 4, kidsApproved = listOf(approval))
        val sibling = child.copy(id = "gallery-sibling", name = "Sibling demo", kidsApproved = emptyList())
        scenario.onActivity {
            for ((movie, rating) in titles.zip(listOf("NR", "G", "12+", "PG-13"))) {
                app.catalog.learnTitleMeta("m:${movie.id}", isoCode = null, cert = rating, deferNotify = true)
            }
            app.catalog.commitMetaUpdates()
            app.store.profiles = listOf(profile, teen, child, sibling)
            app.session.profile = teen
            app.ui.tab = 2
        }
        waitFor("For teens (13–17)")
        device.pressDPadRight() // Move focus out of the expanded sidebar so the row labels stay visible.
        compose.waitUntil(timeoutMillis = 5_000) { NativeFocus.key != NativeFocus.NO_KEY }
        for (group in KidsAge.GROUPS.asReversed()) {
            compose.onNodeWithTag("browse-rows").performScrollToKey("row:age:${group.id}")
            waitFor(group.label)
            capture(folder, "kids-${group.id}", settleMs = 300)
        }
        scenario.onActivity { app.session.profile = child }
        waitFor("For kids (0–9)")
        assertTrue(app.catalog.restrictions(true).allowsTitle(false, unrated.id))
        scenario.onActivity { app.session.profile = sibling }
        waitFor("For kids (0–9)")
        assertTrue(!app.catalog.restrictions(true).allowsTitle(false, unrated.id))
        scenario.onActivity { activity ->
            app.session.profile = child
            assertTrue("The child should be able to open the individually approved NR title",
                Playback.movie(activity, unrated, "ts", 0))
        }
        try {
            repeat(60) {
                var playing = false
                instrumentation.runOnMainSync {
                    val player = PlayerActivity.current?.get()
                    playing = player != null &&
                        (findPlayer(player.window.decorView)?.player?.currentPosition ?: 0L) >= 1_000L
                }
                if (playing) return
                Thread.sleep(200)
            }
            throw AssertionError("The child should be able to play the individually approved NR title")
        } finally {
            instrumentation.runOnMainSync { PlayerActivity.current?.get()?.finish() }
        }
    }

    private fun assertUnclippedSourceHeading() {
        val heading = compose.onNodeWithText("Sources · S1 E2").assertIsDisplayed()
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        heading.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { getLayout ->
            check(getLayout(layouts) && layouts.isNotEmpty())
        }
        assertTrue("The source heading must fit without ellipsis", layouts.none { it.hasVisualOverflow })
    }

    private fun checkRatingsVisible() {
        for (rating in listOf("7.4", "96%", "90%", "3.7")) {
            waitFor(rating)
            compose.onNodeWithText(rating).assertIsDisplayed()
        }
    }

    private fun waitFor(label: String, substring: Boolean = false) {
        try {
            compose.waitUntil(timeoutMillis = 30_000) {
                compose.onAllNodes(hasText(label, substring = substring)).fetchSemanticsNodes().isNotEmpty()
            }
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("The TV screen did not show $label", e)
        }
    }

    private fun capture(folder: java.io.File, name: String, settleMs: Long = 1_700) {
        Thread.sleep(settleMs)
        val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        folder.resolve("$name.jpg").outputStream().use { output ->
            assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 93, output))
        }
        bitmap.recycle()
    }

    private fun findPlayer(view: View): PlayerView? {
        if (view is PlayerView) return view
        if (view is ViewGroup) for (index in 0 until view.childCount) {
            findPlayer(view.getChildAt(index))?.let { return it }
        }
        return null
    }
}
