package tech.mmarca.openvitals.features.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp
import tech.mmarca.openvitals.domain.dashboard.DashboardGridSections
import tech.mmarca.openvitals.domain.preferences.DashboardWidgetSize

private val DashboardDropIndicatorStroke = 2.dp
private val DashboardLandingSlotDash = 8.dp

/**
 * Where a dragged tile lands, shown while the finger is still down: the
 * empty slot it will fill, with a dashed outline. Inside its own grid the
 * tiles reorder under the drag; over another grid [dashboardLandingPreview]
 * moves that grid's tiles the way the drop would. A drop with no preview
 * (one the packer would draw elsewhere) tints the tile it is aimed at.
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

/**
 * A grid as a drop from another grid would leave it, drawn while the drag
 * hovers there: [ids] are its tiles after the move, and [draggedId] among
 * them holds the slot the tile lands in. The tile itself stays in the grid
 * it came from until the drop, so this grid draws that entry as an empty slot.
 */
internal data class DashboardLandingPreview(
    /** The page that draws it; null for the top block. */
    val page: Int?,
    val ids: List<DashboardWidgetId>,
    val draggedId: DashboardWidgetId,
)

/**
 * The preview for [draggedId] dropped on [targetId] in another grid, or null
 * when the target is in the tile's own grid or the drop would not put the
 * tile in the target's. It moves the tile with the function the drop uses,
 * so the slot shown is the slot the drop fills.
 */
internal fun dashboardLandingPreview(
    draggedId: DashboardWidgetId,
    targetId: DashboardWidgetId,
    visibleIds: List<DashboardWidgetId>,
    sizes: Map<DashboardWidgetId, DashboardWidgetSize>,
): DashboardLandingPreview? {
    val before = dashboardWidgetSections(visibleIds, sizes).grids()
    val grid = before.indexOfFirst { targetId in it }
    // A grid reorders under its own drag, so it needs no preview.
    if (grid == -1 || draggedId in before[grid]) return null

    val moved = DashboardLayout(visibleIds, sizes).movedToTarget(draggedId, targetId) { true }
    val after = dashboardWidgetSections(moved.order, sizes).grids().getOrNull(grid).orEmpty()
    if (draggedId !in after) return null
    // A tile the move pulls in from another grid is still drawn there, so it is left out here.
    val here = before[grid].toSet()
    return DashboardLandingPreview(
        page = (grid - 1).takeIf { it >= 0 },
        ids = after.filter { it == draggedId || it in here },
        draggedId = draggedId,
    )
}

/** The top block first, then each page. */
private fun DashboardGridSections<DashboardWidgetId>.grids(): List<List<DashboardWidgetId>> =
    listOf(heroItems) + pageItems

/**
 * Finds the slot of one grid under a point. It answers from the layout the
 * grid had before a landing preview moved its tiles, since that is the
 * layout a drop is aimed at: the tile whose slot is under the finger is the
 * target, wherever the preview has slid it. Slots are kept in the grid's own
 * coordinates, so a page the pager is turning still answers for itself.
 */
internal class DashboardGridSlots(private val gridState: LazyStaggeredGridState) {
    var originInRoot: Offset = Offset.Zero

    /** Set while the grid draws a landing preview, which freezes the slots at the layout before it. */
    var showsPreview: Boolean = false

    private var slotCenters: List<Pair<Int, Offset>> = emptyList()

    /** The index, in the grid's own order, of the tile whose slot is closest to [pointInRoot]. */
    fun slotIndexAt(pointInRoot: Offset): Int? {
        if (!showsPreview) {
            slotCenters = gridState.layoutInfo.visibleItemsInfo.map { item ->
                item.index to Offset(
                    x = item.offset.x + item.size.width / 2f,
                    y = item.offset.y + item.size.height / 2f,
                )
            }
        }
        val point = pointInRoot - originInRoot
        return slotCenters.minByOrNull { (_, center) -> (center - point).getDistanceSquared() }?.first
    }
}
