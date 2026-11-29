package dev.relay.tv

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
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
            app.store.settings = app.store.settings.copy(setupDone = true, startScreen = "home", startOnLastChannel = false)
            app.store.profiles = listOf(profile)
            app.store.lastProfileId = profile.id
            app.store.parentPin = null
            app.session.profile = profile
            app.session.autoStartDone = true
            app.ui = UiState()
        }
        runBlocking { withTimeout(45_000) { app.catalog.load(force = true) } }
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
        if (layout == "tv") {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                waitFor("Continue watching")
                capture(folder, "home")
                scenario.onActivity { app.ui.tab = 1 }
                // The chip row can start scrolled past its first chip ("Guide grid") on a TV.
                waitFor("All channels")
                capture(folder, "live-tv")
                scenario.onActivity { app.ui.liveGrid = true }
                waitFor("Programme ", substring = true)
                capture(folder, "guide")
                scenario.onActivity { app.ui.tab = 2 }
                waitFor("Recently added")
                capture(folder, "movies")
                scenario.onActivity { app.ui.tab = 3 }
                waitFor("Recently added")
                capture(folder, "series")
                scenario.onActivity { app.ui.tab = 5 }
                waitFor("About & diagnostics")
                capture(folder, "settings")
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
            for (tryNumber in 0 until 100) {
                scenario.onActivity { activity ->
                    val view = checkNotNull(findPlayer(activity.window.decorView))
                    if (view.player?.isPlaying == true && (view.player?.currentPosition ?: 0) >= 2_000L) {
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
        }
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
        compose.waitUntil(timeoutMillis = 5_000) { dev.relay.tv.ui.FocusProbe.lastKey != dev.relay.tv.ui.FocusProbe.NO_KEY }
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
