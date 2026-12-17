package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.content.Context
import androidx.health.connect.client.records.ExerciseSessionRecord
import io.mockk.every
import io.mockk.mockk
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.healthcalculations.model.ActivityPauseInterval
import tech.mmarca.healthcalculations.model.ActivityRecordingLap
import tech.mmarca.openvitals.domain.model.BleRecordingSampleBuffer
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingPreferences
import tech.mmarca.openvitals.domain.preferences.RecordingVoiceField
import tech.mmarca.openvitals.domain.preferences.RecordingVoicePreferences
import tech.mmarca.openvitals.domain.preferences.UnitSystem
import tech.mmarca.openvitals.features.manualentry.activity.DefaultActivityEntryTypes

class ActivityRecordingVoiceProgressTest {
    private val start = Instant.parse("2026-01-01T10:00:00Z")
    private val recording = ActivityRecordingState(
        status = ActivityRecordingStatus.RECORDING, startTime = start, autoIdleEnabled = false,
    )
    private val preferences = ActivityRecordingPreferences(
        voiceAnnouncementTimeIntervalMinutes = 1, voiceAnnouncementDistanceIntervalMeters = 500,
    )

    @Test fun `paused time does not count and simultaneous progress triggers do not repeat`() {
        val tracker = ActivityRecordingAnnouncementTracker()
        assertNull(tracker.next(recording, preferences, start))
        val paused = recording.copy(status = ActivityRecordingStatus.PAUSED, pausedStartedAt = start.plusSeconds(50))
        assertNull(tracker.next(paused, preferences, start.plusSeconds(300)))
        val resumed = recording.copy(totalPausedMillis = 250_000)
        assertNull(tracker.next(resumed, preferences, start.plusSeconds(309)))
        val milestone = resumed.copy(distanceMeters = 500.0)
        assertEquals(RecordingVoiceEvent.DISTANCE, tracker.next(milestone, preferences, start.plusSeconds(310)))
        assertNull(tracker.next(milestone, preferences, start.plusSeconds(311)))
    }

    @Test fun `restore and interval changes baseline existing progress instead of replaying it`() {
        val tracker = ActivityRecordingAnnouncementTracker()
        val resumed = recording.copy(distanceMeters = 3_000.0)
        assertNull(tracker.next(resumed, preferences, start.plusSeconds(359)))
        assertEquals(RecordingVoiceEvent.PROGRESS, tracker.next(resumed, preferences, start.plusSeconds(360)))
        assertNull(tracker.next(resumed, preferences.copy(voiceAnnouncementDistanceIntervalMeters = 1_000), start.plusSeconds(361)))
    }

    @Test fun `current heart rate needs a fresh post-resume sample while average excludes paused samples`() {
        val pausedAt = start.plusSeconds(10)
        val resumedAt = start.plusSeconds(20)
        val recording = recording.copy(currentHeartRateBpm = 140, pauseIntervals = listOf(ActivityPauseInterval(pausedAt, resumedAt)))
        val buffer = BleRecordingSampleBuffer().withHeartRateSample(start.plusSeconds(1), 100)
            .withHeartRateSample(start.plusSeconds(18), 200)
        assertNull(recording.voiceHeartRate(resumedAt, buffer))
        val resumedBuffer = buffer.withHeartRateSample(resumedAt.plusSeconds(1), 140)
        assertEquals(140L, recording.voiceHeartRate(resumedAt.plusSeconds(2), resumedBuffer))
        assertNull(recording.voiceHeartRate(resumedAt.plusSeconds(9), resumedBuffer))
        assertEquals(120L, recording.voiceAverageHeartRate(resumedAt.plusSeconds(9), resumedBuffer))
    }

