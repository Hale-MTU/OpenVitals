package tech.mmarca.openvitals.features.manualentry.activity

import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord
import io.mockk.mockk
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseLapData
import tech.mmarca.healthcalculations.model.ExerciseSegmentData
import tech.mmarca.openvitals.domain.model.ActivityExerciseSegmentWrite
import tech.mmarca.openvitals.domain.model.ActivityWriteRequest
import tech.mmarca.openvitals.domain.preferences.UnitSystem

/** A timed plan's steps from the finished recording to the write, and through a later edit. */
class TimedPlanSaveTest {
    private val run = ExerciseSegment.EXERCISE_SEGMENT_TYPE_RUNNING
    private val rest = ExerciseSegment.EXERCISE_SEGMENT_TYPE_REST
    private val units = ActivityEntryUnits(distance = UnitSystem.METRIC, elevation = UnitSystem.METRIC)
    private val start: Instant = LocalDateTime.of(2026, 7, 14, 10, 0).atZone(ZoneId.systemDefault()).toInstant()

    private fun segment(from: Long, to: Long, type: Int) =
        ActivityExerciseSegmentWrite(start.plusSeconds(from), start.plusSeconds(to), type)

    /** Started at 10:00:50 and finished 110 seconds later; the form says 10:00 and 2 minutes. */
    private val draft = ActivityEntryUiState(
        selectedActivityType = DefaultActivityEntryTypes.first { it.exerciseType == ExerciseSessionRecord.EXERCISE_TYPE_RUNNING },
        startDateText = "2026-07-14",
        startTimeText = "10:00",
        durationMinutesText = "2",
        isRecordingDraft = true,
        recordedLaps = listOf(ExerciseLapData(start.plusSeconds(50), start.plusSeconds(90), 150.0)),
        recordedSegments = listOf(segment(50, 75, run), segment(75, 85, rest), segment(85, 160, run)),
    )

    private fun saved(state: ActivityEntryUiState): ActivityWriteRequest = requireNotNull(buildWriteRequest(state, units))

    @Test fun `every step is saved to its end, beside the laps`() {
        val request = saved(draft)
        assertEquals(draft.recordedSegments, request.exerciseSegments)
        assertEquals(start.plusSeconds(160), request.endTime)
        assertEquals(1, request.laps.size)
    }

    @Test fun `a shorter workout cuts its steps`() {
        assertEquals(listOf(segment(50, 60, run)), saved(draft.copy(durationMinutesText = "1")).exerciseSegments)
    }

    @Test fun `a step Health Connect does not take in the activity becomes other workout`() {
        val squats = draft.copy(recordedSegments = listOf(segment(50, 100, ExerciseSegment.EXERCISE_SEGMENT_TYPE_SQUAT)))
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_OTHER_WORKOUT, saved(squats).exerciseSegments.single().segmentType)
        val hiit = DefaultActivityEntryTypes.first {
            it.exerciseType == ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING
        }
        assertEquals(squats.recordedSegments, saved(squats.copy(selectedActivityType = hiit)).exerciseSegments)
    }

    @Test fun `an edit keeps the steps, and fills a workout without any as before`() {
        fun edit(
            segments: List<ActivityExerciseSegmentWrite>,
            exerciseType: Int = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
        ) = ExerciseData(
            id = "w1",
            title = "Sprints",
            exerciseType = exerciseType,
            startTime = start,
            endTime = start.plusSeconds(160),
            durationMs = 160_000L,
            source = "openvitals",
            segments = segments.map { ExerciseSegmentData(it.startTime, it.endTime, it.segmentType, it.repetitions) },
        ).toEditState(units, Clock.systemDefaultZone(), mockk(relaxed = true), canWrite = true, isCheckingPermission = false)

        assertEquals(draft.recordedSegments, saved(edit(draft.recordedSegments)).exerciseSegments)
        // The form says 3 minutes; 2 is the user's own choice.
        val shorter = edit(draft.recordedSegments).copy(durationMinutesText = "2")
        assertEquals(start.plusSeconds(120), saved(shorter).endTime)
        assertEquals(start.plusSeconds(120), saved(shorter.copy(isRecordingDraft = true)).endTime)
        // Sets are the form's own.
        assertTrue(edit(draft.recordedSegments, ExerciseSessionRecord.EXERCISE_TYPE_CALISTHENICS).recordedSegments.isEmpty())
        val plain = listOf(segment(0, 60, run), segment(60, 70, ExerciseSegment.EXERCISE_SEGMENT_TYPE_PAUSE), segment(70, 160, run))
        assertTrue(saved(edit(plain)).exerciseSegments.isEmpty())
        // A plan of one step, with the recording going on after it, with a pause in it, or of another exercise.
        val oneStep = listOf(segment(0, 60, run))
        assertEquals(oneStep, saved(edit(oneStep)).exerciseSegments)
        val pausedStep = listOf(segment(0, 40, run), segment(40, 70, ExerciseSegment.EXERCISE_SEGMENT_TYPE_PAUSE), segment(70, 90, run))
        assertEquals(pausedStep, saved(edit(pausedStep)).exerciseSegments)
        val plank = listOf(segment(0, 160, ExerciseSegment.EXERCISE_SEGMENT_TYPE_PLANK))
        assertEquals(plank, saved(edit(plank, ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING)).exerciseSegments)
    }
}
