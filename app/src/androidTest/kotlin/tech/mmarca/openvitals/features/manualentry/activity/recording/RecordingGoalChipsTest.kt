package tech.mmarca.openvitals.features.manualentry.activity.recording

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.testing.string
import tech.mmarca.openvitals.ui.theme.OpenVitalsTheme

/** The goal a recording starts with is the one the chips and steppers show. */
class RecordingGoalChipsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val choices = mutableStateOf(RecordingGoalChoices())
    private val gps = mutableStateOf(true)
    private var goal: String? = null

    private fun setChips() = composeRule.setContent {
        OpenVitalsTheme {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                RecordingGoalChips(gps.value, choices.value, { goal = it }, typeKey = "running")
            }
        }
    }

    private fun pick(kind: Int) {
        composeRule.onNodeWithText(string(kind)).performScrollTo().performClick()
        composeRule.waitForIdle()
    }

    private fun more(kind: Int) = composeRule.onNodeWithContentDescription(string(R.string.cd_increase_setting, string(kind)))
    private fun less(kind: Int) = composeRule.onNodeWithContentDescription(string(R.string.cd_decrease_setting, string(kind)))

    @Test
    fun aTapIsOneStepAndTheKindTappedAgainClearsTheGoal() {
        setChips()
        assertEquals(null, goal)

        pick(R.string.metric_distance)
        assertEquals("distance:5000", goal)
        repeat(2) { more(R.string.metric_distance).performScrollTo().performClick() }
        composeRule.waitForIdle()
        assertEquals("distance:7000", goal)

        pick(R.string.metric_distance)
        assertEquals(null, goal)
    }

    @Test
    fun lettingGoOfAHoldAddsNoStepAndTheNextTapCounts() {
        setChips()
        pick(R.string.metric_distance)
        val button = more(R.string.metric_distance).performScrollTo()

        composeRule.mainClock.autoAdvance = false
        button.performTouchInput { down(center) }
        // Past the hold's first step and well short of its second.
        composeRule.mainClock.advanceTimeBy(580)
        assertEquals("distance:6000", goal)
        button.performTouchInput { up() }
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        assertEquals("distance:6000", goal)

        button.performClick()
        composeRule.waitForIdle()
        assertEquals("distance:7000", goal)
    }

    @Test
    fun aLongHoldReachesTheLimitAndStopsThere() {
        setChips()
        pick(R.string.metric_distance)
        val button = more(R.string.metric_distance).performScrollTo()

        composeRule.mainClock.autoAdvance = false
        button.performTouchInput { down(center) }
        composeRule.mainClock.advanceTimeBy(8_000)
        assertEquals("distance:100000", goal)
        button.assertIsNotEnabled()
        button.performTouchInput { up() }
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()

        less(R.string.metric_distance).performClick()
        composeRule.waitForIdle()
        assertEquals("distance:99000", goal)
    }

    @Test
    fun aZoneFollowsTheProfilesBoundsAndItsEndsCannotBeStepped() {
        choices.value = RecordingGoalChoices(listOf(RecordingGoal.Zone(2, 114, 127), RecordingGoal.Zone(3, 128, 140)))
        setChips()
        pick(R.string.recording_goal_kind_zone)
        less(R.string.recording_goal_kind_zone).assertIsNotEnabled()
        more(R.string.recording_goal_kind_zone).assertIsEnabled().performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("zone:3:128:140", goal)
        more(R.string.recording_goal_kind_zone).assertIsNotEnabled()

        choices.value = RecordingGoalChoices(listOf(RecordingGoal.Zone(2, 120, 134), RecordingGoal.Zone(3, 135, 150)))
        composeRule.waitForIdle()
        assertEquals("zone:3:135:150", goal)
    }

    @Test
    fun aDistanceIsNoGoalWithoutGpsAndComesBackWithIt() {
        setChips()
        pick(R.string.metric_distance)
        gps.value = false
        composeRule.waitForIdle()
        assertEquals(null, goal)

        gps.value = true
        composeRule.waitForIdle()
        assertEquals("distance:5000", goal)
    }
}
