package tech.mmarca.openvitals.features.dashboard

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.model.ActivityProgressPoint
import tech.mmarca.healthcalculations.model.SleepData
import tech.mmarca.healthcalculations.model.SleepStage
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.domain.model.DailyHydration
import tech.mmarca.openvitals.domain.model.DashboardData
import tech.mmarca.openvitals.domain.model.DashboardMetric
import tech.mmarca.openvitals.domain.model.DashboardTileDetail
import tech.mmarca.openvitals.domain.preferences.DashboardWidgetSize
import tech.mmarca.openvitals.domain.preferences.UnitSystem

class DashboardTileDetailMapperTest {

    private val date = LocalDate.of(2026, 11, 20)
    private val zone = ZoneOffset.UTC
    private val unitFormatter = UnitFormatter(unitSystemProvider = { UnitSystem.METRIC })
    private val goals = DashboardDailyGoals(steps = 8_000.0, hydrationLiters = 2.0)

    private fun detail(
        id: DashboardWidgetId,
        data: DashboardData,
        now: Instant = date.plusDays(3).atStartOfDay(zone).toInstant(),
    ) = DashboardTileDetailMapper.detailFor(
        widgetId = id,
        data = data,
        dailyGoals = goals,
        unitFormatter = unitFormatter,
        dateTimeFormatterProvider = DateTimeFormatterProvider(),
        zone = zone,
        now = now,
    )

    private fun point(hour: Int, steps: Long, meters: Double? = null, activeKcal: Double? = null) =
        ActivityProgressPoint(
            time = date.atTime(hour, 0).toInstant(zone),
            totalSteps = steps,
            totalDistanceMeters = meters,
            totalCaloriesBurnedKcal = null,
            totalActiveCaloriesKcal = activeKcal,
        )

    // Which series to read.

    @Test
    fun `a series is read for a chart-sized tile and for the tile being previewed, and for no other`() {
        val placed = listOf(DashboardWidgetId.STEPS, DashboardWidgetId.HYDRATION, DashboardWidgetId.SLEEP)

        assertEquals(emptySet<DashboardTileDetail>(), dashboardTileDetailsFor(placed, emptyMap()))
        assertEquals(
            setOf(DashboardTileDetail.HYDRATION_WEEK),
            dashboardTileDetailsFor(placed, mapOf(DashboardWidgetId.HYDRATION to DashboardWidgetSize.WIDE)),
        )
        assertEquals(
            setOf(DashboardTileDetail.STEPS_INTRADAY),
            dashboardTileDetailsFor(placed, emptyMap(), previewing = DashboardWidgetId.STEPS),
        )
        // Sleep charts the night its tile already loads; a tall tile draws the ring.
        assertEquals(
            emptySet<DashboardTileDetail>(),
            dashboardTileDetailsFor(
                placed,
                mapOf(
                    DashboardWidgetId.SLEEP to DashboardWidgetSize.LARGE,
                    DashboardWidgetId.HYDRATION to DashboardWidgetSize.TALL,
                ),
            ),
        )
    }

    // Steps.

    @Test
    fun `the steps line starts at midnight, follows the totals and holds to the end of a past day`() {
        val data = DashboardData(
            date = date,
            steps = 6_400,
            stepsProgress = listOf(point(6, 0), point(12, 3_200), point(18, 6_400)),
        )

        val steps = detail(DashboardWidgetId.STEPS, data) as DashboardTileDetailDisplay.Steps

        assertEquals(listOf(0f, 0.25f, 0.5f, 0.75f, 1f), steps.points.map { it.xFraction })
        assertEquals(listOf(0.0, 0.0, 3_200.0, 6_400.0, 6_400.0), steps.points.map { it.value })
        // The goal is above the day's total, so the goal sets the top of the plot.
        assertEquals(8_000.0, steps.maxValue, 0.0)
        assertEquals(80, steps.percent)
        assertEquals("1,600", steps.remaining?.value)
    }

    @Test
    fun `today's steps line stops at now`() {
        val data = DashboardData(date = date, steps = 3_200, stepsProgress = listOf(point(6, 0), point(12, 3_200)))

        val steps = detail(
            DashboardWidgetId.STEPS,
            data,
            now = date.atTime(15, 0).toInstant(zone),
        ) as DashboardTileDetailDisplay.Steps

        assertEquals(0.625f, steps.points.last().xFraction)
    }

    @Test
    fun `a day past its goal has nothing left and scales to its total`() {
        val data = DashboardData(date = date, steps = 12_000, stepsProgress = listOf(point(20, 12_000)))

        val steps = detail(DashboardWidgetId.STEPS, data) as DashboardTileDetailDisplay.Steps

        assertNull(steps.remaining)
        assertEquals(12_000.0, steps.maxValue, 0.0)
        assertEquals(150, steps.percent)
    }

