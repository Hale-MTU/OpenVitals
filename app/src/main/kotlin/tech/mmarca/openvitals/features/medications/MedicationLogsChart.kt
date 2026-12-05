package tech.mmarca.openvitals.features.medications

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import java.time.format.TextStyle
import java.util.Locale
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.period.TimeRange
import tech.mmarca.openvitals.domain.medication.PeriodCounts
import tech.mmarca.openvitals.ui.components.ChartTokens
import tech.mmarca.openvitals.ui.components.chartSemantics
import tech.mmarca.openvitals.ui.theme.Spacing

/**
 * The doses of a week, a month or a year as bars: one a day, or one a month for a year, each
 * stacked from what was taken, through what was skipped, to what was not logged. Counts, as the
 * rows above it: the chart draws no share and no target. [description] is what a screen reader
 * says in its place.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MedicationLogsChart(bars: List<LogsBar>, range: TimeRange, description: String, modifier: Modifier = Modifier) {
    val locale = LocalConfiguration.current.locales[0]
    val taken = MaterialTheme.colorScheme.primary
    val skipped = MaterialTheme.colorScheme.outline
    val notLogged = MaterialTheme.colorScheme.error
    val baseline = MaterialTheme.colorScheme.outlineVariant
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val textMeasurer = rememberTextMeasurer()
    val labels = remember(bars, range, locale) { bars.mapIndexed { index, bar -> barLabel(index, bar, range, locale) } }
    val highest = remember(bars) { bars.maxOfOrNull { it.counts.total }?.coerceAtLeast(1) ?: 1 }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Canvas(modifier = Modifier.fillMaxWidth().height(ChartTokens.heightPeriodBar + LabelGutter).chartSemantics(description)) {
            if (bars.isEmpty()) return@Canvas
            val plotHeight = size.height - LabelGutter.toPx()
            val slot = size.width / bars.size
            val barWidth = (slot * BarShare).coerceAtMost(MaxBarWidth.toPx())
            drawLine(baseline, Offset(0f, plotHeight), Offset(size.width, plotHeight), BaselineStroke.toPx())
            bars.forEachIndexed { index, bar ->
                val left = slot * index + (slot - barWidth) / 2f
                var top = plotHeight
                fun stack(count: Int, color: Color) {
                    if (count == 0) return
                    val height = plotHeight * count / highest
                    top -= height
                    drawRect(color, Offset(left, top), Size(barWidth, height))
                }
                stack(bar.counts.taken, taken)
                stack(bar.counts.skipped, skipped)
                stack(bar.counts.notLogged, notLogged)
                labels[index]?.let { label ->
                    val measured = textMeasurer.measure(label, style = labelStyle)
                    val x = (slot * index + (slot - measured.size.width) / 2f).coerceIn(0f, (size.width - measured.size.width).coerceAtLeast(0f))
                    drawText(textMeasurer, label, Offset(x, plotHeight + LabelGap.toPx()), labelStyle)
                }
            }
        }
        // The legend says in words what each colour is; the chart's own description already gave the counts.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.md), modifier = Modifier.clearAndSetSemantics { }) {
            Legend(taken, stringResource(R.string.medications_taken))
            Legend(skipped, stringResource(R.string.medications_skipped))
            Legend(notLogged, stringResource(R.string.medications_not_logged))
        }
    }
}

@Composable
private fun Legend(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Box(modifier = Modifier.size(LegendDot).clip(CircleShape).background(color))
        Text(text = label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * What is written under a bar: the weekday for a week, every seventh day's number for a month,
 * and the month's first letters for a year. Null leaves the place empty.
 */
internal fun barLabel(index: Int, bar: LogsBar, range: TimeRange, locale: Locale): String? = when (range) {
    TimeRange.WEEK -> bar.start.dayOfWeek.getDisplayName(TextStyle.NARROW_STANDALONE, locale)
    TimeRange.YEAR -> bar.start.month.getDisplayName(TextStyle.NARROW_STANDALONE, locale)
    else -> bar.start.dayOfMonth.toString().takeIf { index % MonthLabelEvery == 0 }
}

/** The total of [bars], which the chart's description and the rows above it must agree on. */
internal fun List<LogsBar>.total(): PeriodCounts = fold(PeriodCounts()) { counts, bar -> counts + bar.counts }

private val LabelGutter = 20.dp
private val LabelGap = 4.dp
private val MaxBarWidth = 28.dp
private val BaselineStroke = 1.dp
private val LegendDot = 10.dp
private const val BarShare = 0.6f
private const val MonthLabelEvery = 7
