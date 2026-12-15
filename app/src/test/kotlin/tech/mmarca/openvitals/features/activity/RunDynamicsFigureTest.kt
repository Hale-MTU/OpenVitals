package tech.mmarca.openvitals.features.activity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RunDynamicsFigureTest {

    @Test
    fun `a cadence inside the guide range is within it, one below is not`() {
        assertEquals(true, RunDynamicsFigure.CADENCE.withinTarget(172.0))
        assertEquals(false, RunDynamicsFigure.CADENCE.withinTarget(150.0))
    }

    @Test
    fun `a figure without a norm has no verdict`() {
        assertNull(RunDynamicsFigure.IMPACT.withinTarget(4.2))
        assertNull(RunDynamicsFigure.IMPACT.target)
    }

    @Test
    fun `the chart's axis takes in the minutes and the guide range with a margin`() {
        // Cadence: scale 140–200, so a margin of 6; guide 160–185.
        val axis = RunDynamicsFigure.CADENCE.axisRange(listOf(150.0, 155.0))
        assertEquals(144.0, axis.start, 1e-9)
        assertEquals(191.0, axis.endInclusive, 1e-9)
    }

    @Test
    fun `the chart's axis stays at zero or above for a figure that cannot go below it`() {
        val axis = RunDynamicsFigure.STEP_VARIABILITY.axisRange(listOf(0.5, 3.0))
        assertEquals(0.0, axis.start, 0.0)
    }

    @Test
    fun `every guide range sits inside its figure's axis`() {
        RunDynamicsFigure.entries.forEach { figure ->
            val target = figure.target ?: return@forEach
            val scale = figure.axisRange(emptyList())
            assertTrue(figure.name, target.start >= scale.start && target.endInclusive <= scale.endInclusive)
            assertFalse(figure.name, target.isEmpty())
        }
    }
}
