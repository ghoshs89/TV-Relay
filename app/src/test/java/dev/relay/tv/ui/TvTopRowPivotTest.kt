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

    @Test
    fun downRevealsNextRowWhenCurrentRowFillsViewport() {
        val decision = decideRowNavStep(
            down = true,
            visibleItems = listOf(RowNavSnapshot(index = 0, key = "rec", offset = 0, size = 640)),
            focusedRowKey = "rec",
            childTopInRowPx = 76f,
            viewportStartOffset = -12,
            viewportEndOffset = 636,
            canScrollForward = true,
            canScrollBackward = false,
        )
        assertEquals(RowNavAction.REVEAL_THEN_MOVE, decision.action)
        assertEquals(224f, decision.scrollDeltaPx, 0.01f)
    }

    @Test
    fun downMovesDirectlyWhenNextRowAlreadyVisible() {
        val decision = decideRowNavStep(
            down = true,
            visibleItems = listOf(
                RowNavSnapshot(index = 0, key = "cw", offset = 0, size = 380),
                RowNavSnapshot(index = 1, key = "rec", offset = 380, size = 600),
            ),
            focusedRowKey = "cw",
            childTopInRowPx = 76f,
            viewportStartOffset = -12,
            viewportEndOffset = 636,
            canScrollForward = true,
            canScrollBackward = false,
        )
        assertEquals(RowNavAction.MOVE_DIRECT, decision.action)
    }

    @Test
    fun downPassesThroughAtBottomOfList() {
        val decision = decideRowNavStep(
            down = true,
            visibleItems = listOf(RowNavSnapshot(index = 5, key = "trs", offset = 0, size = 560)),
            focusedRowKey = "trs",
            childTopInRowPx = 76f,
            viewportStartOffset = -12,
            viewportEndOffset = 636,
            canScrollForward = false,
            canScrollBackward = true,
        )
        assertEquals(RowNavAction.PASS_THROUGH, decision.action)
    }

    @Test
    fun upPassesThroughOnFirstRow() {
        val decision = decideRowNavStep(
            down = false,
            visibleItems = listOf(RowNavSnapshot(index = 0, key = "row:recent", offset = 0, size = 540)),
            focusedRowKey = "row:recent",
            childTopInRowPx = 76f,
            viewportStartOffset = -12,
            viewportEndOffset = 531,
            canScrollForward = true,
            canScrollBackward = true,
        )
        assertEquals(RowNavAction.PASS_THROUGH, decision.action)
    }

    @Test
    fun upPassesThroughWhenOnlyEmptyRowsPrecedeFocusedRow() {
        val decision = decideRowNavStep(
            down = false,
            visibleItems = listOf(
                RowNavSnapshot(index = 0, key = "characters", offset = 0, size = 0),
                RowNavSnapshot(index = 1, key = "row:again", offset = 0, size = 540),
            ),
            focusedRowKey = "row:again",
            childTopInRowPx = 76f,
            viewportStartOffset = -12,
            viewportEndOffset = 531,
            canScrollForward = true,
            canScrollBackward = true,
        )
        assertEquals(RowNavAction.PASS_THROUGH, decision.action)
    }

    @Test
    fun upRevealsScrolledOffPreviousRowBeforeMovingFocus() {
        val decision = decideRowNavStep(
            down = false,
            visibleItems = listOf(
                RowNavSnapshot(index = 0, key = "row:recent", offset = -560, size = 560),
                RowNavSnapshot(index = 1, key = "row:top", offset = 0, size = 560),
            ),
            focusedRowKey = "row:top",
            childTopInRowPx = 76f,
            viewportStartOffset = -12,
            viewportEndOffset = 531,
            canScrollForward = true,
            canScrollBackward = true,
        )
        assertEquals(RowNavAction.REVEAL_THEN_MOVE, decision.action)
        assertEquals(-282.36f, decision.scrollDeltaPx, 0.5f)
    }

    @Test
    fun upMovesDirectlyWhenPreviousRowIsAlreadyWellInsideViewport() {
        val decision = decideRowNavStep(
            down = false,
            visibleItems = listOf(
                RowNavSnapshot(index = 0, key = "cw", offset = -100, size = 380),
                RowNavSnapshot(index = 1, key = "rec", offset = 280, size = 580),
            ),
            focusedRowKey = "rec",
            childTopInRowPx = 76f,
            viewportStartOffset = -12,
            viewportEndOffset = 636,
            canScrollForward = true,
            canScrollBackward = true,
        )
        assertEquals(RowNavAction.MOVE_DIRECT, decision.action)
    }
}
