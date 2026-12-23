package tech.mmarca.openvitals.features.manualentry.activity.recording

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.health.connect.client.records.ExerciseSegment
import java.time.Duration
import java.time.Instant
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.testing.string
import tech.mmarca.openvitals.testing.testUnitFormatter
import tech.mmarca.openvitals.ui.theme.OpenVitalsTheme

/**
 * The control bar a rider reaches for without reading. Finish before a start ends nothing;
 * Lap and Marker mean nothing before there is a position.
 */
class ActivityRecordingControlsTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun anIdleGpsSessionOffersStartAndCancelOnly() {
        setContent {
            GpsRecordingControls(
                state = ActivityRecordingState(
                    recordingKind = ActivityRecordingKind.GPS_ROUTE,
                    activityTypeId = "running",
                ),
                canStartRecording = true,
                onStartRecording = {},
                onPauseRecording = {},
                onResumeRecording = {},
                onEnterFocusMode = {},
                onFinishRecording = {},
                onAddLap = {},
                onAddMarker = {},
                onChooseSource = {},
            )
        }

        composeRule.onNodeWithText(string(R.string.action_start)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.action_cancel)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.action_pause)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.action_finish)).assertDoesNotExist()
    }

    @Test
    fun aRunningGpsSessionShowsItsTabsPauseLapAndMarker() {
        // A lap with one point is a lap of nothing, and a marker with no position has nowhere to sit.
        setContent {
            ActivityRecordingTabRow(selectedTab = ActivityRecordingTab.STATS, onSelect = {})
            GpsRecordingControls(
                state = ActivityRecordingState(
                    recordingKind = ActivityRecordingKind.GPS_ROUTE,
                    activityTypeId = "running",
                    status = ActivityRecordingStatus.RECORDING,
                    startTime = START,
                ),
                canStartRecording = false,
                onStartRecording = {},
                onPauseRecording = {},
                onResumeRecording = {},
                onEnterFocusMode = {},
                onFinishRecording = {},
                onAddLap = {},
                onAddMarker = {},
                onChooseSource = {},
            )
        }

        composeRule.onNodeWithText(string(R.string.activity_entry_recording_tab_stats)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.activity_entry_recording_tab_map)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.activity_entry_recording_tab_intervals)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.action_pause)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.activity_entry_recording_focus)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.action_finish)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.activity_entry_recording_lap))
            .performScrollTo()
            .assertIsNotEnabled()
        composeRule.onNodeWithText(string(R.string.activity_entry_recording_marker))
            .performScrollTo()
            .assertIsNotEnabled()
    }

    @Test
    fun aMotionPauseOffersResumeOrStayPausedWithDifferentStatusText() {
        setContent {
            var state by remember {
                mutableStateOf(ActivityRecordingState(
                    status = ActivityRecordingStatus.PAUSED,
                    recordingKind = ActivityRecordingKind.GPS_ROUTE,
                    activityTypeId = "running",
                    pausedStartedAt = START,
                    motionPauseEnabled = true,
                    pauseReason = ActivityRecordingPauseReason.MOTION,
                ))
            }
            GpsRecordingControls(
                state = state,
                canStartRecording = false,
                onStartRecording = {},
                onPauseRecording = { state = state.pausedFor(ActivityRecordingPauseReason.MANUAL, START) },
                onResumeRecording = {},
                onEnterFocusMode = {},
                onFinishRecording = {},
                onAddLap = {},
                onAddMarker = {},
                onChooseSource = {},
            )
        }
        composeRule.onNodeWithText(string(R.string.activity_entry_recording_motion_paused)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.action_resume)).assertIsEnabled()
        composeRule.onNodeWithText(string(R.string.activity_entry_recording_stay_paused)).performClick()
        composeRule.onNodeWithText(string(R.string.activity_entry_recording_paused)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.activity_entry_recording_stay_paused)).assertDoesNotExist()
    }

    @Test
    fun aRepetitionSessionCountsRepsAndOffersEndSet() {
        // Focus mode is a clock and a distance; a set of pull-ups has neither.
        setContent {
            RepetitionRecordingStats(
                state = repetitionState(count = 7L),
                totalTime = Duration.ofMinutes(2),
                movingTime = Duration.ofMinutes(2),
                unitFormatter = testUnitFormatter(),
                onAdjustRepetitionCount = {},
            )
            RepetitionRecordingControls(
                state = repetitionState(count = 7L),
                onEndRepetitionSet = {},
                onStartNextRepetitionSet = {},
                onFinishRecording = {},
            )
        }

        composeRule.onNodeWithText(string(R.string.activity_entry_repetitions_title)).assertIsDisplayed()
        composeRule.onNodeWithText(testUnitFormatter().count(7L)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.activity_entry_recording_end_set))
            .performScrollTo()
            .assertIsEnabled()
        composeRule.onNodeWithText(string(R.string.activity_entry_recording_end_session))
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.activity_entry_recording_focus)).assertDoesNotExist()
    }

    @Test
    fun aRepetitionSetCannotEndBeforeARepIsCounted() {
        // An empty set written into the workout is a set the user never did.
        setContent {
            RepetitionRecordingControls(
                state = repetitionState(count = 0L),
                onEndRepetitionSet = {},
                onStartNextRepetitionSet = {},
                onFinishRecording = {},
            )
        }

        composeRule.onNodeWithText(string(R.string.activity_entry_recording_end_set)).assertIsNotEnabled()
    }

    @Test
    fun theLastRestOfAPlanCanBeSkippedAndAnnouncesNothingToGetReadyFor() {
        val now = START.plusSeconds(27)
        setContent {
            ActivityPlanStepBanner(state = planRest(stepsDone = 1), now = now, unitFormatter = testUnitFormatter())
            PlanRunControls(
                state = planRest(stepsDone = 1),
                onCompleteStep = {},
                onSkipStep = {},
                onStartNextStep = {},
                onFinishRecording = {},
            )
        }

        composeRule.onNodeWithText(string(R.string.activity_recording_plan_rest)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.activity_recording_plan_get_ready)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.activity_recording_plan_complete)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.activity_recording_plan_skip_rest)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.activity_entry_recording_start_next_set)).assertDoesNotExist()
    }

    @Test
    fun aRestBetweenStepsStillSaysGetReadyAndStartsTheNextSet() {
        val now = START.plusSeconds(27)
        setContent {
            ActivityPlanStepBanner(state = planRest(stepsDone = 0), now = now, unitFormatter = testUnitFormatter())
            PlanRunControls(
                state = planRest(stepsDone = 0),
                onCompleteStep = {},
                onSkipStep = {},
                onStartNextStep = {},
                onFinishRecording = {},
            )
        }

        composeRule.onNodeWithText(string(R.string.activity_recording_plan_get_ready)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.activity_entry_recording_start_next_set)).performScrollTo().assertIsDisplayed()
    }

    /** Ten seconds of rest from [START] + 20 s, in a plan of one step with [stepsDone] of it done. */
    private fun planRest(stepsDone: Int) = ActivityRecordingState(
        recordingKind = ActivityRecordingKind.REPETITION,
        activityTypeId = "calisthenics",
        status = ActivityRecordingStatus.RESTING,
        startTime = START,
        restStartedAt = START.plusSeconds(20),
        repetitionRestSeconds = 10L,
        planSteps = listOf(
            ActivityPlanRunStep(
                segmentType = ExerciseSegment.EXERCISE_SEGMENT_TYPE_PLANK,
                label = null,
                goalKind = ActivityPlanGoalKind.SECONDS,
                goalValue = 20L,
                restSeconds = 10L,
                blockIndex = 0,
                round = 1,
                rounds = 1,
            ),
        ),
        planStepIndex = stepsDone,
    )

    private fun repetitionState(count: Long) = ActivityRecordingState(
        recordingKind = ActivityRecordingKind.REPETITION,
        activityTypeId = "pull_ups",
        status = ActivityRecordingStatus.RECORDING,
        startTime = START,
        currentSetRepetitionCount = count,
    )

    private fun setContent(content: @Composable () -> Unit) {
        composeRule.setContent {
            OpenVitalsTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) { content() }
            }
        }
    }

    private companion object {
        val START: Instant = Instant.parse("2026-06-23T08:00:00Z")
    }
}
