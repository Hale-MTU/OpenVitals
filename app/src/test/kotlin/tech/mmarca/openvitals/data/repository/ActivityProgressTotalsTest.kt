package tech.mmarca.openvitals.data.repository

import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test
import tech.mmarca.healthcalculations.model.ActivityProgressPoint
import tech.mmarca.healthcalculations.model.DailySteps

class ActivityProgressTotalsTest {

    private val date = LocalDate.of(2026, 12, 15)

    private fun point(hour: Int, share: Double) = ActivityProgressPoint(
        time = Instant.parse("2026-12-15T%02d:00:00Z".format(hour)),
        totalSteps = (4_000 * share).toLong(),
        totalDistanceMeters = 3_000.0 * share,
        totalCaloriesBurnedKcal = 900.0 * share,
        totalActiveCaloriesKcal = 200.0 * share,
        totalFloorsClimbed = (6 * share).toInt(),
    )

    private val line = listOf(point(6, 0.5), point(12, 1.0))

    @Test
    fun `each metric's line ends at the day's total and keeps its shape`() {
        val day = DailySteps(date, steps = 8_078, distanceMeters = 6_000.0, floorsClimbed = 12, activeCaloriesKcal = 300.0)

        val (middle, end) = line.endingAt(day)

        assertEquals(8_078L, end.totalSteps)
        assertEquals(4_039L, middle.totalSteps)
        assertEquals(6_000.0, end.totalDistanceMeters!!, 1e-6)
        assertEquals(300.0, end.totalActiveCaloriesKcal!!, 1e-6)
        assertEquals(12, end.totalFloorsClimbed)
        assertEquals(6, middle.totalFloorsClimbed)
        // Not a figure of the day's steps read.
        assertEquals(900.0, end.totalCaloriesBurnedKcal!!, 1e-6)
    }

    @Test
    fun `a day whose totals are missing or zero leaves the line as it was read`() {
        assertEquals(line, line.endingAt(null))
        assertEquals(line, line.endingAt(DailySteps(date, steps = 0, distanceMeters = 0.0)))
    }
}
