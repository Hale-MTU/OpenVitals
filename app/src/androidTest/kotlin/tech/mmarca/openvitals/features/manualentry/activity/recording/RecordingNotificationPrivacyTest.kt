package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.app.Notification
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openvitals.R

class RecordingNotificationPrivacyTest {
    @Test
    fun onlyAppNameAndStatusReachThePublicVersion() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        for ((status, label) in listOf(
            ActivityRecordingStatus.RECORDING to R.string.activity_entry_recording_active,
            ActivityRecordingStatus.RESTING to R.string.activity_entry_recording_active,
            ActivityRecordingStatus.PAUSED to R.string.activity_entry_recording_paused,
        )) {
            val full = context.recordingNotificationBuilder(status)
                .setContentTitle("Workout")
                .setContentText("Private details")
                .build()

            assertEquals(Notification.VISIBILITY_PRIVATE, full.visibility)
            val public = requireNotNull(full.publicVersion)
            assertEquals(context.getString(R.string.app_name), public.extras.getCharSequence(Notification.EXTRA_TITLE))
            assertEquals(context.getString(label), public.extras.getCharSequence(Notification.EXTRA_TEXT))
            assertFalse(public.extras.getBoolean(Notification.EXTRA_SHOW_WHEN))
            assertTrue(public.actions.isNullOrEmpty())
        }
    }
}
