package tech.mmarca.openvitals.features.manualentry.activity.recording

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.features.manualentry.activity.ActivityEntryError
import tech.mmarca.openvitals.features.manualentry.activity.ActivityEntryUiState
import tech.mmarca.openvitals.features.manualentry.activity.DefaultActivityEntryTypes
import tech.mmarca.openvitals.testing.string
import tech.mmarca.openvitals.testing.testUnitFormatter
import tech.mmarca.openvitals.ui.components.NotificationPermissionRequest
import tech.mmarca.openvitals.ui.theme.OpenVitalsTheme

class RecordingNotificationPermissionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun startWithoutGpsWaitsForNotificationsAndKeepsTheSwitchAfterDenial() {
        val setup = mutableStateOf(ActivityEntryUiState(
            selectedActivityType = DefaultActivityEntryTypes.first { it.labelRes == R.string.exercise_type_biking },
            canWrite = true,
            isCheckingPermission = false,
        ))
        var requests = 0
        var grant: (() -> Unit)? = null
        val starts = mutableListOf<Boolean>()
        compose.setContent {
            OpenVitalsTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ActivityRecordingSetupScreen(
                        state = setup.value,
                        recordingState = ActivityRecordingState(),
                        unitFormatter = testUnitFormatter(),
                        onSelectActivityType = {},
                        onStartRecording = { fix, _, withoutGps -> assertNull(fix); starts += withoutGps },
                        onStartHeartRateRecoveryTest = { error("Unexpected recovery test") },
                        onRequestLocationPermission = { error("GPS is off") },
                        onRequestActivityRecognitionPermission = { error("A ride does not count steps") },
                        notifications = NotificationPermissionRequest { requests++; grant = it },
                        onChooseSource = {},
                        onRequestWritePermission = {},
                    )
                }
            }
        }
        val toggle = compose.onNode(isToggleable())
        toggle.performScrollTo().performClick()
        val start = compose.onNodeWithText(string(R.string.action_start))
        compose.runOnIdle { assertEquals(0, requests) }
        start.performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(1, requests)
            assertEquals(emptyList<Boolean>(), starts)
            grant = null
            setup.value = setup.value.copy(entryError = ActivityEntryError.NOTIFICATION_PERMISSION_NEEDED)
        }
        compose.onNodeWithText(string(R.string.reminders_notification_settings))
            .performScrollTo().assertIsDisplayed().assertHasClickAction()
        toggle.assertIsOn()
        start.performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(2, requests)
            checkNotNull(grant).invoke()
            assertEquals(listOf(true), starts)
        }
    }
}
