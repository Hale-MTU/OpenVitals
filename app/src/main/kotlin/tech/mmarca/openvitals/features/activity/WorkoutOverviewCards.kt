package tech.mmarca.openvitals.features.activity

import tech.mmarca.openvitals.ui.theme.Spacing
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.material.icons.outlined.TrendingDown
import androidx.compose.material.icons.outlined.TrendingFlat
import androidx.compose.material.icons.outlined.TrendingUp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.movingDurationMs
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.ui.components.DetailSectionCard
import tech.mmarca.openvitals.ui.components.InsightStat
import tech.mmarca.openvitals.ui.components.InsightStatGrid
import tech.mmarca.openvitals.ui.theme.WorkoutColor
import tech.mmarca.openvitals.ui.theme.accentTextColor

/** The workout's headline figures as large tiles, ahead of the table of every metric; its duration is the summary card's. */
@Composable
internal fun WorkoutKeyStats(workout: ExerciseData, unitFormatter: UnitFormatter, modifier: Modifier = Modifier) {
    val distance = workout.totalDistanceMeters?.takeIf { it > 0.0 }?.let(unitFormatter::distance)
    // A pace where this kind of workout is read by its pace, a speed for the rest: a ride's min/km is speed misdressed.
    val usesPace = workout.readByPace()
    val paceOrSpeed = workout.averagePaceOrSpeed(unitFormatter)
    val heartRate = workout.averageHeartRateBpm?.takeIf { it > 0 }?.let(unitFormatter::heartRate)
    val total = workout.totalCaloriesKcal?.takeIf { it > 0.0 }
    val calories = total?.let { R.string.metric_calories_burned to it }
        ?: workout.activeCaloriesKcal?.takeIf { it > 0.0 }?.let { R.string.metric_active_calories to it }
    val stats = buildList {
        distance?.let { add(InsightStat(stringResource(R.string.metric_distance), it.value, it.unit, Icons.Outlined.Straighten, WorkoutColor)) }
        paceOrSpeed?.let {
            val label = if (usesPace) R.string.metric_average_pace else R.string.metric_average_speed
            add(InsightStat(stringResource(label), it.value, it.unit, Icons.Outlined.Speed, WorkoutColor))
        }
        heartRate?.let { add(InsightStat(stringResource(R.string.metric_average_heart_rate), it.value, it.unit, Icons.Outlined.FavoriteBorder, WorkoutColor)) }
        calories?.let { (label, kcal) ->
            val energy = unitFormatter.energy(kcal)
            add(InsightStat(stringResource(label), energy.value, energy.unit, Icons.Outlined.LocalFireDepartment, WorkoutColor))
        }
    }
    InsightStatGrid(stats = stats, modifier = modifier)
}

/**
 * The figures beyond the key four: the VO2 max the watch measured in the session, and what OpenWatch
 * wrote into the notes (highest heart rate, training load, the run's analysis, sweat loss), in the
 * user's units. Nothing when there is none of them.
 */
@Composable
internal fun WorkoutFiguresCard(
    workout: ExerciseData,
    figures: WatchWorkoutFigures?,
    vo2Max: Double?,
    unitFormatter: UnitFormatter,
    modifier: Modifier = Modifier,
) {
    val averagePace = workout.totalDistanceMeters?.takeIf { it > 0.0 }?.let { workout.movingDurationMs() / it }
    val cells = buildList {
        vo2Max?.let { add(stringResource(R.string.metric_vo2_max) to unitFormatter.decimal(it, 1)) }
        figures?.maxHeartRateBpm?.let { add(stringResource(R.string.workout_figure_max_hr) to unitFormatter.heartRate(it.toLong()).text) }
        figures?.trimp?.let { add(stringResource(R.string.workout_figure_trimp) to unitFormatter.count(it)) }
        figures?.estimatedPowerWatts?.let { add(stringResource(R.string.workout_figure_power) to unitFormatter.power(it.toDouble()).text) }
        figures?.strideMeters?.let { add(stringResource(R.string.workout_figure_stride) to unitFormatter.strideLength(it).text) }
        val best = figures?.bestKm
        val bestPace = figures?.bestKmPaceSeconds?.let { unitFormatter.averagePace(distanceMeters = 1_000.0, durationMs = it * 1_000L) }
        if (best != null && bestPace != null) {
            add(stringResource(R.string.workout_figure_best_km, best) to bestPace.text)
        }
        figures?.secondHalfDeltaSeconds?.let { add(stringResource(R.string.workout_figure_second_half) to unitFormatter.paceDelta(it.toDouble()).text) }
        figures?.evenPaceDecouplingPercent(averagePace)?.let { add(stringResource(R.string.workout_figure_decoupling) to unitFormatter.percent(it).text) }
        figures?.sweatLossMl?.let { add(stringResource(R.string.workout_figure_sweat) to unitFormatter.hydration(it / 1_000.0).text) }
    }
    if (cells.isEmpty()) return
    DetailSectionCard(title = stringResource(R.string.workout_figures_title), modifier = modifier) {
        FigureGrid(cells)
    }
}

