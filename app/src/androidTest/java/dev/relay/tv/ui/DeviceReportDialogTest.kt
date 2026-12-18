package dev.relay.tv.ui

import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.relay.tv.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Settings → "What this device can play" has more rows than a 540 dp TV screen holds. Every row must be reachable with
 * the remote: Down from Close walks through them to the last, and Up comes back to the first.
 */
@RunWith(AndroidJUnit4::class)
class DeviceReportDialogTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val rows = (1..16).map { "Row $it" to "Value $it, long enough to wrap onto a second line on a narrow screen" }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun everyRowIsReachable() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent { RelayTheme { DeviceReportContent(rows) {} } }
            }
            compose.waitForIdle()
            val tv = (androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
                .getSystemService(android.content.Context.UI_MODE_SERVICE) as android.app.UiModeManager)
                .currentModeType == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
            if (!tv) {
                // Touch: the dialog scrolls to every row.
                compose.onNodeWithText("Row 16").performScrollTo().assertIsDisplayed()
                compose.onNodeWithText("Row 1").performScrollTo().assertIsDisplayed()
                return@use
            }
            // Rows are Focusables whose text is merged into them, so focus is looked up in the unmerged tree.
            fun focusedOn(text: String) = compose.onAllNodes(isFocused() and hasAnyDescendant(hasText(text)), useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
            val close = compose.onNodeWithText("Close")
            // The dialog puts focus on Close once its window has focus; this only records whether that happened in
            // time, the reachability check below starts from Close either way.
            val initial = runCatching { compose.waitUntil(5_000) { focusedOn("Close") }; true }.getOrDefault(false)
            android.util.Log.i("RelayTest", "Device report: initial focus on Close = $initial")
            if (!initial) close.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus)
            compose.waitUntil(3_000) { focusedOn("Close") }
            repeat(rows.size) {
                close.performKeyInput { pressKey(Key.DirectionDown) }
                compose.waitForIdle()
            }
            compose.waitUntil(3_000) { focusedOn("Row 16") }
            compose.onNodeWithText("Row 16").assertIsDisplayed()
            repeat(rows.size - 1) {
                close.performKeyInput { pressKey(Key.DirectionUp) }
                compose.waitForIdle()
            }
            compose.waitUntil(3_000) { focusedOn("Row 1") }
            compose.onNodeWithText("Row 1").assertIsDisplayed()
        }
    }
}
