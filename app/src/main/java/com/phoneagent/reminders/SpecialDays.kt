package com.phoneagent.reminders

import java.time.DayOfWeek
import java.time.LocalDate

/** Well-known international special days, plus Easter-based ones. */
object SpecialDays {

    private val fixed = mapOf(
        (1 to 1) to "New Year's Day",
        (2 to 14) to "Valentine's Day",
        (3 to 8) to "International Women's Day",
        (5 to 1) to "Labour Day",
        (10 to 31) to "Halloween",
        (12 to 24) to "Christmas Eve",
        (12 to 25) to "Christmas Day",
        (12 to 26) to "Boxing Day",
        (12 to 31) to "New Year's Eve"
    )

    fun easter(year: Int): LocalDate {
        val a = year % 19
        val b = year / 100
        val c = year % 100
        val d = b / 4
        val e = b % 4
        val f = (b + 8) / 25
        val g = (b - f + 1) / 3
        val h = (19 * a + b - d - g + 15) % 30
        val i = c / 4
        val k = c % 4
        val l = (32 + 2 * e + 2 * i - h - k) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val month = (h + l - 7 * m + 114) / 31
        val day = (h + l - 7 * m + 114) % 31 + 1
        return LocalDate.of(year, month, day)
    }

    fun on(ctx: android.content.Context, date: LocalDate): List<String> {
        val extra = Holidays.cached(ctx, date)
        if (extra.isNotEmpty()) return extra
        return builtIn(date)
    }

    private fun builtIn(date: LocalDate): List<String> {
        val out = mutableListOf<String>()
        fixed[date.monthValue to date.dayOfMonth]?.let { out += it }
        val easter = easter(date.year)
        when (date) {
            easter.minusDays(2) -> out += "Good Friday"
            easter -> out += "Easter Sunday"
            easter.plusDays(1) -> out += "Easter Monday"
        }
        if (date.monthValue == 5 && date.dayOfWeek == DayOfWeek.SUNDAY && date.dayOfMonth in 8..14) out += "Mother's Day (US date)"
        return out
    }

    fun upcoming(ctx: android.content.Context, from: LocalDate, days: Int): String {
        val lines = mutableListOf<String>()
        for (i in 0..days.coerceIn(1, 366)) {
            val d = from.plusDays(i.toLong())
            on(ctx, d).forEach { lines += "${d} (${d.dayOfWeek.name.lowercase().replaceFirstChar { c -> c.uppercase() }}): $it" }
        }
        return if (lines.isEmpty()) "No special days in the next $days day(s)." else lines.joinToString("\n")
    }
}
