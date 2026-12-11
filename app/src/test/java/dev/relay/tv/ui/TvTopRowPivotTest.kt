package dev.relay.tv.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class TvTopRowPivotTest {
    @Test
    fun firstRowAlreadyAtTopInsetNeedsNoScroll() {
        val scroll = topAnchorScrollDistance(
            offset = 96f,
            size = 450f,
            containerSize = 626f,
            topInsetPx = 12f,
            childTopInRowPx = 84f,
        )
        assertEquals(0f, scroll, 0.01f)
    }

    @Test
    fun lowerPosterRowSnapsHeadingToTopInsetInsteadOf30PercentPivot() {
        val scroll = topAnchorScrollDistance(
            offset = 700f,
            size = 450f,
            containerSize = 626f,
            topInsetPx = 12f,
            childTopInRowPx = 84f,
        )
        assertEquals(604f, scroll, 0.01f)
    }

    @Test
    fun headerlessRowAlignsDirectlyToTopInset() {
        val scroll = topAnchorScrollDistance(
            offset = 320f,
            size = 76f,
            containerSize = 626f,
            topInsetPx = 12f,
            childTopInRowPx = 0f,
        )
        assertEquals(308f, scroll, 0.01f)
    }

    @Test
    fun verticallyCenteredFooterNeedsNoVerticalJump() {
        val scroll = topAnchorScrollDistance(
            offset = 200f,
            size = 84f,
            containerSize = 626f,
            topInsetPx = 12f,
            childTopInRowPx = 188f,
        )
        assertEquals(0f, scroll, 0.01f)
    }

    @Test
    fun tallChildClampsSoBottomEdgeIsNotPushedOffScreen() {
        val scroll = topAnchorScrollDistance(
            offset = 400f,
            size = 600f,
            containerSize = 626f,
            topInsetPx = 12f,
            childTopInRowPx = 84f,
        )
        assertEquals(400f - 26f, scroll, 0.01f)
    }

    @Test
    fun childTallerThanContainerAlignsToZero() {
        val scroll = topAnchorScrollDistance(
            offset = 150f,
            size = 700f,
            containerSize = 626f,
            topInsetPx = 12f,
            childTopInRowPx = 84f,
        )
        assertEquals(150f, scroll, 0.01f)
    }
}
