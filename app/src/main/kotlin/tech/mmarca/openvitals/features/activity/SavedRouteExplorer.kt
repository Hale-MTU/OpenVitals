package tech.mmarca.openvitals.features.activity

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import java.time.Duration
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.features.activity.maps.OfflineRouteMapOrPreview
import tech.mmarca.openvitals.features.activity.maps.SavedRouteMapControls
import tech.mmarca.openvitals.ui.components.OpenVitalsOutlinedButton
import tech.mmarca.openvitals.ui.components.OpenVitalsTextButton
import tech.mmarca.openvitals.ui.components.formatElapsedChartLabel
import tech.mmarca.openvitals.ui.theme.Spacing

@Composable
internal fun SavedRouteExplorer(analysis: SavedRouteAnalysis, units: UnitFormatter) {
    var pointIndex by rememberSaveable { mutableIntStateOf(0) }
    var byDistance by rememberSaveable { mutableStateOf(false) }
    var colorBy by rememberSaveable { mutableStateOf<SavedRouteMetric?>(null) }
    val metrics = analysis.traces.keys.toList()
    var primary by rememberSaveable { mutableStateOf(metrics.firstOrNull()) }
    var secondary by rememberSaveable { mutableStateOf<SavedRouteMetric?>(null) }
    val axis = if (byDistance && analysis.distanceMeters.last() > 0) analysis.distanceMeters else analysis.elapsedMillis
    val distanceAxis = axis === analysis.distanceMeters
    val selected = pointIndex.coerceIn(analysis.points.indices)
    val colorTrace = colorBy?.let(analysis.traces::get)
    val first = primary?.takeIf { it in analysis.traces } ?: metrics.firstOrNull()
    val second = secondary?.takeIf { it != first && it in analysis.traces }
    val colors = colorBy?.let(analysis.colors::get)
    val mapControls = remember(analysis, colors) { SavedRouteMapControls(colors) { pointIndex = it } }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        if (analysis.colors.isNotEmpty()) {
            SavedMetricPicker(R.string.saved_route_color_by, colorBy, analysis.colors.keys.toList(), true) { colorBy = it }
        }
        OfflineRouteMapOrPreview(
            points = analysis.points,
            routeBreakIndexes = analysis.breakIndexes,
            currentPoint = analysis.points[selected],
            showRecenterControl = true,
            savedRoute = mapControls,
            modifier = Modifier.fillMaxWidth().height(RouteExplorerMapHeight),
        )
        if (colorBy != null && colorTrace != null && colors != null) {
            SavedRouteColorLegend(checkNotNull(colorBy), colorTrace, units)
        }
        if (analysis.points.size > 1) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                FilterChip(!distanceAxis, { byDistance = false }, { Text(stringResource(R.string.activity_entry_recording_tab_by_time)) })
                if (analysis.distanceMeters.last() > 0.0) {
                    FilterChip(distanceAxis, { byDistance = true }, { Text(stringResource(R.string.activity_entry_recording_tab_by_distance)) })
                }
            }
        }
        if (first != null) {
            SavedMetricPicker(R.string.saved_route_chart_metric, first, metrics, false) {
                primary = it
                if (secondary == it) secondary = null
            }
            if (metrics.size > 1) SavedMetricPicker(R.string.saved_route_chart_overlay, second, metrics - first, true) { secondary = it }
            SavedRoutePlot(analysis, axis, selected, first, second) { pointIndex = it }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf(0.0, axis.last() / 2, axis.last()).forEach { x ->
                    Text(if (distanceAxis) units.distance(x).text else savedElapsed(x), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        SavedRouteSampleControls(analysis, selected, listOfNotNull(first, second), units) { pointIndex = it }
    }
}

@Composable
private fun SavedMetricPicker(
    @StringRes label: Int,
    selected: SavedRouteMetric?,
    metrics: List<SavedRouteMetric>,
    allowNone: Boolean,
    onSelect: (SavedRouteMetric?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OpenVitalsOutlinedButton(onClick = { expanded = true }) {
            Text(stringResource(R.string.saved_route_labeled_value, stringResource(label), stringResource(selected.labelRes())))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            (if (allowNone) listOf(null) + metrics else metrics).forEach { metric ->
                DropdownMenuItem(text = { Text(stringResource(metric.labelRes())) }, onClick = {
                    expanded = false
                    onSelect(metric)
                })
            }
        }
    }
}

@Composable
private fun SavedRouteSampleControls(
    analysis: SavedRouteAnalysis,
    selected: Int,
    metrics: List<SavedRouteMetric>,
    units: UnitFormatter,
    onSelect: (Int) -> Unit,
) {
    val position = stringResource(R.string.saved_route_point_label, savedElapsed(analysis.elapsedMillis[selected]),
        units.distance(analysis.distanceMeters[selected]).text)
    val selectPoint = stringResource(R.string.saved_route_select_point)
    if (analysis.points.size > 1) {
        Slider(
            value = selected.toFloat(),
            onValueChange = { onSelect(it.roundToInt()) },
            valueRange = 0f..analysis.points.lastIndex.toFloat(),
            modifier = Modifier.semantics {
                contentDescription = selectPoint
                stateDescription = position
            },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            OpenVitalsTextButton(onClick = { onSelect(selected - 1) }, modifier = Modifier.weight(1f), enabled = selected > 0) {
                Text(stringResource(R.string.chart_previous_point))
            }
            OpenVitalsTextButton(onClick = { onSelect(selected + 1) }, modifier = Modifier.weight(1f), enabled = selected < analysis.points.lastIndex) {
                Text(stringResource(R.string.chart_next_point))
            }
        }
    }
    Text(position, style = MaterialTheme.typography.labelLarge)
    metrics.forEachIndexed { index, metric ->
        val trace = analysis.traces.getValue(metric)
        val value = trace.values[selected].takeIf(Double::isFinite)?.let { metric.format(it, units) }
            ?: stringResource(R.string.not_recorded)
        val name = stringResource(metric.labelRes())
        Text(stringResource(R.string.saved_route_labeled_value, name, value), color = chartColor(index))
        Text(stringResource(R.string.saved_route_scale, metric.format(trace.min, units), metric.format(trace.max, units)),
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun SavedRouteColorLegend(metric: SavedRouteMetric, trace: SavedRouteTrace, units: UnitFormatter) {
    val description = stringResource(R.string.saved_route_color_legend, metric.format(trace.min, units), metric.format(trace.max, units))
    Canvas(Modifier.fillMaxWidth().height(RouteColorLegendHeight)) {
        val width = size.width / PreviewPalette.size
        PreviewPalette.forEachIndexed { index, color ->
            drawRect(color, Offset(index * width, 0f), androidx.compose.ui.geometry.Size(width, size.height))
        }
    }
    Text(description, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun SavedRoutePlot(
    analysis: SavedRouteAnalysis,
    axis: DoubleArray,
    selected: Int,
    first: SavedRouteMetric,
    second: SavedRouteMetric?,
    onSelect: (Int) -> Unit,
) {
    val traces = remember(analysis, first, second) { listOfNotNull(first, second).map(analysis.traces::getValue) }
    val colors = listOf(chartColor(0), chartColor(1))
    val selectPoint by rememberUpdatedState(onSelect)
    val cursor = MaterialTheme.colorScheme.onSurface
    val grid = MaterialTheme.colorScheme.outlineVariant
    val extent = axis.last().coerceAtLeast(1.0)
    Canvas(Modifier.fillMaxWidth().height(RouteMetricChartHeight).pointerInput(axis) {
        detectTapGestures { at ->
            if (size.width > 0) selectPoint(nearestRouteAxisIndex(axis, (at.x / size.width).coerceIn(0f, 1f) * extent))
        }
    }) {
        val padding = RouteMetricChartInset.toPx()
        fun x(index: Int) = (axis[index] / extent).toFloat() * size.width
        fun y(trace: SavedRouteTrace, value: Double) = padding + (1f - trace.fraction(value).toFloat()) * (size.height - 2 * padding)
        drawLine(grid, Offset(0f, size.height / 2), Offset(size.width, size.height / 2))
        drawLine(cursor, Offset(x(selected), 0f), Offset(x(selected), size.height))
        traces.forEachIndexed { metricIndex, trace ->
            val color = colors[metricIndex]
            val path = Path()
            var previous = -1
            for (index in analysis.chartIndexes) {
                val value = trace.values[index]
                if (!value.isFinite()) continue
                if (previous >= 0 && trace.runs[previous] == trace.runs[index]) {
                    path.lineTo(x(index), y(trace, value))
                } else {
                    path.moveTo(x(index), y(trace, value))
                    drawCircle(color, RouteMetricChartStroke.toPx(), Offset(x(index), y(trace, value)))
                }
                previous = index
            }
            drawPath(path, color, style = Stroke(width = RouteMetricChartStroke.toPx()))
            trace.values[selected].takeIf(Double::isFinite)?.let { drawCircle(color, RouteMetricSelectedDotRadius.toPx(), Offset(x(selected), y(trace, it))) }
        }
    }
}

@Composable
private fun chartColor(index: Int): Color = if (index == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary

@StringRes
private fun SavedRouteMetric?.labelRes(): Int = when (this) {
    null -> R.string.saved_route_no_metric
    SavedRouteMetric.SPEED -> R.string.saved_route_gps_speed
    SavedRouteMetric.ELEVATION -> R.string.metric_elevation
    SavedRouteMetric.HEART_RATE -> R.string.screen_heart_rate
}

private fun SavedRouteMetric.format(value: Double, units: UnitFormatter): String = when (this) {
    SavedRouteMetric.SPEED -> units.speed(value).text
    SavedRouteMetric.ELEVATION -> units.elevation(value).text
    SavedRouteMetric.HEART_RATE -> units.heartRate(value.roundToLong()).text
}

internal fun savedElapsed(millis: Double): String = formatElapsedChartLabel(Duration.ofMillis(millis.roundToLong()))

private val RouteExplorerMapHeight = 260.dp
private val RouteColorLegendHeight = 8.dp
private val RouteMetricChartHeight = 150.dp
private val RouteMetricChartInset = 6.dp
private val RouteMetricChartStroke = 2.dp
private val RouteMetricSelectedDotRadius = 5.dp
