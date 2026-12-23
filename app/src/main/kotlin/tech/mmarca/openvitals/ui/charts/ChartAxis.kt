package tech.mmarca.openvitals.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong

val ChartYAxisWidth = 56.dp
val ChartAxisGap = 8.dp

/** Past this the gutter stops growing with the text: the plot needs the rest. */
private const val MaxYAxisTextScale = 1.5f
private val MaxYAxisWidth = 112.dp

/** The y gutter at the user's text size, so "98.5" does not end in an ellipsis. */
@Composable
@ReadOnlyComposable
fun chartYAxisWidth(): Dp = ChartYAxisWidth * LocalDensity.current.fontScale.coerceIn(1f, MaxYAxisTextScale)

/** The gutter for [labels]: wider when a unit such as "mmHg" needs it, up to a third of a phone. */
@Composable
fun chartYAxisWidth(labels: List<String>): Dp {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall
    val density = LocalDensity.current
    val widest = remember(labels, style, density) {
        labels.maxOfOrNull { measurer.measure(it, style, maxLines = 1, density = density).size.width } ?: 0
    }
    return with(density) { widest.toDp() + 1.dp }
        .coerceIn(chartYAxisWidth(), maxOf(MaxYAxisWidth, chartYAxisWidth()))
}

/**
 * The y bounds of a plot, and the one rule for padding them. A flat series
 * pads against the value's magnitude; a non-negative series keeps a zero floor,
 * and a bounded one (a saturation) its ceiling.
 */
data class ChartRange(val min: Double, val max: Double) {
    companion object {
        /**
         * Bounds that clear the data by [fraction] of its span, top and bottom. The
         * top padding stops at [ceiling], unless the data already passes it.
         */
        fun padded(
            values: Iterable<Double>,
            fraction: Double = 0.08,
            floor: Double? = null,
            ceiling: Double? = null,
        ): ChartRange {
            var min = Double.POSITIVE_INFINITY
            var max = Double.NEGATIVE_INFINITY
            var isEmpty = true
            for (value in values) {
                isEmpty = false
                if (value < min) min = value
                if (value > max) max = value
            }
            if (isEmpty) return ChartRange(0.0, 1.0)

            val span = max - min
            // A flat line has no span; pad against the value's magnitude.
            val basis = if (span > 0) span else if (abs(max) < 1) 1.0 else abs(max)
            val padding = basis * fraction
            val low = min - padding
            val high = max + padding
            return ChartRange(
                min = if (floor != null && low < floor) floor else low,
                max = if (ceiling != null && max <= ceiling && high > ceiling) ceiling else high,
            )
        }
    }
}

@Composable
fun YAxisChart(
    labels: List<String>,
    chartHeight: Dp,
    modifier: Modifier = Modifier,
    canvasModifier: Modifier = Modifier,
    axisWidth: Dp = chartYAxisWidth(),
    axisGap: Dp = ChartAxisGap,
    content: DrawScope.() -> Unit,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
    ) {
        Column(
            modifier = Modifier
                .width(axisWidth)
                .height(chartHeight),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.End,
        ) {
            labels.forEach { label ->
                AutoResizeText(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    textAlign = TextAlign.End,
                )
            }
        }
        Spacer(Modifier.width(axisGap))
        Canvas(
            modifier = Modifier
                .weight(1f)
                .height(chartHeight)
                .then(canvasModifier),
            onDraw = content,
        )
    }
}

/** [YAxisChart] with a composable plot slot, so gesture surfaces can layer over the canvas. */
@Composable
fun YAxisChartSlot(
    labels: List<String>,
    chartHeight: Dp,
    modifier: Modifier = Modifier,
    axisWidth: Dp = chartYAxisWidth(),
    axisGap: Dp = ChartAxisGap,
    content: @Composable () -> Unit,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
    ) {
        Column(
            modifier = Modifier
                .width(axisWidth)
                .height(chartHeight),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.End,
        ) {
            labels.forEach { label ->
                AutoResizeText(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    textAlign = TextAlign.End,
                )
            }
        }
        Spacer(Modifier.width(axisGap))
        Box(
            modifier = Modifier
                .weight(1f)
                .height(chartHeight),
        ) {
            content()
        }
    }
}

@Composable
fun ChartXAxisWithYAxis(
    modifier: Modifier = Modifier,
    axisWidth: Dp = chartYAxisWidth(),
    axisGap: Dp = ChartAxisGap,
    content: @Composable () -> Unit,
) {
    Row(modifier = modifier.fillMaxWidth()) {
        Spacer(Modifier.width(axisWidth + axisGap))
        Box(modifier = Modifier.weight(1f)) {
            content()
        }
    }
}

fun DrawScope.drawYAxisGuides(
    gridColor: Color,
    axisColor: Color = gridColor,
    lineCount: Int = 3,
    strokeWidth: Float = 1f,
) {
    if (lineCount < 2) return

    repeat(lineCount) { index ->
        val y = size.height * index / (lineCount - 1).toFloat()
        drawLine(
            color = gridColor,
            start = Offset(0f, y),
            end = Offset(size.width, y),
            strokeWidth = strokeWidth,
        )
    }
    drawLine(
        color = axisColor,
        start = Offset(0f, 0f),
        end = Offset(0f, size.height),
        strokeWidth = strokeWidth,
    )
}

fun chartYAxisLabels(
    minValue: Double,
    maxValue: Double,
    valueFormatter: (Double) -> String = ::formatCompactAxisValue,
): List<String> {
    val min = minValue.takeIf { it.isFinite() } ?: 0.0
    val max = maxValue.takeIf { it.isFinite() }?.takeIf { it > min } ?: (min + 1.0)
    val mid = min + (max - min) / 2.0
    val values = listOf(max, mid, min)
    val labels = values.map(valueFormatter)
    return if (labels.distinct().size == labels.size) {
        labels
    } else {
        values.map { formatPreciseAxisValue(value = it, range = max - min) }
    }
}

fun formatCompactAxisValue(value: Double): String {
    val absValue = abs(value)
    return when {
        absValue >= 1_000_000.0 -> "${trimAxisDecimal(value / 1_000_000.0)}M"
        absValue >= 1_000.0 -> "${trimAxisDecimal(value / 1_000.0)}k"
        absValue >= 10.0 -> value.roundToLong().toString()
        absValue == 0.0 -> "0"
        else -> trimAxisDecimal(value)
    }
}

private fun trimAxisDecimal(value: Double): String =
    trimAxisDecimal(value = value, decimals = 1)

private fun formatPreciseAxisValue(value: Double, range: Double): String {
    val decimals = when {
        range < 1.0 -> 2
        range < 10.0 -> 1
        else -> 0
    }
    return when {
        abs(value) >= 1_000_000.0 -> "${trimAxisDecimal(value / 1_000_000.0, decimals.coerceAtLeast(1))}M"
        abs(value) >= 1_000.0 -> "${trimAxisDecimal(value / 1_000.0, decimals.coerceAtLeast(1))}k"
        else -> trimAxisDecimal(value, decimals)
    }
}

private fun trimAxisDecimal(value: Double, decimals: Int): String {
    val scale = 10.0.pow(decimals.toDouble())
    val rounded = (value * scale).roundToLong() / scale
    return if (rounded % 1.0 == 0.0) {
        rounded.roundToLong().toString()
    } else {
        rounded.toString()
    }
}
