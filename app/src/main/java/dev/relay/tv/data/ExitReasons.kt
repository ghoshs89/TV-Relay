package dev.relay.tv.data

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Android keeps, for each app, the reasons its last processes ended (Android 11 and later). A process that is killed
 * for memory, or dies in native code, leaves no Java stack trace, so without this the log shows a restart and nothing
 * else. At start-up Relay writes every exit it has not written before, once, with what Android says.
 */
object ExitReasons {
    /** One exit, in plain values so the wording can be tested. */
    data class Exit(
        val timeMs: Long,
        val reason: Int,
        val description: String?,
        val importance: Int,
        val pssKb: Long,
        val rssKb: Long,
        val traceHead: String? = null,
    )

    fun reasonName(reason: Int): String = when (reason) {
        1 -> "exit(0) by the app"
        2 -> "signal (killed)"
        3 -> "Java crash"
        4 -> "native crash"
        5 -> "not responding (ANR)"
        6 -> "initialisation failure"
        7 -> "permission change"
        8 -> "low memory (killed by the system)"
        9 -> "excessive resource use"
        10 -> "user request"
        11 -> "user stopped"
        12 -> "dependency died"
        13 -> "other"
        14 -> "freezer"
        15 -> "package state change"
        16 -> "package updated"
        else -> "unknown ($reason)"
    }

    /** True for the endings that mean something went wrong; the rest are ordinary (updates, the viewer closing it). */
    fun isTrouble(reason: Int): Boolean = reason in setOf(2, 3, 4, 5, 6, 8, 9, 14)

    private fun clock(ms: Long) = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date(ms))

    /** The log line for one exit. */
    fun describe(e: Exit): String {
        val mem = if (e.pssKb > 0 || e.rssKb > 0) ", memory ${e.pssKb / 1024} MB used (${e.rssKb / 1024} MB resident)" else ""
        val bg = when {
            e.importance >= ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED -> ", it was in the background"
            e.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND -> ", it was on screen"
            else -> ""
        }
        val why = e.description?.takeIf { it.isNotBlank() }?.let { " · Android says: $it" }.orEmpty()
        return "Exit at ${clock(e.timeMs)}: ${reasonName(e.reason)}$bg$mem$why"
    }

    /** The exits newer than [lastSeenMs], oldest first, so each is written once. */
    fun fresh(all: List<Exit>, lastSeenMs: Long): List<Exit> = all.filter { it.timeMs > lastSeenMs }.sortedBy { it.timeMs }

    /** Writes any exit not yet written to the log. Cheap, and safe on any Android version. */
    fun logNew(ctx: Context) {
        if (Build.VERSION.SDK_INT < 30) return
        try {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
            val marker = File(ctx.filesDir, "exit-reasons.seen")
            val seen = runCatching { marker.readText().trim().toLong() }.getOrDefault(0L)
            val infos = am.getHistoricalProcessExitReasons(ctx.packageName, 0, 8)
            val all = infos.map {
                Exit(
                    it.timestamp, it.reason, it.description, it.importance, it.pss, it.rss,
                    if (it.reason == 5) runCatching { it.traceInputStream?.bufferedReader()?.useLines { l -> l.take(40).joinToString("\n") } }.getOrNull() else null,
                )
            }
            val news = fresh(all, seen)
            if (news.isEmpty()) return
            for (e in news) {
                val line = describe(e)
                if (isTrouble(e.reason)) AppLog.w("Exit", line) else AppLog.i("Exit", line)
                e.traceHead?.takeIf { it.isNotBlank() }?.let { AppLog.w("Exit", "ANR trace (first lines):\n$it") }
            }
            marker.writeText(news.maxOf { it.timeMs }.toString())
        } catch (e: Exception) {
            AppLog.w("Exit", "Couldn't read why the last run ended: ${e.javaClass.simpleName}")
        }
    }
}
