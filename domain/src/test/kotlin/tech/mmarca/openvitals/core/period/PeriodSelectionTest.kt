package tech.mmarca.openvitals.core.period

import java.time.DayOfWeek
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import tech.mmarca.healthcalculations.model.DatePeriod

class PeriodSelectionTest {

    private val today = LocalDate.of(2026, 4, 26)

    @Test fun `selectRange keeps future selected date capped at today`() {
        val selection = PeriodSelection(
            selectedRange = TimeRange.WEEK,
            selectedDate = today.plusDays(3),
        )

        val updated = selection.selectRange(TimeRange.MONTH, today)

        assertEquals(TimeRange.MONTH, updated.selectedRange)
        assertEquals(today, updated.selectedDate)
    }

    @Test fun `previousPeriod moves by selected range`() {
        val selection = PeriodSelection(
            selectedRange = TimeRange.MONTH,
            selectedDate = LocalDate.of(2026, 4, 15),
        )

        assertEquals(LocalDate.of(2026, 3, 15), selection.previousPeriod().selectedDate)
    }

    @Test fun `previousPeriod moves month by thirty days for rolling dates`() {
        val selection = PeriodSelection(
            selectedRange = TimeRange.MONTH,
            selectedDate = LocalDate.of(2026, 4, 15),
        )

        assertEquals(
            LocalDate.of(2026, 3, 16),
            selection.previousPeriod(WeekPeriodMode.LAST_7_DAYS).selectedDate,
        )
    }

    @Test fun `previousPeriod moves year by three hundred sixty five days for rolling dates`() {
        val selection = PeriodSelection(
            selectedRange = TimeRange.YEAR,
            selectedDate = LocalDate.of(2026, 4, 15),
        )

        assertEquals(
            LocalDate.of(2026, 4, 15).minusDays(365),
            selection.previousPeriod(WeekPeriodMode.LAST_7_DAYS).selectedDate,
        )
        assertEquals(LocalDate.of(2025, 4, 15), selection.previousPeriod().selectedDate)
    }

    @Test fun `nextPeriod moves month by thirty days for rolling dates`() {
        val selection = PeriodSelection(
            selectedRange = TimeRange.MONTH,
            selectedDate = today.minusDays(60),
        )

        val updated = selection.nextPeriod(today, WeekPeriodMode.LAST_7_DAYS)

        assertEquals(today.minusDays(30), updated.selectedDate)
    }

    @Test fun `nextPeriod does not move beyond current period`() {
        val selection = PeriodSelection(
            selectedRange = TimeRange.WEEK,
            selectedDate = today,
        )

        assertEquals(selection, selection.nextPeriod(today))
    }

    @Test fun `nextPeriod moves when the next period is not in the future`() {
        val selection = PeriodSelection(
            selectedRange = TimeRange.WEEK,
            selectedDate = today.minusWeeks(2),
        )

        val updated = selection.nextPeriod(today)

        assertEquals(today.minusWeeks(1), updated.selectedDate)
        assertFalse(updated.period(today).end.isAfter(today))
    }

    @Test fun `previousPeriodFor returns previous calendar period`() {
        val period = previousPeriodFor(
            range = TimeRange.MONTH,
            anchorDate = LocalDate.of(2026, 4, 15),
            today = today,
        )

        assertEquals(LocalDate.of(2026, 3, 1), period.start)
        assertEquals(LocalDate.of(2026, 3, 31), period.end)
    }

    @Test fun `displayPeriodFor keeps full Monday to Sunday week even when today is mid week`() {
        val wednesday = LocalDate.of(2026, 5, 27)
        val period = displayPeriodFor(
            range = TimeRange.WEEK,
            anchorDate = wednesday,
            today = wednesday,
            weekPeriodMode = WeekPeriodMode.MONDAY_TO_SUNDAY,
        )

        assertEquals(LocalDate.of(2026, 5, 25), period.start)
        assertEquals(LocalDate.of(2026, 5, 31), period.end)
    }

    @Test fun `a calendar week runs from the chosen first day, whichever day of it is picked`() {
        // 24 May 2026 is a Sunday, 23 May a Saturday.
        val firstDays = mapOf(
            DayOfWeek.SUNDAY to LocalDate.of(2026, 5, 24),
            DayOfWeek.SATURDAY to LocalDate.of(2026, 5, 23),
        )

        firstDays.forEach { (weekStart, firstDay) ->
            (0L..6L).forEach { offset ->
                val week = displayPeriodFor(
                    range = TimeRange.WEEK,
                    anchorDate = firstDay.plusDays(offset),
                    today = firstDay.plusDays(offset),
                    weekPeriodMode = WeekPeriodMode(rolling = false, weekStart = weekStart),
                )

                assertEquals(DatePeriod(firstDay, firstDay.plusDays(6)), week)
            }
        }
    }

    @Test fun `on a Sunday a week that starts on Sunday is one day old`() {
        val sunday = LocalDate.of(2026, 5, 24)
        val mode = WeekPeriodMode(rolling = false, weekStart = DayOfWeek.SUNDAY)

        val current = periodFor(TimeRange.WEEK, sunday, sunday, mode)
        val previous = previousPeriodFor(TimeRange.WEEK, sunday, sunday, mode)

        assertEquals(DatePeriod(sunday, sunday), current)
        assertEquals(DatePeriod(LocalDate.of(2026, 5, 17), LocalDate.of(2026, 5, 23)), previous)
    }

    @Test fun `displayPeriodFor rolling mode ends each window on the anchor`() {
        val ranges = listOf(TimeRange.WEEK, TimeRange.MONTH, TimeRange.YEAR)

        assertEquals(
            mapOf(
                TimeRange.WEEK to DatePeriod(today.minusDays(6), today),
                TimeRange.MONTH to DatePeriod(today.minusDays(29), today),
                TimeRange.YEAR to DatePeriod(today.minusDays(364), today),
            ),
            ranges.associateWith {
                displayPeriodFor(
                    range = it,
                    anchorDate = today,
                    today = today,
                    weekPeriodMode = WeekPeriodMode.LAST_7_DAYS,
                )
            },
        )
    }

    @Test fun `calendar mode keeps calendar month and year windows`() {
        val month = displayPeriodFor(range = TimeRange.MONTH, anchorDate = today, today = today)
        val year = displayPeriodFor(range = TimeRange.YEAR, anchorDate = today, today = today)

        assertEquals(LocalDate.of(2026, 4, 1), month.start)
        assertEquals(LocalDate.of(2026, 1, 1), year.start)
    }

    @Test fun `previousPeriodFor returns the previous rolling month window`() {
        val period = previousPeriodFor(
            range = TimeRange.MONTH,
            anchorDate = today,
            today = today,
            weekPeriodMode = WeekPeriodMode.LAST_7_DAYS,
        )

        assertEquals(today.minusDays(59), period.start)
        assertEquals(today.minusDays(30), period.end)
    }
}
