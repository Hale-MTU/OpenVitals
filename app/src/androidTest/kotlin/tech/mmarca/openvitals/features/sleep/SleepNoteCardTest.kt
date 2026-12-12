package tech.mmarca.openvitals.features.sleep

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.testing.string
import tech.mmarca.openvitals.ui.theme.OpenVitalsTheme

/** The note on a night: written in a dialog, shown on the card, and removed with Delete. */
class SleepNoteCardTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val saved = mutableListOf<String>()

    private fun setCard(note: String?, saveFailed: Boolean = false) {
        composeRule.setContent {
            OpenVitalsTheme {
                SleepNoteCard(note = note, saveFailed = saveFailed, onSave = { saved += it })
            }
        }
    }

    @Test
    fun aNightWithoutANoteAsksForOneAndSavesWhatIsTyped() {
        setCard(note = null)

        composeRule.onNodeWithText(string(R.string.sleep_note_empty)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.sleep_note_add)).performClick()
        composeRule.onNodeWithTag(SleepNoteFieldTag).performTextInput("late coffee")
        composeRule.onNodeWithText(string(R.string.action_save)).performClick()

        assertEquals(listOf("late coffee"), saved)
        composeRule.onNodeWithTag(SleepNoteFieldTag).assertDoesNotExist()
    }

    @Test
    fun aNoteShowsOnTheCardAndOpensForEditingWithItsText() {
        setCard(note = "warm room")

        composeRule.onNodeWithText("warm room").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.sleep_note_edit)).performClick()
        composeRule.onNodeWithTag(SleepNoteFieldTag).performTextClearance()
        composeRule.onNodeWithTag(SleepNoteFieldTag).performTextInput("warm room, woke at three")
        composeRule.onNodeWithText(string(R.string.action_save)).performClick()

        assertEquals(listOf("warm room, woke at three"), saved)
    }

    @Test
    fun deleteRemovesTheNoteAndCancelKeepsIt() {
        setCard(note = "warm room")

        composeRule.onNodeWithText(string(R.string.sleep_note_edit)).performClick()
        composeRule.onNodeWithText(string(R.string.action_cancel)).performClick()
        composeRule.onNodeWithText(string(R.string.sleep_note_edit)).performClick()
        composeRule.onNodeWithText(string(R.string.action_delete)).performClick()

        assertEquals(listOf(""), saved)
    }

    @Test
    fun aNoteThatWasNotSavedSaysSo() {
        setCard(note = null, saveFailed = true)

        composeRule.onNodeWithText(string(R.string.sleep_note_save_failed)).assertIsDisplayed()
    }
}
