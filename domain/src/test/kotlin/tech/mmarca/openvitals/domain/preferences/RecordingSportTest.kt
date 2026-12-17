package tech.mmarca.openvitals.domain.preferences

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecordingSportTest {
    @Test fun `sport sampling inherits omitted defaults and can turn off gap segmentation`() {
        val general = ActivityRecordingPreferences(recordingDistanceIntervalMeters = 10, routeGapMeters = 200)
        val overrides = RecordingSamplingOverrides(minDistanceMeters = 17, gapMeters = 0)
        val applied = overrides.applyTo(general)
        assertEquals(general.requiredGpsAccuracyMeters, applied.requiredGpsAccuracyMeters)
        assertEquals(general.recordingTimeIntervalMillis, applied.recordingTimeIntervalMillis)
        assertEquals(17, applied.recordingDistanceIntervalMeters)
        assertNull(applied.routeGapMeters)
        assertEquals(10, general.recordingDistanceIntervalMeters)
    }

    @Test fun `choosing fewer columns keeps every selected field`() {
        val fields = ActivityRecordingDashboardField.entries.toList()
        val initial = ActivityRecordingDashboardLayout(fields = fields).normalized()
        val two = initial.withColumns(2)
        assertEquals(fields, two.fields)
        assertEquals(2, two.grid.columns)
        assertEquals(fields, two.placements().map { it.item.field })
        assertEquals(3, two.withColumns(3).grid.columns)
    }
}
