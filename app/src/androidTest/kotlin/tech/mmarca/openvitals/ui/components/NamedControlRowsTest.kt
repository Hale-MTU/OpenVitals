package tech.mmarca.openvitals.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import tech.mmarca.openvitals.ui.theme.OpenVitalsTheme

/** TalkBack reads one node per row, so the name, the role and the state have to be on that node. */
@RunWith(AndroidJUnit4::class)
class NamedControlRowsTest {

    @get:Rule val composeRule = createComposeRule()

    @Test fun aSwitchRowIsOneNamedSwitch() {
        var checked by mutableStateOf(false)
        composeRule.setContent {
            OpenVitalsTheme {
                SwitchRow(title = "Reminders", body = "Once a day", checked = checked, onCheckedChange = { checked = it })
            }
        }

        composeRule.onNode(isToggleable()).assert(hasRole(Role.Switch))
        composeRule.onNodeWithText("Reminders")
            .assertIsOff()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
            .assertIsOn()
    }

    @Test fun aCheckRowAndARadioRowCarryTheirName() {
        var checked by mutableStateOf(false)
        var selected by mutableStateOf(false)
        composeRule.setContent {
            OpenVitalsTheme {
                Column {
                    CheckRow(title = "Steps", checked = checked, onCheckedChange = { checked = it })
                    RadioRow(title = "Metric", selected = selected, onSelect = { selected = true })
                }
            }
        }

        composeRule.onNodeWithText("Steps").assert(hasRole(Role.Checkbox)).performClick().assertIsOn()
        composeRule.onNodeWithText("Metric").assert(hasRole(Role.RadioButton)).performClick().assertIsSelected()
    }

    private fun hasRole(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)
}
