package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.app.PendingIntent
import android.app.Notification
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.domain.preferences.UnitSystem
import tech.mmarca.openvitals.R
import org.junit.Test

class ActivityRecordingNotificationTest {
    @Test fun resumePendingIntentsFromDifferentPausesDoNotAlias() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val oldIntent = ActivityRecordingService.recordingNotificationActionIntent(context, ActivityRecordingService.ActionResume, 1L, 100L)
        val newIntent = ActivityRecordingService.recordingNotificationActionIntent(context, ActivityRecordingService.ActionResume, 1L, 101L)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val oldAction = PendingIntent.getService(context, 12, oldIntent, flags)
        val newAction = PendingIntent.getService(context, 12, newIntent, flags)
        try {
            assertNotEquals(oldAction, newAction)
            assertEquals(100L, oldIntent.getLongExtra(ActivityRecordingService.ExtraPauseGeneration, -1L))
            assertEquals(101L, newIntent.getLongExtra(ActivityRecordingService.ExtraPauseGeneration, -1L))
        } finally {
            oldAction.cancel()
            newAction.cancel()
        }
    }
    @Test fun lockScreenNotificationContainsOnlyRedactedStatus() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val state = ActivityRecordingState(status = ActivityRecordingStatus.PAUSED, currentHeartRateBpm = 147)
        val notification = context.recordingNotification(
            state,
            UnitFormatter(unitSystemProvider = { UnitSystem.METRIC }),
            showRedactedStatus = true,
            appLocked = true,
        ) { _, _ -> error("Lock-screen notification cannot advertise a recording action") }
        assertEquals(Notification.VISIBILITY_PUBLIC, notification.visibility)
        assertEquals(context.getString(R.string.activity_entry_recording_paused), notification.extras.getString(Notification.EXTRA_TEXT))
        assertTrue(notification.actions.isNullOrEmpty())
    }
}
