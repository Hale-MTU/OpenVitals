package tech.mmarca.openvitals.ui.components

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class SegmentedFitTest {

    @Test fun `a short label keeps the check`() {
        assertEquals(SegmentedFit.LABEL_AND_CHECK, segmentedFit(segmentWidth = 120.dp, labelWidth = 50.dp))
    }

    @Test fun `the check goes before the label does`() {
        assertEquals(SegmentedFit.LABEL, segmentedFit(segmentWidth = 87.dp, labelWidth = 60.dp))
    }

    @Test fun `a label that would break turns the segments into rows`() {
        assertEquals(SegmentedFit.ROWS, segmentedFit(segmentWidth = 87.dp, labelWidth = 120.dp))
    }
}