    @Test
    fun `distance is the distance tile's figure when that tile is loaded, the series' otherwise`() {
        val progress = listOf(point(18, 6_400, meters = 4_800.0, activeKcal = 320.0))
        val alone = DashboardData(date = date, steps = 6_400, stepsProgress = progress)
        val withTile = alone.copy(distanceMeters = 5_000.0, loadedMetrics = setOf(DashboardMetric.DISTANCE))

        val fromSeries = detail(DashboardWidgetId.STEPS, alone) as DashboardTileDetailDisplay.Steps
        val fromTile = detail(DashboardWidgetId.STEPS, withTile) as DashboardTileDetailDisplay.Steps

        assertEquals(unitFormatter.distance(4_800.0), fromSeries.distance)
        assertEquals(unitFormatter.distance(5_000.0), fromTile.distance)
        assertEquals(unitFormatter.energy(320.0), fromSeries.activeCalories)
    }

    @Test
    fun `steps without a series, or with a day of zeros, have no chart`() {
        assertNull(detail(DashboardWidgetId.STEPS, DashboardData(date = date, steps = 6_400)))
        assertNull(
            detail(DashboardWidgetId.STEPS, DashboardData(date = date, stepsProgress = listOf(point(6, 0), point(12, 0)))),
        )
        assertNull(detail(DashboardWidgetId.STEPS, DashboardData(date = date, stepsProgress = emptyList())))
    }

    // Hydration.

    @Test
    fun `hydration bars scale to the goal or the best day, and mark the days that reached the goal`() {
        val liters = listOf(1.0, 2.0, 0.0, 2.5, 1.5, 0.5, 1.4)
        val data = DashboardData(
            date = date,
            hydrationLiters = 1.4,
            hydrationWeek = liters.mapIndexed { index, value -> DailyHydration(date.minusDays(6L - index), value) },
        )

        val hydration = detail(DashboardWidgetId.HYDRATION, data) as DashboardTileDetailDisplay.Hydration

        assertEquals(listOf(0.4f, 0.8f, 0f, 1f, 0.6f, 0.2f, 0.56f), hydration.days.map { it.fraction })
        assertEquals(listOf(false, true, false, true, false, false, false), hydration.days.map { it.reachedGoal })
        assertEquals(date, hydration.days.last().date)
        assertEquals(0.8f, hydration.goalFraction)
        assertEquals(70, hydration.percent)
        assertEquals(unitFormatter.hydration(0.6), hydration.remaining)
    }

    @Test
    fun `hydration without a week, or with an empty one, has no chart`() {
        assertNull(detail(DashboardWidgetId.HYDRATION, DashboardData(date = date, hydrationLiters = 1.0)))
        assertNull(
            detail(
                DashboardWidgetId.HYDRATION,
                DashboardData(date = date, hydrationWeek = (0L..6L).map { DailyHydration(date.minusDays(it), 0.0) }),
            ),
        )
    }

    // Sleep.

    private fun night(vararg stages: SleepStage): SleepData {
        val start = date.atTime(0, 0).toInstant(zone).minusSeconds(50 * 60)
        val end = date.atTime(6, 0).toInstant(zone)
        return SleepData(
            id = "night",
            startTime = start,
            endTime = end,
            durationMs = end.toEpochMilli() - start.toEpochMilli(),
            source = "test",
            stages = stages.toList(),
        )
    }

    private fun stage(fromHour: Int, toHour: Int, type: Int) =
        SleepStage(date.atTime(fromHour, 0).toInstant(zone), date.atTime(toHour, 0).toInstant(zone), type)

    @Test
    fun `sleep carries the night's span and its stages, longest total first`() {
        val data = DashboardData(
            date = date,
            sleep = night(
                stage(3, 4, SleepStage.STAGE_DEEP),
                stage(0, 3, SleepStage.STAGE_LIGHT),
                stage(4, 6, SleepStage.STAGE_REM),
            ),
        )

        val sleep = detail(DashboardWidgetId.SLEEP, data) as DashboardTileDetailDisplay.Sleep

        assertEquals(data.sleep?.startTime, sleep.start)
        assertEquals(data.sleep?.endTime, sleep.end)
        assertTrue(sleep.stages.zipWithNext().all { (first, second) -> !second.startTime.isBefore(first.startTime) })
        assertEquals(
            listOf(SleepStage.STAGE_LIGHT, SleepStage.STAGE_REM, SleepStage.STAGE_DEEP),
            sleep.totals.map { it.stageType },
        )
        assertEquals(unitFormatter.duration(3 * 3_600_000L), sleep.totals.first().duration)
    }

    @Test
    fun `a night without stages, or no night, has no chart`() {
        assertNull(detail(DashboardWidgetId.SLEEP, DashboardData(date = date, sleep = night())))
        assertNull(detail(DashboardWidgetId.SLEEP, DashboardData(date = date)))
    }

    @Test
    fun `tiles without a chart have no detail`() {
        assertNull(detail(DashboardWidgetId.DISTANCE, DashboardData(date = date, distanceMeters = 5_000.0)))
    }
}
