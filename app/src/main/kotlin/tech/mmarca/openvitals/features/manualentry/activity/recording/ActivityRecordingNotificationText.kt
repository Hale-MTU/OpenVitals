package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.content.Context
import java.time.Duration
import java.time.Instant
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.features.manualentry.activity.ActivityRepetitionUnit

internal class ActivityRecordingNotificationText(private val context: Context, private val unitFormatter: UnitFormatter) {
    private fun getString(id: Int, vararg args: Any) = context.getString(id, *args)

    private fun planNotificationText(state: ActivityRecordingState, now: Instant, totalTime: String): String? {
        val stepNumber = (state.planStepIndex + 1).coerceAtMost(state.planSteps.size)
        val stepCount = state.planSteps.size
        val step = state.currentPlanStep
        return when {
            state.isPlanComplete -> getString(R.string.activity_recording_notification_plan_complete, totalTime)
            state.status == ActivityRecordingStatus.RESTING -> getString(
                R.string.activity_recording_notification_plan_resting,
                formatNotificationElapsed(state.restRemainingDuration(now)),
                step?.displayLabel(context).orEmpty(),
            )
            state.status == ActivityRecordingStatus.RECORDING && step != null ->
                if (step.goalKind == ActivityPlanGoalKind.SECONDS) {
                    getString(
                        R.string.activity_recording_notification_plan_timed,
                        stepNumber,
                        stepCount,
                        step.displayLabel(context),
                        formatNotificationElapsed(state.planStepRemaining(now) ?: java.time.Duration.ZERO),
                    )
                } else {
                    getString(
                        R.string.activity_recording_notification_plan_reps,
                        stepNumber,
                        stepCount,
                        step.displayLabel(context),
                        unitFormatter.count(state.currentSetRepetitionCount),
                        unitFormatter.count(step.goalValue),
                    )
                }
            else -> null
        }
    }

    fun notificationText(state: ActivityRecordingState): String {
        val now = Instant.now()
        val totalTime = formatNotificationElapsed(state.elapsedDuration(now))
        if (state.isPlanRun) {
            planNotificationText(state, now, totalTime)?.let { return it }
        }
        if (state.recordingKind == ActivityRecordingKind.REPETITION) {
            val activityType = state.resolvedActivityType()
            val unit = if (activityType?.repetitionUnit == ActivityRepetitionUnit.STEPS) {
                getString(R.string.unit_steps)
            } else {
                getString(R.string.unit_reps)
            }
            return when (state.status) {
                ActivityRecordingStatus.RECORDING -> getString(
                    R.string.activity_recording_notification_repetition_recording,
                    totalTime,
                    unitFormatter.count(state.repetitionCount),
                    unit,
                )
                ActivityRecordingStatus.PAUSED -> getString(
                    R.string.activity_recording_notification_repetition_paused,
                    totalTime,
                    unitFormatter.count(state.repetitionCount),
                    unit,
                )
                ActivityRecordingStatus.RESTING -> getString(
                    R.string.activity_recording_notification_repetition_resting,
                    totalTime,
                    formatNotificationElapsed(state.restRemainingDuration()),
                )
                ActivityRecordingStatus.IDLE -> getString(R.string.activity_recording_notification_title)
            }
        }
        val heartRateSuffix = state.currentHeartRateBpm?.let { bpm ->
            " · ${getString(R.string.activity_recording_notification_heart_rate, unitFormatter.count(bpm))}"
        }.orEmpty()
        if (state.recordingKind == ActivityRecordingKind.TIMED) {
            return when (state.status) {
                ActivityRecordingStatus.RECORDING -> getString(
                    R.string.activity_recording_notification_timed_recording,
                    totalTime,
                ) + heartRateSuffix
                ActivityRecordingStatus.PAUSED -> getString(
                    R.string.activity_recording_notification_timed_paused,
                    totalTime,
                ) + heartRateSuffix
                ActivityRecordingStatus.RESTING -> getString(R.string.activity_recording_notification_title)
                ActivityRecordingStatus.IDLE -> getString(R.string.activity_recording_notification_title)
            }
        }
        val movingTime = formatNotificationElapsed(state.movingDuration(now))
        val distance = unitFormatter.distance(state.liveDistanceMeters).text
        val gpsStatus = getString(state.gpsStatusLabelRes(now))
        return when (state.status) {
            ActivityRecordingStatus.RECORDING -> getString(
                R.string.activity_recording_notification_recording,
                totalTime,
                movingTime,
                distance,
                gpsStatus,
            ) + heartRateSuffix
            ActivityRecordingStatus.PAUSED -> getString(
                R.string.activity_recording_notification_paused,
                totalTime,
                movingTime,
                distance,
                gpsStatus,
            )
            ActivityRecordingStatus.RESTING -> getString(R.string.activity_recording_notification_title)
            ActivityRecordingStatus.IDLE -> getString(R.string.activity_recording_notification_title)
        }
    }
}

private fun formatNotificationElapsed(duration: Duration): String {
    val totalSeconds = duration.seconds.coerceAtLeast(0L)
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}

private fun ActivityRecordingState.gpsStatusLabelRes(now: Instant): Int =
    when {
        status == ActivityRecordingStatus.PAUSED && !isMotionPaused -> R.string.activity_entry_recording_paused
        isAutoIdle(now) -> R.string.activity_entry_recording_idle
        gpsStatus == ActivityGpsStatus.FIX -> R.string.activity_entry_recording_gps_fix
        gpsStatus == ActivityGpsStatus.POOR_ACCURACY -> R.string.activity_entry_recording_gps_poor
        gpsStatus == ActivityGpsStatus.LOST -> R.string.activity_entry_recording_gps_lost
        gpsStatus == ActivityGpsStatus.DISABLED -> R.string.activity_entry_recording_gps_off
        ActivityGpsStatus.WAITING_FOR_FIX == gpsStatus -> R.string.activity_entry_recording_waiting_for_gps
        else -> R.string.activity_entry_recording_active
    }
