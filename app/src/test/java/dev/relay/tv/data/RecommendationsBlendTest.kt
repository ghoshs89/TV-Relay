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
    fun wellReviewedPicksMoveUpAndBadlyReviewedOnesDown() {
        val a = ref(1, "A")
        val b = ref(2, "B")
        val c = ref(3, "C")
        val rows = Recommendations.Rows(
            listOf(Recommendations.Pick(a, "x", 1.0), Recommendations.Pick(b, "x", 0.95), Recommendations.Pick(c, "x", 0.9)),
            emptyList(),
        )
        val out = Recommendations.boosted(rows) { t -> when (t.id) { 1 -> -0.2; 3 -> 0.15; else -> 0.0 } }
        assertEquals(listOf(3, 2, 1), out.forYou.map { it.title.id })
        assertEquals(rows, Recommendations.boosted(rows) { 0.0 })
        assertEquals(Recommendations.Rows.EMPTY, Recommendations.boosted(Recommendations.Rows.EMPTY) { 1.0 })
        assertTrue(all.ok(ref(9, "Z")))
    }
}
