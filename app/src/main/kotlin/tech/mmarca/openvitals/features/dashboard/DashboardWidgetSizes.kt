package tech.mmarca.openvitals.features.dashboard

import tech.mmarca.openvitals.domain.dashboard.DashboardGridSections
import tech.mmarca.openvitals.domain.dashboard.dashboardGridSections
import tech.mmarca.openvitals.domain.preferences.DashboardWidgetSize

/** The size a tile has until the user picks another: the two rings are tall, the rest small. */
fun DashboardWidgetId.defaultSize(): DashboardWidgetSize = when (this) {
    DashboardWidgetId.STEPS,
    DashboardWidgetId.WEEKLY_CARDIO_LOAD,
    -> DashboardWidgetSize.TALL
    else -> DashboardWidgetSize.SMALL
}

/**
 * The sizes the size sheet offers. The two cardio load tiles are one metric
 * in two looks, so they share the sizes out: the ring takes the two-row ones
 * and the pill the one-row ones, and they never draw the same tile.
 */
fun DashboardWidgetId.allowedSizes(): List<DashboardWidgetSize> = when (this) {
    DashboardWidgetId.WEEKLY_CARDIO_LOAD -> listOf(DashboardWidgetSize.TALL, DashboardWidgetSize.LARGE)
    DashboardWidgetId.CARDIO_LOAD -> listOf(DashboardWidgetSize.SMALL, DashboardWidgetSize.WIDE)
    else -> DashboardWidgetSize.entries
}

/** The size [id] draws at: the user's choice, or the default without one. */
fun Map<DashboardWidgetId, DashboardWidgetSize>.sizeOf(id: DashboardWidgetId): DashboardWidgetSize =
    this[id]?.takeIf { it in id.allowedSizes() } ?: id.defaultSize()

/** The saved sizes. An id or size this version does not know, or does not allow, is dropped. */
fun dashboardWidgetSizesFromStored(stored: Map<String, String>): Map<DashboardWidgetId, DashboardWidgetSize> =
    buildMap {
        stored.forEach { (idName, sizeName) ->
            val id = DashboardWidgetId.entries.firstOrNull { it.name == idName } ?: return@forEach
            val size = DashboardWidgetSize.entries.firstOrNull { it.name == sizeName } ?: return@forEach
            if (size in id.allowedSizes() && size != id.defaultSize()) put(id, size)
        }
    }

/** Only the sizes that differ from the default are worth saving. */
fun Map<DashboardWidgetId, DashboardWidgetSize>.toStoredDashboardWidgetSizes(): Map<String, String> =
    filter { (id, size) -> size != id.defaultSize() }
        .map { (id, size) -> id.name to size.name }
        .toMap()

/** The top block and the pages for [ids], each tile at its size. */
fun dashboardWidgetSections(
    ids: List<DashboardWidgetId>,
    sizes: Map<DashboardWidgetId, DashboardWidgetSize>,
): DashboardGridSections<DashboardWidgetId> =
    dashboardGridSections(
        items = ids,
        heroRows = DashboardFixedWidgetRows,
        pageRows = DashboardCarouselWidgetRows,
        columns = DashboardWidgetGridColumns,
        sizeOf = sizes::sizeOf,
    )
