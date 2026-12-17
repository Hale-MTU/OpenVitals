package tech.mmarca.openvitals.data.repository.dashboard

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tech.mmarca.healthcalculations.model.ActivityProgressPoint
import tech.mmarca.healthcalculations.model.DailySteps
import tech.mmarca.openvitals.domain.model.DailyHydration
import tech.mmarca.openvitals.domain.model.DashboardMetric
import tech.mmarca.openvitals.domain.model.DashboardQuery
import tech.mmarca.openvitals.domain.model.DashboardTileDetail
import tech.mmarca.openvitals.healthconnect.HealthConnectManager

/** A chart tile's series is read only when asked for, with its metric, and with the permission. */
class DashboardTileDetailLoaderTest {

    private val date = LocalDate.of(2026, 11, 20)
    private val steps = listOf(
        ActivityProgressPoint(
            time = Instant.parse("2026-11-20T09:00:00Z"),
            totalSteps = 1_200,
            totalDistanceMeters = null,
            totalCaloriesBurnedKcal = null,
        ),
    )
    private val week = (0L..6L).map { DailyHydration(date.minusDays(6 - it), liters = 1.0 + it / 10.0) }

    private val everything = setOf(
        MetricReadPermissions.readStepsPermission,
        MetricReadPermissions.readDistancePermission,
        MetricReadPermissions.readActiveCaloriesPermission,
        MetricReadPermissions.readHydrationPermission,
    )

    private fun hc(daySteps: Long = 1_200) = mockk<HealthConnectManager> {
        coEvery { readDailySteps(any(), any(), any(), any(), any(), any(), any(), any()) } returns
            listOf(DailySteps(date, steps = daySteps, distanceMeters = 0.0))
        coEvery {
            readActivityProgress(any(), any(), any(), any(), any(), any(), any(), any(), any())
        } returns steps
        coEvery { readDailyHydration(any(), any()) } returns week
    }

    private fun query(
        details: Set<DashboardTileDetail>,
        metrics: Set<DashboardMetric> = setOf(DashboardMetric.STEPS, DashboardMetric.HYDRATION),
    ) = DashboardQuery(date = date, visibleMetrics = metrics, tileDetails = details)

    @Test
    fun `a query that asks for no series reads nothing`() = runTest {
        val hc = hc()

        val loaded = DashboardTileDetailLoader(hc).load(query(emptySet()), everything)

        assertEquals(DashboardTileDetails(), loaded)
        coVerify(exactly = 0) {
            hc.readActivityProgress(any(), any(), any(), any(), any(), any(), any(), any(), any())
        }
        coVerify(exactly = 0) { hc.readDailyHydration(any(), any()) }
    }

    @Test
    fun `the steps series comes with distance and active calories when they are readable`() = runTest {
        val hc = hc()

        val loaded = DashboardTileDetailLoader(hc).load(query(setOf(DashboardTileDetail.STEPS_INTRADAY)), everything)

        assertEquals(steps, loaded.stepsProgress)
        assertNull(loaded.hydrationWeek)
        coVerify(exactly = 1) {
            hc.readActivityProgress(
                date = date,
                includeSteps = true,
                includeDistance = true,
                includeCalories = false,
                includeActiveCalories = true,
                includeCaloriesEstimate = false,
                includeWheelchairPushes = false,
                includeFloors = false,
                includeElevation = false,
            )
        }
    }

    @Test
    fun `the steps series ends at the day's total`() = runTest {
        val loaded = DashboardTileDetailLoader(hc(daySteps = 2_700))
            .load(query(setOf(DashboardTileDetail.STEPS_INTRADAY)), everything)

        assertEquals(2_700L, loaded.stepsProgress?.last()?.totalSteps)
    }

    @Test
    fun `the steps series leaves out the figures it has no permission for`() = runTest {
        val hc = hc()

        DashboardTileDetailLoader(hc).load(
            query(setOf(DashboardTileDetail.STEPS_INTRADAY)),
            setOf(MetricReadPermissions.readStepsPermission),
        )

        coVerify(exactly = 1) {
            hc.readActivityProgress(
                date = date,
                includeSteps = true,
                includeDistance = false,
                includeCalories = false,
                includeActiveCalories = false,
                includeCaloriesEstimate = false,
                includeWheelchairPushes = false,
                includeFloors = false,
                includeElevation = false,
            )
        }
    }

    @Test
    fun `the hydration series is the seven days ending on the day shown`() = runTest {
        val hc = hc()

        val loaded = DashboardTileDetailLoader(hc).load(query(setOf(DashboardTileDetail.HYDRATION_WEEK)), everything)

        assertEquals(week, loaded.hydrationWeek)
        assertNull(loaded.stepsProgress)
        coVerify(exactly = 1) { hc.readDailyHydration(date.minusDays(6), date) }
    }

    @Test
    fun `a series without its read permission is not read`() = runTest {
        val hc = hc()

        val loaded = DashboardTileDetailLoader(hc).load(
            query(setOf(DashboardTileDetail.STEPS_INTRADAY, DashboardTileDetail.HYDRATION_WEEK)),
            granted = emptySet(),
        )

        assertEquals(DashboardTileDetails(), loaded)
        coVerify(exactly = 0) {
            hc.readActivityProgress(any(), any(), any(), any(), any(), any(), any(), any(), any())
        }
        coVerify(exactly = 0) { hc.readDailyHydration(any(), any()) }
    }

    @Test
    fun `a series is read only in the pass that reads its metric`() = runTest {
        // The dashboard loads each metric group in a pass of its own; the steps chart must not ride the sleep pass.
        val hc = hc()

        val loaded = DashboardTileDetailLoader(hc).load(
            query(
                details = setOf(DashboardTileDetail.STEPS_INTRADAY, DashboardTileDetail.HYDRATION_WEEK),
                metrics = setOf(DashboardMetric.SLEEP, DashboardMetric.HYDRATION),
            ),
            everything,
        )

        assertNull(loaded.stepsProgress)
        assertEquals(week, loaded.hydrationWeek)
    }
}
