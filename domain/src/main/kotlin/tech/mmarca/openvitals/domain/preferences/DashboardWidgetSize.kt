package tech.mmarca.openvitals.domain.preferences

/** The footprint a dashboard tile takes in the two-column grid. */
enum class DashboardWidgetSize(
    val columnSpan: Int,
    val rowSpan: Int,
) {
    SMALL(columnSpan = 1, rowSpan = 1),
    TALL(columnSpan = 1, rowSpan = 2),
    WIDE(columnSpan = 2, rowSpan = 1),
    LARGE(columnSpan = 2, rowSpan = 2),
}
