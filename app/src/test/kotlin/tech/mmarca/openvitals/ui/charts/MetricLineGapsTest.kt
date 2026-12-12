package tech.mmarca.openvitals.ui.charts

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test
import tech.mmarca.openvitals.features.activity.sessionPlotPoints
import tech.mmarca.openvitals.ui.components.MetricLinePlotPoint
import tech.mmarca.openvitals.ui.components.splitAtGaps

/** A line breaks where nothing was recorded, instead of bridging the stretch as if it had been. */
class MetricLineGapsTest {

    private fun point(x: Float, gap: Boolean = false) = MetricLinePlotPoint(xFraction = x, value = 1.0, gapBefore = gap)

    @Test
    fun `a point after a gap starts a run of its own, a lone reading included`() {
        val points = listOf(point(0f), point(0.1f), point(0.5f, gap = true), point(0.9f, gap = true), point(1f))

        assertEquals(listOf(2, 1, 2), splitAtGaps(points).map { it.size })
        assertEquals(1, splitAtGaps(points.map { it.copy(gapBefore = false) }).size)
        assertEquals(emptyList<List<MetricLinePlotPoint>>(), splitAtGaps(emptyList()))
    }

    @Test
    fun `readings further apart than the gap are marked, and none without one`() {
        val start = Instant.parse("2026-12-12T08:00:00Z")
        val minutes = listOf(0L, 1L, 2L, 6L, 7L).map { start.plusSeconds(it * 60 + 30) to it.toDouble() }

        val marked = sessionPlotPoints(minutes, { 0f }, Duration.ofSeconds(90)).map { it.gapBefore }
        val unmarked = sessionPlotPoints(minutes, { 0f }, null).map { it.gapBefore }

        assertEquals(listOf(false, false, false, true, false), marked)
        assertEquals(List(5) { false }, unmarked)
    }
}
