package dev.relay.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** G1, G4 and G5 of the pre-merge check. */
class FollowUpFixesTest {
    @get:Rule val tmp = TemporaryFolder()

    // ---------- G4: the provider's container for an older download ----------

    private val legacyMovie = Download(key = "movie:7", kind = "movie", title = "Film", streamId = "7", ext = "mkv")

    @Test fun aConfirmedContainerIsAskedForAndSaved() {
        assertEquals("mp4" to "mp4", legacyMovie.providerFallback(ProviderExtLookup.Known("mp4")))
        assertEquals("mp4" to "mp4", legacyMovie.providerFallback(ProviderExtLookup.Known(".mp4")))
    }

    @Test fun aLookupThatMayPassIsRetriedNotGuessed() {
        assertNull("try again later rather than ask with the chosen file's extension", legacyMovie.providerFallback(ProviderExtLookup.Temporary("timeout")))
    }

    @Test fun whenTheProviderDoesntSayTheChosenExtensionIsNeverSaved() {
        val (ask, save) = legacyMovie.providerFallback(ProviderExtLookup.Unknown)!!
        assertEquals("mkv", ask)
        assertEquals("nothing saved, so a later lookup can still correct it", "", save)
        assertEquals("", legacyMovie.providerFallback(ProviderExtLookup.Known("  "))!!.second)
    }

    @Test fun aSavedProviderContainerWins() {
        val d = legacyMovie.copy(providerExt = "ts")
        assertEquals("ts" to "ts", d.providerFallback(ProviderExtLookup.Temporary("x")))
        assertEquals("ts" to "ts", d.providerFallback(ProviderExtLookup.Known("mp4")))
    }

    // ---------- G5: the server a live stream came from ----------

    @Test fun aStreamAddressIsMatchedToItsAccountServer() {
        val hosts = listOf("http://a.example:8080", "http://b.example:8080/")
        assertEquals("http://b.example:8080/", HostOrder.accountHostOf("http://b.example:8080/live/u/p/1.ts", hosts))
        assertEquals("http://a.example:8080", HostOrder.accountHostOf("http://a.example:8080/live/u/p/1.ts", hosts))
        assertNull("a look-alike host is not the account's", HostOrder.accountHostOf("http://a.example:80801/live/1.ts", hosts))
        assertNull(HostOrder.accountHostOf("https://cdn.other/1.ts", hosts))
    }

    @Test fun preferringAServerSwitchesWithoutMarkingTheOtherAsFailing() {
        val api = XtreamApi(okhttp3.OkHttpClient()) { "test" }
        api.account = Account("Test", listOf("http://a", "http://b"), "u", "p")
        api.host = "http://a"
        val switched = mutableListOf<String>()
        api.onHostChanged = { switched += it }
        api.preferHost("http://b")
        assertEquals("http://b", api.host)
        assertEquals(listOf("http://b"), switched)
        assertTrue("the earlier server keeps its standing", api.health.coolingUntil().isEmpty())
        assertEquals("http://b", api.hostsOrdered().first())
        api.preferHost("http://b")
        api.preferHost("http://not-ours")
        assertEquals("no repeat, no foreign host", listOf("http://b"), switched)
    }

    // ---------- G1: log bundles never share a file ----------

    @Test fun oldBundlesArePrunedButTheNewestAreKept() {
        val dir = tmp.newFolder("share")
        val now = 1_700_000_000_000L
        val files = (0 until 6).map { i ->
            dir.resolve("relay-logs-$i.txt").apply { writeText("x"); setLastModified(now - (6 - i) * 3_600_000L) }
        }
        AppLog.pruneBundles(dir, now)
        val left = dir.listFiles()!!.map { it.name }.toSet()
        assertEquals("the three newest stay even when old", files.takeLast(3).map { it.name }.toSet(), left)
    }

    @Test fun concurrentBundlesInMemoryDontInterfere() {
        val pool = Executors.newFixedThreadPool(8)
        val done = CountDownLatch(16)
        val results = java.util.concurrent.ConcurrentLinkedQueue<String>()
        repeat(16) {
            pool.execute {
                try { results += AppLog.bundleText() } finally { done.countDown() }
            }
        }
        assertTrue(done.await(20, TimeUnit.SECONDS))
        pool.shutdown()
        assertEquals(16, results.size)
        // Each one is whole: it starts with the header and has the session section.
        assertTrue(results.all { it.startsWith("Relay ") && "===== This session" in it })
        assertNotEquals(0, results.first().length)
    }
}
