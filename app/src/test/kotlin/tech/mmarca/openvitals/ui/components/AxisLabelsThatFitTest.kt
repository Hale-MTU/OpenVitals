package tech.mmarca.openvitals.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class AxisLabelsThatFitTest {

    private fun fit(count: Int, width: Int, row: Int) = axisLabelsThatFit(List(count) { width }, row, gap = 6)

    @Test fun `five hours fit at normal size`() {
        assertEquals(listOf(0, 1, 2, 3, 4), fit(count = 5, width = 30, row = 300))
    }

    @Test fun `large text keeps the ends and the middle`() {
        assertEquals(listOf(0, 2, 4), fit(count = 5, width = 66, row = 300))
    }

    @Test fun `then only the ends`() {
        assertEquals(listOf(0, 4), fit(count = 5, width = 110, row = 300))
    }

    @Test fun `a row too narrow for two keeps the first`() {
        assertEquals(listOf(0), fit(count = 3, width = 200, row = 300))
    }

    @Test fun `a wide middle label goes, not an end`() {
        assertEquals(listOf(0, 2), axisLabelsThatFit(listOf(60, 200, 60), rowWidth = 300, gap = 6))
    }

    @Test fun `nothing to label is nothing to draw`() {
        assertEquals(emptyList<Int>(), axisLabelsThatFit(emptyList(), rowWidth = 300, gap = 6))
    }
}
