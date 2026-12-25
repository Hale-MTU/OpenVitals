package tech.mmarca.openvitals.features.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tech.mmarca.openvitals.domain.preferences.DashboardWidgetSize
import tech.mmarca.openvitals.ui.components.AutoResizeText
import tech.mmarca.openvitals.ui.components.OpenVitalsCard
import tech.mmarca.openvitals.ui.components.isLargeText
import tech.mmarca.openvitals.ui.components.lineHeightOf
import tech.mmarca.openvitals.ui.theme.Spacing
import tech.mmarca.openvitals.ui.theme.accentSurfaceContainerColor

private val ChartTileIconSize = 28.dp
private val ChartTileIconGlyphSize = 16.dp
private val ChartTileLineDotSize = 6.dp
private const val ChartTileTextWeight = 0.45f
private const val ChartTileLargeTextWeight = 2f
private const val ChartTileChartWeight = 0.55f

/** One line under a chart tile's figure: a label, with a value at the end and a legend dot when it has them. */
internal data class DashboardChartTileLine(
    val text: String,
    val trailing: String? = null,
    val dotColor: Color? = null,
)

/**
 * A two-column tile: the figure and what explains it on one side, the chart
 * on the other. The wide and the large tile are the same layout; the taller
 * one has room for more [lines] and for the [axis] under the chart. Lines
 * that do not fit are left out from the end, so the list goes most important
 * first and a large font costs detail, not legibility.
 */
@Composable
internal fun DashboardChartTile(
    title: String,
    value: String,
    icon: ImageVector,
    accentColor: Color,
    lines: List<DashboardChartTileLine>,
    size: DashboardWidgetSize,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    axis: (@Composable () -> Unit)? = null,
    chart: @Composable (Modifier) -> Unit,
) {
    val isLargeText = isLargeText()
    OpenVitalsCard(
        modifier = modifier.fillMaxSize(),
        onClick = onClick,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Large text needs the width more than the glyph and the shape of the chart do.
            if (!isLargeText) {
                Box(
                    modifier = Modifier
                        .size(ChartTileIconSize)
                        .background(
                            color = accentSurfaceContainerColor(
                                accentColor = accentColor,
                                amoledAlpha = 0.16f,
                                fallback = MaterialTheme.colorScheme.surfaceContainerHighest,
                            ),
                            shape = CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(ChartTileIconGlyphSize),
                    )
                }
                Spacer(Modifier.width(10.dp))
            }
            DashboardChartTileText(
                title = title,
                value = value,
                lines = lines,
                modifier = Modifier
                    .weight(if (isLargeText) ChartTileLargeTextWeight else ChartTileTextWeight)
                    .fillMaxHeight(),
            )
            Spacer(Modifier.width(Spacing.md))
            Column(
                modifier = Modifier
                    .weight(ChartTileChartWeight)
                    .fillMaxHeight(),
            ) {
                chart(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f),
                )
                if (axis != null && size.rowSpan > 1 && !isLargeText) {
                    Spacer(Modifier.size(Spacing.xs))
                    axis()
                }
            }
        }
    }
}

@Composable
private fun DashboardChartTileText(
    title: String,
    value: String,
    lines: List<DashboardChartTileLine>,
    modifier: Modifier = Modifier,
) {
    val titleStyle = MaterialTheme.typography.labelMedium
    val valueStyle = MaterialTheme.typography.titleMedium
    val lineStyle = MaterialTheme.typography.labelSmall
    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.CenterStart) {
        val visibleLines = with(LocalDensity.current) {
            val headerHeight = lineHeightOf(titleStyle) + lineHeightOf(valueStyle)
            ((maxHeight - headerHeight) / lineHeightOf(lineStyle)).toInt().coerceIn(0, lines.size)
        }
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.Center) {
            AutoResizeText(
                text = title,
                style = titleStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            AutoResizeText(
                text = value,
                style = valueStyle,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
            lines.take(visibleLines).forEach { line ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (line.dotColor != null) {
                        Box(
                            modifier = Modifier
                                .size(ChartTileLineDotSize)
                                .background(line.dotColor, CircleShape),
                        )
                        Spacer(Modifier.width(Spacing.xs))
                    }
                    Text(
                        text = line.text,
                        style = lineStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (line.trailing != null) {
                        Spacer(Modifier.width(Spacing.xs))
                        Text(
                            text = line.trailing,
                            style = lineStyle,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}
