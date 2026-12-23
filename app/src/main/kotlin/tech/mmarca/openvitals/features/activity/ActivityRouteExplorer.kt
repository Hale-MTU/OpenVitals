package tech.mmarca.openvitals.features.activity

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.healthcalculations.model.SpeedSample
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.features.activity.maps.OfflineRouteMapOrPreview
import tech.mmarca.openvitals.ui.components.AutoResizeText
import tech.mmarca.openvitals.ui.components.ChartMarker
import tech.mmarca.openvitals.ui.components.ChartTokens
import tech.mmarca.openvitals.ui.components.ChartXAxisWithYAxis
import tech.mmarca.openvitals.ui.components.FullScreenLoading
import tech.mmarca.openvitals.ui.components.MetricLinePlot
import tech.mmarca.openvitals.ui.components.OpenVitalsOutlinedButton
import tech.mmarca.openvitals.ui.components.OpenVitalsTextButton
import tech.mmarca.openvitals.ui.components.SessionAxisLabels
import tech.mmarca.openvitals.ui.components.SessionPause
import tech.mmarca.openvitals.ui.components.formatElapsedChartLabel
import tech.mmarca.openvitals.ui.theme.Spacing
import tech.mmarca.openvitals.ui.theme.WorkoutColor

@Composable
internal fun ExploreRouteButton(
    points: List<ExerciseRoutePoint>,
    breaks: List<Int>,
    start: Instant,
    end: Instant,
    pauses: List<SessionPause>,
    speeds: List<SpeedSample>,
    units: UnitFormatter,
) {
    var open by rememberSaveable(points) { mutableStateOf(false) }
    val title = stringResource(R.string.activity_route_explore)
    OpenVitalsOutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) { Text(title) }
    if (!open) return

    WorkoutFullScreenDialog(title = title, onClose = { open = false }) {
        val profile by produceState<RouteExplorerProfile?>(null, points, breaks, start, end, pauses, speeds) {
            value = withContext(Dispatchers.Default) {
                routeExplorerProfile(points, breaks, start, end, pauses, speeds)
            }
        }
        val data = profile
        if (data == null) FullScreenLoading() else RouteExplorer(points, breaks, data, units)
    }
}

/** A view of a saved workout over the whole screen, with a title and Close. Leaving the app closes it. */
@Composable
internal fun WorkoutFullScreenDialog(title: String, onClose: () -> Unit, content: @Composable () -> Unit) {
    // A dialog has its own window above the app lock.
    val activity = LocalActivity.current
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (activity?.isChangingConfigurations != true) onClose()
    }
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(horizontal = Spacing.lg)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    OpenVitalsTextButton(onClick = onClose) { Text(stringResource(R.string.action_close)) }
                }
                content()
            }
        }
    }
}

@Composable
private fun RouteExplorer(
    points: List<ExerciseRoutePoint>,
    breaks: List<Int>,
    profile: RouteExplorerProfile,
    units: UnitFormatter,
) {
    var cursor by rememberSaveable(profile) { mutableIntStateOf(0) }
    val selected = cursor.coerceIn(profile.positions.indices)
    val map = @Composable { modifier: Modifier ->
        OfflineRouteMapOrPreview(
            points = points,
            routeBreakIndexes = breaks,
            selectedPoint = profile.positions[selected].point,
            // The card's map stays open under this one.
            ownTileCache = true,
            modifier = modifier,
        )
    }
    val chart = @Composable { modifier: Modifier ->
        ExplorerChart(profile, units, selected, modifier) { cursor = it }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth > maxHeight) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                map(Modifier.weight(1f).fillMaxSize())
                chart(Modifier.weight(1f).verticalScroll(rememberScrollState()))
            }
        } else {
            Column {
                map(Modifier.weight(1f).fillMaxSize())
                chart(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun ExplorerChart(
    profile: RouteExplorerProfile,
    units: UnitFormatter,
    selected: Int,
    modifier: Modifier,
    onSelect: (Int) -> Unit,
) {
    val position = profile.positions[selected]
    val metric = profile.metric
    val title = stringResource(when (metric) {
        RouteProfileMetric.ELEVATION -> R.string.metric_elevation
        RouteProfileMetric.SPEED -> R.string.activity_entry_recording_speed
        RouteProfileMetric.DISTANCE -> R.string.metric_distance
    })
    val format: (Double) -> String = remember(units, metric) {
        { value ->
            when (metric) {
                RouteProfileMetric.ELEVATION -> units.elevation(value).text
                RouteProfileMetric.SPEED -> units.speed(value).text
                RouteProfileMetric.DISTANCE -> units.distance(value).text
            }
        }
    }
    Column(modifier.padding(vertical = Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            ExplorerValue(
                stringResource(R.string.activity_entry_recording_split_elapsed),
                // Moving time, as the chart's own labels and the other session charts read.
                formatElapsedChartLabel(profile.axis.elapsedAt(profile.axis.fractionOf(position.point.time))),
                Modifier.weight(1f),
            )
            ExplorerValue(stringResource(R.string.metric_distance), units.distance(position.meters).text, Modifier.weight(1f))
            if (metric != RouteProfileMetric.DISTANCE) {
                ExplorerValue(title, format(profile.plot[selected].value), Modifier.weight(1f))
            } else {
                val height = position.point.altitudeMeters?.takeIf { it.isFinite() }
                if (height != null) {
                    ExplorerValue(stringResource(R.string.metric_elevation), units.elevation(height).text, Modifier.weight(1f))
                } else if (position.speed != null) {
                    ExplorerValue(stringResource(R.string.activity_entry_recording_speed), units.speed(position.speed).text, Modifier.weight(1f))
                }
            }
        }
        MetricLinePlot(
            points = profile.plot,
            minValue = profile.low,
            maxValue = profile.high,
            accentColor = WorkoutColor,
            chartHeight = ChartTokens.heightLine,
            valueFormatter = format,
            markers = listOf(ChartMarker(profile.plot[selected].xFraction, MaterialTheme.colorScheme.onSurface)),
            title = title,
            scrubLabel = { format(it.value) to formatElapsedChartLabel(profile.axis.elapsedAt(it.xFraction)) },
            onScrub = { index -> if (index != null) onSelect(index) },
        )
        ChartXAxisWithYAxis { SessionAxisLabels(axis = profile.axis) }
    }
}

@Composable
private fun ExplorerValue(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        AutoResizeText(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        AutoResizeText(value, style = MaterialTheme.typography.titleMedium)
    }
}
