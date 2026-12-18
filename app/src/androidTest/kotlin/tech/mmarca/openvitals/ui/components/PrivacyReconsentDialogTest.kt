package tech.mmarca.openvitals.ui.components

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.espresso.Espresso.pressBack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.testing.string
import tech.mmarca.openvitals.ui.theme.OpenVitalsTheme

class PrivacyReconsentDialogTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun closingThePolicyReturnsWithoutAccepting() {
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
        accept.assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.action_close)).assertIsDisplayed().performClick()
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

    @Test
    fun longPoliciesScrollInsideTheDialog() {
        val paragraphs = List(100) { "Paragraph $it" }
        composeRule.setContent {
            OpenVitalsTheme { PrivacyPolicyContent(paragraphs, onClose = {}) }
        }
        val content = composeRule.onNode(hasScrollToIndexAction()).assertIsDisplayed()
        val scroll = content.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        val before = scroll.value()
        content.performTouchInput { swipeUp() }
        composeRule.runOnIdle { assertTrue(scroll.value() > before) }
        composeRule.onNodeWithText(string(R.string.action_close)).assertIsDisplayed()
    }
}
