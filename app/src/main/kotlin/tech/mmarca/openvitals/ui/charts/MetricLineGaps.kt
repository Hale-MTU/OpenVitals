package tech.mmarca.openvitals.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.dp

/**
 * [points] as the runs a line draws unbroken: a point with [MetricLinePlotPoint.gapBefore] starts a new one,
 * so a stretch nothing recorded is not bridged as if it had been.
 */
internal fun splitAtGaps(points: List<MetricLinePlotPoint>): List<List<MetricLinePlotPoint>> {
    val runs = mutableListOf<MutableList<MetricLinePlotPoint>>()
    for (point in points) {
        if (runs.isEmpty() || point.gapBefore) runs += mutableListOf(point) else runs.last() += point
    }
    return runs
}

/**
 * The geometry of a line broken at gaps: each run decimated and splined on its own, the runs' offsets in order.
 * Null for a line with no gap among [visible], which keeps the one path of its own.
 */
internal fun brokenPlotGeometry(
    visible: List<MetricLinePlotPoint>,
    widthPixels: Int,
    offsetFor: (MetricLinePlotPoint) -> Offset,
): PlotGeometry? {
    val pieces = splitAtGaps(visible)
    if (pieces.size < 2) return null
    val runs = pieces.map { piece ->
        val offsets = decimateOffsets(piece.map(offsetFor), widthPixels)
        offsets to smoothPath(offsets)
    }
    val path = Path().apply { runs.forEach { (_, run) -> addPath(run) } }
    // The reveal of a broken line is a clip from the left, not a length along one path.
    return PlotGeometry(runs.flatMap { it.first }, path, PathMeasure(), runs.last().first.last(), runs)
}

/**
 * A line broken at gaps: each run filled down to the baseline and stroked on its own, a lone reading between two
 * gaps as a dot. It draws itself in from the left as [progress] grows; the markers and dots follow the other line's rules.
 */
internal fun DrawScope.drawBrokenPlot(
    geometry: PlotGeometry,
    points: List<MetricLinePlotPoint>,
    band: List<ChartBandSpan>,
    viewport: ChartViewport,
    minValue: Double,
    maxValue: Double,
    accentColor: Color,
    fill: Brush,
    markers: List<ChartMarker>,
    strokeWidth: Float,
    pointRadius: Float,
    progress: Float,
    offsetFor: (MetricLinePlotPoint) -> Offset,
) {
    val revealX = size.width * progress.coerceIn(0f, 1f)
    clipRect(right = revealX) {
        if (band.size >= 2) {
            drawPlotBand(band, viewport, minValue, maxValue, accentColor)
        } else {
            geometry.runs.forEach { (offsets, run) ->
                if (offsets.size < 2) return@forEach
                val fillPath = Path().apply {
                    addPath(run)
                    lineTo(offsets.last().x, size.height)
                    lineTo(offsets.first().x, size.height)
                    close()
                }
                drawPath(fillPath, fill)
            }
        }
        geometry.runs.forEach { (offsets, run) ->
            if (offsets.size >= 2) {
                drawPath(run, accentColor, style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round))
            } else {
                drawCircle(color = accentColor, radius = strokeWidth, center = offsets.first())
            }
        }
    }
    markers.forEach { marker ->
        drawCircle(
            color = marker.color,
            radius = 3.dp.toPx(),
            center = Offset(viewport.visibleFraction(marker.xFraction) * size.width, size.height - 3.dp.toPx()),
        )
    }
    if (pointRadius > 0f && points.size <= MaxDotPoints) {
        points.forEach { point ->
            if (point.synthetic) return@forEach
            val offset = offsetFor(point)
            if (offset.x <= revealX + 0.5f) drawCircle(color = accentColor, radius = pointRadius, center = offset)
        }
    }
}
