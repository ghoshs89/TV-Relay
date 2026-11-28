package dev.relay.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecommendationsBlendTest {
    private fun ref(id: Int, name: String, tv: Boolean = false) = TitleRef(tv, id, name, "2020", id.toString(), "c1", 7.0, 0, "en")
    private val all = Recommendations.Filter(emptySet(), emptyMap()) { true }

    @Test
    fun mdbListScoresNudgeUpAndDown() {
        assertEquals(0.15, Recommendations.ratingBoost(85, null), 1e-9)
        assertEquals(0.15, Recommendations.ratingBoost(null, 7.6), 1e-9)
        assertEquals(-0.2, Recommendations.ratingBoost(30, 8.0), 1e-9)
        assertEquals(0.0, Recommendations.ratingBoost(60, 6.0), 1e-9)
        assertEquals(0.0, Recommendations.ratingBoost(null, null), 1e-9)
    }

    @Test
    fun traktPicksFallOffByPositionAndSkipSeenAndRepeats() {
        val a = ref(1, "A")
        val b = ref(2, "B")
        val seen = Recommendations.Filter(setOf(TitleVersions.groupKey(b)), emptyMap()) { true }
        val picks = Recommendations.ranked(listOf(a, a, b, ref(3, "C")), "Recommended by Trakt", seen)
        assertEquals(listOf(1, 3), picks.map { it.title.id })
        assertTrue(picks[0].score > picks[1].score)
        assertEquals("Recommended by Trakt", picks[0].reason)
    }

    @Test
    fun aTitleBothSuggestRisesAndBoostsReorder() {
        val a = ref(1, "A")
        val b = ref(2, "B")
        val c = ref(3, "C")
        val rows = Recommendations.Rows(
            listOf(Recommendations.Pick(a, "Because you watched X", 1.0), Recommendations.Pick(b, "Because you watched X", 0.9)),
            emptyList(),
        )
        val extra = listOf(Recommendations.Pick(b, "Recommended by Trakt", 0.5), Recommendations.Pick(c, "Recommended by Trakt", 0.95))
        val out = Recommendations.blend(rows, extra)
        assertEquals(listOf(2, 1, 3), out.forYou.map { it.title.id })
        assertEquals("Because you watched X", out.forYou[0].reason)
        // A badly reviewed title drops below the others.
        val boosted = Recommendations.blend(rows, extra) { t -> if (t.id == 2) -1.0 else 0.0 }
        assertEquals(listOf(1, 3, 2), boosted.forYou.map { it.title.id })
    }

    @Test
    fun watchesElsewhereFillUpTheSeedsAfterTheProfilesOwn() {
        val own = listOf(Recommendations.Seed(ref(1, "Own"), 1.0, 5L))
        val out = Recommendations.withOutsideSeeds(own, listOf(ref(1, "Own"), ref(2, "Elsewhere"), ref(3, "Blocked")), max = 3) { it.id != 3 }
        assertEquals(listOf(1, 2), out.map { it.title.id })
        assertTrue(out[1].weight < out[0].weight)
        assertEquals("Because you watched Elsewhere", out[1].becauseLabel)
        assertEquals(own, Recommendations.withOutsideSeeds(own, emptyList()))
        assertTrue(all.ok(ref(9, "Z")))
    }
}
