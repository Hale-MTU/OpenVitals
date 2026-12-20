package tech.mmarca.openvitals.features.activity

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.openvitals.ui.theme.WorkoutColor

@Composable
internal fun RoutePreview(
    points: List<ExerciseRoutePoint>,
    routeBreakIndexes: List<Int> = emptyList(),
    modifier: Modifier = Modifier,
    selectedPoint: ExerciseRoutePoint? = null,
) {
    val routeGeometry = remember(points, routeBreakIndexes) {
        points.toRoutePreviewGeometry(routeBreakIndexes)
    }
    Box(modifier) {
        RouteTrack(routeGeometry)
        if (selectedPoint != null) {
            val ring = MaterialTheme.colorScheme.surface
            val dot = MaterialTheme.colorScheme.onSurface
            Canvas(Modifier.matchParentSize()) {
                val center = routeGeometry.project(selectedPoint, size, PreviewPadding.toPx())
                drawCircle(ring, SelectionRadius.toPx(), center)
                drawCircle(dot, MarkerRadius.toPx(), center)
            }
        }
    }
}

@Composable
private fun RouteTrack(routeGeometry: RoutePreviewGeometry) {
    val routeColor = WorkoutColor
    val startColor = androidx.compose.material3.MaterialTheme.colorScheme.primary
    val endColor = androidx.compose.material3.MaterialTheme.colorScheme.tertiary
    val backgroundColor = androidx.compose.material3.MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
    val borderColor = androidx.compose.material3.MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)

    Canvas(Modifier.fillMaxSize()) {
        val corner = 10.dp.toPx()
        drawRoundRect(
            color = backgroundColor,
            cornerRadius = CornerRadius(corner, corner),
        )

        val padding = PreviewPadding.toPx()
        if (size.minDimension <= padding * 2 || routeGeometry.points.isEmpty()) return@Canvas
        val projectedSegments = routeGeometry.segments.map { segment ->
            segment.map { routeGeometry.project(it, size, padding) }
        }
        projectedSegments.forEach { projected ->
            projected.zipWithNext().forEach { (start, end) ->
                drawLine(
                    color = routeColor,
                    start = start,
                    end = end,
                    strokeWidth = 4.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
        }

        val markerRadius = MarkerRadius.toPx()
        projectedSegments.firstOrNull()?.firstOrNull()?.let { start ->
            drawCircle(color = startColor, radius = markerRadius, center = start)
        }
        projectedSegments.lastOrNull()?.lastOrNull()?.let { end ->
            drawCircle(color = endColor, radius = markerRadius, center = end)
        }
        drawRoundRect(
            color = borderColor,
            style = Stroke(width = 1.dp.toPx()),
            cornerRadius = CornerRadius(corner, corner),
        )
    }
}

private val PreviewPadding = 18.dp
private val MarkerRadius = 6.dp
private val SelectionRadius = 9.dp

private fun RoutePreviewGeometry.project(point: ExerciseRoutePoint, size: Size, padding: Float): Offset =
    Offset(
        padding + ((point.longitude - minLongitude) / longitudeSpan).toFloat() * (size.width - padding * 2),
        padding + ((maxLatitude - point.latitude) / latitudeSpan).toFloat() * (size.height - padding * 2),
    )

private data class RoutePreviewGeometry(
    val points: List<ExerciseRoutePoint>,
    val segments: List<List<ExerciseRoutePoint>>,
    val maxLatitude: Double,
    val minLongitude: Double,
    val longitudeSpan: Double,
    val latitudeSpan: Double,
)

private fun List<ExerciseRoutePoint>.toRoutePreviewGeometry(routeBreakIndexes: List<Int>): RoutePreviewGeometry {
    val orderedPoints = sortedBy { it.time }
    if (orderedPoints.isEmpty()) {
        return RoutePreviewGeometry(
            points = emptyList(),
            segments = emptyList(),
            maxLatitude = 0.0,
            minLongitude = 0.0,
            longitudeSpan = 1.0,
            latitudeSpan = 1.0,
        )
    }
    val minLatitude = orderedPoints.minOf { it.latitude }
    val maxLatitude = orderedPoints.maxOf { it.latitude }
    val minLongitude = orderedPoints.minOf { it.longitude }
    val maxLongitude = orderedPoints.maxOf { it.longitude }
    val longitudeSpan = (maxLongitude - minLongitude).takeIf { it > 0.0 } ?: 0.00001
    val latitudeSpan = (maxLatitude - minLatitude).takeIf { it > 0.0 } ?: 0.00001
    return RoutePreviewGeometry(
        points = orderedPoints,
        segments = orderedPoints.toRouteSegments(routeBreakIndexes),
        maxLatitude = if (maxLatitude == minLatitude) maxLatitude + latitudeSpan / 2.0 else maxLatitude,
        minLongitude = if (maxLongitude == minLongitude) minLongitude - longitudeSpan / 2.0 else minLongitude,
        longitudeSpan = longitudeSpan,
        latitudeSpan = latitudeSpan,
    )
}

private fun List<ExerciseRoutePoint>.toRouteSegments(routeBreakIndexes: List<Int>): List<List<ExerciseRoutePoint>> {
    if (isEmpty()) return emptyList()
    val breakIndexes = routeBreakIndexes
        .filter { it in 1 until size }
        .toSet()
    val segments = mutableListOf<MutableList<ExerciseRoutePoint>>()
    forEachIndexed { index, point ->
        if (index == 0 || index in breakIndexes) {
            segments += mutableListOf(point)
        } else {
            segments.lastOrNull()?.add(point)
        }
    }
    return segments
}
