package tech.mmarca.openvitals.features.activity

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import tech.mmarca.healthcalculations.insights.DynamicsMinute
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.ui.components.ChartBandSpan
import tech.mmarca.openvitals.ui.components.ChartGuideLine
import tech.mmarca.openvitals.ui.components.DetailSectionCard
import tech.mmarca.openvitals.ui.components.MetricLinePlot
import tech.mmarca.openvitals.ui.components.MetricLinePlotPoint
import tech.mmarca.openvitals.ui.theme.Emphasis
import tech.mmarca.openvitals.ui.theme.Radii
import tech.mmarca.openvitals.ui.theme.Spacing
import tech.mmarca.openvitals.ui.theme.WorkoutColor

/**
 * The run's dynamics from the watch's motion sensors: the cadence over the run, then each figure
 * on a bar that shows the guide range runners aim for ([RunDynamicsFigure.target]), the usual
 * value of the runs before it and this run's. A tap on a figure opens what it means, how to change
 * it and what that does. Contact and flight time are estimates from the wrist, not a foot pod's.
 */
@Composable
internal fun ActivityRunDynamicsCard(dynamics: ActivityRunDynamics, modifier: Modifier = Modifier) {
    val run = dynamics.summary
    val usual = dynamics.usual
    DetailSectionCard(title = stringResource(R.string.activity_run_dynamics_title), modifier = modifier) {
        CadenceChart(dynamics.minutes, usual?.cadenceSpm)
        Text(
            text = if (usual != null) {
                stringResource(R.string.activity_run_dynamics_usual, dynamics.usualRuns)
            } else {
                stringResource(R.string.activity_run_dynamics_no_usual)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Legend()
        Text(
            text = stringResource(R.string.activity_run_dynamics_tap_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val figures = RunDynamicsFigure.entries.mapNotNull { figure -> figure.value(run)?.let { figure to it } }
        figures.forEachIndexed { index, (figure, value) ->
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = Emphasis.fill))
            FigureRow(figure, value, usual?.let(figure.value))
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

/** The cadence minute by minute, the guide range as a ribbon behind it and the usual cadence as a line. */
@Composable
private fun CadenceChart(minutes: List<DynamicsMinute>, usualCadence: Double?) {
    val target = RunDynamicsFigure.CADENCE.target
    if (minutes.size < 2 || target == null) return
    val first = minutes.first().minuteStart.toEpochMilli()
    val span = (minutes.last().minuteStart.toEpochMilli() - first).coerceAtLeast(1L).toFloat()
    val points = remember(minutes) {
        minutes.map { MetricLinePlotPoint((it.minuteStart.toEpochMilli() - first) / span, it.cadenceSpm) }
    }
    val band = remember(points) { points.map { ChartBandSpan(it.xFraction, target.start, target.endInclusive) } }
    val low = minOf(points.minOf { it.value }, usualCadence ?: target.start, target.start) - 5.0
    val high = maxOf(points.maxOf { it.value }, usualCadence ?: target.endInclusive, target.endInclusive) + 5.0
    val usualLine = MaterialTheme.colorScheme.onSurfaceVariant
    val title = stringResource(R.string.activity_run_dynamics_cadence_chart)
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        MetricLinePlot(
            points = points,
            minValue = low,
            maxValue = high,
            accentColor = WorkoutColor,
            chartHeight = CadenceChartHeight,
            valueFormatter = { "${it.roundToInt()} spm" },
            drawPoints = points.size <= 40,
            pointRadius = MarkStroke,
            guides = listOfNotNull(usualCadence?.let { ChartGuideLine(it, usualLine) }),
            band = band,
            title = title,
            scrubLabel = { point ->
                "${point.value.roundToInt()} spm" to "${(point.xFraction * span / 60_000f).roundToInt() + 1}′"
            },
        )
    }
}

/** What the marks on the bars stand for. */
@Composable
private fun Legend() {
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.lg), verticalAlignment = Alignment.CenterVertically) {
        LegendItem(WorkoutColor.copy(alpha = BandAlpha), wide = true, stringResource(R.string.activity_run_dynamics_legend_guide))
        LegendItem(MaterialTheme.colorScheme.onSurfaceVariant, wide = false, stringResource(R.string.activity_run_dynamics_legend_usual))
        LegendItem(WorkoutColor, wide = false, stringResource(R.string.activity_run_dynamics_legend_run))
    }
}

@Composable
private fun LegendItem(color: Color, wide: Boolean, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(width = if (wide) Spacing.lg else Spacing.sm, height = Spacing.sm)) {
            drawRoundRect(color, cornerRadius = CornerRadius(size.height / 2))
        }
        Spacer(Modifier.width(Spacing.sm))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** One figure: its name and value, a chip that says whether it is in the guide range, its bar, and its advice on a tap. */
@Composable
private fun FigureRow(figure: RunDynamicsFigure, value: Double, usual: Double?) {
    var open by rememberSaveable(figure) { mutableStateOf(false) }
    val label = stringResource(figure.label)
    val shown = runDynamicsValue(value, usual, figure.format, figure.unit, LocalLocale.current.platformLocale)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = label) { open = !open }
            .padding(vertical = Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.bodyMedium)
                Text(text = shown, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            figure.target?.let { TargetChip(figure, it, figure.withinTarget(value) == true) }
            Icon(
                imageVector = if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        FigureBar(figure, value, usual)
        AnimatedVisibility(visible = open) {
            Text(
                text = stringResource(figure.guide),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** "Guide 160–185 spm", tinted when the run is inside it. */
@Composable
private fun TargetChip(figure: RunDynamicsFigure, target: ClosedFloatingPointRange<Double>, within: Boolean) {
    val locale = LocalLocale.current.platformLocale
    val range = String.format(locale, figure.format, target.start) + "–" +
        String.format(locale, figure.format, target.endInclusive) + unitSuffix(figure.unit)
    val color = if (within) WorkoutColor else MaterialTheme.colorScheme.tertiary
    Surface(
        shape = RoundedCornerShape(Radii.lg),
        color = color.copy(alpha = Emphasis.wash),
        contentColor = color,
        modifier = Modifier.padding(end = Spacing.xs),
    ) {
        Text(
            text = stringResource(R.string.activity_run_dynamics_target, range),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.xs),
        )
    }
}

/** A track over the figure's scale: the guide range as a band, the usual value as a tick, this run as a dot. */
@Composable
private fun FigureBar(figure: RunDynamicsFigure, value: Double, usual: Double?) {
    val scale = figure.barScale(value, usual)
    val track = MaterialTheme.colorScheme.surfaceVariant
    val tick = MaterialTheme.colorScheme.onSurfaceVariant
    val dot = if (figure.withinTarget(value) == false) MaterialTheme.colorScheme.tertiary else WorkoutColor
    val ring = MaterialTheme.colorScheme.surface
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(Spacing.lg)
            .clearAndSetSemantics { },
    ) {
        val barHeight = BarHeight.toPx()
        val top = (size.height - barHeight) / 2
        val radius = CornerRadius(barHeight / 2)
        drawRoundRect(track, Offset(0f, top), Size(size.width, barHeight), radius)
        figure.target?.let { target ->
            val from = fractionOn(scale, target.start) * size.width
            val to = fractionOn(scale, target.endInclusive) * size.width
            drawRoundRect(WorkoutColor.copy(alpha = BandAlpha), Offset(from, top), Size(to - from, barHeight), radius)
        }
        usual?.let {
            val x = fractionOn(scale, it) * size.width
            drawLine(tick, Offset(x, 0f), Offset(x, size.height), strokeWidth = MarkStroke.toPx())
        }
        val half = size.height / 2
        val center = Offset((fractionOn(scale, value) * size.width).coerceIn(half, size.width - half), half)
        drawCircle(ring, radius = half, center = center)
        drawCircle(dot, radius = half - MarkStroke.toPx(), center = center)
    }
}

/** The guide range's band, on the bars, in the chart's legend. */
private const val BandAlpha = Emphasis.subtle

/** The cadence chart: short, as it sits above the figures. */
private val CadenceChartHeight = 120.dp

/** A bar's track. */
private val BarHeight = 6.dp

/** The usual value's tick, the run's dot's ring and the chart's points. */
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
