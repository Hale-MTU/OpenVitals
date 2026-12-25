package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.location.Location
import androidx.health.connect.client.records.ExerciseSessionRecord
import java.time.Instant
import tech.mmarca.healthcalculations.geo.haversineMeters
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingPreferences

enum class ActivityRecordingPauseReason { MANUAL, MOTION }

internal fun supportsRecordingMotionPause(exerciseType: Int?): Boolean = when (exerciseType) {
    ExerciseSessionRecord.EXERCISE_TYPE_WALKING,
    ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
    ExerciseSessionRecord.EXERCISE_TYPE_BIKING -> true
    else -> false
}

internal val ActivityRecordingState.isMotionPaused: Boolean
    get() = motionPauseEnabled && status == ActivityRecordingStatus.PAUSED && pauseReason == ActivityRecordingPauseReason.MOTION

/** An interval goal or a timed plan never pauses by itself: its easy parts run on while the runner stands. */
internal val ActivityRecordingState.canObserveRecordingMotion: Boolean
    get() = motionPauseEnabled && recordingKind == ActivityRecordingKind.GPS_ROUTE &&
        supportsRecordingMotionPause(exerciseType) &&
        activeGoal.let { it !is RecordingGoal.Interval && it !is TimedPlan } &&
        (status == ActivityRecordingStatus.RECORDING || isMotionPaused)

internal sealed interface RecordingMotionTransition {
    data object Pause : RecordingMotionTransition

    /** [sinceElapsedMillis] is the first fix that showed the movement: the recording resumes there. */
    data class Resume(val sinceElapsedMillis: Long) : RecordingMotionTransition
}

/** Evidence counts only from fixes taken after the current pause began, or after the last resume. */
internal fun ActivityRecordingState.motionFixAfter(): Instant? =
    if (isMotionPaused) pausedStartedAt else pauseIntervals.lastOrNull()?.endTime

internal data class RecordingMotionFix(
    val elapsedMillis: Long,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Double,
    val speedMetersPerSecond: Double,
    val speedAccuracyMetersPerSecond: Double,
) {
    val isStanding: Boolean get() = speedMetersPerSecond + speedAccuracyMetersPerSecond <= MotionStopSpeed
}

/**
 * Whether an automatic pause has lasted [finishMinutes] and [fix] still shows the user standing where
 * it began. Weak GPS gives no fix, so it never finishes a workout. Someone who went on while GPS was
 * weak is further away than [MaxLongStopDriftMeters] when it is back: their pause goes on too.
 */
internal fun ActivityRecordingState.isLongStop(fix: RecordingMotionFix?, finishMinutes: Int?, now: Instant): Boolean {
    val pausedAt = pausedStartedAt?.takeIf { isMotionPaused } ?: return false
    val stop = points.lastOrNull() ?: return false
    if (fix == null || finishMinutes == null || now.isBefore(pausedAt.plusSeconds(finishMinutes * 60L))) return false
    return fix.isStanding &&
        haversineMeters(stop.latitude, stop.longitude, fix.latitude, fix.longitude) <= MaxLongStopDriftMeters + fix.accuracyMeters
}

/** Where a long stop ends the workout: when the pause began, or at a lap marked during it. */
internal fun ActivityRecordingState.longStopEnd(): Instant? =
    listOfNotNull(pausedStartedAt, manualLaps.maxOfOrNull { it.endTime }).maxOrNull()

internal fun Location.recordingMotionFix(
    quality: ActivityGpsFixQuality,
    now: Instant,
    nowElapsedMillis: Long,
    notBefore: Instant? = null,
    motionPaused: Boolean = false,
): RecordingMotionFix? {
    val elapsedMillis = elapsedRealtimeNanos / 1_000_000L
    val accuracyMeters = quality.accuracyMeters ?: return null
    val locationTime = quality.locationTime ?: return null
    // Starting a pause needs a tight fix. To resume, accept the chosen precision up to 30 m.
    val limit = if (motionPaused) ActivityRecordingPreferences.DefaultRequiredGpsAccuracyMeters.toDouble() else MotionMaxAccuracyMeters
    if (!quality.isPrecise || notBefore?.let { !locationTime.isAfter(it) } == true ||
        accuracyMeters !in 0.01..limit ||
        time <= 0L || locationTime.isAfter(now.plusSeconds(MaxLocationFutureSkewSeconds)) ||
        // A phone clock further off GPS time would misplace the pause, so it counts moving time instead.
        locationTime.isBefore(now.minusMillis(MotionMaxFixGapMillis)) ||
        elapsedMillis <= 0L || nowElapsedMillis - elapsedMillis !in 0L..MotionMaxFixGapMillis ||
        latitude !in -90.0..90.0 || longitude !in -180.0..180.0 || !hasSpeed() || !hasSpeedAccuracy()
    ) return null
    val speed = speed.toDouble()
    val speedAccuracy = speedAccuracyMetersPerSecond.toDouble()
    if (speed !in 0.0..MaxPlausibleSpeedMetersPerSecond || speedAccuracy !in 0.0..MaxPlausibleSpeedMetersPerSecond) return null
    return RecordingMotionFix(elapsedMillis, latitude, longitude, accuracyMeters, speed, speedAccuracy)
}

/** In-memory evidence only; a restart, interruption or transition requires a new continuous run of fixes. */
internal class ActivityRecordingMotionPause {
    private var previousFix: RecordingMotionFix? = null
    private var evidenceSinceMillis: Long? = null

    fun reset() {
        previousFix = null
        evidenceSinceMillis = null
    }

    fun observe(fix: RecordingMotionFix?, motionPaused: Boolean, stopDwellMillis: Long): RecordingMotionTransition? {
        if (fix == null) {
            reset()
            return null
        }
        val previous = previousFix
        if (previous != null) {
            val elapsed = fix.elapsedMillis - previous.elapsedMillis
            if (elapsed <= 0L) {
                reset()
                return null
            }
            val distance = haversineMeters(previous.latitude, previous.longitude, fix.latitude, fix.longitude)
            if (distance > previous.accuracyMeters + fix.accuracyMeters + MaxPlausibleSpeedMetersPerSecond * elapsed / 1_000) {
                reset()
                return null
            }
            if (elapsed > MotionMaxFixGapMillis) reset()
        }
        previousFix = fix

        // GPS speed, including its reported error, is evidence; small changes in position are not.
        val hasEvidence = if (motionPaused) {
            fix.speedMetersPerSecond - fix.speedAccuracyMetersPerSecond >= MotionResumeSpeed
        } else {
            fix.isStanding
        }
        if (!hasEvidence) {
            evidenceSinceMillis = null
            return null
        }
        val since = evidenceSinceMillis ?: fix.elapsedMillis.also { evidenceSinceMillis = it }
        val dwell = if (motionPaused) MotionResumeDwellMillis else stopDwellMillis
        if (fix.elapsedMillis - since < dwell) return null
        reset()
        return if (motionPaused) RecordingMotionTransition.Resume(since) else RecordingMotionTransition.Pause
    }
}

// App heuristics for a fresh GPS speed. The two speed lines meet at 0.5 m/s, and each
// side must clear it by the reported speed error, so a slow uphill walk still resumes.
private const val MotionMaxFixGapMillis = 3_000L
private const val MotionMaxAccuracyMeters = 15.0
private const val MotionStopSpeed = 0.5
private const val MotionResumeSpeed = 0.5
private const val MotionResumeDwellMillis = 3_000L

/** From the door where the run ended to a room behind it, with GPS wandering indoors. */
private const val MaxLongStopDriftMeters = 100.0
