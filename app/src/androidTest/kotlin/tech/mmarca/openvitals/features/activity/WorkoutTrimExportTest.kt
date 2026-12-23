package tech.mmarca.openvitals.features.activity

import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.health.connect.client.records.ExerciseSessionRecord
import java.time.Instant
import kotlin.math.roundToInt
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseRouteData
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.healthcalculations.model.ExerciseRouteStatus
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.testing.string
import tech.mmarca.openvitals.testing.testUnitFormatter
import tech.mmarca.openvitals.ui.theme.OpenVitalsTheme

/** Trim exports a part: until an end moves there is no part, and moving one updates what is left. */
class WorkoutTrimExportTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun nothingIsSavedUntilAnEndMoves() {
        open()
        val save = composeRule.onNodeWithText(string(R.string.action_save))
        save.performScrollTo().assertIsNotEnabled()

        val end = string(R.string.activity_trim_end)
        composeRule.onNodeWithContentDescription(string(R.string.activity_trim_earlier, end, 5))
            .performScrollTo()
            .performClick()

        save.performScrollTo().assertIsEnabled()
        // Ten minutes less one step, both on the end's own row and as what is left.
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("9:55").fetchSemanticsNodes().size == 2
        }
    }

    @Test
    fun closeLeavesTrim() {
        var closed = false
        open { closed = true }
        composeRule.onNodeWithText(string(R.string.action_close)).assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertTrue(closed) }
    }

    /** The ends start by the screen's edges, where a drag is Android's Back gesture and would close Trim. */
    @Test
    fun draggingAnEndIsNotTheBackGesture() {
        open()
        val handles = composeRule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
        handles.assertCountEquals(2)
        handles[0].performScrollTo()
        composeRule.waitForIdle()

        handles.fetchSemanticsNodes().forEach { handle ->
            val view = (handle.root as ViewRootForTest).view
            val center = handle.boundsInRoot.center
            val reach = FINGER_REACH_DP * view.resources.displayMetrics.density
            val excluded = view.systemGestureExclusionRects
            assertTrue(
                "No room beside the handle at $center in $excluded",
                excluded.any { rect ->
                    center.y.roundToInt() in rect.top..rect.bottom &&
                        rect.left <= center.x - reach && rect.right >= center.x + reach
                },
            )
        }
    }

    private fun open(onClose: () -> Unit = {}) {
        composeRule.setContent {
            OpenVitalsTheme {
                WorkoutTrimExport(
                    workout = workout(),
                    series = ActivityWorkoutSeries(),
                    routeGapMeters = 200,
                    units = testUnitFormatter(),
                    dates = DateTimeFormatterProvider(),
                    show = true,
                    onClose = onClose,
                )
            }
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(string(R.string.activity_trim_start)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun workout() = ExerciseData(
        id = "activity-1",
        title = "Morning run",
        exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
        startTime = START,
        endTime = START.plusSeconds(600),
        durationMs = 600_000,
        source = "test",
        route = ExerciseRouteData(
            status = ExerciseRouteStatus.DATA,
            points = List(61) { index ->
                ExerciseRoutePoint(START.plusSeconds(index * 10L), 59.43 + index * 0.0003, 24.75, null, null, null)
            },
        ),
    )

    private companion object {
        /** How far to the side of a handle a finger aimed at it may land. */
        const val FINGER_REACH_DP = 12
        val START: Instant = Instant.parse("2026-07-10T08:00:00Z")
    }
}
