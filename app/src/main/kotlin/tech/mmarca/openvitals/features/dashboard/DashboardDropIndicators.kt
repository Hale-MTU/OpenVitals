package tech.mmarca.openvitals.features.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp

private val DashboardDropIndicatorStroke = 2.dp
private val DashboardLandingSlotDash = 8.dp

/**
 * Where a dragged tile lands, shown while the finger is still down. Inside
 * its own grid the tiles reorder under the drag, so the empty slot is the
 * answer and gets a dashed outline. Over another grid nothing moves until
 * the drop, so the tile it would trade with or move to is tinted instead.
 */
internal fun Modifier.dashboardLandingSlotOutline(color: Color, shape: Shape): Modifier =
    drawBehind {
        val stroke = DashboardDropIndicatorStroke.toPx()
        val dash = DashboardLandingSlotDash.toPx()
        // Inset by half the stroke so the line stays inside the slot.
        translate(stroke / 2, stroke / 2) {
            drawOutline(
                outline = shape.createOutline(
                    Size(size.width - stroke, size.height - stroke),
                    layoutDirection,
                    this,
                ),
                color = color,
                style = Stroke(width = stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash))),
            )
        }
    }

/** Lays the drop-target tint over the tile whose box this is. */
@Composable
internal fun BoxScope.DashboardDropTargetHighlight() {
    val color = MaterialTheme.colorScheme.primary
    val shape = MaterialTheme.shapes.medium
    Box(
        modifier = Modifier
            .matchParentSize()
            .background(color.copy(alpha = 0.16f), shape)
            .border(DashboardDropIndicatorStroke, color, shape),
    )
}
