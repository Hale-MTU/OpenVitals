package tech.mmarca.openvitals.domain.preferences

import java.time.DayOfWeek
import tech.mmarca.openvitals.core.period.WeekPeriodMode

/**
 * The stored choice between calendar periods and rolling ones. The names are what is on disk:
 * [MONDAY_TO_SUNDAY] is any calendar week, whichever of [WeekStartOptions] it starts on.
 */
enum class ActivityWeekMode {
    MONDAY_TO_SUNDAY,
    LAST_7_DAYS,
}

/** The days a week can start on, in the order the setting offers them. */
val WeekStartOptions: List<DayOfWeek> = listOf(DayOfWeek.MONDAY, DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)

fun ActivityWeekMode.toWeekPeriodMode(weekStart: DayOfWeek): WeekPeriodMode =
    WeekPeriodMode(rolling = this == ActivityWeekMode.LAST_7_DAYS, weekStart = weekStart)
