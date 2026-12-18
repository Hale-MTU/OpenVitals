package tech.mmarca.openvitals.features.dashboard

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Test

class DashboardEdgeScrollPageTest {

    /** Pages 400 px wide with a 50 px strip at each edge; the middle of three on screen. */
    private val pages = Rect(left = 0f, top = 500f, right = 400f, bottom = 1100f)

    private fun pageFor(tileLeft: Float, grabX: Float, tileTop: Float = 700f): Int {
        val tile = Rect(left = tileLeft, top = tileTop, right = tileLeft + 180f, bottom = tileTop + 180f)
        return dashboardEdgeScrollPage(
            draggedBounds = tile,
            grabOffset = Offset(grabX, 90f),
            carouselBounds = pages,
            edgePx = 50f,
            currentPage = 1,
            lastPage = 2,
        )
    }

    @Test
    fun `a tile held by its left end reaches the right column without turning the page`() {
        // The finger is at 300, over the right column; the tile's middle, at 390, is in the strip.
        assertEquals(1, pageFor(tileLeft = 290f, grabX = 10f))
    }

    @Test
    fun `the finger in an edge strip turns the page that way`() {
        assertEquals(2, pageFor(tileLeft = 200f, grabX = 170f))
        assertEquals(0, pageFor(tileLeft = -100f, grabX = 130f))
    }

    @Test
    fun `a tile above the pages turns nothing`() {
        assertEquals(1, pageFor(tileLeft = 200f, grabX = 170f, tileTop = 100f))
    }
}
