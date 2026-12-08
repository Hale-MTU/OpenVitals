package tech.mmarca.openvitals.features.activity

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import java.time.Instant
import java.util.Locale
import tech.mmarca.healthcalculations.insights.DynamicsMinute
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.ui.components.SessionPause
import tech.mmarca.openvitals.ui.theme.CycleColor
import tech.mmarca.openvitals.ui.theme.DistanceColor
import tech.mmarca.openvitals.ui.theme.ElevationColor
import tech.mmarca.openvitals.ui.theme.StepsColor

/**
 * A figure of a run's dynamics drawn over the run, a point a minute: the figure's name, its unit
 * and how a [DynamicsMinute] gives it (null where the watch could not work it out that minute).
 */
internal enum class RunDynamicsChartFigure(
    val label: Int,
    val unit: String,
    val decimals: Int,
    val value: (DynamicsMinute) -> Double?,
) {
    CADENCE(R.string.activity_run_dynamics_cadence, "spm", 0, { it.cadenceSpm }),
    CONTACT(R.string.activity_run_dynamics_contact, "ms", 0, { it.contactMs }),
    FLIGHT(R.string.activity_run_dynamics_flight, "ms", 0, { it.flightMs }),
    STEP_VARIABILITY(R.string.activity_run_dynamics_step_variability, "%", 1, { it.stepTimeCvPercent }),
    IMPACT(R.string.activity_run_dynamics_impact, "g", 1, { it.impactG }),
    SWING(R.string.activity_run_dynamics_swing, "°", 0, { it.swingDeg }),
    ;

    internal fun format(value: Double, locale: Locale = Locale.getDefault()): String =
        String.format(locale, "%.${decimals}f", value) + if (unit == "°" || unit == "%") unit else " $unit"

    internal val color
        get() = when (this) {
            CADENCE -> StepsColor
            CONTACT, FLIGHT -> DistanceColor
            STEP_VARIABILITY -> ElevationColor
            IMPACT, SWING -> CycleColor
        }
}

/** The points of [figure] over [minutes], the minutes it has no value for left out; empty for none. */
internal fun runDynamicsPoints(minutes: List<DynamicsMinute>, figure: RunDynamicsChartFigure): List<Pair<Instant, Double>> =
    minutes.sortedBy { it.minuteStart }.mapNotNull { minute -> figure.value(minute)?.let { minute.minuteStart to it } }

/** One figure of the run's dynamics as a chart over the run; nothing where the watch gave no minute of it. */
@Composable
internal fun ActivityRunDynamicsChartCard(
    dynamics: ActivityRunDynamics,
    figure: RunDynamicsChartFigure,
    sessionStart: Instant,
    sessionEnd: Instant,
    unitFormatter: UnitFormatter,
    modifier: Modifier = Modifier,
    pauses: List<SessionPause> = emptyList(),
) {
    val points = remember(dynamics, figure) { runDynamicsPoints(dynamics.minutes, figure) }
    if (points.isEmpty()) return
    ActivitySessionMetricChartCard(
        title = stringResource(figure.label),
        sortedValues = points,
        sessionStart = sessionStart,
        sessionEnd = sessionEnd,
        unitFormatter = unitFormatter,
        accentColor = figure.color,
        valueFormatter = figure::format,
        modifier = modifier,
        pauses = pauses,
    )
}
