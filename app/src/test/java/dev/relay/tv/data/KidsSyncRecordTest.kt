package dev.relay.tv.data

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A screen still on 1.0.144 doesn't know a kids profile's year of birth, approvals or allowed channels.
 * When it edits that profile it writes it back without them; the kids set-up must survive in its own item.
 */
class KidsSyncRecordTest {
    private val today = "2026-11-29"
    private val now = 1_800_000_000_000L

    private val child = Profile(
        id = "k", name = "Mia", kids = true, birthYear = 2018,
        kidsApproved = listOf("t:bluey"), kidsChannels = listOf("n:nickjr"),
    )

    /** The profile as 1.0.144 writes it back: the fields it doesn't know are gone. */
    private fun asOldScreenWrites(p: Profile): JsonElement {
        val full = Jsons.json.encodeToJsonElement(p) as JsonObject
        return JsonObject(full.filterKeys { it !in setOf("birthYear", "kidsApproved", "kidsChannels") })
    }

    private fun recs(vararg pairs: Pair<String, SyncRec>) = mapOf(*pairs)

    @Test fun kidsSetupIsWrittenInItsOwnItem() {
        val out = SyncCodec.toRecords(SyncData(profiles = listOf(child)), "me", today, now)
        assertTrue("kids:k" in out)
        val back = SyncCodec.withKidsSetup(child.copy(birthYear = 0, kidsApproved = emptyList(), kidsChannels = emptyList()), null, SyncRec(1, "me", out["kids:k"]))
        assertEquals(child, back)
    }

    @Test fun noKidsItemUntilThereIsASetup() {
        // A screen whose copy was cut down by an older screen must not publish empty values over the real ones.
        val bare = child.copy(birthYear = 0, kidsApproved = emptyList(), kidsChannels = emptyList())
        assertFalse("kids:k" in SyncCodec.toRecords(SyncData(profiles = listOf(bare)), "me", today, now))
        // Nor for a profile that isn't a kids profile.
        assertFalse("kids:a" in SyncCodec.toRecords(SyncData(profiles = listOf(Profile("a", "Me"))), "me", today, now))
    }

    @Test fun anOlderScreensNewerEditKeepsTheKidsSetup() {
        val kidsItem = SyncRec(100, "tv1", SyncCodec.kidsSetup(child))
        // The 1.0.144 screen renamed the profile later, writing it without the kids fields.
        val renamed = child.copy(name = "Mia R")
        val profileItem = SyncRec(200, "old", asOldScreenWrites(renamed))
        val doc = recs("profile:k" to profileItem, "kids:k" to kidsItem)
        val back = SyncCodec.fromRecords(doc, SyncData(), "me", today).profiles.single()
        assertEquals("Mia R", back.name)
        assertEquals(2018, back.birthYear)
        assertEquals(listOf("t:bluey"), back.kidsApproved)
        assertEquals(listOf("n:nickjr"), back.kidsChannels)
    }

    @Test fun aNewerEditByAScreenThatKnowsTheFieldsWins() {
        // A 1.0.182 screen (no kids item yet) approved another title after the kids item was written.
        val kidsItem = SyncRec(100, "tv1", SyncCodec.kidsSetup(child))
        val edited = child.copy(kidsApproved = listOf("t:bluey", "t:peppa"))
        val profileItem = SyncRec(200, "beta", Jsons.json.encodeToJsonElement(edited))
        val back = SyncCodec.fromRecords(recs("profile:k" to profileItem, "kids:k" to kidsItem), SyncData(), "me", today).profiles.single()
        assertEquals(listOf("t:bluey", "t:peppa"), back.kidsApproved)
    }

    @Test fun aNewerKidsItemWinsOverAnOlderProfileCopy() {
        val profileItem = SyncRec(100, "tv1", Jsons.json.encodeToJsonElement(child))
        val kidsItem = SyncRec(200, "tv2", SyncCodec.kidsSetup(child.copy(kidsChannels = emptyList())))
        val back = SyncCodec.fromRecords(recs("profile:k" to profileItem, "kids:k" to kidsItem), SyncData(), "me", today).profiles.single()
        assertEquals(emptyList<String>(), back.kidsChannels)
    }

    @Test fun firstKidsItemTakesTheProfilesAgreedTime() {
        // A screen just updated writes the kids item for the first time: it must not be dated "now",
        // or its possibly older copy would beat a set-up another screen made since.
        val snapshot = SyncCodec.toRecords(SyncData(profiles = listOf(child)), "me", today, now)
        val base = mapOf("profile:k" to BaseRec(500, "tv1", SyncDiff.hash(snapshot.getValue("profile:k"))))
        val out = SyncDiff.export(snapshot, base, "me", SyncClock(), now, changedAt = { _, _ -> null })
        assertEquals(500L, out.getValue("kids:k").at)
    }

    @Test fun deletingTheProfileTidiesItsKidsItem() {
        val doc = SyncDoc(
            recs = mapOf(
                "profile:k" to SyncRec(now, "me", null),
                "kids:k" to SyncRec(100, "me", SyncCodec.kidsSetup(child)),
            ),
        )
        assertFalse("kids:k" in SyncMerge.tidy(doc, now, today).recs)
    }
}
