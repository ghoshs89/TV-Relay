package dev.relay.tv

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.relay.tv.data.Account
import dev.relay.tv.data.Download
import dev.relay.tv.data.toSavedSource
import dev.relay.tv.data.DownloadCenter
import dev.relay.tv.data.MarkActions
import dev.relay.tv.data.Marks
import dev.relay.tv.data.Profile
import dev.relay.tv.data.WatchEntry
import dev.relay.tv.player.Playback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On an emulator against the fake provider (tools/fake-provider): a film downloads through the real foreground
 * service into the app's folder and its file is there to play, and marking a title watched finishes it in history
 * and keeps the mark and the thumb.
 */
@RunWith(AndroidJUnit4::class)
class DownloadsAndMarksDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = RelayApp.instance
    private val adult = Profile("adult", "Grown-up")
    private val provider = "http://10.0.2.2:8099"

    private fun configure() {
        // The emulators have no USB drive; a TV would refuse to save anywhere else.
        DownloadCenter.allowOwnStorageForTest = true
        instrumentation.runOnMainSync {
            val acc = Account("Test", listOf(provider), "bench", "bench")
            app.store.account = acc
            app.api.account = acc
            app.store.profiles = listOf(adult)
            app.session.profile = adult
            app.store.parentPin = null
        }
    }

    @Test fun accountIdSurvivesBackupEditsButSeparatesProviderReplacement() {
        configure()
        instrumentation.runOnMainSync {
            val old = checkNotNull(app.store.account)
            val id = app.store.downloadAccountId()
            app.store.editAccount(old.copy(hosts = old.hosts + "https://backup.example", password = "rotated"))
            assertEquals(id, app.store.downloadAccountId())
            app.store.account = old.copy(hosts = listOf("https://different.example"))
            assertFalse(id == app.store.downloadAccountId())
            app.store.account = old
            assertEquals(id, app.store.downloadAccountId())
        }
    }

    @Test fun choosingAnExistingFilenameLeavesTheOriginalAlone() {
        val folder = java.io.File(app.cacheDir, "download-collision-${java.util.UUID.randomUUID()}")
        try {
            val original = java.io.File(folder, "Relay/Movies/Demo.ts")
            original.parentFile?.mkdirs()
            original.writeText("original bytes")
            val sink = dev.relay.tv.data.DownloadSink(app, folder.absolutePath)
            val created = sink.create("Relay/Movies/Demo.ts", partial = false)
            assertFalse(android.net.Uri.parse(created).path == original.path)
            sink.delete(created)
            assertEquals("original bytes", original.readText())
        } finally {
            folder.deleteRecursively()
        }
    }

    /** Plan 12: a film downloaded from a copy chosen in Sources, and a chosen copy that has gone. */
    @Test fun aFilmDownloadsFromAChosenSourceAndAGoneSourceSaysSo() {
        configure()
        instrumentation.runOnMainSync {
            app.store.settings = app.store.settings.copy(addonUrls = listOf("$provider/addon"), disabledAddonIds = emptySet())
        }
        kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(45_000) { app.catalog.load(force = true) } }
        val iptv = dev.relay.tv.data.Source(
            "iptv:m:100001", dev.relay.tv.data.Source.Origin.IPTV, "IPTV", dev.relay.tv.data.Source.Kind.Iptv("100001"),
            dev.relay.tv.data.MediaTraits(height = 1080), dev.relay.tv.data.Source.Readiness.IPTV, "Test movie",
        )
        val q = dev.relay.tv.data.SourcesLookup.Query(tv = false, title = "Test movie", year = null, imdbId = "tt0000002", iptv = iptv)
        val found = kotlinx.coroutines.runBlocking { app.sourcesLookup.find(q, "", listOf("$provider/addon")) }
        val good = found.first { it.label == "Film.2160p.WEB-DL.HEVC.DDP5.1" }.toSavedSource("tt0000002")
        val key = "movie:100001"

        fun run(d: Download): Download? {
            instrumentation.runOnMainSync { DownloadCenter.remove(key) }
            DownloadCenter.flushForTest()
            instrumentation.runOnMainSync { DownloadCenter.enqueue(app, listOf(d)) }
            val deadline = System.currentTimeMillis() + 90_000
            while (System.currentTimeMillis() < deadline && DownloadCenter.get(key)?.done != true && DownloadCenter.get(key)?.state != Download.FAILED) {
                Thread.sleep(500)
            }
            return DownloadCenter.get(key)
        }

        val film = Download(key = key, kind = "movie", title = "Demo film", subtitle = "2026", streamId = "100001", ext = "ts", year = "2026")
        val fromSource = run(film.copy(source = good, sourceLabel = "Fake add-on · 4K"))
        assertTrue("The download from the chosen source should finish, not ${fromSource?.state}: ${fromSource?.error}", fromSource?.done == true)
        assertEquals("Fake add-on · 4K", fromSource?.sourceLabel)
        val file = DownloadCenter.ready(key)?.uri?.let { java.io.File(android.net.Uri.parse(it).path.orEmpty()) }
        assertTrue("The finished file should exist", file != null && file.length() > 0)

        // A copy the add-on no longer lists: it fails and says so, rather than quietly fetching something else.
        val gone = good.copy(urlHash = "0000000000000000", infoHash = null, label = "Film.Gone.2160p", sizeBytes = 1L)
        val failed = run(film.copy(source = gone, sourceLabel = "Fake add-on · gone"))
        assertEquals(Download.FAILED, failed?.state)
        assertTrue("The reason should say the source is gone: ${failed?.error}", failed?.error.orEmpty().contains("no longer available"))
        instrumentation.runOnMainSync { DownloadCenter.remove(key) }
        DownloadCenter.flushForTest()
    }

    @Test fun seasonFallbackUsesTheProviderExtensionAndAValidDestination() {
        configure()
        val key = "ep:990123"
        val episode = Download(
            key = key, kind = "episode", title = "Fallback season", streamId = "990123",
            season = 1, episode = 2, ext = "mkv", providerExt = "mp4",
            match = dev.relay.tv.data.SavedSource(kind = "addon", originName = "No episode matching"),
        )
        try {
            instrumentation.runOnMainSync {
                DownloadCenter.remove(key)
                DownloadCenter.enqueue(app, listOf(episode))
            }
            val deadline = System.currentTimeMillis() + 90_000
            while (System.currentTimeMillis() < deadline) {
                val record = DownloadCenter.get(key)
                if (record?.done == true || record?.state == Download.FAILED) break
                Thread.sleep(200)
            }
            val completed = DownloadCenter.get(key)
            assertTrue("Provider fallback failed: ${completed?.error}", completed?.done == true)
            assertEquals("mp4", completed?.ext)
            val file = completed?.uri?.let { java.io.File(android.net.Uri.parse(it).path.orEmpty()) }
            assertTrue("Expected a complete provider file with its own extension",
                file != null && file.extension == "mp4" && file.length() > 0)
        } finally {
            instrumentation.runOnMainSync { DownloadCenter.remove(key) }
            DownloadCenter.flushForTest()
        }
    }

    @Test fun tvRequiresRemovableStorageAndWritesToSelectedSubfolder() {
        org.junit.Assume.assumeTrue(app.isTv())
        configure()
        DownloadCenter.allowOwnStorageForTest = false
        val original = app.store.settings.downloadDir
        val own = dev.relay.tv.data.DownloadPlace(app.filesDir.path, "Internal", 1_000_000_000)
        val fixture = java.io.File(requireNotNull(app.getExternalFilesDir(null)), "fixture-${java.util.UUID.randomUUID()}")
        val key = "movie:100001"
        val request = listOf(Download(key = key, kind = "movie", title = "Demo film", streamId = "100001", ext = "ts"))
        try {
            DownloadCenter.volumesForTest = listOf(own)
            instrumentation.runOnMainSync {
                DownloadCenter.remove(key)
                app.store.settings = app.store.settings.copy(downloadDir = own.path)
                assertEquals(DownloadCenter.Start.NO_DRIVE, DownloadCenter.enqueue(app, request))
            }
            assertTrue(DownloadCenter.places(app).isEmpty())
            val folder = fixture.resolve("Shows")
            assertTrue(folder.mkdirs())
            DownloadCenter.volumesForTest = listOf(own, own.copy(path = fixture.path, removable = true))
            instrumentation.runOnMainSync {
                app.store.settings = app.store.settings.copy(downloadDir = folder.path)
                assertEquals(DownloadCenter.Start.QUEUED, DownloadCenter.enqueue(app, request))
            }
            val deadline = System.currentTimeMillis() + 90_000
            while (System.currentTimeMillis() < deadline && DownloadCenter.get(key)?.active == true) Thread.sleep(250)
            val saved = requireNotNull(DownloadCenter.ready(key))
            assertEquals(folder.path, saved.dir)
            assertTrue(java.io.File(requireNotNull(android.net.Uri.parse(saved.uri!!).path)).length() > 0)
        } finally {
            instrumentation.runOnMainSync {
                DownloadCenter.remove(key)
                app.store.settings = app.store.settings.copy(downloadDir = original)
            }
            DownloadCenter.flushForTest()
            DownloadCenter.volumesForTest = null
            fixture.deleteRecursively()
        }
    }

    @Test fun aFilmDownloadsAndItsFileIsThere() {
        configure()
        val key = "movie:100001"
        instrumentation.runOnMainSync { DownloadCenter.remove(key) }
        val film = Download(key = key, kind = "movie", title = "Demo film", subtitle = "2026", streamId = "100001", ext = "ts", year = "2026")
        instrumentation.runOnMainSync { DownloadCenter.enqueue(app, listOf(film)) }
        val deadline = System.currentTimeMillis() + 90_000
        while (System.currentTimeMillis() < deadline && DownloadCenter.get(key)?.done != true && DownloadCenter.get(key)?.state != Download.FAILED) {
            Thread.sleep(500)
        }
        val d = DownloadCenter.get(key)
        assertTrue("The download should finish, not ${d?.state}: ${d?.error}", d?.done == true)
        val file = DownloadCenter.ready(key)?.uri?.let { java.io.File(android.net.Uri.parse(it).path.orEmpty()) }
        assertTrue("The finished file should exist", file != null && file.length() > 0)
        assertTrue("Named for people, inside Relay/Movies", file!!.path.contains("Relay/Movies/Demo film (2026)"))
        instrumentation.runOnMainSync { DownloadCenter.remove(key) }
        DownloadCenter.flushForTest()
        assertFalse("Removing deletes the file", file.exists())
    }

    /**
     * The test that matters most for downloads: with the provider gone, a finished download still plays, from the
     * file, and Stats for nerds says so. (Before this was checked, the player could not open a file address at all and
     * quietly streamed from the provider instead.)
     */
    @Test fun aDownloadedFilmPlaysFromTheDeviceWithTheProviderGone() {
        configure()
        val key = "movie:100001"
        instrumentation.runOnMainSync { DownloadCenter.remove(key) }
        val film = Download(key = key, kind = "movie", title = "Demo film", subtitle = "2026", streamId = "100001", ext = "ts", year = "2026")
        instrumentation.runOnMainSync { DownloadCenter.enqueue(app, listOf(film)) }
        val deadline = System.currentTimeMillis() + 90_000
        while (System.currentTimeMillis() < deadline && DownloadCenter.get(key)?.done != true && DownloadCenter.get(key)?.state != Download.FAILED) {
            Thread.sleep(500)
        }
        val d = DownloadCenter.get(key)!!
        assertTrue("The download should finish, not ${d.state}: ${d.error}", d.done)
        try {
            // The provider is gone: its address now leads nowhere, so only the file can play.
            instrumentation.runOnMainSync {
                val gone = Account("Test", listOf("http://127.0.0.1:9"), "bench", "bench")
                app.api.account = gone
                dev.relay.tv.player.PlayerActivity.statsOnThisSession = true
                assertTrue(Playback.downloaded(app, d))
            }
            var stats = ""
            var shown = true
            val until = System.currentTimeMillis() + 40_000
            while (System.currentTimeMillis() < until) {
                instrumentation.runOnMainSync {
                    val p = dev.relay.tv.player.PlayerActivity.current?.get()
                    stats = p?.statsTextForTest.orEmpty()
                    shown = p?.backdropShownForTest ?: true
                }
                if (stats.contains("playing") && !shown) break
                Thread.sleep(500)
            }
            assertTrue("Stats should say where it plays from, but said: $stats", stats.contains("Downloaded"))
            assertTrue("It should be playing, but said: $stats", stats.contains("playing"))
            assertFalse("The poster should have given way to the picture", shown)
        } finally {
            instrumentation.runOnMainSync {
                // Stats for nerds stays on for the rest of the session once on; other tests expect it off.
                dev.relay.tv.player.PlayerActivity.statsOnThisSession = false
                dev.relay.tv.player.PlayerActivity.current?.get()?.finish()
                val back = Account("Test", listOf(provider), "bench", "bench")
                app.store.account = back
                app.api.account = back
                DownloadCenter.remove(key)
            }
        }
    }

    @Test fun markingWatchedFinishesItAndKeepsTheThumb() {
        configure()
        val key = Marks.movieKey(424242)
        val entry = WatchEntry(
            key = "movie:424242", kind = "movie", title = "Marked film", streamId = "424242", ext = "mp4",
            position = 60_000L, duration = 5_400_000L, updated = System.currentTimeMillis(),
        )
        instrumentation.runOnMainSync {
            app.store.record(adult.id, entry)
            MarkActions.setThumb(adult.id, key, Marks.LOVE, tv = false, tmdb = 603)
            MarkActions.setWatched(adult.id, key, watched = true, tv = false, tmdb = 603, entry = entry)
        }
        val mark = app.store.mark(adult.id, key)!!
        assertEquals(true, mark.watched)
        assertEquals(10, mark.thumb)
        assertTrue("History says finished, so it leaves Continue watching", app.store.entry(adult.id, "movie:424242")!!.finished)
        instrumentation.runOnMainSync { MarkActions.setWatched(adult.id, key, watched = false, tv = false, tmdb = 603, entry = entry) }
        assertEquals(false, app.store.mark(adult.id, key)!!.watched)
        assertEquals("Marking unwatched leaves the thumb alone", 10, app.store.mark(adult.id, key)!!.thumb)
        assertEquals(null, app.store.entry(adult.id, "movie:424242"))
    }
}
