package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.performance.DefaultDispatcherProvider
import tech.mmarca.openvitals.data.repository.IntervalPresetStore
import tech.mmarca.openvitals.testing.string
import tech.mmarca.openvitals.ui.theme.OpenVitalsTheme

class TabataSetupTest {
    @get:Rule val rule = createComposeRule()

    @Test fun editWorkDurationToTheSecondWithoutSavingAPreset() {
        val timer = mutableStateOf(ClassicTabata)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val model = IntervalPresetViewModel(IntervalPresetStore(context), DefaultDispatcherProvider)
        rule.setContent {
            OpenVitalsTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    TabataSetup(timer.value, { timer.value = it }, model)
                }
            }
        }
        rule.waitUntil(timeoutMillis = 5_000) { model.presets.value != null }
        rule.onNodeWithText(string(R.string.action_edit)).assertIsEnabled().performClick()
        rule.onNodeWithText("20").performTextReplacement("0")
        rule.onNodeWithText(string(R.string.interval_use_once)).assertIsNotEnabled()
        rule.onNodeWithText(string(R.string.recording_goal_hard)).performTextReplacement("23")
        rule.onNodeWithText(string(R.string.interval_use_once)).performClick()
        rule.runOnIdle { assertEquals(ClassicTabata.copy(workSeconds = 23), timer.value) }
        rule.onNodeWithText(string(R.string.interval_custom)).performScrollTo().assertIsDisplayed()
    }
}
