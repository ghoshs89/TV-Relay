package dev.relay.tv.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileRowBuildTest {
    @Test fun lateRowsCannotReplaceTheActiveBuild() {
        val first = ProfileRowBuild("first")
        val second = ProfileRowBuild("second")
        val reopened = ProfileRowBuild("first")

        assertTrue(second.canPublish("second", second))
        assertFalse(first.canPublish("second", second))
        assertFalse(first.canPublish("second", first))
        assertFalse(first.canPublish("first", reopened))
        assertTrue(reopened.canPublish("first", reopened))
    }
}
