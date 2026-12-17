package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.location.Location
import android.os.Build
import tech.mmarca.openvitals.R
import java.time.Instant
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingStartMode

internal class ActivityRecordingStartGate(val mode: ActivityRecordingStartMode, private val armedAtMillis: Long) {
    val countdownUntilMillis = (mode as? ActivityRecordingStartMode.Countdown)?.let { armedAtMillis + it.seconds * 1_000L }
    private val expiresAtMillis = (countdownUntilMillis ?: armedAtMillis) + ArmedStartTimeoutMillis
    private val movement = ActivityRecordingMotionPause()

    fun expired(nowMillis: Long): Boolean = nowMillis >= expiresAtMillis

    fun accepts(nowMillis: Long, freshFixMillis: Long?, motionFix: RecordingMotionFix?): Boolean {
        if (freshFixMillis == null || freshFixMillis <= armedAtMillis || expired(nowMillis) ||
            nowMillis - freshFixMillis !in 0L..FreshStartFixMillis
        ) {
            movement.reset()
            return false
        }
        return when (mode) {
            ActivityRecordingStartMode.Manual -> false
            ActivityRecordingStartMode.Movement ->
                movement.observe(motionFix, motionPaused = true, stopDwellMillis = 0L) == RecordingMotionTransition.RESUME
            ActivityRecordingStartMode.GpsReady -> true
            is ActivityRecordingStartMode.Countdown -> freshFixMillis >= checkNotNull(countdownUntilMillis)
        }
    }
}

@Suppress("DEPRECATION") // isFromMockProvider supports Android 8–11.
internal fun Location.isMockRecordingFix(): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) isMock else isFromMockProvider

internal fun Location.freshStartFixMillis(quality: ActivityGpsFixQuality, now: Instant): Long? =
    (elapsedRealtimeNanos / 1_000_000L).takeIf {
        it > 0L && quality.isPrecise && time > 0L && quality.locationTime?.let { time ->
            !time.isAfter(now) && !time.isBefore(now.minusMillis(FreshStartFixMillis))
        } == true && quality.accuracyMeters?.let { accuracy -> accuracy > 0.0 } == true &&
            latitude in -90.0..90.0 && longitude in -180.0..180.0 && !isMockRecordingFix()
    }

internal val ActivityRecordingState.canFinishAfterInactivity: Boolean
    get() = inactivityFinishMinutes != null && recordingKind == ActivityRecordingKind.GPS_ROUTE &&
        planId == null && supportsRecordingMotionPause(exerciseType)

internal val ActivityRecordingState.canObserveInactivityFinish: Boolean
    get() = canFinishAfterInactivity && (status == ActivityRecordingStatus.RECORDING || isMotionPaused)

internal const val ArmedStartTimeoutMillis = 120_000L
private const val FreshStartFixMillis = 3_000L

internal fun ActivityRecordingState.startSecondsRemaining(nowMillis: Long): Int =
    ((startCountdownUntilMillis - nowMillis).coerceAtLeast(0L) + 999L).div(1_000L).toInt()

internal fun ActivityRecordingState.armedStartStatus(nowMillis: Long): Int = when {
    startCountdownUntilMillis > nowMillis -> R.string.recording_start_countdown
    armedStartMode == ActivityRecordingStartMode.Movement -> R.string.recording_start_waiting_movement
    else -> R.string.activity_entry_recording_waiting_for_gps
}
