package tech.mmarca.openvitals.domain.dashboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openvitals.domain.preferences.DashboardWidgetSize
import tech.mmarca.openvitals.domain.preferences.DashboardWidgetSize.LARGE
import tech.mmarca.openvitals.domain.preferences.DashboardWidgetSize.SMALL
import tech.mmarca.openvitals.domain.preferences.DashboardWidgetSize.TALL
import tech.mmarca.openvitals.domain.preferences.DashboardWidgetSize.WIDE

class DashboardGridPackingTest {

    private fun section(rows: Int, vararg sizes: DashboardWidgetSize) =
        dashboardGridSection(sizes.indices.toList(), rows) { sizes[it] }

    private fun sections(vararg sizes: DashboardWidgetSize) =
        dashboardGridSections(sizes.indices.toList(), heroRows = 2, pageRows = 3) { sizes[it] }

    /** Every sequence of up to [maxLength] sizes. */
    private fun sizeSequences(maxLength: Int): Sequence<List<DashboardWidgetSize>> = sequence {
        var current = listOf(emptyList<DashboardWidgetSize>())
        repeat(maxLength) {
            current = current.flatMap { prefix -> DashboardWidgetSize.entries.map { prefix + it } }
            yieldAll(current)
        }
    }

    @Test
    fun `two tall tiles fill the top block as the default layout draws it`() {
        val placed = section(rows = 2, TALL, TALL, SMALL)

        assertEquals(listOf(0 to 0, 0 to 1), placed.map { it.row to it.column })
        assertEquals(listOf(0, 1), placed.map { it.item })
    }

    @Test
    fun `a tall tile that no longer fits the top block goes to the pages`() {
        val split = sections(SMALL, SMALL, TALL, SMALL, SMALL)

        // The staggered grid would have clipped the tall tile under the first small one.
        assertEquals(listOf(0, 1, 3, 4), split.heroItems)
        assertEquals(listOf(listOf(2)), split.pageItems)
    }

    @Test
    fun `a small tile fills the gap a wide tile left above it`() {
        val placed = section(rows = 3, SMALL, WIDE, SMALL)

        assertEquals(listOf(0, 2, 1), placed.map { it.item })
        assertEquals(listOf(0 to 0, 0 to 1, 1 to 0), placed.map { it.row to it.column })
    }

    @Test
    fun `a large tile takes the whole top block`() {
        val split = sections(LARGE, TALL, SMALL)

        assertEquals(listOf(0), split.heroItems)
        assertEquals(listOf(listOf(1, 2)), split.pageItems)
    }

    @Test
    fun `tiles that do not fit a page start the next one`() {
        val split = sections(LARGE, LARGE, LARGE, SMALL)

        // The small tile takes the row the first page had left.
        assertEquals(listOf(listOf(1, 3), listOf(2)), split.pageItems)
    }

    @Test
    fun `no tiles make no pages`() {
        val split = sections()

        assertTrue(split.hero.isEmpty())
        assertTrue(split.pages.isEmpty())
    }

    @Test
    fun `every placement stays inside its section and overlaps nothing`() {
        for (rows in listOf(2, 3)) {
            sizeSequences(maxLength = 6).forEach { sizes ->
                val taken = mutableSetOf<Pair<Int, Int>>()
                section(rows, *sizes.toTypedArray()).forEach { placement ->
                    repeat(placement.size.rowSpan) { rowOffset ->
                        repeat(placement.size.columnSpan) { columnOffset ->
                            val cell = (placement.row + rowOffset) to (placement.column + columnOffset)
                            assertTrue("$sizes leaves the section", cell.first < rows && cell.second < DashboardGridColumns)
                            assertTrue("$sizes overlaps at $cell", taken.add(cell))
                        }
                    }
                }
            }
        }
    }

    /**
     * The screen draws a section with a staggered grid, which puts a tile in
     * the shortest column (the first on a tie) and a two-column tile under
     * the longer one. Fed in reading order, it must land on the same cells.
     */
    @Test
    fun `a staggered grid given the reading order draws the same cells`() {
        for (rows in listOf(2, 3)) {
            sizeSequences(maxLength = 6).forEach { sizes ->
                val columnHeights = IntArray(DashboardGridColumns)
                section(rows, *sizes.toTypedArray()).forEach { placement ->
                    val drawn = if (placement.size.columnSpan == DashboardGridColumns) {
                        val row = columnHeights.max()
                        columnHeights.fill(row + placement.size.rowSpan)
                        row to 0
                    } else {
                        val column = columnHeights.indices.minBy { columnHeights[it] }
                        val row = columnHeights[column]
                        columnHeights[column] = row + placement.size.rowSpan
                        row to column
                    }
                    assertEquals("$sizes in $rows rows", placement.row to placement.column, drawn)
                }
            }
        }
    }

    @Test
    fun `laying out the laid-out order again changes nothing`() {
        sizeSequences(maxLength = 6).forEach { sizes ->
            val first = sections(*sizes.toTypedArray())
            val again = dashboardGridSections(first.laidOutItems, heroRows = 2, pageRows = 3) { sizes[it] }

            assertEquals("$sizes", first, again)
        }
    }

    @Test
    fun `every tile is laid out exactly once`() {
        sizeSequences(maxLength = 6).forEach { sizes ->
            val laidOut = sections(*sizes.toTypedArray()).laidOutItems

            assertEquals("$sizes", sizes.indices.toSet(), laidOut.toSet())
            assertFalse("$sizes", laidOut.size != sizes.size)
        }
    }
}
