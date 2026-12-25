package tech.mmarca.openvitals.core.period

import java.time.DayOfWeek

enum class TimeRange(val label: String, val days: Int) {
    DAY("Day", 1),
    WEEK("Week", 7),
    MONTH("Month", 30),
    YEAR("Year", 365),
}

/**
 * How a week, a month and a year are cut: by the calendar, or as windows that end on the chosen
 * day. [weekStart] counts in both: a rolling month is still drawn as a grid with a column per weekday.
 */
data class WeekPeriodMode(
    val rolling: Boolean,
    val weekStart: DayOfWeek = DayOfWeek.MONDAY,
) {
    companion object {
        val MONDAY_TO_SUNDAY = WeekPeriodMode(rolling = false)
        val LAST_7_DAYS = WeekPeriodMode(rolling = true)
    }
}

fun WeekPeriodMode.usesRollingDates(): Boolean = rolling
