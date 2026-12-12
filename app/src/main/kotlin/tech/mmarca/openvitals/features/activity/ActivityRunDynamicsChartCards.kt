package tech.mmarca.openvitals.features.activity

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import java.time.Duration
import java.time.Instant
import java.util.Locale
import tech.mmarca.healthcalculations.insights.DynamicsMinute
import tech.mmarca.healthcalculations.insights.DynamicsSummary
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.ui.components.SessionPause
import tech.mmarca.openvitals.ui.theme.CycleColor
import tech.mmarca.openvitals.ui.theme.DistanceColor
import tech.mmarca.openvitals.ui.theme.ElevationColor
import tech.mmarca.openvitals.ui.theme.StepsColor

/**
 * A figure of a run's dynamics drawn over the run, a point a minute: the figure's name, its unit,
 * how a [DynamicsMinute] gives it (null where the watch could not work it out that minute), and
 * how the run's [DynamicsSummary] gives it, the figure the card above shows.
 */
internal enum class RunDynamicsChartFigure(
    @StringRes val label: Int,
    val unit: String,
    val decimals: Int,
    val value: (DynamicsMinute) -> Double?,
    val summary: (DynamicsSummary) -> Double?,
) {
    CADENCE(R.string.activity_run_dynamics_cadence, "spm", 0, { it.cadenceSpm }, { it.cadenceSpm }),
    CONTACT(R.string.activity_run_dynamics_contact, "ms", 0, { it.contactMs }, { it.contactMs }),
    FLIGHT(R.string.activity_run_dynamics_flight, "ms", 0, { it.flightMs }, { it.flightMs }),
    STEP_VARIABILITY(R.string.activity_run_dynamics_step_variability, "%", 1, { it.stepTimeCvPercent }, { it.stepTimeCvPercent }),
    IMPACT(R.string.activity_run_dynamics_impact, "g", 1, { it.impactG }, { it.impactG }),
    SWING(R.string.activity_run_dynamics_swing, "°", 0, { it.swingDeg }, { it.swingDeg }),
    ;

    /** As the card shows it ([runDynamicsValue]), without a usual figure. */
    internal fun format(value: Double, locale: Locale): String = runDynamicsValue(value, null, "%.${decimals}f", unit, locale)

    internal val color
        get() = when (this) {
            CADENCE -> StepsColor
            CONTACT, FLIGHT -> DistanceColor
            STEP_VARIABILITY -> ElevationColor
            IMPACT, SWING -> CycleColor
        }
}

/**
 * The points of [figure] over [minutes], the minutes it has no value for left out; empty for none. A minute's
 * value is its median, so it is drawn at the minute's middle, the last one no later than [sessionEnd].
 */
internal fun runDynamicsPoints(
    minutes: List<DynamicsMinute>,
    figure: RunDynamicsChartFigure,
    sessionEnd: Instant,
): List<Pair<Instant, Double>> =
    minutes.sortedBy { it.minuteStart }.mapNotNull { minute ->
        val middle = minute.minuteStart.plusSeconds(30).let { if (it.isAfter(sessionEnd)) sessionEnd else it }
        figure.value(minute)?.let { middle to it }
    }

/**
 * The run dynamics figures charted for a session: all but the cadence where Health Connect's own step
 * cadence already has a chart, since two charts of one figure that differ would leave the reader to choose.
 */
internal fun runDynamicsChartFigures(hasStepCadenceChart: Boolean): List<RunDynamicsChartFigure> =
    RunDynamicsChartFigure.entries.filter { it != RunDynamicsChartFigure.CADENCE || !hasStepCadenceChart }

/**
 * One figure of the run's dynamics as a chart over the run; nothing where the watch gave no minute of it.
 * Its average is the card's figure, the run's own summary, weighted by steps as the card's is. A minute the
 * watch left out (a walk break, a stop: under 60 steps) breaks the line instead of being bridged.
 */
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
    val points = remember(dynamics, figure, sessionEnd) { runDynamicsPoints(dynamics.minutes, figure, sessionEnd) }
    if (points.isEmpty()) return
    val locale = LocalLocale.current.platformLocale
    ActivitySessionMetricChartCard(
        title = stringResource(figure.label),
        sortedValues = points,
        sessionStart = sessionStart,
        sessionEnd = sessionEnd,
        unitFormatter = unitFormatter,
        accentColor = figure.color,
        valueFormatter = { figure.format(it, locale) },
        averageOverride = figure.summary(dynamics.summary),
        modifier = modifier,
        pauses = pauses,
        gapAfter = RunDynamicsMinuteGap,
    )
}

/** Points of whole minutes lie a minute apart: more than this between two is a minute left out. */
private val RunDynamicsMinuteGap: Duration = Duration.ofSeconds(90)
