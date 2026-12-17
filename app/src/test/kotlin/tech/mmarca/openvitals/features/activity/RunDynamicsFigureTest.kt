package tech.mmarca.openvitals.features.activity

import org.junit.Assert.assertEquals
import org.junit.Test

class RunDynamicsFigureTest {

    @Test
    fun `the chart's axis fits the minutes with the figure's margin`() {
        val axis = RunDynamicsFigure.CADENCE.axisRange(listOf(155.0, 150.0))
        assertEquals(144.0, axis.start, 1e-9)
        assertEquals(161.0, axis.endInclusive, 1e-9)
    }

    @Test
    fun `the chart's axis goes below zero only for values that do`() {
        assertEquals(0.0, RunDynamicsFigure.STEP_VARIABILITY.axisRange(listOf(0.5, 3.0)).start, 0.0)
        assertEquals(-33.5, RunDynamicsFigure.FOREARM.axisRange(listOf(-20.0, 10.0)).start, 1e-9)
    }
}
