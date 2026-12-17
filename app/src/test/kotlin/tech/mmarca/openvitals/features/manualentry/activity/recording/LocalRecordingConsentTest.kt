package tech.mmarca.openvitals.features.manualentry.activity.recording

import androidx.health.connect.client.records.ExerciseSessionRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalRecordingConsentTest {
    @Test fun `start accepts a known recordable sport not an arbitrary payload`() {
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, localRecordingActivityType("running")?.exerciseType)
        assertEquals("stationary_bike", localRecordingActivityType("stationary_bike")?.id)
        assertNull(localRecordingActivityType(null))
        assertNull(localRecordingActivityType("running?mode=record"))
    }

    @Test fun `each verb needs a new unlocked unexpired confirmation for the same recording`() {
        for (verb in LocalRecordingAction.entries) {
            fun newRequest() = LocalRecordingConsent(verb, sessionToken = 7L, receivedAtMillis = 10L)
            assertFalse(newRequest().confirm(false, true, 7L, 100L))
            assertFalse(newRequest().confirm(true, false, 7L, 100L))
            assertFalse(newRequest().confirm(true, true, 8L, 100L))
            assertFalse(newRequest().confirm(true, true, 7L, 31_000L))
            val canceled = newRequest().also { it.cancel() }
            assertFalse(canceled.confirm(true, true, 7L, 100L))
            val approved = newRequest()
            assertTrue(approved.confirm(true, true, 7L, 100L))
            assertFalse(approved.confirm(true, true, 7L, 100L))
        }
    }
}
