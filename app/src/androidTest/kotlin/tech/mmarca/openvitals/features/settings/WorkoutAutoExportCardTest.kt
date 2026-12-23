package tech.mmarca.openvitals.features.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.features.activity.WorkoutAutoExportResult
import tech.mmarca.openvitals.features.activity.WorkoutAutoExportState
import tech.mmarca.openvitals.testing.string
import tech.mmarca.openvitals.ui.theme.OpenVitalsTheme

class WorkoutAutoExportCardTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun theSwitchAsksForAFolderAndTheRestShowsOnceThereIsOne() {
        val pressed = mutableListOf<String>()
        var state by mutableStateOf(WorkoutAutoExportState())
        var needsGrant by mutableStateOf(true)
        composeRule.setContent {
            OpenVitalsTheme {
                WorkoutAutoExportCard(state, needsGrant, { pressed += "grant" }, { pressed += "folder" }, { pressed += "off" }, {})
            }
        }
        composeRule.onNodeWithText(string(R.string.workout_auto_export_format)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.workout_export_choose_folder)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.workout_auto_export_grant)).assertDoesNotExist()
        composeRule.onNode(isToggleable()).performClick()
        assertEquals(listOf("folder"), pressed)

        state = WorkoutAutoExportState(
            folder = "content://com.android.externalstorage.documents/tree/primary%3ADocuments%2FRuns",
            lastResult = WorkoutAutoExportResult.NO_ROUTE,
        )
        composeRule.onNodeWithText(string(R.string.workout_auto_export_folder, "Runs")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.workout_auto_export_no_route)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.workout_export_choose_folder)).performClick()
        composeRule.onNode(isToggleable()).performClick()
        composeRule.onNodeWithText(string(R.string.action_grant_permission)).performClick()
        assertEquals(listOf("folder", "folder", "off", "grant"), pressed)

        needsGrant = false
        composeRule.onNodeWithText(string(R.string.workout_auto_export_grant)).assertDoesNotExist()
    }
}
