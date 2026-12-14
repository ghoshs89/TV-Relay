package dev.relay.tv.data

import kotlinx.serialization.builtins.serializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CacheProfileTest {

    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun exactTierBudgetsAndByteConversions() {
        assertEquals(24, CacheTier.LIGHTWEIGHT.artworkMb)
        assertEquals(8, CacheTier.LIGHTWEIGHT.metadataMb)
        assertEquals(4, CacheTier.LIGHTWEIGHT.discoveryMb)
        assertEquals(4, CacheTier.LIGHTWEIGHT.tempMb)
        assertEquals(40, CacheTier.LIGHTWEIGHT.totalMb)
        assertEquals(24L * 1024L * 1024L, CacheTier.LIGHTWEIGHT.artworkBytes)

        assertEquals(48, CacheTier.BALANCED.artworkMb)
        assertEquals(16, CacheTier.BALANCED.metadataMb)
        assertEquals(8, CacheTier.BALANCED.discoveryMb)
        assertEquals(8, CacheTier.BALANCED.tempMb)
        assertEquals(80, CacheTier.BALANCED.totalMb)
        assertEquals(48L * 1024L * 1024L, CacheTier.BALANCED.artworkBytes)

        assertEquals(96, CacheTier.HIGH.artworkMb)
        assertEquals(32, CacheTier.HIGH.metadataMb)
        assertEquals(16, CacheTier.HIGH.discoveryMb)
        assertEquals(16, CacheTier.HIGH.tempMb)
        assertEquals(160, CacheTier.HIGH.totalMb)
        assertEquals(96L * 1024L * 1024L, CacheTier.HIGH.artworkBytes)
    }

    @Test
    fun resolveAutoAndExplicitOverridesAndUnknownFallback() {
        assertEquals(CacheTier.BALANCED, CacheTier.resolve("auto", lowRam = false, lowStorage = false))
        assertEquals(CacheTier.LIGHTWEIGHT, CacheTier.resolve("auto", lowRam = true, lowStorage = false))
        assertEquals(CacheTier.LIGHTWEIGHT, CacheTier.resolve("auto", lowRam = false, lowStorage = true))
        assertEquals(CacheTier.LIGHTWEIGHT, CacheTier.resolve("auto", lowRam = true, lowStorage = true))

        assertEquals(CacheTier.HIGH, CacheTier.resolve("high", lowRam = true, lowStorage = true))
        assertEquals(CacheTier.BALANCED, CacheTier.resolve("balanced", lowRam = true, lowStorage = true))
        assertEquals(CacheTier.LIGHTWEIGHT, CacheTier.resolve("lightweight", lowRam = false, lowStorage = false))

        // Unknown setting falls back to auto policy
        assertEquals(CacheTier.LIGHTWEIGHT, CacheTier.resolve("unknown-tier", lowRam = true, lowStorage = false))
        assertEquals(CacheTier.BALANCED, CacheTier.resolve("unknown-tier", lowRam = false, lowStorage = false))
    }

    @Test
    fun tmdbDiskCacheByteBoundedLruReadRecencyAndTmpSweep() {
        val dir = tmp.newFolder("tmdb")
        var now = 1_000_000L
        val cache = TmdbDiskCache(dir = dir, clock = { now }, maxBytes = Long.MAX_VALUE)

        val payloadA = "A".repeat(200)
        val payloadB = "B".repeat(200)
        val payloadC = "C".repeat(200)

        now += 10_000L
        cache.write("key-a", payloadA, String.serializer())
        now += 10_000L
        cache.write("key-b", payloadB, String.serializer())
        now += 10_000L
        cache.write("key-c", payloadC, String.serializer())

        // Refresh key-a recency via read() so key-b becomes the oldest.
        now += 10_000L
        assertEquals(payloadA, cache.read("key-a", String.serializer()))

        // Leave a leftover .tmp file to verify trim() sweeps it.
        val leftoverTmp = File(dir, "orphan.json.tmp").apply { writeText("{}") }
        assertTrue(leftoverTmp.exists())

        // Measure size of two entries and set budget to fit 2 entries but not 3.
        val jsonFiles = dir.listFiles { f -> f.name.endsWith(".json") }!!.sortedBy { it.length() }
        assertEquals(3, jsonFiles.size)
        val twoEntriesBudget = jsonFiles[0].length() + jsonFiles[1].length() + 10L
        cache.setMaxBytes(twoEntriesBudget)

        assertFalse(".tmp file must be swept", leftoverTmp.exists())
        assertNull("oldest unread key-b must be evicted", cache.read("key-b", String.serializer()))
        assertNotNull("refreshed key-a must remain", cache.read("key-a", String.serializer()))
        assertNotNull("newest key-c must remain", cache.read("key-c", String.serializer()))
    }
}
