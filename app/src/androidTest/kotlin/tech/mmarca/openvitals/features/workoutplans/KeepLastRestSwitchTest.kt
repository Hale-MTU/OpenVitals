package tech.mmarca.openvitals.features.workoutplans

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.ui.theme.OpenVitalsTheme

class KeepLastRestSwitchTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun theWholeRowTurnsItOn() {
        composeRule.setContent {
            var keep by remember { mutableStateOf(false) }
            OpenVitalsTheme { KeepLastRestSwitch(checked = keep, enabled = true, onCheckedChange = { keep = it }) }
        }

        composeRule.onNode(isToggleable()).assertIsOff().performClick().assertIsOn()
    }

    @Test
    fun aPlanWithNoRestAtItsEndHasNoneToKeep() {
        composeRule.setContent {
            OpenVitalsTheme { KeepLastRestSwitch(checked = false, enabled = false, onCheckedChange = {}) }
        }

        composeRule.onNode(isToggleable()).assertIsNotEnabled()
    }
}
