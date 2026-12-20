package com.winlator.ui.theme

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Single source of truth for the Christmas / New Year celebration window.
 *
 * The Frost Christmas decoration and the once-a-day greeting dialog are only
 * available from 23 December 2026 up to and including 1 January 2027,
 * based on the device local date and time. Outside that window neither the
 * decoration nor the dialog appears.
 */
object ChristmasSeason {
    // Celebration window (device local time). The end date is exclusive:
    // 2027-01-02 00:00 local, so the whole of 1 January 2027 is included.
    private const val START_YEAR = 2026
    private const val START_MONTH = Calendar.DECEMBER
    private const val START_DAY = 23
    private const val END_YEAR = 2027
    private const val END_MONTH = Calendar.JANUARY
    private const val END_DAY = 2

    fun isActive(calendar: Calendar): Boolean {
        val timeZone = calendar.timeZone
        val startMillis = millisAtStartOfDay(timeZone, START_YEAR, START_MONTH, START_DAY)
        val endMillis = millisAtStartOfDay(timeZone, END_YEAR, END_MONTH, END_DAY)
        val now = calendar.timeInMillis
        return now >= startMillis && now < endMillis
    }

    fun isActiveNow(): Boolean = isActive(Calendar.getInstance())

    /** Stable per-day key (device local date) used for the once-a-day dialog. */
    fun dayKey(calendar: Calendar): String = String.format(
        Locale.US,
        "%04d-%02d-%02d",
        calendar.get(Calendar.YEAR),
        calendar.get(Calendar.MONTH) + 1,
        calendar.get(Calendar.DAY_OF_MONTH),
    )

    fun todayKey(): String = dayKey(Calendar.getInstance())

    private fun millisAtStartOfDay(timeZone: TimeZone, year: Int, month: Int, day: Int): Long {
        val calendar = Calendar.getInstance(timeZone, Locale.US)
        calendar.clear()
        calendar.set(year, month, day, 0, 0, 0)
        return calendar.timeInMillis
    }
}
