package dev.relay.tv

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
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.relay.tv.data.Account
import dev.relay.tv.data.DeviceCaps
import dev.relay.tv.data.MediaTraits
import dev.relay.tv.data.PlayItem
import dev.relay.tv.data.PlayRequest
import dev.relay.tv.data.Profile
import dev.relay.tv.data.Source
import dev.relay.tv.data.SourceRank
import dev.relay.tv.data.SourcesLookup
import dev.relay.tv.player.PlayerActivity
import dev.relay.tv.ui.RelayTheme
import dev.relay.tv.ui.SourcesSheet
import dev.relay.tv.ui.SourcesState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Other copies on an emulator against the fake provider's made-up add-on (tools/fake-provider): add-ons are found
 * and read, identical display names keep distinct picker keys, header-protected HLS playlists and segments authenticate
 * cleanly, external copies play, and missing external copies fall back to the library's IPTV copy without add-on headers.
 */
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
            compose.onNodeWithText("Choose a source").assertIsDisplayed()
            compose.onNodeWithText("Film.2160p.WEB-DL.HEVC.DDP5.1").assertIsDisplayed()
            compose.onNodeWithText("Film.2160p.BluRay.HEVC.Atmos").assertIsDisplayed()
            // The legends name the colours and count them: "[TB+] Fake 4K" is Ready; "Fake Alt 4K" says nothing, so Unverified.
            assertTrue(compose.onAllNodesWithText("Ready").fetchSemanticsNodes().size == 1)
            assertTrue(compose.onAllNodesWithText("Unverified").fetchSemanticsNodes().size == 1)
            // Pressing a legend shows only those copies; pressing it again shows all.
            fun rows() = compose.onAllNodes(androidx.compose.ui.test.hasText("Film.", substring = true)).fetchSemanticsNodes().size
            val all = rows()
            assertTrue("The test copies should be listed", all >= 2)
            compose.onNodeWithText("Unverified").performClick()
            compose.waitForIdle()
            assertTrue("Unverified alone shows fewer copies than all (${rows()} of $all)", rows() < all)
            compose.onNodeWithText("Unverified").performClick()
            compose.waitForIdle()
            assertEquals("A second press shows all again", all, rows())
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
        playFrom("$provider/cdn/missing.ts") { player ->
            // Played from the library's own address after the external one failed.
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
        playFrom(missingHlsUrl, urlHeaders = mapOf(missingHlsUrl to authHeaders)) { player ->
            // FakeProvider rejects /movie/* with 403 if X-Relay-Auth is still attached on fallback.
            assertTrue(player.currentMediaItem?.localConfiguration?.uri.toString().contains("/movie/"))
        }
    }

    private fun playFrom(
        url: String,
        urlHeaders: Map<String, Map<String, String>> = emptyMap(),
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

    @OptIn(UnstableApi::class)
    private fun findPlayerView(view: View): PlayerView? {
        if (view is PlayerView) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) findPlayerView(view.getChildAt(i))?.let { return it }
        return null
    }
}
