package tech.mmarca.openvitals.features.activity

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.openvitals.features.activity.maps.RouteTapRadiusDp
import tech.mmarca.openvitals.features.activity.maps.SavedRouteMapControls
import tech.mmarca.openvitals.features.activity.maps.UnmeasuredRouteColor
import tech.mmarca.openvitals.ui.theme.WorkoutColor

@Composable
internal fun RoutePreview(
    points: List<ExerciseRoutePoint>,
    routeBreakIndexes: List<Int> = emptyList(),
    modifier: Modifier = Modifier,
    savedRoute: SavedRouteMapControls? = null,
    selectedPoint: ExerciseRoutePoint? = null,
) {
    val geometry = remember(points, routeBreakIndexes, savedRoute != null) {
        val ordered = if (savedRoute != null) points else points.sortedBy { it.time }
        RoutePreviewGeometry(ordered, routeBreakIndexes.toHashSet())
    }
    val tapControls by rememberUpdatedState(savedRoute)
    val routeColor = if (savedRoute?.edgeColors == null) WorkoutColor else UnmeasuredPreviewColor
    val startColor = MaterialTheme.colorScheme.primary
    val endColor = MaterialTheme.colorScheme.tertiary
    val backgroundColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
    val borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
    val tapModifier = if (savedRoute == null) modifier else modifier.pointerInput(geometry) {
        detectTapGestures { at ->
            val padding = RoutePreviewInset.toPx()
            val width = size.width - padding * 2
            val height = size.height - padding * 2
            if (width <= 0f || height <= 0f) return@detectTapGestures
            fun distance(index: Int) = (at - geometry.project(geometry.points[index], padding, width, height)).getDistanceSquared()
            val index = geometry.points.indices.minByOrNull(::distance) ?: return@detectTapGestures
            val radius = RouteTapRadiusDp.dp.toPx()
            if (distance(index) <= radius * radius) tapControls?.onSelectPoint?.invoke(index)
        }
    }
    Canvas(modifier = tapModifier) {
        val corner = 10.dp.toPx()
        drawRoundRect(backgroundColor, cornerRadius = CornerRadius(corner, corner))
        val padding = RoutePreviewInset.toPx()
        val width = size.width - padding * 2
        val height = size.height - padding * 2
        if (width <= 0f || height <= 0f || geometry.points.isEmpty()) return@Canvas
        fun project(point: ExerciseRoutePoint) = geometry.project(point, padding, width, height)

        for (index in 1 until geometry.points.size) {
            if (index in geometry.breaks) continue
            val start = geometry.points[index - 1]
            val end = geometry.points[index]
            if (!start.hasMapCoordinates() || !end.hasMapCoordinates()) continue
            val shade = savedRoute?.edgeColors?.get(index) ?: -1
            drawLine(PreviewPalette.getOrNull(shade) ?: routeColor, project(start), project(end), RoutePreviewStroke.toPx(), StrokeCap.Round)
        }
        geometry.points.firstOrNull { it.hasMapCoordinates() }?.let { drawCircle(startColor, RoutePreviewMarkerRadius.toPx(), project(it)) }
        geometry.points.lastOrNull { it.hasMapCoordinates() }?.let { drawCircle(endColor, RoutePreviewMarkerRadius.toPx(), project(it)) }
        selectedPoint?.let {
            val center = project(it)
            drawCircle(Color.White, RoutePreviewSelectionHaloRadius.toPx(), center)
            drawCircle(Color(0xFF1D4ED8), RoutePreviewMarkerRadius.toPx(), center)
        }
        drawRoundRect(borderColor, cornerRadius = CornerRadius(corner, corner), style = Stroke(width = RoutePreviewBorder.toPx()))
    }
}

private class RoutePreviewGeometry(val points: List<ExerciseRoutePoint>, val breaks: Set<Int>) {
    private val valid = points.filter { it.hasMapCoordinates() }
    private val minLatitude = valid.minOfOrNull { it.latitude } ?: 0.0
    private val maxLatitude = valid.maxOfOrNull { it.latitude } ?: 0.0
    private val minLongitude = valid.minOfOrNull { it.longitude } ?: 0.0
    private val maxLongitude = valid.maxOfOrNull { it.longitude } ?: 0.0

    fun project(point: ExerciseRoutePoint, padding: Float, width: Float, height: Float): Offset {
        val x = if (maxLongitude == minLongitude) 0.5 else (point.longitude - minLongitude) / (maxLongitude - minLongitude)
        val y = if (maxLatitude == minLatitude) 0.5 else (maxLatitude - point.latitude) / (maxLatitude - minLatitude)
        return Offset(padding + x.toFloat() * width, padding + y.toFloat() * height)
    }
}

private val RoutePreviewInset = 18.dp
private val RoutePreviewStroke = 4.dp
private val RoutePreviewMarkerRadius = 6.dp
private val RoutePreviewSelectionHaloRadius = 9.dp
private val RoutePreviewBorder = 1.dp

internal val PreviewPalette = SavedRoutePalette.map { Color(android.graphics.Color.parseColor(it)) }
private val UnmeasuredPreviewColor = Color(android.graphics.Color.parseColor(UnmeasuredRouteColor))
