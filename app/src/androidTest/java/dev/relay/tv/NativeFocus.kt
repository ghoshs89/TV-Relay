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
        val compose = rule ?: return readAccessibility()
        val nodes = compose.onAllNodes(focused, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)
        // A dialog's window is added after the screen under it: its focus is the one the remote acts on.
        val node = nodes.lastOrNull() ?: return null
        return tagOf(node) ?: NO_KEY
    }

    /**
     * Without a compose rule (tests driven only by UI Automator): the input-focused node of the focused
     * window. Its key is its resource id, or that of the nearest tagged node inside it (Compose can report
     * focus on the layout node around the tagged one). The service's flags are left as UI Automator set them.
     */
    /** Drops UI Automation's cached node tree, so the next lookup sees the screen as it is now (API 34+). */
    fun refresh() {
        val automation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation
        if (android.os.Build.VERSION.SDK_INT >= 34) runCatching { automation.clearCache() }
    }

    private fun readAccessibility(): String? {
        val automation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation
        refresh()
        val windows = runCatching { automation.windows }.getOrDefault(emptyList())
        val roots = (windows.filter { it.isFocused } + windows.filter { it.isActive && !it.isFocused })
            .mapNotNull { it.root }
            .ifEmpty { listOfNotNull(automation.rootInActiveWindow) }
        for (root in roots) {
            val node = deepestFocused(root) ?: continue
            // Relay's keys look like "prefix:value"; a layout tag such as "channel_row_fav" is not one.
            keyAround(node)?.let { return it }
            idOf(node)?.let { return it }
            // A focused host view (nothing inside Compose focused) covers most of the window: never look
            // inside it, or any tagged control on screen would be reported.
            val r = android.graphics.Rect().also(root::getBoundsInScreen)
            val n = android.graphics.Rect().also(node::getBoundsInScreen)
            val small = n.width().toLong() * n.height() * 3 < r.width().toLong() * r.height()
            return (if (small) taggedInside(node) else null) ?: NO_KEY
        }
        return null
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

    private fun isKey(id: String?) = id != null && ':' in id

    /** The nearest key on [node] or one of its first few ancestors. */
    private fun keyAround(node: android.view.accessibility.AccessibilityNodeInfo): String? {
        var n: android.view.accessibility.AccessibilityNodeInfo? = node
        repeat(4) {
            val id = n?.let(::idOf)
            if (isKey(id)) return id
            n = n?.parent ?: return null
        }
        return null
    }

    private fun idOf(node: android.view.accessibility.AccessibilityNodeInfo): String? =
        node.viewIdResourceName?.substringAfterLast(":id/")?.takeIf { it.isNotEmpty() }

    private fun deepestFocused(node: android.view.accessibility.AccessibilityNodeInfo): android.view.accessibility.AccessibilityNodeInfo? {
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            deepestFocused(child)?.let { return it }
        }
        return if (node.isFocused && node.className?.toString() != "android.widget.FrameLayout" &&
            node.className?.toString() != "androidx.compose.ui.platform.ComposeView"
        ) node else null
    }

    private fun taggedInside(node: android.view.accessibility.AccessibilityNodeInfo): String? {
        val queue = ArrayDeque(listOf(node))
        var seen = 0
        var other: String? = null
        while (queue.isNotEmpty() && seen < 40) {
            val n = queue.removeFirst()
            seen++
            val id = idOf(n)
            if (isKey(id)) return id
            if (other == null) other = id
            for (i in 0 until n.childCount) n.getChild(i)?.let(queue::addLast)
        }
        return other
    }

    /** The id of the title the Home hero describes, from its "hero:<id>" tag. */
    fun heroTitleId(): Int? {
        val compose = rule ?: return heroFromAccessibility()
        val hero = runCatching {
            compose.onAllNodes(SemanticsMatcher("hero") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("hero:") == true }, useUnmergedTree = true)
                .fetchSemanticsNodes(atLeastOneRootRequired = false)
        }.getOrNull()?.firstOrNull() ?: return null
        return hero.config.getOrNull(SemanticsProperties.TestTag)?.substringAfter("hero:")?.toIntOrNull()
    }

    private fun heroFromAccessibility(): Int? {
        val device = androidx.test.uiautomator.UiDevice.getInstance(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation())
        val hero = device.findObject(androidx.test.uiautomator.By.res(java.util.regex.Pattern.compile("(.*:id/)?hero:.*"))) ?: return null
        return hero.resourceName?.substringAfterLast("hero:")?.toIntOrNull()
    }
}
