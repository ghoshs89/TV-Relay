package dev.relay.tv.ui

import java.text.DateFormatSymbols
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * The times printed in a guide cell, short enough to fit it. A 30-minute cell is about 120 dp wide, which
 * "11:00 PM – 11:30 PM" never fitted, so every cell used to end in "…" and never said when anything ended.
 *
 * - Start and end in the same half of the day share one AM/PM: "11–11:30 PM".
 * - Whole hours drop ":00": "11 PM", "11–11:30 PM".
 * - Cells shorter than [START_ONLY_BELOW_MIN] minutes show only the start: "11:30 PM" (the ruler above
 *   gives the rest); the focused cell shows the whole range with [full].
 */
object GuideTimes {
    /** The guide's scale: 1 minute is this many dp (1 hour = 240 dp). */
    const val DP_PER_MIN = 4f

    /** Cells narrower than this many minutes of the scale show only their start time. */
    const val START_ONLY_BELOW_MIN = 45

    /** What a cell [widthDp] wide shows for a programme from [start] to [end] (epoch seconds). */
    fun range(
        start: Long,
        end: Long,
        widthDp: Float,
        zone: TimeZone = TimeZone.getDefault(),
        locale: Locale = Locale.getDefault(),
    ): String =
        if (widthDp < START_ONLY_BELOW_MIN * DP_PER_MIN) single(start, zone, locale) else full(start, end, zone, locale)

    /** The whole range, as compact as it can be: "11–11:30 PM", "11:30 PM–12:15 AM". */
    fun full(start: Long, end: Long, zone: TimeZone = TimeZone.getDefault(), locale: Locale = Locale.getDefault()): String {
        val a = parts(start, zone, locale)
        val b = parts(end, zone, locale)
        val first = if (a.meridiem == b.meridiem && sameDay(start, end, zone)) a.clock else "${a.clock} ${a.meridiem}"
        return "$first–${b.clock} ${b.meridiem}"
    }

    /** One time: "11 PM", "11:30 PM". */
    fun single(sec: Long, zone: TimeZone = TimeZone.getDefault(), locale: Locale = Locale.getDefault()): String {
        val p = parts(sec, zone, locale)
        return "${p.clock} ${p.meridiem}"
    }

    private class Parts(val clock: String, val meridiem: String)

    private fun parts(sec: Long, zone: TimeZone, locale: Locale): Parts {
        val cal = Calendar.getInstance(zone, locale).apply { timeInMillis = sec * 1000 }
        val hour = cal.get(Calendar.HOUR).let { if (it == 0) 12 else it }
        val minute = cal.get(Calendar.MINUTE)
        val clock = if (minute == 0) "$hour" else "$hour:${minute.toString().padStart(2, '0')}"
        val meridiem = DateFormatSymbols.getInstance(locale).amPmStrings[cal.get(Calendar.AM_PM)]
        return Parts(clock, meridiem)
    }

    /** 11 PM to 11:30 PM the next night shares "PM" but is not one evening, so it keeps both. */
    private fun sameDay(a: Long, b: Long, zone: TimeZone): Boolean {
        val ca = Calendar.getInstance(zone).apply { timeInMillis = a * 1000 }
        val cb = Calendar.getInstance(zone).apply { timeInMillis = b * 1000 }
        return ca.get(Calendar.YEAR) == cb.get(Calendar.YEAR) && ca.get(Calendar.DAY_OF_YEAR) == cb.get(Calendar.DAY_OF_YEAR)
    }
}
