package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.app.ActivityManager
import android.content.Context
import android.location.Location
import android.location.LocationManager
import androidx.health.connect.client.records.ExerciseSessionRecord
import java.time.Instant
import tech.mmarca.openvitals.R
import tech.mmarca.healthcalculations.geo.haversineMeters

enum class ActivityRecordingPauseReason { MANUAL, MOTION }

internal fun supportsRecordingMotionPause(exerciseType: Int?): Boolean = when (exerciseType) {
    ExerciseSessionRecord.EXERCISE_TYPE_WALKING,
    ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
    ExerciseSessionRecord.EXERCISE_TYPE_BIKING -> true
    else -> false
}

internal val ActivityRecordingState.isMotionPaused: Boolean
    get() = status == ActivityRecordingStatus.PAUSED && pauseReason == ActivityRecordingPauseReason.MOTION

internal val ActivityRecordingState.canObserveRecordingMotion: Boolean
    get() = motionPauseEnabled && recordingKind == ActivityRecordingKind.GPS_ROUTE &&
        supportsRecordingMotionPause(exerciseType) && (status == ActivityRecordingStatus.RECORDING || isMotionPaused)

internal enum class RecordingMotionTransition { PAUSE, RESUME }

internal fun ActivityRecordingState.motionFixAfter(): Instant? =
    if (isMotionPaused) pausedStartedAt else pauseIntervals.lastOrNull()?.endTime

internal fun Context.motionResumeRejection(): Int? = when {
    !ActivityRecordingController.hasPreciseLocationPermission(this) ->
        R.string.activity_recording_error_precise_location_permission
    !ActivityRecordingController.hasNotificationPermission(this) ->
        R.string.activity_recording_error_notification_permission
    !runCatching { getSystemService(LocationManager::class.java)?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true }
        .getOrDefault(false) -> R.string.activity_recording_error_provider
    !recordingForegroundSlotAvailable() -> R.string.activity_recording_error_service
    else -> null
}

@Suppress("DEPRECATION") // Android still exposes the caller's own running services.
internal fun Context.recordingForegroundSlotAvailable(): Boolean = runCatching {
    getSystemService(ActivityManager::class.java)?.getRunningServices(Int.MAX_VALUE)?.none {
        it.foreground && it.service.className != ActivityRecordingService::class.java.name
    } == true
}.getOrDefault(false)

internal fun Context.requestMotionRecordingResume(pauseGeneration: Long): Int? {
    motionResumeRejection()?.let { return it }
    return runCatching {
        // Resume is a tap. The service may reject it without incurring a foreground-start deadline.
        val intent = ActivityRecordingService.intent(this, ActivityRecordingService.ActionResume)
            .putExtra(ActivityRecordingService.ExtraPauseGeneration, pauseGeneration)
        if (startService(intent) == null) R.string.activity_recording_error_service else null
    }.getOrElse { R.string.activity_recording_error_service }
}

internal inline fun ActivityRecordingState.resumeMotionIfCurrent(
    requestedGeneration: Long,
    pauseGeneration: Long,
    prepareForegroundGps: () -> Boolean,
    resume: () -> Unit,
) {
    if ((!motionPauseEnabled && !canFinishAfterInactivity) || status != ActivityRecordingStatus.PAUSED || requestedGeneration != pauseGeneration) return
    if (prepareForegroundGps()) resume()
}

internal data class RecordingMotionFix(
    val elapsedMillis: Long,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Double,
    val speedMetersPerSecond: Double,
    val speedAccuracyMetersPerSecond: Double,
)

internal fun Location.recordingMotionFix(
    quality: ActivityGpsFixQuality,
    now: Instant,
    nowElapsedMillis: Long,
    notBefore: Instant? = null,
): RecordingMotionFix? {
    val elapsedMillis = elapsedRealtimeNanos / 1_000_000L
    val accuracyMeters = quality.accuracyMeters ?: return null
    val locationTime = quality.locationTime ?: return null
    if (!quality.isPrecise || notBefore?.let { !locationTime.isAfter(it) } == true ||
        accuracyMeters !in 0.01..MotionMaxAccuracyMeters ||
        time <= 0L || locationTime.isAfter(now) || locationTime.isBefore(now.minusMillis(MotionMaxFixGapMillis)) ||
        elapsedMillis <= 0L || nowElapsedMillis - elapsedMillis !in 0L..MotionMaxFixGapMillis ||
        latitude !in -90.0..90.0 || longitude !in -180.0..180.0 || !hasSpeed() || !hasSpeedAccuracy()
    ) return null
    val speed = speed.toDouble()
    val speedAccuracy = speedAccuracyMetersPerSecond.toDouble()
    if (speed !in 0.0..MaxPlausibleSpeedMetersPerSecond || speedAccuracy !in 0.0..MotionMaxSpeedAccuracy) return null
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
            fix.speedMetersPerSecond + fix.speedAccuracyMetersPerSecond <= MotionStopSpeed
        }
        if (!hasEvidence) {
            evidenceSinceMillis = null
            return null
        }
        val since = evidenceSinceMillis ?: fix.elapsedMillis.also { evidenceSinceMillis = it }
        val dwell = if (motionPaused) MotionResumeDwellMillis else stopDwellMillis
        if (fix.elapsedMillis - since < dwell) return null
        reset()
        return if (motionPaused) RecordingMotionTransition.RESUME else RecordingMotionTransition.PAUSE
    }
}

private const val MotionMaxFixGapMillis = 3_000L
private const val MotionMaxAccuracyMeters = 15.0
private const val MotionMaxSpeedAccuracy = 0.5
private const val MotionStopSpeed = 0.5
private const val MotionResumeSpeed = 0.8
private const val MotionResumeDwellMillis = 3_000L
