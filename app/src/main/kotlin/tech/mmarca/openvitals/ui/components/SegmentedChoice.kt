package tech.mmarca.openvitals.ui.components

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * One choice of a few short [options]. Segments while every label fits its own on one line, and a
 * column of radio rows when one does not: a segment never breaks a word or drops its end.
 */
@Composable
fun <T> SegmentedChoice(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    isEnabled: (T) -> Boolean = { true },
    label: @Composable (T) -> String,
) {
    if (options.isEmpty()) return
    val labels = options.map { label(it) }
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelLarge
    val density = LocalDensity.current
    val widestLabel = remember(labels, labelStyle, density) {
        val widest = labels.maxOf { textMeasurer.measure(it, labelStyle, softWrap = false, maxLines = 1).size.width }
        with(density) { widest.toDp() }
    }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val fit = segmentedFit(segmentWidth = maxWidth / options.size, labelWidth = widestLabel)
        if (fit == SegmentedFit.ROWS) {
            Column(modifier = Modifier.selectableGroup()) {
                options.forEachIndexed { index, option ->
                    RadioRow(
                        title = labels[index],
                        selected = option == selected,
                        onSelect = { onSelect(option) },
                        enabled = isEnabled(option),
                    )
                }
            }
        } else {
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                options.forEachIndexed { index, option ->
                    SegmentedButton(
                        selected = option == selected,
                        onClick = { onSelect(option) },
                        enabled = isEnabled(option),
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                        icon = {
                            if (fit == SegmentedFit.LABEL_AND_CHECK) SegmentedButtonDefaults.Icon(option == selected)
                        },
                        label = { Text(text = labels[index], maxLines = 1, softWrap = false) },
                    )
                }
            }
        }
    }
}

internal enum class SegmentedFit { LABEL_AND_CHECK, LABEL, ROWS }

/** What one segment has room for, once Material's padding is taken off. */
internal fun segmentedFit(segmentWidth: Dp, labelWidth: Dp): SegmentedFit {
    val room = segmentWidth - SegmentPadding * 2
    return when {
        labelWidth + SegmentCheckWidth <= room -> SegmentedFit.LABEL_AND_CHECK
        labelWidth <= room -> SegmentedFit.LABEL
        else -> SegmentedFit.ROWS
    }
}

/** Material's own content padding, and its check with the gap after it. */
private val SegmentPadding = 12.dp
private val SegmentCheckWidth = 26.dp
