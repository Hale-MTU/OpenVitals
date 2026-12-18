package tech.mmarca.openvitals.features.dashboard

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay
import tech.mmarca.openvitals.domain.preferences.DashboardWidgetSize

@OptIn(ExperimentalFoundationApi::class)
/** The shipped layout's section rhythm, top to bottom. */
private val DashboardHeroSectionTopPadding = 16.dp
private val DashboardHeroSectionBottomPadding = 0.dp
private val DashboardDividerTopPadding = 16.dp
private val DashboardDividerBottomPadding = 8.dp
private val DashboardCarouselTopPadding = 8.dp
private val DashboardPageDotsTopPadding = 12.dp

@Composable
internal fun DashboardWidgetCarousel(
    visibleIds: List<DashboardWidgetId>,
    specsById: Map<DashboardWidgetId, DashboardWidgetSpec>,
    isEditingDashboard: Boolean,
    onMoveWidgetToTarget: (DashboardWidgetId, DashboardWidgetId) -> Unit,
    onRemoveWidget: (DashboardWidgetId) -> Unit,
    actionContent: @Composable () -> Unit,
    hiddenContent: @Composable () -> Unit,
    /** The sizes the user changed; the rest draw at their default. */
    sizes: Map<DashboardWidgetId, DashboardWidgetSize> = emptyMap(),
    onResizeWidget: (DashboardWidgetId) -> Unit = {},
    /** A tile whose page the pager should turn to, once; [onWidgetRevealed] clears it. */
    revealWidgetId: DashboardWidgetId? = null,
    onWidgetRevealed: () -> Unit = {},
) {
    // Each section's tiles in reading order: the order the grid needs to draw the packer's cells.
    val sections = remember(visibleIds, sizes) { dashboardWidgetSections(visibleIds, sizes) }
    val fixedIds = remember(sections) { sections.heroItems }
    val carouselPages = remember(sections) { sections.pageItems }
    val carouselIds = remember(carouselPages) { carouselPages.flatten() }
    val pagerState = rememberPagerState(pageCount = { carouselPages.size.coerceAtLeast(1) })

    LaunchedEffect(revealWidgetId, carouselPages) {
        val widgetId = revealWidgetId ?: return@LaunchedEffect
        val page = carouselPages.indexOfFirst { widgetId in it }
        if (page >= 0 && page != pagerState.currentPage) pagerState.animateScrollToPage(page)
        onWidgetRevealed()
    }
    val widgetBounds = remember { mutableStateMapOf<DashboardWidgetId, Rect>() }
    var contentBounds by remember { mutableStateOf<Rect?>(null) }
    var fixedSectionBounds by remember { mutableStateOf<Rect?>(null) }
    var carouselSectionBounds by remember { mutableStateOf<Rect?>(null) }
    var draggingWidgetId by remember { mutableStateOf<DashboardWidgetId?>(null) }
    var draggingWidgetStartBounds by remember { mutableStateOf<Rect?>(null) }
    var draggingWidgetDragOffset by remember { mutableStateOf(Offset.Zero) }
    var draggingWidgetBounds by remember { mutableStateOf<Rect?>(null) }
    // Where the finger holds the dragged tile, from its top-left corner.
    var draggingWidgetGrabOffset by remember { mutableStateOf<Offset?>(null) }
    // The tile in another grid the drag would land on if the finger lifted now; null inside its own grid.
    var dropTargetId by remember { mutableStateOf<DashboardWidgetId?>(null) }
    // The slot finders of the top block (under null) and of each composed page.
    // Read from drag events only, so a plain map.
    val gridSlots = remember { mutableMapOf<Int?, DashboardGridSlots>() }
    val density = LocalDensity.current
    val edgeScrollThresholdPx = with(density) { DashboardCarouselEdgeScrollThreshold.toPx() }

    fun clearDraggingWidget() {
        draggingWidgetId = null
        draggingWidgetStartBounds = null
        draggingWidgetDragOffset = Offset.Zero
        draggingWidgetBounds = null
        draggingWidgetGrabOffset = null
        dropTargetId = null
    }

    LaunchedEffect(visibleIds) {
        val visibleSet = visibleIds.toSet()
        widgetBounds.keys.toList().forEach { widgetId ->
            if (widgetId !in visibleSet) {
                widgetBounds.remove(widgetId)
            }
        }
        if (draggingWidgetId !in visibleSet) clearDraggingWidget()
    }

    LaunchedEffect(isEditingDashboard) {
        if (!isEditingDashboard) clearDraggingWidget()
    }

    fun projectedDraggingBounds(widgetId: DashboardWidgetId): Rect? {
        val startBounds = draggingWidgetStartBounds ?: widgetBounds[widgetId] ?: return null
        return startBounds.translateBy(draggingWidgetDragOffset)
    }

    /**
     * The tile a drop at [draggedBounds] trades with or lands on, or null when
     * the drag is still inside its own grid, which reorders as it goes.
     */
    fun dropTargetFor(widgetId: DashboardWidgetId, draggedBounds: Rect): DashboardWidgetId? {
        val currentPage = pagerState.currentPage
        val currentPageIds = carouselPages.getOrNull(currentPage).orEmpty()
        val dropCenter = draggedBounds.center
        val fromFixed = widgetId in fixedIds
        val overFixed = if (fromFixed) {
            carouselSectionBounds?.containsPoint(dropCenter) != true
        } else {
            fixedSectionBounds?.containsPoint(dropCenter) == true
        }
        val targetIds = if (overFixed) fixedIds else currentPageIds
        if (widgetId in targetIds) return null
        // The grid under the drag draws the drop before it happens, so the answer is the
        // tile whose slot is there, not whichever tile the preview has slid into it.
        gridSlots[currentPage.takeUnless { overFixed }]?.slotIndexAt(dropCenter)?.let { slot ->
            return targetIds.getOrNull(slot) ?: targetIds.lastOrNull()
        }
        return closestDashboardWidgetId(
            draggedId = widgetId,
            dropCenter = dropCenter,
            targetIds = targetIds,
            widgetBounds = widgetBounds,
        )
    }

    fun refreshDropTarget() {
        val widgetId = draggingWidgetId
        val bounds = draggingWidgetBounds
        dropTargetId = if (widgetId == null || bounds == null) null else dropTargetFor(widgetId, bounds)
    }

    LaunchedEffect(draggingWidgetId, carouselPages.size, carouselSectionBounds, edgeScrollThresholdPx) {
        if (draggingWidgetId == null || carouselPages.size <= 1 || carouselSectionBounds == null) {
            return@LaunchedEffect
        }

        val carouselBounds = carouselSectionBounds ?: return@LaunchedEffect
        while (true) {
            val widgetId = draggingWidgetId ?: return@LaunchedEffect
            val draggedBounds = projectedDraggingBounds(widgetId)
            if (draggedBounds != null && !pagerState.isScrollInProgress) {
                val currentPage = pagerState.currentPage
                val targetPage = dashboardEdgeScrollPage(
                    draggedBounds = draggedBounds,
                    grabOffset = draggingWidgetGrabOffset,
                    carouselBounds = carouselBounds,
                    edgePx = edgeScrollThresholdPx,
                    currentPage = currentPage,
                    lastPage = carouselPages.lastIndex,
                )

                if (targetPage != currentPage) {
                    pagerState.animateScrollToPage(targetPage)
                    // The finger may not have moved, but another page is under it now.
                    refreshDropTarget()
                }
            }
            delay(DashboardCarouselEdgeScrollDelayMillis)
        }
    }

    fun beginDraggingWidget(widgetId: DashboardWidgetId) {
        if (draggingWidgetId != widgetId) {
            draggingWidgetStartBounds = widgetBounds[widgetId]
            draggingWidgetDragOffset = Offset.Zero
        } else if (draggingWidgetStartBounds == null) {
            draggingWidgetStartBounds = widgetBounds[widgetId]
        }
        draggingWidgetId = widgetId
        draggingWidgetBounds = projectedDraggingBounds(widgetId)
        refreshDropTarget()
    }

    fun dragWidgetBy(widgetId: DashboardWidgetId, dragAmount: Offset) {
        if (draggingWidgetId != widgetId) return
        draggingWidgetDragOffset += dragAmount
        draggingWidgetBounds = projectedDraggingBounds(widgetId)
        refreshDropTarget()
    }

    fun dropWidget(widgetId: DashboardWidgetId) {
        val draggedBounds = projectedDraggingBounds(widgetId) ?: draggingWidgetBounds ?: widgetBounds[widgetId] ?: return
        dropTargetFor(widgetId, draggedBounds)?.let { targetId ->
            onMoveWidgetToTarget(widgetId, targetId)
        }
    }

    // The grid under a drag from another grid draws the drop before it happens.
    val landingPreview = remember(draggingWidgetId, dropTargetId, visibleIds, sizes) {
        val draggedId = draggingWidgetId
        val targetId = dropTargetId
        if (draggedId == null || targetId == null) {
            null
        } else {
            dashboardLandingPreview(draggedId, targetId, visibleIds, sizes)
        }
    }

    val onGridDraggingWidgetChanged: (DashboardWidgetId?) -> Unit = { widgetId ->
        if (widgetId == null) {
            clearDraggingWidget()
        } else {
            beginDraggingWidget(widgetId)
        }
    }
    val onGridGrabWidget: (DashboardWidgetId, Offset) -> Unit = { _, grabOffset ->
        draggingWidgetGrabOffset = grabOffset
    }
    val onGridDraggingWidgetBoundsChanged: (DashboardWidgetId, Rect) -> Unit = { widgetId, bounds ->
        if (draggingWidgetId == widgetId && draggingWidgetStartBounds == null) {
            draggingWidgetStartBounds = bounds
            draggingWidgetBounds = bounds
            refreshDropTarget()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { coordinates -> contentBounds = coordinates.boundsInRoot() },
    ) {
        Column {
            val fixedPreview = landingPreview?.takeIf { it.page == null }
            DashboardWidgetGrid(
                ids = fixedPreview?.ids ?: fixedIds,
                rows = DashboardFixedWidgetRows,
                specsById = specsById,
                sizes = sizes,
                isEditingDashboard = isEditingDashboard,
                widgetBounds = widgetBounds,
                dragOverlayWidgetId = draggingWidgetId,
                dropTargetId = dropTargetId,
                onDraggingWidgetChanged = onGridDraggingWidgetChanged,
                onDraggingWidgetBoundsChanged = onGridDraggingWidgetBoundsChanged,
                onDragWidgetBy = ::dragWidgetBy,
                onDropWidget = ::dropWidget,
                onMoveWidgetToTarget = onMoveWidgetToTarget,
                onRemoveWidget = onRemoveWidget,
                onResizeWidget = onResizeWidget,
                onGrabWidget = onGridGrabWidget,
                modifier = Modifier
                    .onGloballyPositioned { coordinates -> fixedSectionBounds = coordinates.boundsInRoot() }
                    .zIndex(if (draggingWidgetId in fixedIds) 2f else 0f),
                // The shipped layout: rings 16dp under the date row, drawn square.
                topPadding = DashboardHeroSectionTopPadding,
                bottomPadding = DashboardHeroSectionBottomPadding,
                squareRowSpan = true,
                landingSlotId = fixedPreview?.draggedId,
                onSlotsChanged = { slots -> gridSlots.setOrRemove(null, slots) },
            )

            actionContent()

            if (carouselPages.isNotEmpty()) {
                HorizontalDivider(
                    // 16dp above the rule and 4 below; the carousel adds its own 8.
                    modifier = Modifier.padding(
                        start = DashboardScreenPadding,
                        end = DashboardScreenPadding,
                        top = DashboardDividerTopPadding,
                        bottom = DashboardDividerBottomPadding,
                    ),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                )
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .onGloballyPositioned { coordinates -> carouselSectionBounds = coordinates.boundsInRoot() }
                        .zIndex(if (draggingWidgetId in carouselIds) 2f else 0f),
                    pageSpacing = 12.dp,
                    beyondViewportPageCount = if (draggingWidgetId == null) {
                        1.coerceAtMost(carouselPages.lastIndex)
                    } else {
                        carouselPages.lastIndex
                    },
                    userScrollEnabled = draggingWidgetId == null,
                ) { page ->
                    val pageIds = carouselPages.getOrNull(page).orEmpty()
                    val pagePreview = landingPreview?.takeIf { it.page == page }
                    DashboardWidgetGrid(
                        ids = pagePreview?.ids ?: pageIds,
                        rows = DashboardCarouselWidgetRows,
                        specsById = specsById,
                        sizes = sizes,
                        isEditingDashboard = isEditingDashboard,
                        widgetBounds = widgetBounds,
                        dragOverlayWidgetId = draggingWidgetId,
                        dropTargetId = dropTargetId,
                        onDraggingWidgetChanged = onGridDraggingWidgetChanged,
                        onDraggingWidgetBoundsChanged = onGridDraggingWidgetBoundsChanged,
                        onDragWidgetBy = ::dragWidgetBy,
                        onDropWidget = ::dropWidget,
                        onMoveWidgetToTarget = onMoveWidgetToTarget,
                        onRemoveWidget = onRemoveWidget,
                        onResizeWidget = onResizeWidget,
                        onGrabWidget = onGridGrabWidget,
                        reordersUnderDrag = page == pagerState.currentPage,
                        topPadding = DashboardCarouselTopPadding,
                        bottomPadding = DashboardHeroSectionBottomPadding,
                        landingSlotId = pagePreview?.draggedId,
                        onSlotsChanged = { slots -> gridSlots.setOrRemove(page, slots) },
                    )
                }

                if (carouselPages.size > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                top = DashboardPageDotsTopPadding,
                                bottom = DashboardSectionSeparatorSpacing,
                            ),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        carouselPages.forEachIndexed { page, _ ->
                            val color = if (page == pagerState.currentPage) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                            }
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 4.dp)
                                    .size(8.dp)
                                    .background(color, CircleShape)
                            )
                        }
                    }
                }
            }

            hiddenContent()
        }

        DashboardDraggedWidgetOverlay(
            widgetId = draggingWidgetId,
            draggedBounds = draggingWidgetBounds,
            contentBounds = contentBounds,
            specsById = specsById,
            sizes = sizes,
        )
    }
}

