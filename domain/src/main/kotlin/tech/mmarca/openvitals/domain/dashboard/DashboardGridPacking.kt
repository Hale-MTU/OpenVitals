package tech.mmarca.openvitals.domain.dashboard

import tech.mmarca.openvitals.domain.preferences.DashboardWidgetSize

/** Where one tile sits in a section: its top-left cell and its size. */
data class DashboardGridPlacement<T>(
    val item: T,
    val column: Int,
    val row: Int,
    val size: DashboardWidgetSize,
)

/** The dashboard's two parts: the fixed block on top, then the pages under it. */
data class DashboardGridSections<T>(
    val hero: List<DashboardGridPlacement<T>>,
    val pages: List<List<DashboardGridPlacement<T>>>,
) {
    val heroItems: List<T>
        get() = hero.map { it.item }

    val pageItems: List<List<T>>
        get() = pages.map { page -> page.map { it.item } }

    /** Every tile in the order the screen reads: the top block, then each page. */
    val laidOutItems: List<T>
        get() = heroItems + pageItems.flatten()
}

const val DashboardGridColumns = 2

/**
 * Splits [items] into the top block and the pages. A tile that does not fit
 * the section being filled is passed over and offered to the next one, so a
 * later, smaller tile can still take the gap.
 */
fun <T> dashboardGridSections(
    items: List<T>,
    heroRows: Int,
    pageRows: Int,
    columns: Int = DashboardGridColumns,
    sizeOf: (T) -> DashboardWidgetSize,
): DashboardGridSections<T> {
    val hero = dashboardGridSection(items, heroRows, columns, sizeOf)
    val pages = mutableListOf<List<DashboardGridPlacement<T>>>()
    var remaining = items - hero.map { it.item }.toSet()
    while (remaining.isNotEmpty()) {
        val page = dashboardGridSection(remaining, pageRows, columns, sizeOf)
        pages += page
        remaining = remaining - page.map { it.item }.toSet()
    }
    return DashboardGridSections(hero = hero, pages = pages)
}

/**
 * Places each tile in the first cell, row by row, where it fits, and skips
 * the ones that fit nowhere. The placements come back in reading order (row,
 * then column): a staggered grid given the tiles in that order draws exactly
 * these cells.
 */
fun <T> dashboardGridSection(
    items: List<T>,
    rows: Int,
    columns: Int = DashboardGridColumns,
    sizeOf: (T) -> DashboardWidgetSize,
): List<DashboardGridPlacement<T>> {
    // Every size fits an empty section, so a page always takes at least one tile.
    require(rows >= 2 && columns >= 2) { "A section needs room for the largest tile" }
    val occupied = Array(rows) { BooleanArray(columns) }
    val placements = mutableListOf<DashboardGridPlacement<T>>()
    items.forEach { item ->
        val size = sizeOf(item)
        val cell = firstOpenCell(occupied, size) ?: return@forEach
        repeat(size.rowSpan) { rowOffset ->
            repeat(size.columnSpan) { columnOffset ->
                occupied[cell.first + rowOffset][cell.second + columnOffset] = true
            }
        }
        placements += DashboardGridPlacement(item = item, column = cell.second, row = cell.first, size = size)
    }
    return placements.sortedWith(compareBy({ it.row }, { it.column }))
}

/** The first free cell, as row to column, that holds [size]. */
private fun firstOpenCell(occupied: Array<BooleanArray>, size: DashboardWidgetSize): Pair<Int, Int>? {
    val rows = occupied.size
    val columns = occupied.first().size
    for (row in 0..(rows - size.rowSpan)) {
        for (column in 0..(columns - size.columnSpan)) {
            val fits = (0 until size.rowSpan).all { rowOffset ->
                (0 until size.columnSpan).all { columnOffset -> !occupied[row + rowOffset][column + columnOffset] }
            }
            if (fits) return row to column
        }
    }
    return null
}
