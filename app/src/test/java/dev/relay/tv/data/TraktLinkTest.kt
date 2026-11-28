package dev.relay.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TraktLinkTest {
    private val week = 7 * TraktLinks.DAY_SEC
    private val link = TraktLink("a1", "r1", createdAt = 1_000_000, expiresIn = week, username = "sam", gen = 3, renewer = "tv-a")

    @Test
    fun renewalIsDueAfterThreeQuartersOfTheTokensLife() {
        assertFalse(TraktLinks.due(link, 1_000_000 + week / 2))
        assertTrue(TraktLinks.due(link, 1_000_000 + week * 3 / 4))
        assertFalse(TraktLinks.expired(link, 1_000_000 + week - 120))
        assertTrue(TraktLinks.expired(link, 1_000_000 + week))
    }

    @Test
    fun onlyTheNamedScreenRenews() {
        val now = 1_000_000 + week * 4 / 5
        assertTrue(TraktLinks.mayRenew(link, "tv-a", now, renewerSeenSec = now))
        // Another screen leaves it alone while the renewer is about.
        assertFalse(TraktLinks.mayRenew(link, "tv-b", now, renewerSeenSec = now - 3_600))
        // Nothing renews before it is due.
        assertFalse(TraktLinks.mayRenew(link, "tv-a", 1_000_000 + 60, renewerSeenSec = now))
    }

    @Test
    fun anotherScreenTakesOverWhenTheRenewerHasBeenAwayForADay() {
        val now = 1_000_000 + week * 4 / 5
        assertTrue(TraktLinks.mayRenew(link, "tv-b", now, renewerSeenSec = now - TraktLinks.DAY_SEC - 1))
        // A renewer that sync has never seen (removed screen) is replaced.
        assertTrue(TraktLinks.mayRenew(link, "tv-b", now, renewerSeenSec = null))
        // Short-lived tokens use half their life as the limit instead of a day.
        val short = link.copy(expiresIn = 8 * 3_600L)
        val n2 = short.createdAt + 7 * 3_600L
        assertTrue(TraktLinks.mayRenew(short, "tv-b", n2, renewerSeenSec = n2 - 5 * 3_600L))
        assertFalse(TraktLinks.mayRenew(short, "tv-b", n2, renewerSeenSec = n2 - 3_600L))
    }

    @Test
    fun aRenewalMakesTheRenewingScreenTheRenewerAndRaisesTheGeneration() {
        val r = TraktLinks.renewed(link, Trakt.Tokens("a2", "r2", 2_000_000, week), "tv-b")
        assertEquals(4, r.gen)
        assertEquals("tv-b", r.renewer)
        assertEquals("sam", r.username)
        assertEquals("r2", r.refresh)
        val s = TraktLinks.signedIn(r, Trakt.Tokens("a3", "r3", 3_000_000, week), "sam", "tv-c")
        assertEquals(5, s.gen)
        assertEquals("tv-c", s.renewer)
        assertEquals(1, TraktLinks.signedIn(null, Trakt.Tokens("a", "r", 1, 1), "x", "d").gen)
    }

    @Test
    fun theHigherGenerationWinsSoAClashHealsFromTheNewerRecord() {
        val mine = link
        val theirs = TraktLinks.renewed(link, Trakt.Tokens("a2", "r2", 1_500_000, week), "tv-b")
        assertEquals(theirs, TraktLinks.newer(mine, theirs))
        assertEquals(theirs, TraktLinks.newer(theirs, mine))
        // Same generation: the later token.
        val later = link.copy(access = "x", createdAt = link.createdAt + 10)
        assertEquals(later, TraktLinks.newer(link, later))
        assertEquals(link, TraktLinks.newer(link, null))
        assertNull(TraktLinks.newer(null, null))
    }

    @Test
    fun signInsTravelAsTheirOwnRecordsForKnownProfilesOnly() {
        val p = Profile("p1", "Me")
        val d = SyncData(profiles = listOf(p), trakt = mapOf("p1" to link, "gone" to link))
        val recs = SyncCodec.toRecords(d, "dev", "2026-11-28", 1000)
        assertTrue("trakt:p1" in recs)
        assertFalse("trakt:gone" in recs)
        val back = SyncCodec.fromRecords(recs.mapValues { SyncRec(1, "dev", it.value) }, SyncData(), "dev", "2026-11-28")
        assertEquals(mapOf("p1" to link), back.trakt)
    }

    @Test
    fun anOlderScreenThatDoesNotKnowTraktNeverRemovesTheSignIn() {
        // A 1.0.144 screen applies the file without the record and rebases on what it holds: no baseline entry.
        val p = Profile("p1", "Me")
        val recs = SyncCodec.toRecords(SyncData(profiles = listOf(p), trakt = mapOf("p1" to link)), "new", "2026-11-28", 1000)
        val merged = mapOf("trakt:p1" to SyncRec(60, "new", recs.getValue("trakt:p1")))
        val base = SyncDiff.rebaseChecked(merged, after = emptyMap(), intended = emptyMap(), old = emptyMap())
        assertTrue(base.isEmpty())
        val exported = SyncDiff.export(emptyMap(), base, "old", SyncClock(), 100, changedAt = { _, _ -> null })
        assertTrue(exported.isEmpty())
        val kept = SyncMerge.union(SyncDoc(recs = merged), SyncDoc(recs = exported))
        assertEquals(merged, kept.recs)
    }

    @Test
    fun kidsProfilesHaveNoTraktSettingsToSync() {
        // The app ID and secret are shared settings; the toggles default to on.
        val s = Settings()
        assertTrue(s.traktScrobble)
        assertTrue(s.traktWatchlist)
        assertTrue("traktClientId" in SettingsSplit.SHARED)
        assertTrue("traktClientSecret" in SettingsSplit.SHARED)
    }
}
