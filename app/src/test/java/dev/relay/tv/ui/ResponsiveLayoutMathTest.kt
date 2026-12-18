package dev.relay.tv.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ResponsiveLayoutMathTest {

    private val widths = listOf(320f, 360f, 411f, 600f, 720f, 960f, 1280f)
    private val fontScales = listOf(1.0f, 1.15f, 1.3f, 1.5f, 1.75f, 2.0f)

    @Test
    fun continueCardLayoutMaintains16By9RatioAndViewportFitAcrossMatrix() {
        for (w in widths) {
            for (tv in listOf(false, true)) {
                val cardW = ContinueCardLayout.widthDp(w, tv)
                val artH = ContinueCardLayout.artHeightDp(cardW)
                assertTrue("widthDp($w, tv=$tv)=$cardW must be positive", cardW > 0f)
                assertTrue("widthDp($w, tv=$tv)=$cardW must fit viewport $w", cardW <= w)
                val ratio = cardW / artH
                assertTrue("art ratio $ratio must be 16:9", abs(ratio - 16f / 9f) < 1e-4f)
            }
        }
    }

    @Test
    fun threeTvContinueCardsFitInsideTheirInsets() {
        for (width in listOf(640f, 960f, 1280f)) {
            val cards = 3 * ContinueCardLayout.widthDp(width, tv = true)
            assertTrue(cards + Sidebar.COLLAPSED.value + 20f + 20f + 2 * 12f <= width + 0.01f)
        }
    }

    @Test
    fun guideLayoutHeightsGrowMonotonicallyAcrossFontScaleMatrix() {
        for (w in widths) {
            var prevRow = 0f
            var prevRuler = 0f
            for (fs in fontScales) {
                val rowH = GuideLayout.rowHeightDp(fs)
                val rulerH = GuideLayout.rulerHeightDp(fs)
                assertTrue("rowHeightDp($fs)=$rowH must be >= 60f at width $w", rowH >= 60f)
                assertTrue("rulerHeightDp($fs)=$rulerH must be >= 30f at width $w", rulerH >= 30f)
                assertTrue("rowHeightDp must be monotonic: $rowH >= $prevRow", rowH >= prevRow)
                assertTrue("rulerHeightDp must be monotonic: $rulerH >= $prevRuler", rulerH >= prevRuler)
                prevRow = rowH
                prevRuler = rulerH
            }
        }
    }
}
