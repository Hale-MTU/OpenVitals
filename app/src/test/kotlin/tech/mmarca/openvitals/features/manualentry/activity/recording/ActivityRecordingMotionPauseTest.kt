package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.location.Location
import androidx.health.connect.client.records.ExerciseSessionRecord
import io.mockk.every
import io.mockk.mockk
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint

class ActivityRecordingMotionPauseTest {
    private val policy = ActivityRecordingMotionPause()

    @Test fun `stationary evidence pauses after the timeout despite small position jitter`() {
        for (second in 1L..10L) {
            assertNull(observe(second, 0.1, motionPaused = false))
        }
        assertEquals(RecordingMotionTransition.Pause, observe(11, 0.1, motionPaused = false))
    }

    @Test fun `jitter and uncertain speed do not resume but sustained clear movement does`() {
        // 0.6 m/s with 0.2 m/s of error may still be standing.
        for (second in 1L..9L) {
            assertNull(observe(second, 0.6, motionPaused = true))
        }
        for (second in 10L..12L) {
            assertNull(observe(second, 1.4, motionPaused = true))
        }
        // The resume starts at the first fix that showed the movement.
        assertEquals(RecordingMotionTransition.Resume(10_000), observe(13, 1.4, motionPaused = true))
    }

    @Test fun `a slow uphill walk resumes`() {
        // 0.75 m/s is 2.7 km/h: less its 0.2 m/s of error, still clear of the 0.5 m/s line.
        for (second in 1L..3L) {
            assertNull(observe(second, 0.75, motionPaused = true))
        }
        assertEquals(RecordingMotionTransition.Resume(1_000), observe(4, 0.75, motionPaused = true))
    }

    @Test fun `a slow walk does not pause`() {
        // 0.4 m/s plus its error is above the line, so it is not a stop.
        for (second in 1L..30L) {
            assertNull(observe(second, 0.4, motionPaused = false))
        }
    }

    @Test fun `weak fixes reported loss and gaps all discard prior movement evidence`() {
        assertNull(observe(1, 1.5, motionPaused = true))
        assertNull(observe(2, 1.5, motionPaused = true))
        assertNull(policy.observe(null, motionPaused = true, stopDwellMillis = 10_000))
        assertNull(observe(3, 1.5, motionPaused = true))
        assertNull(observe(4, 1.5, motionPaused = true))
        policy.reset()
        assertNull(observe(6, 1.5, motionPaused = true))
        assertNull(observe(10, 1.5, motionPaused = true))
        assertNull(observe(11, 1.5, motionPaused = true))
        assertNull(observe(12, 1.5, motionPaused = true))
        assertEquals(RecordingMotionTransition.Resume(10_000), observe(13, 1.5, motionPaused = true))
    }

    @Test fun `duplicate fixes and impossible jumps do not complete a motion window`() {
        assertNull(observe(1, 1.5, motionPaused = true))
        assertNull(observe(2, 1.5, motionPaused = true))
        assertNull(observe(2, 1.5, motionPaused = true))
        assertNull(observe(3, 1.5, motionPaused = true))
        assertNull(observe(4, 1.5, motionPaused = true, longitude = 1.0))
        assertNull(observe(5, 1.5, motionPaused = true))
        assertNull(observe(6, 1.5, motionPaused = true))
        assertNull(observe(7, 1.5, motionPaused = true))
        assertEquals(RecordingMotionTransition.Resume(5_000), observe(8, 1.5, motionPaused = true))
    }

    @Test fun `only fresh precise fixes with trustworthy speed are motion evidence`() {
        val now = Instant.parse("2026-01-01T10:00:00Z")
        val quality = ActivityGpsFixQuality(true, 5.0, now.minusMillis(100))
        val fix = mockk<Location>()
        every { fix.elapsedRealtimeNanos } returns 9_900_000_000L
        every { fix.time } returns now.minusMillis(100).toEpochMilli()
        every { fix.latitude } returns 0.0
        every { fix.longitude } returns 0.0
        every { fix.hasSpeed() } returns true
        every { fix.hasSpeedAccuracy() } returns true
        every { fix.speed } returns 2f
        every { fix.speedAccuracyMetersPerSecond } returns 0.15f

        assertNotNull(fix.recordingMotionFix(quality, now, 10_000L))
        assertNull(fix.recordingMotionFix(quality, now, 14_000L))
        assertNull(fix.recordingMotionFix(quality, now, 9_000L))
        assertNotNull(fix.recordingMotionFix(quality.copy(locationTime = now.plusSeconds(1)), now, 10_000L))
        assertNotNull(fix.recordingMotionFix(quality.copy(locationTime = now.plusSeconds(5)), now, 10_000L))
        assertNull(fix.recordingMotionFix(quality.copy(locationTime = now.plusMillis(5_001)), now, 10_000L))
        assertNull(fix.recordingMotionFix(quality.copy(locationTime = now.minusSeconds(4)), now, 10_000L))
        assertNull(fix.recordingMotionFix(quality.copy(isPrecise = false), now, 10_000L))
        val wider = quality.copy(accuracyMeters = 25.0)
        assertNull(fix.recordingMotionFix(wider, now, 10_000L))
        assertNotNull(fix.recordingMotionFix(wider, now, 10_000L, motionPaused = true))
        assertNull(fix.recordingMotionFix(wider.copy(isPrecise = false), now, 10_000L, motionPaused = true))
        assertNull(fix.recordingMotionFix(wider.copy(accuracyMeters = 45.0), now, 10_000L, motionPaused = true))
        every { fix.speedAccuracyMetersPerSecond } returns Float.NaN
        assertNull(fix.recordingMotionFix(quality, now, 10_000L))
        // A wide speed error is judged against the speed: 6 m/s, give or take 1, is still moving.
        every { fix.speed } returns 6f
        every { fix.speedAccuracyMetersPerSecond } returns 1f
        assertNotNull(fix.recordingMotionFix(quality, now, 10_000L, motionPaused = true))
        every { fix.hasSpeedAccuracy() } returns false
        assertNull(fix.recordingMotionFix(quality, now, 10_000L))
    }

