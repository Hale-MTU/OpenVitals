package tech.mmarca.openvitals.domain.model

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class DashboardDataTest {

    @Test fun `DashboardData optional readings default to null`() {
        val data = DashboardData(date = LocalDate.of(2026, 1, 1))

        assertEquals(
            listOf(null, null, null, null, null, null),
            listOf(
                data.weightKg,
                data.weightTime,
                data.heightCm,
                data.heightTime,
                data.floorsClimbed,
                data.elevationGainedMeters,
            ),
        )
    }

    @Test fun `a tile's series follows the pass that reads its metric`() {
        val date = LocalDate.of(2026, 1, 1)
        val week = listOf(DailyHydration(date, 1.5))
        val shown = DashboardData(date = date, hydrationLiters = 1.5, hydrationWeek = week)

        // A pass for another metric leaves the series alone.
        val afterSteps = shown.mergeLoaded(
            DashboardData(date = date, steps = 100, loadedMetrics = setOf(DashboardMetric.STEPS)),
        )
        assertEquals(week, afterSteps.hydrationWeek)

        // A hydration pass that did not ask for the week drops it: the tile is small again.
        val afterHydration = shown.mergeLoaded(
            DashboardData(date = date, hydrationLiters = 1.7, loadedMetrics = setOf(DashboardMetric.HYDRATION)),
        )
        assertEquals(null, afterHydration.hydrationWeek)
        assertEquals(1.7, afterHydration.hydrationLiters, 0.0)
    }
}
