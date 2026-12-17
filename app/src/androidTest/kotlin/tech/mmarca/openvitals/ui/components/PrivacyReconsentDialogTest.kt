package tech.mmarca.openvitals.ui.components

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.espresso.Espresso.pressBack
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.testing.string
import tech.mmarca.openvitals.ui.theme.OpenVitalsTheme

class PrivacyReconsentDialogTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun bundledPolicyScrollsAndReturningDoesNotAccept() {
        var acceptCount = 0
        var dismissCount = 0
        composeRule.setContent {
            OpenVitalsTheme {
                PrivacyReconsentDialog(
                    onDismissRequest = { dismissCount++ },
                    onAccept = { acceptCount++ },
                )
            }
        }
        val review = composeRule.onNodeWithText(string(R.string.privacy_reconsent_action))
        val accept = composeRule.onNodeWithText(string(R.string.action_accept))

        review.performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("OpenVitals Privacy Policy").fetchSemanticsNodes().isNotEmpty()
        }
        accept.assertDoesNotExist()
        composeRule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Contact"))
        composeRule.onNodeWithText("Contact").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.action_close)).performClick()
        review.assertIsDisplayed()

        review.performClick()
        pressBack()
        review.assertIsDisplayed()
        composeRule.runOnIdle {
            assertEquals(0, acceptCount)
            assertEquals(0, dismissCount)
        }

        accept.performClick()
        composeRule.runOnIdle { assertEquals(1, acceptCount) }
    }
}