    @Test fun `only opted-in outdoor walking running and cycling may observe movement`() {
        val state = ActivityRecordingState(status = ActivityRecordingStatus.RECORDING, motionPauseEnabled = true)
        listOf(
            ExerciseSessionRecord.EXERCISE_TYPE_WALKING,
            ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
            ExerciseSessionRecord.EXERCISE_TYPE_BIKING,
        ).forEach { assertTrue(state.copy(exerciseType = it).canObserveRecordingMotion) }
        assertFalse(state.copy(exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_HIKING).canObserveRecordingMotion)
        val run = state.copy(exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING)
        assertFalse(run.copy(recordingKind = ActivityRecordingKind.TIMED).canObserveRecordingMotion)
        assertFalse(run.copy(motionPauseEnabled = false).canObserveRecordingMotion)
        // An interval's easy part runs on while the runner stands, so nothing may pause its clock.
        assertFalse(run.copy(goal = "interval:60:30:2").canObserveRecordingMotion)
        assertTrue(run.copy(goal = "distance:5000").canObserveRecordingMotion)
        assertFalse(run.pausedFor(ActivityRecordingPauseReason.MANUAL, Instant.EPOCH).canObserveRecordingMotion)
        assertTrue(run.pausedFor(ActivityRecordingPauseReason.MOTION, Instant.EPOCH).canObserveRecordingMotion)
    }

    @Test fun `only a reliable fix that shows the user still at the stop makes it a long one`() {
        val pausedAt = Instant.parse("2026-05-26T08:30:00Z")
        val later = pausedAt.plusSeconds(600)
        val paused = ActivityRecordingState(
            status = ActivityRecordingStatus.PAUSED,
            motionPauseEnabled = true,
            pauseReason = ActivityRecordingPauseReason.MOTION,
            pausedStartedAt = pausedAt,
            points = listOf(ExerciseRoutePoint(pausedAt.minusSeconds(5), 0.0, 0.0, null, 5.0, null)),
        )
        // 89 m away, as a room behind the front door can look to GPS.
        val standing = RecordingMotionFix(1_000, 0.0008, 0.0, 20.0, speedMetersPerSecond = 0.1, speedAccuracyMetersPerSecond = 0.3)

        assertTrue(paused.isLongStop(standing, 10, later))
        assertFalse(paused.isLongStop(standing, 10, later.minusSeconds(1)))
        assertFalse(paused.isLongStop(standing, null, later))
        // Weak GPS gives no fix.
        assertFalse(paused.isLongStop(null, 10, later))
        assertFalse(paused.isLongStop(standing.copy(speedMetersPerSecond = 0.4), 10, later))
        // Went on while GPS was weak, and waits at a light 220 m further.
        assertFalse(paused.isLongStop(standing.copy(latitude = 0.002), 10, later))
        assertFalse(paused.pausedFor(ActivityRecordingPauseReason.MANUAL, later).isLongStop(standing, 10, later))
        assertFalse(paused.resumedAt(later).isLongStop(standing, 10, later))
    }

    private fun observe(second: Long, speed: Double, motionPaused: Boolean, longitude: Double = 0.0) =
        policy.observe(
            fix = RecordingMotionFix(
                elapsedMillis = second * 1_000,
                latitude = if (second % 2 == 0L) 0.00002 else 0.00001,
                longitude = longitude,
                accuracyMeters = 5.0,
                speedMetersPerSecond = speed,
                speedAccuracyMetersPerSecond = 0.2,
            ),
            motionPaused = motionPaused,
            stopDwellMillis = 10_000,
        )
}
