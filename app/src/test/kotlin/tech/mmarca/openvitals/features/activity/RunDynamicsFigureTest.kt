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
    fun `the bar widens to take in a run outside its scale`() {
        val scale = RunDynamicsFigure.CADENCE.barScale(205.0, 130.0)
        assertEquals(130.0, scale.start, 0.0)
        assertEquals(205.0, scale.endInclusive, 0.0)
        val unknownUsual = RunDynamicsFigure.CADENCE.barScale(170.0, null)
        assertEquals(140.0..200.0, unknownUsual)
    }

    @Test
    fun `a value's place on the bar stays on it`() {
        assertEquals(0.5f, fractionOn(0.0..10.0, 5.0), 1e-6f)
        assertEquals(0f, fractionOn(0.0..10.0, -3.0), 0f)
        assertEquals(1f, fractionOn(0.0..10.0, 30.0), 0f)
        assertEquals(0f, fractionOn(5.0..5.0, 5.0), 0f)
    }

    @Test
    fun `every guide range sits inside its figure's bar`() {
        RunDynamicsFigure.entries.forEach { figure ->
            val target = figure.target ?: return@forEach
            val scale = figure.barScale()
            assertTrue(figure.name, target.start >= scale.start && target.endInclusive <= scale.endInclusive)
            assertFalse(figure.name, target.isEmpty())
        }
    }
}
