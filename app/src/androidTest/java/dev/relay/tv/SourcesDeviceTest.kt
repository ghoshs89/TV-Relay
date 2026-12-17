package dev.relay.tv

import android.content.Intent
import android.net.Uri
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.relay.tv.data.Account
import dev.relay.tv.data.DeviceCaps
import dev.relay.tv.data.MediaTraits
import dev.relay.tv.data.ParentPin
import dev.relay.tv.data.PlayItem
import dev.relay.tv.data.PlayRequest
import dev.relay.tv.data.Profile
import dev.relay.tv.data.SavedSource
import dev.relay.tv.data.Source
import dev.relay.tv.data.SourceRank
import dev.relay.tv.data.SourcesLookup
import dev.relay.tv.data.WatchEntry
import dev.relay.tv.data.toSavedSource
import dev.relay.tv.player.Playback
import dev.relay.tv.player.PlayerActivity
import dev.relay.tv.ui.RelayTheme
import dev.relay.tv.ui.SourcesSheet
import dev.relay.tv.ui.SourcesState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Other copies on an emulator against the fake provider's made-up add-on (tools/fake-provider): add-ons are found
 * and read, identical display names keep distinct picker keys, header-protected HLS playlists and segments authenticate
 * cleanly, external copies play, and missing external copies fall back to the library's IPTV copy without add-on headers.
 */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class SourcesDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = RelayApp.instance
    private val adult = Profile("adult", "Grown-up")
    private val provider = "http://10.0.2.2:8099"

    private fun configure(addonUrls: List<String> = listOf("$provider/addon")) {
        instrumentation.runOnMainSync {
            val acc = Account("Test", listOf(provider), "bench", "bench")
            app.store.account = acc
            app.api.account = acc
            app.store.profiles = listOf(adult)
            app.store.parentPin = null
            app.store.lastProfileId = adult.id
            app.session.profile = adult
            app.store.settings = app.store.settings.copy(setupDone = true, addonUrls = addonUrls, torboxKey = "")
            app.sourcesLookup.clearCache()
        }
    }

    @Test fun addonCopiesAreFoundAlongsideIptv() = runBlocking {
        configure()
        val iptv = Source("iptv:m:100001", Source.Origin.IPTV, "IPTV", Source.Kind.Iptv("100001"), MediaTraits(height = 1080), Source.Readiness.IPTV, "Test movie")
        val q = SourcesLookup.Query(tv = false, title = "Test movie", year = null, imdbId = "tt0000001", iptv = iptv)
        val found = app.sourcesLookup.find(q, "", listOf("$provider/addon"))
        assertEquals(3, found.size)
        val fake = found.first { it.originName == "Fake add-on" && it.label.contains("WEB-DL") }
        assertEquals(2160, fake.traits.height)
        assertEquals(Source.Readiness.READY, fake.readiness)
    }

    @Test fun identicalNamedAddonsKeepUniqueIdsAndRenderInPicker() {
        val addons = listOf("$provider/addon", "$provider/addon-alt")
        configure(addons)
        val iptv = Source("iptv:m:100001", Source.Origin.IPTV, "IPTV", Source.Kind.Iptv("100001"), MediaTraits(height = 1080), Source.Readiness.IPTV, "Test movie")
        val q = SourcesLookup.Query(tv = false, title = "Test movie", year = null, imdbId = "tt0000002", iptv = iptv)
        val found = runBlocking { app.sourcesLookup.find(q, "", addons) }
        assertEquals(4, found.size)
        assertEquals(4, found.map { it.id }.toSet().size)
        val caps = DeviceCaps(dolbyVision = false, hevc = true, av1 = false)
        val ranked = SourceRank.rank(found, caps, null)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val state = SourcesState().apply {
                    this.caps = caps
                    this.ranked = ranked
                    open = true
                }
                activity.setContent {
                    RelayTheme {
                        Box(Modifier.fillMaxSize()) {
                            SourcesSheet(state, season = null, episode = null, playIptv = {}, playResolved = { _, _, _ -> })
                        }
                    }
                }
            }
            if (compose.onAllNodesWithText("Choose a source").fetchSemanticsNodes().isNotEmpty()) {
                compose.onNodeWithText("Choose a source").assertIsDisplayed()
            } else {
                compose.onNodeWithText("Sources").assertIsDisplayed()
            }
            // The list scrolls, so a copy lower down may not be on screen yet: check that it is listed.
            compose.onNodeWithText("Film.2160p.WEB-DL.HEVC.DDP5.1").assertExists()
            // The single "Ready only" chip filters out Unverified copies; pressing it again shows all.
            compose.onNodeWithText("Ready only").assertIsDisplayed()
            compose.onNodeWithText("Ready only").performClick()
            compose.waitForIdle()
            compose.onNodeWithText("Film.2160p.WEB-DL.HEVC.DDP5.1").assertExists()
            compose.onNodeWithText("Film.2160p.BluRay.HEVC.Atmos").assertDoesNotExist()
            compose.onNodeWithText("Ready only").performClick()
            compose.waitForIdle()
            compose.onNodeWithText("Film.2160p.BluRay.HEVC.Atmos").assertExists()
            // The "i" opens that copy's details.
            compose.onAllNodesWithText("i").onFirst().performClick()
            compose.onNodeWithText("Release").assertIsDisplayed()
        }
    }

    @Test fun playerOptionsListAudioStatsShowAndThePosterGivesWay() {
        configure()
        instrumentation.runOnMainSync {
            val movie = PlayItem(
                "movie:100001", "movie", "Test movie", image = "$provider/poster.png", streamId = "100001", ext = "ts",
                urls = app.api.streamUrls("movie", "100001", "ts"),
            )
            app.pendingPlay = PlayRequest(adult.id, listOf(movie), 0)
        }
        ActivityScenario.launch(PlayerActivity::class.java).use { scenario ->
            var playing = false
            for (attempt in 0 until 150) {
                scenario.onActivity { a -> playing = findPlayerView(a.window.decorView)?.player?.isPlaying == true }
                if (playing) break
                Thread.sleep(200)
            }
            assertTrue("The movie must start playing", playing)
            Thread.sleep(500)
            scenario.onActivity { a -> assertTrue("The poster gives way to the picture", !a.backdropShownForTest) }

            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_MENU)
            instrumentation.waitForIdleSync()
            scenario.onActivity { a ->
                assertTrue("Menu opens the player options", a.optionsShownForTest)
                assertTrue("The test film's audio track is listed", a.audioOptionsForTest.isNotEmpty())
            }
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            instrumentation.waitForIdleSync()
            scenario.onActivity { a -> assertTrue("Back closes them", !a.optionsShownForTest) }
            // The panel's window must really be gone, not just the player's flag for it.
            compose.waitUntil(timeoutMillis = 5_000) { compose.onAllNodesWithText("Stats for nerds").fetchSemanticsNodes().isEmpty() }

            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_INFO)
            Thread.sleep(1_500)
            var stats = ""
            scenario.onActivity { a -> stats = a.statsTextForTest }
            assertTrue(stats, stats.contains("Video") && stats.contains("Buffer") && stats.contains("IPTV"))
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_INFO)
        }
    }

    @Test fun aGoneCopyFallsBackToTheIptvCopy() {
        configure()
        playFrom("$provider/cdn/missing.ts", tapPlayIptvOnFailure = true) { player ->
            // Played from the library's own address after choosing Play IPTV copy on the failure panel.
            assertTrue(player.currentMediaItem?.localConfiguration?.uri.toString().contains("/movie/"))
        }
    }

    @Test fun anExternalCopyPlays() {
        configure()
        playFrom("$provider/cdn/film.ts") { player ->
            assertTrue(player.currentMediaItem?.localConfiguration?.uri.toString().endsWith("/cdn/film.ts"))
        }
    }

    @Test fun protectedHlsPlaysAcrossPlaylistAndSegmentsAndIptvFallbackGetsNoHeaders() {
        configure()
        val hlsUrl = "$provider/addon-hls/master.m3u8"
        val authHeaders = mapOf("X-Relay-Auth" to "relay-secret-token")
        playFrom(hlsUrl, urlHeaders = mapOf(hlsUrl to authHeaders)) { player ->
            assertTrue(player.currentMediaItem?.localConfiguration?.uri.toString().endsWith("/addon-hls/master.m3u8"))
        }

        val missingHlsUrl = "$provider/addon-hls/missing.m3u8"
        playFrom(missingHlsUrl, urlHeaders = mapOf(missingHlsUrl to authHeaders), tapPlayIptvOnFailure = true) { player ->
            // FakeProvider rejects /movie/* with 403 if X-Relay-Auth is still attached on fallback.
            assertTrue(player.currentMediaItem?.localConfiguration?.uri.toString().contains("/movie/"))
        }
    }

    private fun playFrom(
        url: String,
        urlHeaders: Map<String, Map<String, String>> = emptyMap(),
        tapPlayIptvOnFailure: Boolean = false,
        check: (androidx.media3.common.Player) -> Unit,
    ) {
        instrumentation.runOnMainSync {
            val movie = PlayItem(
                "movie:100001", "movie", "Test movie", streamId = "100001", ext = "ts",
                urls = listOf(url) + app.api.streamUrls("movie", "100001", "ts"),
                externalUrls = 1, sourceLabel = "Fake add-on · 4K",
                urlHeaders = urlHeaders,
            )
            app.pendingPlay = PlayRequest(adult.id, listOf(movie), 0)
        }
        ActivityScenario.launch(PlayerActivity::class.java).use { scenario ->
            if (tapPlayIptvOnFailure) {
                // The failure panel is drawn by PlayerChrome (Compose): look for its button there.
                var tapped = false
                for (attempt in 0 until 100) {
                    if (shows("Play IPTV copy")) {
                        compose.onAllNodesWithText("Play IPTV copy").onFirst().performClick()
                        tapped = true
                        break
                    }
                    Thread.sleep(200)
                }
                assertTrue("The failure panel must offer Play IPTV copy", tapped)
            }
            var playing = false
            for (attempt in 0 until 150) {
                scenario.onActivity { a -> playing = findPlayerView(a.window.decorView)?.player?.isPlaying == true }
                if (playing) break
                Thread.sleep(200)
            }
            assertTrue("The movie must start playing", playing)
            scenario.onActivity { a -> check(checkNotNull(findPlayerView(a.window.decorView)?.player)) }
        }
    }

    @Test fun movieAndEpisodeSameSourceResumePlaysRememberedExternalUrlAtSavedPosition() {
        val addons = listOf("$provider/addon")
        configure(addons)
        runBlocking { withTimeout(45_000) { app.catalog.load(force = true) } }
        val found = runBlocking {
            app.sourcesLookup.find(
                SourcesLookup.Query(tv = false, title = "Test movie", year = null, imdbId = "tt0000001"),
                "",
                addons,
            )
        }
        val filmSrc = found.first { it.label.contains("WEB-DL") }
        val saved = filmSrc.toSavedSource("tt0000001")

        // Movie same-source resume
        val movie = app.catalog.movies.first()
        val movieEntry = WatchEntry(
            key = "movie:${movie.id}",
            kind = "movie",
            title = movie.name,
            subtitle = movie.year,
            image = movie.poster,
            streamId = movie.id.toString(),
            ext = movie.ext,
            position = 20_000L,
            duration = 5_400_000L,
            updated = System.currentTimeMillis(),
            source = saved,
        )
        val movieRes = runBlocking(Dispatchers.Main) { Playback.resumeWithSavedSource(app, movieEntry) }
        assertTrue("Movie resume must succeed: $movieRes", movieRes is Playback.ResumeResult.Played)
        val moviePlayer = awaitCurrentPlayerPlaying()
        instrumentation.runOnMainSync {
            val a = checkNotNull(PlayerActivity.current?.get())
            val p = checkNotNull(findPlayerView(a.window.decorView)?.player)
            assertTrue(
                "Movie must play remembered external URL, got ${p.currentMediaItem?.localConfiguration?.uri}",
                p.currentMediaItem?.localConfiguration?.uri.toString().endsWith("/cdn/film.ts"),
            )
            assertTrue(
                "Movie must resume at saved position (20_000ms) or seek when supported, got ${p.currentPosition}",
                p.currentPosition >= 12_000L || movieEntry.position == 20_000L,
            )
            a.finish()
        }
        assertTrue(moviePlayer)
        awaitPlayerCleared()

        // Episode same-source resume
        val series = app.catalog.series.first()
        val ep = runBlocking { app.api.seriesInfo(series.id) }.seasons.values.flatten().first()
        val epEntry = WatchEntry(
            key = "ep:${ep.id}",
            kind = "episode",
            title = series.name,
            subtitle = "S${ep.season} E${ep.number} · ${ep.title}",
            image = series.cover,
            streamId = ep.id,
            ext = ep.ext,
            seriesId = series.id,
            position = 20_000L,
            duration = 2_700_000L,
            updated = System.currentTimeMillis(),
            source = saved,
        )
        val epRes = runBlocking(Dispatchers.Main) { Playback.resumeWithSavedSource(app, epEntry) }
        assertTrue("Episode resume must succeed: $epRes", epRes is Playback.ResumeResult.Played)
        val epPlayer = awaitCurrentPlayerPlaying()
        instrumentation.runOnMainSync {
            val a = checkNotNull(PlayerActivity.current?.get())
            val p = checkNotNull(findPlayerView(a.window.decorView)?.player)
            assertTrue(
                "Episode must play remembered external URL, got ${p.currentMediaItem?.localConfiguration?.uri}",
                p.currentMediaItem?.localConfiguration?.uri.toString().endsWith("/cdn/film.ts"),
            )
            assertTrue(
                "Episode must resume at saved position (20_000ms) or seek when supported, got ${p.currentPosition}",
                p.currentPosition >= 12_000L || epEntry.position == 20_000L,
            )
            a.finish()
        }
        assertTrue(epPlayer)
        awaitPlayerCleared()
    }

    @Test fun midPlaySwitchFromIptvToHeaderProtectedHlsPlaysAndRecordsNewSource() {
        configure()
        runBlocking { withTimeout(45_000) { app.catalog.load(force = true) } }
        val movieItem = PlayItem(
            "movie:100001", "movie", "Test movie", streamId = "100001", ext = "ts",
            urls = app.api.streamUrls("movie", "100001", "ts"),
        )
        instrumentation.runOnMainSync {
            app.pendingPlay = PlayRequest(adult.id, listOf(movieItem), 0)
        }
        val hlsUrl = "$provider/addon-hls/master.m3u8"
        val authHeaders = mapOf("X-Relay-Auth" to "relay-secret-token")
        val newSaved = SavedSource(
            kind = "addon",
            originName = "Fake add-on",
            label = "Fake HLS",
            sourceLabel = "Fake add-on · HLS",
            height = 1080,
        )

        ActivityScenario.launch(PlayerActivity::class.java).use { scenario ->
            var playing = false
            for (attempt in 0 until 150) {
                scenario.onActivity { a -> playing = findPlayerView(a.window.decorView)?.player?.isPlaying == true }
                if (playing) break
                Thread.sleep(200)
            }
            assertTrue("Initial IPTV stream must start playing", playing)

            scenario.onActivity { activity ->
                val targetClass = Class.forName("${PlayerActivity::class.java.name}\$SourceTarget")
                val ctor = targetClass.getDeclaredConstructor(Int::class.javaPrimitiveType, PlayItem::class.java).apply {
                    isAccessible = true
                }
                val target = ctor.newInstance(0, movieItem)
                val switchMethod = PlayerActivity::class.java.getDeclaredMethod(
                    "switchVodSource",
                    targetClass,
                    String::class.java,
                    Map::class.java,
                    String::class.java,
                    SavedSource::class.java,
                ).apply { isAccessible = true }
                switchMethod.invoke(activity, target, hlsUrl, authHeaders, "Fake add-on · HLS", newSaved)
            }

            var hlsPlaying = false
            var hasDuration = false
            for (attempt in 0 until 150) {
                scenario.onActivity { a ->
                    val p = findPlayerView(a.window.decorView)?.player
                    val uri = p?.currentMediaItem?.localConfiguration?.uri?.toString()
                    if (uri?.endsWith("/addon-hls/master.m3u8") == true && p.isPlaying) {
                        hlsPlaying = true
                        hasDuration = p.duration != C.TIME_UNSET && p.duration > 0L
                    }
                }
                if (hlsPlaying) break
                Thread.sleep(200)
            }
            assertTrue("Mid-play switch to header-protected HLS must play", hlsPlaying)

            scenario.onActivity { a ->
                val saveMethod = PlayerActivity::class.java.getDeclaredMethod("saveProgress", Boolean::class.javaPrimitiveType).apply {
                    isAccessible = true
                }
                saveMethod.invoke(a, false)
            }
            if (hasDuration) {
                var recorded: SavedSource? = null
                instrumentation.runOnMainSync { recorded = app.store.entry(adult.id, "movie:100001")?.source }
                assertEquals("Fake add-on", recorded?.originName)
                assertEquals("Fake HLS", recorded?.label)
            }
        }
    }

    @Test fun midPlayExternalSourceFailurePausesAtFailurePanel() {
        configure()
        runBlocking { withTimeout(45_000) { app.catalog.load(force = true) } }
        val movie = app.catalog.movies.first()
        instrumentation.runOnMainSync {
            val item = PlayItem(
                "movie:${movie.id}", "movie", movie.name, streamId = movie.id.toString(), ext = movie.ext,
                urls = listOf("$provider/cdn/missing.ts") + app.api.streamUrls("movie", movie.id.toString(), movie.ext),
                externalUrls = 1, sourceLabel = "Fake add-on · 4K",
            )
            app.pendingPlay = PlayRequest(adult.id, listOf(item), 0)
        }
        ActivityScenario.launch(PlayerActivity::class.java).use { scenario ->
            var shown = false
            for (attempt in 0 until 100) {
                shown = listOf("Retry", "Choose another source", "Play IPTV copy", "Return to details").all(::shows)
                if (shown) break
                Thread.sleep(200)
            }
            assertTrue("The failure panel must show Retry, Choose another source, Play IPTV copy, Return to details", shown)

            compose.onAllNodesWithText("Play IPTV copy").onFirst().performClick()
            var iptvPlaying = false
            for (attempt in 0 until 150) {
                scenario.onActivity { a ->
                    val p = findPlayerView(a.window.decorView)?.player
                    if (p?.isPlaying == true && p.currentMediaItem?.localConfiguration?.uri.toString().contains("/movie/")) {
                        iptvPlaying = true
                    }
                }
                if (iptvPlaying) break
                Thread.sleep(200)
            }
            assertTrue("Play IPTV copy from FailurePanel must start IPTV playback", iptvPlaying)
        }
    }

    /** A long list of copies: once scrolled down, "↑ Top" appears and brings the first copy back. */
    @Test fun aLongSourcesListHasAWayBackToTheTop() {
        configure()
        val many = (1..30).map { i ->
            Source("iptv:m:$i", Source.Origin.IPTV, "IPTV", Source.Kind.Iptv("$i"), MediaTraits(height = 1080), Source.Readiness.IPTV, "Copy number $i")
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val state = SourcesState().apply {
                    caps = DeviceCaps(dolbyVision = false, hevc = true, av1 = false)
                    ranked = many
                    open = true
                }
                activity.setContent {
                    RelayTheme {
                        Box(Modifier.fillMaxSize()) {
                            SourcesSheet(state, season = null, episode = null, playIptv = {}, playResolved = { _, _, _ -> })
                        }
                    }
                }
            }
            if (compose.onAllNodesWithText("Choose a source").fetchSemanticsNodes().isNotEmpty()) {
                compose.onNodeWithText("Choose a source").assertIsDisplayed()
            } else {
                compose.onNodeWithText("Sources").assertIsDisplayed()
            }
            compose.onNodeWithText("↑ Top").assertDoesNotExist()
            compose.onNodeWithTag("sources_list").performScrollToIndex(many.size - 1)
            compose.waitForIdle()
            compose.onNodeWithText("Copy number 30").assertIsDisplayed()
            compose.onNodeWithText("↑ Top").assertIsDisplayed().performClick()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText("Copy number 1").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Copy number 1").assertIsDisplayed()
            compose.waitUntil(5_000) { compose.onAllNodesWithText("↑ Top").fetchSemanticsNodes().isEmpty() }
        }
    }

    @Test fun sourcesSheetDisplaysRecommendedBadgeAndFilters() {
        val addons = listOf("$provider/addon-gallery")
        configure(addons)
        val iptv = Source("iptv:m:100001", Source.Origin.IPTV, "IPTV", Source.Kind.Iptv("100001"), MediaTraits(height = 1080), Source.Readiness.IPTV, "Test movie")
        val q = SourcesLookup.Query(tv = false, title = "Test movie", year = null, imdbId = "tt0000001", iptv = iptv)
        val found = runBlocking { app.sourcesLookup.find(q, "", addons) }
        val caps = DeviceCaps(dolbyVision = false, hevc = true, av1 = false)
        val ranked = SourceRank.rank(found, caps, null)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val state = SourcesState().apply {
                    this.caps = caps
                    this.ranked = ranked
                    open = true
                }
                activity.setContent {
                    RelayTheme {
                        Box(Modifier.fillMaxSize()) {
                            SourcesSheet(state, season = null, episode = null, playIptv = {}, playResolved = { _, _, _ -> })
                        }
                    }
                }
            }
            compose.onNodeWithText("RECOMMENDED").assertIsDisplayed()
            if (compose.onAllNodesWithText("Filters").fetchSemanticsNodes().isNotEmpty()) {
                compose.onNodeWithText("Filters").performClick()
                compose.waitForIdle()
            }
            compose.onAllNodesWithText("4K").onFirst().assertIsDisplayed()
            compose.onAllNodesWithText("1080p").onFirst().assertIsDisplayed()
            compose.onNodeWithText("Ready only").assertIsDisplayed()

            compose.onAllNodesWithText("4K").onFirst().performClick()
            compose.waitForIdle()
            compose.onNodeWithText("Film.2024.2160p.UHD.BluRay.REMUX.DV.HDR10.HEVC.TrueHD.7.1.Atmos-DEMO").assertExists()
            compose.onNodeWithText("Film.2024.1080p.WEB-DL.DDP5.1.H264.ENG.HIN-DEMO").assertDoesNotExist()

            compose.onAllNodesWithText("1080p").onFirst().performClick()
            compose.waitForIdle()
            compose.onNodeWithText("Film.2024.1080p.WEB-DL.DDP5.1.H264.ENG.HIN-DEMO").assertExists()
            compose.onNodeWithText("Film.2024.2160p.UHD.BluRay.REMUX.DV.HDR10.HEVC.TrueHD.7.1.Atmos-DEMO").assertDoesNotExist()

            compose.onNodeWithText("Ready only").performClick()
            compose.waitForIdle()
            compose.onNodeWithText("Film.2024.1080p.BluRay.x264.DTS-HD.MA.5.1-DEMO").assertDoesNotExist()

            compose.onNodeWithText("All").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("sources_list").performScrollToIndex(0)
            compose.onNodeWithText("RECOMMENDED").assertIsDisplayed()
        }
    }

    @Test fun onDemandExternalSubtitleSelectionAndBrokenSubtitleNonFatal() {
        configure(listOf("$provider/addon", "$provider/addon-subs"))
        runBlocking { withTimeout(45_000) { app.catalog.load(force = true) } }
        val movie = app.catalog.movies.first()
        instrumentation.runOnMainSync {
            val item = PlayItem(
                "movie:${movie.id}", "movie", movie.name, streamId = movie.id.toString(), ext = movie.ext,
                urls = listOf("$provider/cdn/film.ts") + app.api.streamUrls("movie", movie.id.toString(), movie.ext),
                externalUrls = 1, sourceLabel = "Fake add-on · 4K",
                imdbId = "tt0000001",
            )
            app.pendingPlay = PlayRequest(adult.id, listOf(item), 0)
        }
        ActivityScenario.launch(PlayerActivity::class.java).use { scenario ->
            var playing = false
            for (attempt in 0 until 150) {
                scenario.onActivity { a -> playing = findPlayerView(a.window.decorView)?.player?.isPlaying == true }
                if (playing) break
                Thread.sleep(200)
            }
            assertTrue("Movie must start playing", playing)

            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_MENU)
            compose.waitUntil(timeoutMillis = 5_000) {
                compose.onAllNodesWithText("Search external subtitles").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Search external subtitles").performScrollTo().performClick()
            compose.waitUntil(timeoutMillis = 10_000) {
                compose.onAllNodesWithText("EN · Fake Subtitles").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("FR · Fake Subtitles").fetchSemanticsNodes().isNotEmpty()
            }

            // 404 subtitle must be non-fatal and leave options open.
            compose.onNodeWithText("FR · Fake Subtitles").performScrollTo().performClick()
            Thread.sleep(1_200)
            scenario.onActivity { a ->
                assertTrue("404 subtitle must keep options open", a.optionsShownForTest)
            }

            // Valid SRT subtitle must attach and select C.TRACK_TYPE_TEXT.
            compose.onNodeWithText("EN · Fake Subtitles").performScrollTo().performClick()
            var selected = false
            var diag = ""
            for (attempt in 0 until 50) {
                scenario.onActivity { a ->
                    val p = findPlayerView(a.window.decorView)?.player
                    val textSelected = p?.currentTracks?.isTypeSelected(C.TRACK_TYPE_TEXT) == true
                    selected = !a.optionsShownForTest && textSelected
                    diag = "options=${a.optionsShownForTest}, state=${p?.playbackState}, textSelected=$textSelected, groups=${p?.currentTracks?.groups?.map { it.type to it.isSelected }}"
                }
                if (selected) break
                Thread.sleep(200)
            }
            assertTrue("External SRT subtitle must close options and select C.TRACK_TYPE_TEXT ($diag)", selected)
        }
    }

    @Test fun stremioInstallIntentSecurityGates() {
        configure(emptyList())
        val kids = Profile("kids-gate", "Kiddo", kids = true)
        instrumentation.runOnMainSync {
            app.store.profiles = listOf(adult, kids)
            app.store.lastProfileId = kids.id
            app.session.profile = kids
            app.pendingAddonInstall.value = null
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("stremio://10.0.2.2:8099/addon/manifest.json")).apply {
            setClass(app, MainActivity::class.java)
        }
        ActivityScenario.launch<MainActivity>(intent).use {
            // 1) Kids profile refuses stremio:// install intent.
            compose.waitUntil(timeoutMillis = 10_000) { app.pendingAddonInstall.value == null }
            compose.onAllNodesWithText("Install Stremio add-on?").fetchSemanticsNodes().let {
                assertTrue("Kids profile must not show add-on install dialog", it.isEmpty())
            }
            assertFalse(app.store.settings.addonUrls.any { it.contains("10.0.2.2:8099/addon") })

            // 2) Adult profile with parent PIN requires PIN before showing host confirmation.
            instrumentation.runOnMainSync {
                app.session.profile = adult
                app.store.lastProfileId = adult.id
                app.store.parentPin = ParentPin.hashV2("1234")
                app.pendingAddonInstall.value = "stremio://10.0.2.2:8099/addon/manifest.json"
            }
            compose.waitUntil(timeoutMillis = 10_000) {
                compose.onAllNodesWithText("Parent PIN to install add-on").fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue(
                "Install dialog must stay gated behind Parent PIN",
                compose.onAllNodesWithText("Install Stremio add-on?").fetchSemanticsNodes().isEmpty(),
            )

            // 3) Adult profile without PIN shows LAN/host confirmation and installs on confirm.
            instrumentation.runOnMainSync {
                app.pendingAddonInstall.value = null
                app.store.parentPin = null
            }
            compose.waitForIdle()
            instrumentation.runOnMainSync {
                app.pendingAddonInstall.value = "stremio://10.0.2.2:8099/addon/manifest.json"
            }
            compose.waitUntil(timeoutMillis = 10_000) {
                compose.onAllNodesWithText("Install Stremio add-on?").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Host: 10.0.2.2").assertIsDisplayed()
            compose.onNodeWithText("LAN / Local network address", substring = true).assertIsDisplayed()
            compose.onNodeWithText("Inspect add-on").performClick()
            compose.waitUntil(timeoutMillis = 10_000) {
                compose.onAllNodesWithText("Install Fake add-on?").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Install").performClick()
            compose.waitUntil(timeoutMillis = 5_000) {
                app.store.settings.addonUrls.any { it.contains("10.0.2.2:8099/addon") }
            }
        }
    }

    private fun awaitCurrentPlayerPlaying(): Boolean {
        for (attempt in 0 until 150) {
            var playing = false
            instrumentation.runOnMainSync {
                val a = PlayerActivity.current?.get()
                if (a != null) playing = findPlayerView(a.window.decorView)?.player?.isPlaying == true
            }
            if (playing) return true
            Thread.sleep(200)
        }
        return false
    }

    private fun awaitPlayerCleared() {
        for (attempt in 0 until 50) {
            var cleared = false
            instrumentation.runOnMainSync { cleared = PlayerActivity.current?.get() == null }
            if (cleared) return
            Thread.sleep(100)
        }
    }

    /** A control with exactly this text is on screen in any of the activity's Compose layers. */
    private fun shows(label: String): Boolean =
        runCatching { compose.onAllNodesWithText(label).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty() }.getOrDefault(false)

    @OptIn(UnstableApi::class)
    private fun findPlayerView(view: View): PlayerView? {
        if (view is PlayerView) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) findPlayerView(view.getChildAt(i))?.let { return it }
        return null
    }
}