@Composable
private fun DashboardDraggedWidgetOverlay(
    widgetId: DashboardWidgetId?,
    draggedBounds: Rect?,
    contentBounds: Rect?,
    specsById: Map<DashboardWidgetId, DashboardWidgetSpec>,
    sizes: Map<DashboardWidgetId, DashboardWidgetSize>,
) {
    val widgetId = widgetId ?: return
    val spec = specsById[widgetId] ?: return
    val bounds = draggedBounds ?: return
    val containerBounds = contentBounds ?: return
    val density = LocalDensity.current

    Box(
        modifier = Modifier
            .width(with(density) { bounds.width.toDp() })
            .height(with(density) { bounds.height.toDp() })
            .zIndex(10f)
            .graphicsLayer {
                translationX = bounds.left - containerBounds.left
                translationY = bounds.top - containerBounds.top
            },
    ) {
        DashboardWidgetTile(
            spec = spec,
            size = sizes.sizeOf(widgetId),
            specsById = specsById,
            isEditingDashboard = false,
            isDragging = true,
            hideContent = false,
            dragHandleModifier = Modifier,
            onRemove = {},
            onMovePrevious = null,
            onMoveNext = null,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/**
 * The page a drag turns to: the one before while the finger is in the left
 * edge strip of the pages, the one after in the right strip, else this one.
 * The finger decides, not the tile's middle, so where the tile was taken
 * hold of does not matter: held by its left end, a tile had its middle in
 * the right strip while the finger was still over the right column, and
 * that column's tiles could not be reached. [grabOffset] is the finger's
 * place in the tile; without it, the tile's middle stands in.
 */
internal fun dashboardEdgeScrollPage(
    draggedBounds: Rect,
    grabOffset: Offset?,
    carouselBounds: Rect,
    edgePx: Float,
    currentPage: Int,
    lastPage: Int,
): Int {
    val overPages = draggedBounds.bottom >= carouselBounds.top && draggedBounds.top <= carouselBounds.bottom
    if (!overPages) return currentPage
    val fingerX = draggedBounds.left + (grabOffset?.x ?: (draggedBounds.width / 2))
    return when {
        fingerX <= carouselBounds.left + edgePx -> currentPage - 1
        fingerX >= carouselBounds.right - edgePx -> currentPage + 1
        else -> currentPage
    }.coerceIn(0, lastPage)
}

private fun closestDashboardWidgetId(
    draggedId: DashboardWidgetId,
    dropCenter: Offset,
    targetIds: List<DashboardWidgetId>,
    widgetBounds: Map<DashboardWidgetId, Rect>,
): DashboardWidgetId? =
    targetIds
        .filter { widgetId -> widgetId != draggedId && widgetId in widgetBounds }
        .minByOrNull { widgetId ->
            val center = widgetBounds.getValue(widgetId).center
            val delta = dropCenter - center
            delta.x * delta.x + delta.y * delta.y
        }

private fun MutableMap<Int?, DashboardGridSlots>.setOrRemove(page: Int?, slots: DashboardGridSlots?) {
    if (slots == null) remove(page) else put(page, slots)
}

private fun Rect.containsPoint(point: Offset): Boolean =
    point.x >= left && point.x <= right && point.y >= top && point.y <= bottom

private fun Rect.translateBy(offset: Offset): Rect =
    Rect(
        left = left + offset.x,
        top = top + offset.y,
        right = right + offset.x,
        bottom = bottom + offset.y,
    )
