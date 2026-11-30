package dev.relay.tv.data

/**
 * Memory-trim and image-cache sizing policy. Pure JVM logic so every trim level and tier is
 * unit-tested without an Android runtime.
 *
 * Matches Android's [android.content.ComponentCallbacks2] constants:
 * - 5  = `TRIM_MEMORY_RUNNING_MODERATE`
 * - 10 = `TRIM_MEMORY_RUNNING_LOW`
 * - 15 = `TRIM_MEMORY_RUNNING_CRITICAL`
 * - 20 = `TRIM_MEMORY_UI_HIDDEN`
 * - 40 = `TRIM_MEMORY_BACKGROUND`
 * - 60 = `TRIM_MEMORY_MODERATE`
 * - 80 = `TRIM_MEMORY_COMPLETE`
 */
object MemoryTrim {
    const val LEVEL_RUNNING_MODERATE = 5
    const val LEVEL_RUNNING_LOW = 10
    const val LEVEL_RUNNING_CRITICAL = 15
    const val LEVEL_UI_HIDDEN = 20
    const val LEVEL_BACKGROUND = 40
    const val LEVEL_MODERATE = 60
    const val LEVEL_COMPLETE = 80

    enum class Action {
        /** Below actionable pressure (e.g. `TRIM_MEMORY_RUNNING_MODERATE`). */
        NONE,
        /** Clear only cheap, quick-to-rebuild caches (guide caches + small Home library rows). */
        CHEAP_ONLY,
        /** Real memory pressure: clear both cheap caches and heavy Movies/Series/language row caches. */
        ALL_CACHES,
    }

    /**
     * On a TV, pressing the remote's Home button fires [LEVEL_UI_HIDDEN]. Clearing `browseHeads`
     * and `homeLangRows` there would force a 3–4 s rebuild on every return, so [LEVEL_UI_HIDDEN]
     * clears only cheap caches. Real pressure ([LEVEL_RUNNING_LOW], [LEVEL_RUNNING_CRITICAL], and
     * [LEVEL_BACKGROUND] or above) clears both cheap and heavy caches.
     */
    fun actionFor(level: Int): Action = when {
        level == LEVEL_UI_HIDDEN -> Action.CHEAP_ONLY
        level == LEVEL_RUNNING_LOW || level == LEVEL_RUNNING_CRITICAL || level >= LEVEL_BACKGROUND -> Action.ALL_CACHES
        else -> Action.NONE
    }

    fun apply(level: Int, clearCheap: () -> Unit, clearHeavy: () -> Unit): Action {
        val action = actionFor(level)
        when (action) {
            Action.NONE -> Unit
            Action.CHEAP_ONLY -> clearCheap()
            Action.ALL_CACHES -> {
                clearCheap()
                clearHeavy()
            }
        }
        return action
    }

    /**
     * Coil RAM cache share of the app's memory limit:
     * - Low-RAM devices (`ActivityManager.isLowRamDevice`): 12%
     * - Standard TVs (`!tier.fast`): 16%
     * - Fast devices (`tier.fast`): 20%
     */
    fun coilMemoryPercent(tier: DeviceTier, lowRam: Boolean): Double = when {
        lowRam -> 0.12
        !tier.fast -> 0.16
        else -> 0.20
    }
}
