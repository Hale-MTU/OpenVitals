package tech.mmarca.openvitals.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class MetricSparklineRunsTest {

    @Test fun `a missing day splits the line in two`() {
        assertEquals(listOf(listOf(1, 2), listOf(3)), recordedRuns(listOf(1, 2, null, 3)))
    }

    @Test fun `missing days at the ends leave one run`() {
        assertEquals(listOf(listOf(1, 2)), recordedRuns(listOf(null, 1, 2, null, null)))
    }

    @Test fun `nothing recorded is no run`() {
        assertEquals(emptyList<List<Int>>(), recordedRuns(listOf<Int?>(null, null)))
    }
}
