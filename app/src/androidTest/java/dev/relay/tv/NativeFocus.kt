package dev.relay.tv

import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry

/**
 * Reads which control has input focus from the accessibility tree, as a person's remote sees it.
 * Relay's Focusable tags each keyed control and the window roots expose test tags as resource ids,
 * so the key is the focused node's resource name. Replaces the old in-app FocusProbe.
 */
object NativeFocus {
    /** A control has focus but carries no key (the sidebar's items, for example). */
    const val NO_KEY = "(no key)"

    /** The focused control's key, [NO_KEY] for a focused control without one, or null when nothing has focus. */
    val key: String? get() = runCatching { read() }.getOrNull()

    private fun read(): String? {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val info = automation.serviceInfo
        if (info != null && info.flags and AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS == 0) {
            info.flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            automation.serviceInfo = info
        }
        val windows = automation.windows
        val roots = (windows.filter { it.isFocused } + windows.filter { it.isActive && !it.isFocused })
            .mapNotNull { it.root }
            .ifEmpty { listOfNotNull(automation.rootInActiveWindow) }
        for (root in roots) {
            val node = find(root) ?: continue
            return node.viewIdResourceName?.substringAfterLast(":id/")?.takeIf { it.isNotEmpty() } ?: NO_KEY
        }
        return null
    }

    private fun find(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isFocused) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            find(child)?.let { return it }
        }
        return null
    }

    /** The id of the title the Home hero describes, from its "hero:<id>" tag. */
    fun heroTitleId(): Int? {
        val device = androidx.test.uiautomator.UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val hero = device.findObject(androidx.test.uiautomator.By.res(java.util.regex.Pattern.compile("(.*:id/)?hero:.*"))) ?: return null
        return hero.resourceName?.substringAfterLast("hero:")?.toIntOrNull()
    }
}
