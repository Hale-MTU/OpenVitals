package tech.mmarca.openvitals.features.activity

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.Duration
import java.time.Instant
import java.util.Locale
import kotlin.math.abs
import tech.mmarca.healthcalculations.insights.DynamicsMinute
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.ui.components.ChartGuideLine
import tech.mmarca.openvitals.ui.components.ChartXAxisWithYAxis
import tech.mmarca.openvitals.ui.components.DetailSectionCard
import tech.mmarca.openvitals.ui.components.MetricLinePlot
import tech.mmarca.openvitals.ui.components.SessionAxis
import tech.mmarca.openvitals.ui.components.SessionAxisLabels
import tech.mmarca.openvitals.ui.components.SessionPause
import tech.mmarca.openvitals.ui.components.foldToggle
import tech.mmarca.openvitals.ui.components.formatElapsedChartLabel
import tech.mmarca.openvitals.ui.theme.Emphasis
import tech.mmarca.openvitals.ui.theme.Spacing
import tech.mmarca.openvitals.ui.theme.WorkoutColor

/**
 * The run's dynamics from the watch's motion sensors: each figure as one line, the usual one of the
 * runs before it beside it. A tap opens the figure minute by minute, with the run's average marked,
 * and what it means. Contact and flight time are estimates from the wrist, not a foot pod's.
 */
@Composable
internal fun ActivityRunDynamicsCard(
    dynamics: ActivityRunDynamics,
    sessionStart: Instant,
    sessionEnd: Instant,
    modifier: Modifier = Modifier,
    pauses: List<SessionPause> = emptyList(),
) {
    // The axis counts only moving time, as the session's other charts do.
    val axis = remember(sessionStart, sessionEnd, pauses) { SessionAxis(start = sessionStart, end = sessionEnd, pauses = pauses) }
    val run = dynamics.summary
    val usual = dynamics.usual
    DetailSectionCard(title = stringResource(R.string.activity_run_dynamics_title), modifier = modifier) {
        Text(
            text = if (usual != null) {
                stringResource(R.string.activity_run_dynamics_usual, dynamics.usualRuns)
            } else {
                stringResource(R.string.activity_run_dynamics_no_usual)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = stringResource(R.string.activity_run_dynamics_tap_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val figures = RunDynamicsFigure.entries.mapNotNull { figure -> figure.value(run)?.let { figure to it } }
        figures.forEachIndexed { index, (figure, value) ->
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = Emphasis.fill))
            FigureRow(figure, value, usual?.let(figure.value), dynamics.minutes, sessionEnd, axis)
        }
        Text(
            text = stringResource(R.string.activity_run_dynamics_guide_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = stringResource(R.string.activity_run_dynamics_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** One figure: its name and value; a tap on them opens its chart and what it means. */
@Composable
private fun FigureRow(
    figure: RunDynamicsFigure,
    value: Double,
    usual: Double?,
    minutes: List<DynamicsMinute>,
    sessionEnd: Instant,
    axis: SessionAxis,
) {
    var open by rememberSaveable(figure) { mutableStateOf(false) }
    val label = stringResource(figure.label)
    val shown = runDynamicsValue(value, usual, figure.format, figure.unit, LocalLocale.current.platformLocale)
    Column(modifier = Modifier.fillMaxWidth()) {
        // The header alone folds: a tap on the chart under it is the chart's.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .foldToggle(open) { open = it }
                .padding(vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.bodyMedium)
                Text(text = shown, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            Icon(
                imageVector = if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AnimatedVisibility(visible = open) {
            Column(
                modifier = Modifier.padding(bottom = Spacing.sm),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                FigureChart(figure, minutes, sessionEnd, axis, mean = value, title = label)
                Text(
                    text = stringResource(figure.guide),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * The figure minute by minute along the session, the run's average [mean] as a dashed line. A minute
 * the watch left out (a walk break, a stop) breaks the line. Nothing with fewer than two minutes
 * that have the figure.
 */
@Composable
private fun FigureChart(
    figure: RunDynamicsFigure,
    minutes: List<DynamicsMinute>,
    sessionEnd: Instant,
    axis: SessionAxis,
    mean: Double,
    title: String,
) {
    val locale = LocalLocale.current.platformLocale
    val sorted = remember(minutes, figure, sessionEnd) { runDynamicsPoints(minutes, figure, sessionEnd) }
    if (sorted.size < ActivityRunDynamics.MIN_CHART_POINTS) return
    val points = remember(sorted, axis) { sessionPlotPoints(sorted, axis::fractionOf, RunDynamicsMinuteGap) }
    val range = remember(sorted, mean) { figure.axisRange(sorted.map { it.second } + mean) }
    val meanColor = MaterialTheme.colorScheme.onSurface
    val format = { v: Double -> String.format(locale, figure.format, v) + unitSuffix(figure.unit) }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        MetricLinePlot(
            points = points,
            minValue = range.start,
            maxValue = range.endInclusive,
            accentColor = WorkoutColor,
            chartHeight = ChartHeight,
            valueFormatter = format,
            drawPoints = points.size <= 40,
            pointRadius = MarkStroke,
            guides = listOf(ChartGuideLine(mean, meanColor)),
            title = title,
            scrubLabel = { point -> format(point.value) to formatElapsedChartLabel(axis.elapsedAt(point.xFraction)) },
        )
        ChartXAxisWithYAxis { SessionAxisLabels(axis = axis) }
        LegendDash(meanColor, stringResource(R.string.activity_run_dynamics_legend_mean))
    }
}

/** The average's line and its name. */
@Composable
private fun LegendDash(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(width = Spacing.lg, height = Spacing.sm)) {
            val dash = size.width / 5
            drawLine(
                color,
                Offset(0f, size.height / 2),
                Offset(size.width, size.height / 2),
                strokeWidth = MarkStroke.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash / 2)),
            )
        }
        Spacer(Modifier.width(Spacing.sm))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Points of whole minutes lie a minute apart: more than this between two is a minute left out. */
private val RunDynamicsMinuteGap: Duration = Duration.ofSeconds(90)

/** Each figure's chart: short, as it opens inside the list. */
private val ChartHeight = 120.dp

/** The average's dash and the chart's points. */
private val MarkStroke = 2.dp

private fun unitSuffix(unit: String): String = if (unit == "°" || unit == "%") unit else " $unit"

/** "244 ms (Ø 251)", or just the value without a usual one. */
internal fun runDynamicsValue(value: Double, usual: Double?, format: String, unit: String, locale: Locale): String {
    val shown = String.format(locale, format, value) + unitSuffix(unit)
    if (usual == null) return shown
    val usualShown = String.format(locale, format, usual)
    // Signed zero ("-0") reads as a change where there is none.
    return "$shown (Ø ${if (abs(usual) < 1e-9) "0" else usualShown})"
}
