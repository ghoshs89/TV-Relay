package dev.relay.tv.data

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryTrimTest {
    @Test
    fun uiHiddenClearsOnlyCheapCachesSoTvHomeReturnStaysInstant() {
        var cheap = false
        var heavy = false
        val action = MemoryTrim.apply(
            MemoryTrim.LEVEL_UI_HIDDEN,
            clearCheap = { cheap = true },
            clearHeavy = { heavy = true },
        )
        assertEquals(MemoryTrim.Action.CHEAP_ONLY, action)
        assertTrue(cheap)
        assertFalse(heavy)
    }

    @Test
    fun runningLowAndCriticalClearBothCheapAndHeavyCaches() {
        for (level in listOf(MemoryTrim.LEVEL_RUNNING_LOW, MemoryTrim.LEVEL_RUNNING_CRITICAL)) {
            var cheap = false
            var heavy = false
            val action = MemoryTrim.apply(level, { cheap = true }, { heavy = true })
            assertEquals(MemoryTrim.Action.ALL_CACHES, action)
            assertTrue(cheap)
            assertTrue(heavy)
        }
    }

    @Test
    fun backgroundModerateAndCompleteClearBothCheapAndHeavyCaches() {
        for (level in listOf(MemoryTrim.LEVEL_BACKGROUND, MemoryTrim.LEVEL_MODERATE, MemoryTrim.LEVEL_COMPLETE)) {
            var cheap = false
            var heavy = false
            val action = MemoryTrim.apply(level, { cheap = true }, { heavy = true })
            assertEquals(MemoryTrim.Action.ALL_CACHES, action)
            assertTrue(cheap)
            assertTrue(heavy)
        }
    }

    @Test
    fun runningModerateDoesNothing() {
        var cheap = false
        var heavy = false
        val action = MemoryTrim.apply(MemoryTrim.LEVEL_RUNNING_MODERATE, { cheap = true }, { heavy = true })
        assertEquals(MemoryTrim.Action.NONE, action)
        assertFalse(cheap)
        assertFalse(heavy)
    }

    @Test
    fun coilMemoryPercentScalesWithDeviceTierAndLowRam() {
        assertEquals(0.12, MemoryTrim.coilMemoryPercent(DeviceTier.STANDARD, lowRam = true), 1e-6)
        assertEquals(0.12, MemoryTrim.coilMemoryPercent(DeviceTier.fast(8, 120f), lowRam = true), 1e-6)
        assertEquals(0.16, MemoryTrim.coilMemoryPercent(DeviceTier.STANDARD, lowRam = false), 1e-6)
        assertEquals(0.20, MemoryTrim.coilMemoryPercent(DeviceTier.fast(8, 120f), lowRam = false), 1e-6)
    }

    @Test
    fun tmdbPersonNameToIdCacheStaysBounded() {
        val tmdb = Tmdb(OkHttpClient())
        for (i in 1..650) {
            tmdb.rememberPersonId("actor $i", i.toString())
        }
        assertTrue(
            "Expected personNameToId to be capped at <= ${Tmdb.MAX_PERSON_NAMES}, got ${tmdb.personNameCacheSize()}",
            tmdb.personNameCacheSize() <= Tmdb.MAX_PERSON_NAMES,
        )
    }

    @Test
    fun titleListCacheClearDropsCachedLists() {
        val cache = TitleListCache<String>()
        val q = TitleQuery(TitleSelection.All, blockedCats = emptySet(), hiddenCats = emptySet(), langOrder = emptyList())
        cache.put(1L, q, listOf("A", "B"))
        assertEquals(listOf("A", "B"), cache.get(1L, q))
        cache.clear()
        assertNull(cache.get(1L, q))
    }
}