/** How a figure is shown: its label and the value in the user's units. */
private data class FigureText(@StringRes val label: Int, val show: (Double) -> String)

private fun figureText(figure: WorkoutFigure, unitFormatter: UnitFormatter): FigureText = when (figure) {
    WorkoutFigure.DURATION -> FigureText(R.string.detail_duration) { unitFormatter.duration(it.toLong()) }
    WorkoutFigure.DISTANCE -> FigureText(R.string.metric_distance) { unitFormatter.distance(it).text }
    WorkoutFigure.SPEED -> FigureText(R.string.metric_average_speed) { unitFormatter.speed(it).text }
    WorkoutFigure.HEART_RATE -> FigureText(R.string.metric_average_heart_rate) { unitFormatter.heartRate(it.roundToInt().toLong()).text }
    WorkoutFigure.CALORIES -> FigureText(R.string.metric_calories_burned) { unitFormatter.energy(it).text }
}

/** The workout against the mean of the ones like it before it: each figure, its change, and whether that is better. */
@Composable
internal fun WorkoutComparisonCard(comparison: WorkoutComparison, unitFormatter: UnitFormatter, modifier: Modifier = Modifier) {
    DetailSectionCard(title = stringResource(R.string.workout_comparison_title), modifier = modifier) {
        Text(
            text = pluralStringResource(R.plurals.workout_comparison_basis, comparison.workouts, comparison.workouts),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        comparison.deltas.forEach { delta ->
            val text = figureText(delta.figure, unitFormatter)
            ComparisonRow(stringResource(text.label), text.show(delta.value), text.show(delta.usual), delta)
        }
    }
}

@Composable
private fun ComparisonRow(label: String, value: String, usual: String, delta: WorkoutDelta) {
    val steady = abs(delta.change) < WorkoutComparison.NOISE
    val color = when {
        steady || delta.better == null -> MaterialTheme.colorScheme.onSurfaceVariant
        delta.better -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.error
    }
    val icon = when {
        steady -> Icons.Outlined.TrendingFlat
        delta.change > 0 -> Icons.Outlined.TrendingUp
        else -> Icons.Outlined.TrendingDown
    }
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = stringResource(R.string.workout_comparison_usual, usual),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.Icon(icon, contentDescription = null, tint = color, modifier = Modifier.padding(end = Spacing.xs))
                Text(
                    text = if (steady) {
                        stringResource(R.string.workout_comparison_steady)
                    } else {
                        changeText(delta.change, LocalLocale.current.platformLocale)
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = color,
                )
            }
        }
    }
}

private fun changeText(change: Double, locale: Locale): String =
    String.format(locale, "%+.0f%%", change * 100.0)

