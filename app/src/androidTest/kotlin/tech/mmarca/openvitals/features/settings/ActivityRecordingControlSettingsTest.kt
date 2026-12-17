package tech.mmarca.openvitals.features.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingPreferences
import tech.mmarca.openvitals.testing.string
import tech.mmarca.openvitals.ui.theme.OpenVitalsTheme

class ActivityRecordingControlSettingsTest {
    @get:Rule val composeRule = createComposeRule()

    @Test fun countdownInputLabelsInvalidValuesAndOnlySavesOnConfirmation() {
        composeRule.setContent {
            var preferences by remember { mutableStateOf(ActivityRecordingPreferences()) }
            OpenVitalsTheme { Column { ActivityRecordingControlSettings(preferences) { preferences = it } } }
        }
        fun editCountdown(button: String) {
            composeRule.onNodeWithText(button).performClick()
            composeRule.onNodeWithText(string(R.string.recording_start_custom_countdown)).performClick()
        }
        val input = composeRule.onNode(hasSetTextAction())
        val save = composeRule.onNodeWithText(string(R.string.action_save))
        editCountdown(string(R.string.recording_start_manual))
        composeRule.onNodeWithText(string(R.string.recording_start_countdown_seconds)).assertIsDisplayed()
        input.performTextReplacement("121")
        input.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
        composeRule.onNodeWithText(string(R.string.recording_start_countdown_range, 1, 120)).assertIsDisplayed()
        save.assertIsNotEnabled()
        input.performTextReplacement("47")
        composeRule.onNodeWithText(string(R.string.action_cancel)).performClick()

        editCountdown(string(R.string.recording_start_manual))
        input.performTextReplacement("47")
        save.performClick()
        composeRule.onNodeWithText(string(R.string.recording_start_after_delay, 47)).assertIsDisplayed()
    }
}
