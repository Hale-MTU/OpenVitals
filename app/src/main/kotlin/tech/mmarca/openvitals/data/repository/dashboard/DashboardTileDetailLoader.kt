package tech.mmarca.openvitals.data.repository.dashboard

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import tech.mmarca.healthcalculations.model.ActivityProgressPoint
import tech.mmarca.openvitals.data.repository.endingAt
import tech.mmarca.openvitals.domain.model.DailyHydration
import tech.mmarca.openvitals.domain.model.DashboardQuery
import tech.mmarca.openvitals.domain.model.DashboardTileDetail
import tech.mmarca.openvitals.healthconnect.HealthConnectManager

/** What [DashboardTileDetailLoader] read; a series that was not asked for, or not permitted, is null. */
internal data class DashboardTileDetails(
    val stepsProgress: List<ActivityProgressPoint>? = null,
    val hydrationWeek: List<DailyHydration>? = null,
)

/**
 * The series behind the dashboard's chart tiles. Apart from the day's figures
 * because most dashboards never ask: a tile reads its series only when the
 * user gave it a size that draws the chart, and only in the pass that reads
 * its metric, so the tile's loading and refused states cover both.
 *
 * The reads go through the readers' own guard. A refused one comes back
 * empty and marks the pass, and the tile is asked for again with the rest.
 */
internal class DashboardTileDetailLoader(
    private val hc: HealthConnectManager,
) {
    suspend fun load(query: DashboardQuery, granted: Set<String>): DashboardTileDetails = coroutineScope {
        val wanted = query.tileDetails.filter { it.metric in query.visibleMetrics }
        if (wanted.isEmpty()) return@coroutineScope DashboardTileDetails()
        // The large tile's second row; without the permission the figure is left out.
        val withDistance = MetricReadPermissions.readDistancePermission in granted
        val withActiveCalories = MetricReadPermissions.readActiveCaloriesPermission in granted
        val wantsSteps = DashboardTileDetail.STEPS_INTRADAY in wanted &&
            MetricReadPermissions.readStepsPermission in granted
        val dayTotals = async {
            if (wantsSteps) {
                hc.readDailySteps(
                    startDate = query.date,
                    endDate = query.date,
                    includeDistance = withDistance,
                    includeActiveCalories = withActiveCalories,
                ).firstOrNull()
            } else {
                null
            }
        }
        val steps = async {
            if (wantsSteps) {
                hc.readActivityProgress(
                    date = query.date,
                    includeDistance = withDistance,
                    includeCalories = false,
                    includeActiveCalories = withActiveCalories,
                    includeWheelchairPushes = false,
                    includeFloors = false,
                    includeElevation = false,
                )
            } else {
                null
            }
        }
        val hydration = async {
            if (DashboardTileDetail.HYDRATION_WEEK in wanted && MetricReadPermissions.readHydrationPermission in granted) {
                hc.readDailyHydration(query.date.minusDays(HydrationWeekDays - 1L), query.date)
            } else {
                null
            }
        }
        DashboardTileDetails(stepsProgress = steps.await()?.endingAt(dayTotals.await()), hydrationWeek = hydration.await())
    }

    private companion object {
        const val HydrationWeekDays = 7
    }
}