/** What a workout's own data says, one plain sentence each, with one thing to try. */
@Composable
internal fun WorkoutInsightsCard(insights: List<WorkoutInsight>, modifier: Modifier = Modifier) {
    DetailSectionCard(title = stringResource(R.string.workout_insights_title), modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            insights.forEach { insight ->
                val (said, tip) = insightText(insight)
                Column {
                    Text(said, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = stringResource(R.string.workout_insights_try, tip),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = Dp2),
                    )
                }
            }
        }
        Text(
            text = stringResource(R.string.workout_insights_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun insightText(insight: WorkoutInsight): Pair<String, String> {
    val percent = (insight.value ?: 0.0).roundToInt()
    return when (insight.kind) {
        WorkoutInsightKind.PACE_FADED -> stringResource(R.string.workout_insight_pace_faded, percent) to stringResource(R.string.workout_tip_pace_faded)
        WorkoutInsightKind.PACE_NEGATIVE_SPLIT -> stringResource(R.string.workout_insight_pace_negative, percent) to stringResource(R.string.workout_tip_pace_negative)
        WorkoutInsightKind.PACE_EVEN -> stringResource(R.string.workout_insight_pace_even) to stringResource(R.string.workout_tip_pace_even)
        WorkoutInsightKind.ZONES_EASY -> stringResource(R.string.workout_insight_zones_easy, percent) to stringResource(R.string.workout_tip_zones_easy)
        WorkoutInsightKind.ZONES_MIDDLE -> stringResource(R.string.workout_insight_zones_middle, percent) to stringResource(R.string.workout_tip_zones_middle)
        WorkoutInsightKind.ZONES_HARD -> stringResource(R.string.workout_insight_zones_hard, percent) to stringResource(R.string.workout_tip_zones_hard)
        WorkoutInsightKind.HEART_RATE_DRIFT -> stringResource(R.string.workout_insight_drift, percent) to stringResource(R.string.workout_tip_drift)
        WorkoutInsightKind.HEART_RATE_STEADY -> stringResource(R.string.workout_insight_steady) to stringResource(R.string.workout_tip_steady)
        WorkoutInsightKind.CADENCE_LOW -> stringResource(R.string.workout_insight_cadence, percent) to stringResource(R.string.workout_tip_cadence)
        WorkoutInsightKind.BEST_SPLIT -> stringResource(R.string.workout_insight_best_split, percent) to stringResource(R.string.workout_tip_best_split)
        WorkoutInsightKind.PACE_UNEVEN -> stringResource(R.string.workout_insight_uneven, percent) to stringResource(R.string.workout_tip_uneven)
        WorkoutInsightKind.IMPACT_ASYMMETRY -> stringResource(R.string.workout_insight_asymmetry, percent) to stringResource(R.string.workout_tip_asymmetry)
        WorkoutInsightKind.FITNESS_UP -> stringResource(R.string.workout_insight_fitness_up, percent) to stringResource(R.string.workout_tip_fitness_up)
        WorkoutInsightKind.FATIGUE_SIGN -> stringResource(R.string.workout_insight_fatigue, percent) to stringResource(R.string.workout_tip_fatigue)
    }
}

/**
 * The goal set before the start, and whether it was met. A zone goal is not met or missed: it shows
 * the share of the time in the zone instead.
 */
@Composable
internal fun WorkoutGoalCard(goal: WorkoutGoalResult, zoneSharePercent: Int?, modifier: Modifier = Modifier) {
    val what = when (goal.kind) {
        WorkoutGoalResult.Kind.TIME_MINUTES -> stringResource(R.string.workout_goal_time, goal.target)
        WorkoutGoalResult.Kind.DISTANCE_KM -> stringResource(R.string.workout_goal_distance, goal.target)
        WorkoutGoalResult.Kind.CALORIES -> stringResource(R.string.workout_goal_calories, goal.target)
        WorkoutGoalResult.Kind.ZONE -> stringResource(R.string.workout_goal_zone, goal.target)
        WorkoutGoalResult.Kind.PACE -> stringResource(R.string.workout_goal_pace, goal.target, goal.extra)
        WorkoutGoalResult.Kind.INTERVAL -> stringResource(R.string.workout_goal_intervals, goal.target, goal.extra)
    }
    DetailSectionCard(title = stringResource(R.string.workout_goal_title), modifier = modifier) {
        Text(what, style = MaterialTheme.typography.titleMedium)
        if (goal.kind != WorkoutGoalResult.Kind.ZONE) {
            Text(
                text = stringResource(if (goal.reached) R.string.workout_goal_reached else R.string.workout_goal_missed),
                style = MaterialTheme.typography.bodyMedium,
                color = if (goal.reached) accentTextColor(WorkoutColor) else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        zoneSharePercent?.let {
            Text(
                text = stringResource(R.string.workout_goal_zone_share, it, goal.target),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private val Dp2 = 2.dp
