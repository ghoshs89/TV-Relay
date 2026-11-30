package dev.relay.tv

import android.view.View
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.relay.tv.data.Account
import dev.relay.tv.data.MediaTraits
import dev.relay.tv.data.PlayItem
import dev.relay.tv.data.PlayRequest
import dev.relay.tv.data.Profile
import dev.relay.tv.data.Source
import dev.relay.tv.data.SourcesLookup
import dev.relay.tv.player.PlayerActivity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Other copies on an emulator against the fake provider's made-up add-on (tools/fake-provider): the add-on is found
 * and read, an external copy plays, and a copy whose link is gone falls back to the library's IPTV copy.
 */
@RunWith(AndroidJUnit4::class)
class SourcesDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = RelayApp.instance
    private val adult = Profile("adult", "Grown-up")
    private val provider = "http://10.0.2.2:8099"

    private fun configure() {
        instrumentation.runOnMainSync {
            val acc = Account("Test", listOf(provider), "bench", "bench")
            app.store.account = acc
            app.api.account = acc
            app.store.profiles = listOf(adult)
            app.store.parentPin = null
            app.store.lastProfileId = adult.id
            app.session.profile = adult
            app.store.settings = app.store.settings.copy(setupDone = true, addonUrls = listOf("$provider/addon"), torboxKey = "")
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

    private fun playFrom(url: String, check: (androidx.media3.common.Player) -> Unit) {
        instrumentation.runOnMainSync {
            val movie = PlayItem(
                "movie:100001", "movie", "Test movie", streamId = "100001", ext = "ts",
                urls = listOf(url) + app.api.streamUrls("movie", "100001", "ts"),
                externalUrls = 1, sourceLabel = "Fake add-on · 4K",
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
