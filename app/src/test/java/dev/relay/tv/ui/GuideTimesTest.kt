package dev.relay.tv.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

class GuideTimesTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private val us = Locale.US

    /** Epoch seconds for 14 Dec 2026, [h]:[m] UTC, plus [dayOffset] days. */
    private fun at(h: Int, m: Int, dayOffset: Int = 0): Long =
        Calendar.getInstance(utc, us).apply {
            clear()
            set(2026, Calendar.DECEMBER, 14 + dayOffset, h, m)
        }.timeInMillis / 1000

    private val wide = 60 * GuideTimes.DP_PER_MIN // an hour-long cell
    private val narrow = 30 * GuideTimes.DP_PER_MIN // a half-hour cell

    @Test fun sameHalfOfTheDayShowsAmPmOnce() {
        assertEquals("11–11:30 PM", GuideTimes.range(at(23, 0), at(23, 30), wide, utc, us))
        assertEquals("9:15–10:45 AM", GuideTimes.range(at(9, 15), at(10, 45), wide, utc, us))
    }

    @Test fun wholeHoursDropTheirMinutes() {
        assertEquals("8–9 PM", GuideTimes.range(at(20, 0), at(21, 0), wide, utc, us))
        assertEquals("8:30–9 PM", GuideTimes.range(at(20, 30), at(21, 0), wide, utc, us))
    }

    @Test fun crossingNoonOrMidnightKeepsBothAmPm() {
        assertEquals("11:30 AM–12:30 PM", GuideTimes.range(at(11, 30), at(12, 30), wide, utc, us))
        assertEquals("11:30 PM–12:30 AM", GuideTimes.range(at(23, 30), at(0, 30, dayOffset = 1), wide, utc, us))
        // Same "PM" but on different days: both kept.
        assertEquals("11 PM–11:30 PM", GuideTimes.full(at(23, 0), at(23, 30, dayOffset = 1), utc, us))
    }

    @Test fun cellsUnderFortyFiveMinutesShowOnlyTheStart() {
        assertEquals("11 PM", GuideTimes.range(at(23, 0), at(23, 30), narrow, utc, us))
        assertEquals("11:30 PM", GuideTimes.range(at(23, 30), at(0, 0, dayOffset = 1), narrow, utc, us))
        // Exactly 45 minutes is wide enough for the range.
        assertEquals("1–1:45 AM", GuideTimes.range(at(1, 0), at(1, 45), 45 * GuideTimes.DP_PER_MIN, utc, us))
        assertEquals("1 AM", GuideTimes.range(at(1, 0), at(1, 45), 44 * GuideTimes.DP_PER_MIN, utc, us))
    }

    @Test fun midnightAndNoonReadAsTwelve() {
        assertEquals("12 AM", GuideTimes.single(at(0, 0), utc, us))
        assertEquals("12:05 PM", GuideTimes.single(at(12, 5), utc, us))
    }

    @Test fun theFullRangeIsWhatTheFocusedCellShows() {
        assertEquals("11–11:30 PM", GuideTimes.full(at(23, 0), at(23, 30), utc, us))
    }
}
