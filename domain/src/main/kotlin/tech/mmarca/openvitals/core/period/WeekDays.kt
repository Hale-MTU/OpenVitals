package tech.mmarca.openvitals.core.period

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/** The first day of the calendar week this date is in, for weeks that start on [weekStart]. */
fun LocalDate.startOfWeek(weekStart: DayOfWeek): LocalDate =
    with(TemporalAdjusters.previousOrSame(weekStart))

/** The column this weekday takes in a grid whose first column is [weekStart]: 0 to 6. */
fun DayOfWeek.columnFrom(weekStart: DayOfWeek): Int = Math.floorMod(value - weekStart.value, 7)

/** The seven weekdays in the order a week that starts on [weekStart] has them. */
fun weekDaysFrom(weekStart: DayOfWeek): List<DayOfWeek> = (0L..6L).map(weekStart::plus)
