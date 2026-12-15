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
    fun `the chart's axis widens to take in a minute outside its scale`() {
        val axis = RunDynamicsFigure.CADENCE.axisRange(listOf(205.0, 130.0, 170.0))
        assertEquals(130.0, axis.start, 0.0)
        assertEquals(205.0, axis.endInclusive, 0.0)
        assertEquals(140.0..200.0, RunDynamicsFigure.CADENCE.axisRange(listOf(170.0)))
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
