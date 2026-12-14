package dev.relay.tv.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfirmPressTest {
    @Test fun freshPressClicksOnKeyUp() {
        val p = ConfirmPress()
        assertFalse(p.onKey(down = true, repeatCount = 0, canceled = false))
        assertTrue(p.onKey(down = false, repeatCount = 0, canceled = false))
    }

    @Test fun keyUpLeftOverFromTheOpenerNeverClicks() {
        val p = ConfirmPress()
        assertFalse(p.onKey(down = true, repeatCount = 3, canceled = false))
        assertFalse(p.onKey(down = false, repeatCount = 0, canceled = false))
    }

    @Test fun canceledPressNeverClicksAndOnlyOnce() {
        val p = ConfirmPress()
        p.onKey(true, 0, false)
        assertFalse(p.onKey(false, 0, canceled = true))
        p.onKey(true, 0, false)
        assertTrue(p.onKey(false, 0, false))
        assertFalse(p.onKey(false, 0, false))
    }
}
