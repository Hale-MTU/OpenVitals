package tech.mmarca.openvitals.features.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.format.TextStyle
import java.util.Locale
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.ui.components.ChartReveal
import tech.mmarca.openvitals.ui.components.ChartTokens
import tech.mmarca.openvitals.ui.components.chartSemantics
import tech.mmarca.openvitals.ui.components.smoothPath

private val TileChartLineWidth = 2.dp
private val TileChartGoalWidth = 1.dp
private val TileChartGoalDash = 4.dp
private val TileChartEndDotRadius = 3.dp
private val TileChartBarGap = 4.dp
private val TileChartBarCorner = 3.dp
private const val TileChartBarAlpha = 0.5f
private const val TileChartGoalBarAlpha = 0.9f

/**
 * The charts inside a dashboard tile: the shape of the day or the week at a
 * glance, with no axes, no zoom and nothing to touch. The detail screens
 * have the charts to read values from, and the tile opens them.
 */

/** The day's running step total, with the goal as a dashed line across it. */
@Composable
internal fun DashboardStepsTileChart(
    detail: DashboardTileDetailDisplay.Steps,
    accentColor: Color,
    modifier: Modifier = Modifier,
) {
    val goalColor = MaterialTheme.colorScheme.onSurfaceVariant
    val fill = remember(accentColor) { ChartTokens.areaFill(accentColor) }
    val description = stringResource(R.string.cd_dashboard_steps_day_chart)
    ChartReveal { progress ->
        // Read while drawing, so a frame of the reveal redraws the cached path instead of rebuilding it.
        val reveal = rememberUpdatedState(progress)
        Spacer(
            modifier = modifier
                .chartSemantics(description)
                .drawWithCache {
                    val inset = TileChartEndDotRadius.toPx()
                    val plotHeight = size.height - inset * 2
                    val offsets = detail.points.map { point ->
                        Offset(
                            x = point.xFraction.coerceIn(0f, 1f) * size.width,
                            y = inset + plotHeight * (1f - (point.value / detail.maxValue).toFloat().coerceIn(0f, 1f)),
                        )
                    }
                    val line = smoothPath(offsets)
                    val area = Path().apply {
                        addPath(line)
                        offsets.lastOrNull()?.let { lineTo(it.x, size.height) }
                        offsets.firstOrNull()?.let { lineTo(it.x, size.height) }
                        close()
                    }
                    val goalY = inset + plotHeight * (1f - (detail.goal / detail.maxValue).toFloat().coerceIn(0f, 1f))
                    onDrawBehind {
                        drawGoalLine(goalY, goalColor)
                        clipRect(right = size.width * reveal.value) {
                            drawPath(area, brush = fill)
                            drawPath(
                                path = line,
                                color = accentColor,
                                style = Stroke(width = TileChartLineWidth.toPx(), cap = StrokeCap.Round),
                            )
                            offsets.lastOrNull()?.let { end ->
                                drawCircle(color = accentColor, radius = inset, center = end)
                            }
                        }
                    }
                },
        )
    }
}

/** Seven days of bars; a day that reached the goal is drawn full strength. */
@Composable
internal fun DashboardHydrationTileChart(
    detail: DashboardTileDetailDisplay.Hydration,
    accentColor: Color,
    modifier: Modifier = Modifier,
) {
    val goalColor = MaterialTheme.colorScheme.onSurfaceVariant
    val description = stringResource(R.string.cd_dashboard_hydration_week_chart)
    ChartReveal { progress ->
        val reveal = rememberUpdatedState(progress)
        Spacer(
            modifier = modifier
                .chartSemantics(description)
                .drawWithCache {
                    val gap = TileChartBarGap.toPx()
                    val barWidth = ((size.width - gap * (detail.days.size - 1)) / detail.days.size).coerceAtLeast(1f)
                    val corner = CornerRadius(TileChartBarCorner.toPx())
                    onDrawBehind {
                        detail.days.forEachIndexed { index, day ->
                            val height = size.height * day.fraction * reveal.value
                            drawRoundRect(
                                color = accentColor.copy(
                                    alpha = if (day.reachedGoal) TileChartGoalBarAlpha else TileChartBarAlpha,
                                ),
                                topLeft = Offset(x = index * (barWidth + gap), y = size.height - height),
                                size = Size(barWidth, height),
                                cornerRadius = corner,
                            )
                        }
                        detail.goalFraction?.let { drawGoalLine(size.height * (1f - it), goalColor) }
                    }
                },
        )
    }
}

/** The weekday under each hydration bar, one letter wide like the detail charts' week row. */
@Composable
internal fun DashboardHydrationTileAxis(
    detail: DashboardTileDetailDisplay.Hydration,
    modifier: Modifier = Modifier,
) {
    val labels = remember(detail.days) {
        val locale = Locale.getDefault()
        detail.days.map { it.date.dayOfWeek.getDisplayName(TextStyle.SHORT, locale).take(1) }
    }
    Row(modifier = modifier.fillMaxWidth()) {
        labels.forEach { label ->
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** The two ends of a chart's span: a night's start and end. */
@Composable
internal fun DashboardTileSpanAxis(start: String, end: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        listOf(start, end).forEach { label ->
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

private fun DrawScope.drawGoalLine(y: Float, color: Color) {
    val dash = TileChartGoalDash.toPx()
    drawLine(
        color = color.copy(alpha = 0.6f),
        start = Offset(0f, y),
        end = Offset(size.width, y),
        strokeWidth = TileChartGoalWidth.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash)),
    )
}
