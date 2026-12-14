package dev.relay.tv.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ContinueRemovalTest {
    @Test fun choosesTheNextCardOrStepsBackFromTheEnd() {
        assertEquals(0, continueRemovalIndex(0, 3))
        assertEquals(1, continueRemovalIndex(1, 3))
        assertEquals(2, continueRemovalIndex(3, 3))
        assertEquals(null, continueRemovalIndex(0, 0))
    }
}
