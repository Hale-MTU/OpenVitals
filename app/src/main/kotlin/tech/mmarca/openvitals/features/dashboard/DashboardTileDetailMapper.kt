package tech.mmarca.openvitals.features.dashboard

import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.core.presentation.DisplayValue
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.domain.model.DashboardData
import tech.mmarca.openvitals.domain.model.DashboardMetric
import tech.mmarca.openvitals.features.sleep.stageTotals
import tech.mmarca.openvitals.ui.components.axisFractionOf
import tech.mmarca.openvitals.ui.components.cumulativeDayPlotPoints
import tech.mmarca.openvitals.ui.components.dayEndFraction

/**
 * Turns the series a chart tile reads into what it draws. Every pass over
 * samples happens here, where the dashboard builds its display off the main
 * thread, so a tile recomposing does none.
 */
internal object DashboardTileDetailMapper {

    fun detailFor(
        widgetId: DashboardWidgetId,
        data: DashboardData,
        dailyGoals: DashboardDailyGoals,
        unitFormatter: UnitFormatter,
        dateTimeFormatterProvider: DateTimeFormatterProvider,
        zone: ZoneId = ZoneId.systemDefault(),
        now: Instant = Instant.now(),
    ): DashboardTileDetailDisplay? = when (widgetId) {
        DashboardWidgetId.STEPS -> steps(data, dailyGoals, unitFormatter, zone, now)
        DashboardWidgetId.HYDRATION -> hydration(data, dailyGoals, unitFormatter)
        DashboardWidgetId.SLEEP -> sleep(data, unitFormatter, dateTimeFormatterProvider, zone)
        else -> null
    }

    private fun steps(
        data: DashboardData,
        dailyGoals: DashboardDailyGoals,
        unitFormatter: UnitFormatter,
        zone: ZoneId,
        now: Instant,
    ): DashboardTileDetailDisplay.Steps? {
        // A day with no steps is a flat line along the bottom: the plain tile says it better.
        val progress = data.stepsProgress?.takeIf { points -> points.any { it.totalSteps > 0L } } ?: return null
        val dayStart = data.date.atStartOfDay(zone).toInstant()
        val dayEnd = data.date.plusDays(1).atStartOfDay(zone).toInstant()
        val last = progress.last()
        val goal = dailyGoals.steps
        return DashboardTileDetailDisplay.Steps(
            points = cumulativeDayPlotPoints(
                fractions = progress.map { axisFractionOf(dayStart, dayEnd, it.time) to it.totalSteps.toDouble() },
                endFraction = dayEndFraction(dayStart, dayEnd, now),
            ),
            goal = goal,
            maxValue = maxOf(goal, last.totalSteps.toDouble(), 1.0),
            percent = percentOf(data.steps.toDouble(), goal),
            remaining = (goal - data.steps).takeIf { it >= 1.0 }
                ?.let { DisplayValue(unitFormatter.count(it.roundToLong()), "") },
            // The distance tile's own figure when it is on the dashboard, so the two cannot disagree.
            distance = (data.distanceMeters.takeIf { DashboardMetric.DISTANCE in data.loadedMetrics }
                ?: last.totalDistanceMeters)
                ?.takeIf { it > 0.0 }
                ?.let(unitFormatter::distance),
            activeCalories = last.totalActiveCaloriesKcal?.takeIf { it > 0.0 }?.let(unitFormatter::energy),
        )
    }

    private fun hydration(
        data: DashboardData,
        dailyGoals: DashboardDailyGoals,
        unitFormatter: UnitFormatter,
    ): DashboardTileDetailDisplay.Hydration? {
        val week = data.hydrationWeek?.takeIf { days -> days.any { it.liters > 0.0 } } ?: return null
        val goal = dailyGoals.hydrationLiters
        val top = maxOf(goal, week.maxOf { it.liters })
        return DashboardTileDetailDisplay.Hydration(
            days = week.map { day ->
                DashboardTileDetailDisplay.Hydration.Day(
                    date = day.date,
                    fraction = (day.liters / top).toFloat().coerceIn(0f, 1f),
                    reachedGoal = goal > 0.0 && day.liters >= goal,
                )
            },
            goalFraction = if (goal > 0.0) (goal / top).toFloat() else null,
            percent = percentOf(data.hydrationLiters, goal),
            remaining = (goal - data.hydrationLiters).takeIf { it > 0.0 }?.let(unitFormatter::hydration),
        )
    }

    private fun sleep(
        data: DashboardData,
        unitFormatter: UnitFormatter,
        dateTimeFormatterProvider: DateTimeFormatterProvider,
        zone: ZoneId,
    ): DashboardTileDetailDisplay.Sleep? {
        val night = data.sleep ?: return null
        // A night logged as one block has no stages to lay on a clock.
        val stages = night.stages.filter { it.durationMs > 0L }.sortedBy { it.startTime }
        if (stages.isEmpty() || !night.startTime.isBefore(night.endTime)) return null
        val time = dateTimeFormatterProvider.shortTime()
        return DashboardTileDetailDisplay.Sleep(
            stages = stages,
            start = night.startTime,
            end = night.endTime,
            startLabel = time.format(night.startTime.atZone(zone)),
            endLabel = time.format(night.endTime.atZone(zone)),
            totals = stageTotals(stages).map { (stageType, durationMs) ->
                DashboardTileDetailDisplay.Sleep.StageTotal(stageType, unitFormatter.duration(durationMs))
            },
        )
    }

    private fun percentOf(current: Double, goal: Double): Int =
        if (goal > 0.0) (current / goal * 100.0).roundToInt().coerceAtLeast(0) else 0
}
