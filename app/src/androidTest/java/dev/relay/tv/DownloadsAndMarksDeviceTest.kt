package dev.relay.tv

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.relay.tv.data.Account
import dev.relay.tv.data.Download
import dev.relay.tv.data.DownloadCenter
import dev.relay.tv.data.MarkActions
import dev.relay.tv.data.Marks
import dev.relay.tv.data.Profile
import dev.relay.tv.data.WatchEntry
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
        instrumentation.runOnMainSync {
            val acc = Account("Test", listOf(provider), "bench", "bench")
            app.store.account = acc
            app.api.account = acc
            app.store.profiles = listOf(adult)
            app.session.profile = adult
            app.store.parentPin = null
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
        val file = DownloadCenter.localFile(key)
        assertTrue("The finished file should exist", file != null && file.length() > 0)
        assertTrue("Named for people, inside Relay/Movies", file!!.path.contains("Relay/Movies/Demo film (2026)"))
        instrumentation.runOnMainSync { DownloadCenter.remove(key) }
        assertFalse("Removing deletes the file", file.exists())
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