    @Test fun `lap fields read only selected metrics within the completed lap`() {
        val context = mockk<Context>()
        every { context.getString(R.string.recording_voice_lap_heart_rate) } returns "Manual lap average heart rate"
        every { context.getString(R.string.activity_recording_voice_lap, 1, "Manual lap average heart rate: 123 bpm") } returns
            "Lap 1. Manual lap average heart rate: 123 bpm"
        every { context.getString(R.string.detail_lap, 1) } returns "Lap 1"
        val units = UnitFormatter({ UnitSystem.METRIC })
        val state = recording.copy(manualLaps = listOf(ActivityRecordingLap(start, start.plusSeconds(30), null)))
        val samples = BleRecordingSampleBuffer().withHeartRateSample(start.plusSeconds(10), 123)
            .withHeartRateSample(start.plusSeconds(30), 190)
        val selected = preferences.copy(voice = RecordingVoicePreferences(fields = setOf(RecordingVoiceField.LAP_HEART_RATE)))
        assertEquals("Lap 1. Manual lap average heart rate: 123 bpm",
            RecordingVoiceEvent.LAP.spokenText(state, selected, start.plusSeconds(31), context, units) { samples })
        assertEquals("Lap 1",
            RecordingVoiceEvent.LAP.spokenText(state, selected, start.plusSeconds(31), context, units) { BleRecordingSampleBuffer() })
        assertEquals("Lap 1", RecordingVoiceEvent.LAP.spokenText(
            state, preferences.copy(voice = RecordingVoicePreferences(fields = emptySet())), start.plusSeconds(31), context, units,
        ) { error("No sensor sample access without a selected field") })
        assertTrue(RecordingVoiceField.LAP_HEART_RATE !in RecordingVoicePreferences.DefaultFields)
    }

    @Test fun `indoor progress needs recorded counts or recent cadence and rep rate excludes rests and pauses`() {
        val pushUp = DefaultActivityEntryTypes.single { it.id == "push_ups" }
        val reps = recording.copy(
            recordingKind = ActivityRecordingKind.REPETITION, activityTypeId = pushUp.id, exerciseType = pushUp.exerciseType,
            repetitionCount = 15, accumulatedRestMillis = 30_000, totalPausedMillis = 30_000,
        )
        assertEquals(15L, reps.voiceRepetitions())
        assertNull(reps.voiceSteps())
        assertEquals(30.0, requireNotNull(reps.voiceAverageRepetitionRate(start.plusSeconds(90))), 0.0)
        assertEquals(0.5, requireNotNull(reps.copy(repetitionCount = 1).voiceAverageRepetitionRate(start.plusSeconds(180))), 0.0)
        assertNull(reps.voiceAverageRepetitionRate(start.plusSeconds(60)))
        assertNull(reps.copy(repetitionCount = 0).voiceRepetitions())

        val cycling = recording.copy(recordingKind = ActivityRecordingKind.TIMED, currentCyclingCadenceRpm = 73)
        val samples = BleRecordingSampleBuffer().withCyclingCadenceSample(start.plusSeconds(1), 73)
        assertEquals(73L, cycling.voiceIndoorCadence(start.plusSeconds(2), samples))
        assertNull(cycling.voiceIndoorCadence(start.plusSeconds(7), samples))
        assertNull(cycling.copy(pauseIntervals = listOf(ActivityPauseInterval(start.plusSeconds(2), start.plusSeconds(4))))
            .voiceIndoorCadence(start.plusSeconds(4), samples))
        assertNull(cycling.copy(recordingKind = ActivityRecordingKind.GPS_ROUTE).voiceIndoorCadence(start.plusSeconds(2), samples))
    }

    @Test fun `current pace and power omit stale readings instead of repeating or inventing values`() {
        val state = recording.copy(
            exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
            currentSensorSpeedMetersPerSecond = 3.0,
            currentPowerWatts = 200.0,
        )
        val samples = BleRecordingSampleBuffer().withSpeedSample(start, 3.0, isRunning = true).withPowerSample(start, 200.0)
        assertEquals(3.0, requireNotNull(state.voiceRunningSpeed(start.plusSeconds(2), samples)), 0.0)
        assertEquals(200.0, requireNotNull(state.voicePower(start.plusSeconds(2), samples)), 0.0)
        assertNull(state.voiceRunningSpeed(start.plusSeconds(6), samples))
        assertNull(state.voicePower(start.plusSeconds(6), samples))
        assertNull(state.copy(currentPowerWatts = null).voicePower(start.plusSeconds(2), samples))
    }
}
