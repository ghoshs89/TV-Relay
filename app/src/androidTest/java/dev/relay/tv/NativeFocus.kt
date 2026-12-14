package dev.relay.tv

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.ComposeTestRule

/**
 * Reads which control has focus from Compose's own focus state (the Focused semantics of every window,
 * dialogs included). Relay's Focusable tags each keyed control with its key, so the key is the focused
 * node's test tag. Replaces the old in-app FocusProbe: nothing in the app records focus for tests.
 */
object NativeFocus {
    /** A control has focus but carries no key (the sidebar's items, for example). */
    const val NO_KEY = "(no key)"

    /** Set by each test class from its compose rule. */
    @Volatile var rule: ComposeTestRule? = null

    private val focused = SemanticsMatcher.expectValue(SemanticsProperties.Focused, true)

    /** The focused control's key, [NO_KEY] for a focused control without one, or null when nothing has focus. */
    val key: String? get() = runCatching { read() }.getOrNull()

    private fun read(): String? {
        val compose = rule ?: error("NativeFocus.rule is not set")
        val nodes = compose.onAllNodes(focused, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)
        // A dialog's window is added after the screen under it: its focus is the one the remote acts on.
        val node = nodes.lastOrNull() ?: return null
        return tagOf(node) ?: NO_KEY
    }

    private fun tagOf(node: SemanticsNode): String? {
        var n: SemanticsNode? = node
        repeat(3) {
            val tag = n?.config?.getOrNull(SemanticsProperties.TestTag)
            if (tag != null) return tag
            n = n?.parent
        }
        return null
    }

    /** The id of the title the Home hero describes, from its "hero:<id>" tag. */
    fun heroTitleId(): Int? {
        val compose = rule ?: return null
        val hero = runCatching {
            compose.onAllNodes(SemanticsMatcher("hero") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("hero:") == true }, useUnmergedTree = true)
                .fetchSemanticsNodes(atLeastOneRootRequired = false)
        }.getOrNull()?.firstOrNull() ?: return null
        return hero.config.getOrNull(SemanticsProperties.TestTag)?.substringAfter("hero:")?.toIntOrNull()
    }
}
