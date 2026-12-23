package tech.mmarca.openvitals.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * Evenly spaced labels under a chart, the first at its start and the last at its end. When they do
 * not all fit, every other one is dropped until they do: an axis label never wraps, shrinks or
 * runs into the next one.
 */
@Composable
internal fun AxisLabelRow(
    labels: List<String>,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.labelSmall,
) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Layout(
        modifier = modifier.fillMaxWidth(),
        content = {
            labels.forEach { label -> Text(text = label, style = style, color = color, maxLines = 1, softWrap = false) }
        },
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(Constraints()) }
        val widths = placeables.map { it.width }
        val rowWidth = if (constraints.hasBoundedWidth) constraints.maxWidth else widths.sum()
        layout(width = rowWidth, height = placeables.maxOfOrNull { it.height } ?: 0) {
            axisLabelsThatFit(widths, rowWidth, gap = AxisLabelGap.roundToPx()).forEach { index ->
                placeables[index].placeRelative(x = axisLabelStart(index, widths, rowWidth), y = 0)
            }
        }
    }
}

/** The labels to draw, by index: all of them, or every second or fourth, and always both ends. */
internal fun axisLabelsThatFit(widths: List<Int>, rowWidth: Int, gap: Int): List<Int> {
    if (widths.isEmpty()) return emptyList()
    val last = widths.lastIndex
    return (1..last)
        .filter { step -> last % step == 0 }
        .map { step -> (0..last step step).toList() }
        .firstOrNull { kept ->
            kept.zipWithNext().all { (left, right) ->
                axisLabelStart(left, widths, rowWidth) + widths[left] + gap <= axisLabelStart(right, widths, rowWidth)
            }
        }
        ?: listOf(0)
}

private fun axisLabelStart(index: Int, widths: List<Int>, rowWidth: Int): Int {
    if (widths.size < 2) return 0
    return ((rowWidth - widths[index]) * index / widths.lastIndex.toFloat()).roundToInt()
}

/** The clear space two neighbouring labels keep between them. */
private val AxisLabelGap = 6.dp
