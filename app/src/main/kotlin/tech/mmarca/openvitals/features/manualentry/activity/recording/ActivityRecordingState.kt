package tech.mmarca.openvitals.features.manualentry.activity.recording

import tech.mmarca.openvitals.domain.preferences.RecordingSportSnapshot

import androidx.compose.runtime.Immutable
import java.time.Duration
import java.time.Instant
import tech.mmarca.healthcalculations.model.ActivityPauseInterval
import tech.mmarca.healthcalculations.model.ActivityRecordingLap
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.openvitals.domain.model.ActivityRecordingMarker
import tech.mmarca.openvitals.domain.model.BleDeviceConnectionStatus
import tech.mmarca.openvitals.domain.model.BleRecordingSampleBuffer
import tech.mmarca.openvitals.domain.model.CoMapsNavigationSnapshot
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingDashboardLayout
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingPreferences
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingStartMode

enum class ActivityRecordingStatus {
    IDLE,
    RECORDING,
    RESTING,
    PAUSED,
}

enum class ActivityRecordingFinishStatus {
    WRITING,
    FAILED,
}

enum class ActivityRecordingKind {
    GPS_ROUTE,
    REPETITION,
    TIMED,
}

enum class ActivityGpsStatus {
    WAITING_FOR_FIX,
    FIX,
    POOR_ACCURACY,
    LOST,
    DISABLED,
}

/**
 * Where a heart-rate-recovery test has got to. Not a recording status: the
 * recording stays RECORDING throughout. It must never borrow RESTING, whose
 * bookkeeping would subtract the recovery as a rest between sets.
 */
enum class ActivityRecordingHrrPhase {
    /** An ordinary recording. */
    NONE,

    /** Warming up, counting down to the effort. */
    WARMUP,

    /** Going hard, until the user says stop or the target heart rate is reached. */
    EFFORT,

    /** The measurement. The clock started the instant this began. */
    RECOVERY,

    /** Recovery time is up. The user still has to save. */
    COMPLETE,
}

/** How a heart-rate-recovery test was set up. */
@Immutable
data class HeartRateRecoveryTestConfig(
    /** 0 to skip the warmup and go straight to the effort. */
    val warmupSeconds: Int = 180,
    /** Ends the effort when the heart rate reaches this. The user can always end it by hand. */
    val targetHeartRateBpm: Int? = null,
    val recoverySeconds: Int = 300,
)

@Immutable
data class ActivityRecordingState(
    val status: ActivityRecordingStatus = ActivityRecordingStatus.IDLE,
    val recordingKind: ActivityRecordingKind = ActivityRecordingKind.GPS_ROUTE,
    val activityTypeId: String? = null,
    val customSport: RecordingSportSnapshot? = null,
    val exerciseType: Int? = null,
    val startTime: Instant? = null,
    val endTime: Instant? = null,
    val pausedStartedAt: Instant? = null,
    val totalPausedMillis: Long = 0L,
    val pauseIntervals: List<ActivityPauseInterval> = emptyList(),
    val points: List<ExerciseRoutePoint> = emptyList(),
    val routeBreakIndexes: List<Int> = emptyList(),
    val manualLaps: List<ActivityRecordingLap> = emptyList(),
    val markers: List<ActivityRecordingMarker> = emptyList(),
    val latestUiPoint: ExerciseRoutePoint? = null,
    val distanceMeters: Double = 0.0,
    /** From a wheel sensor. Once set, it is the ride's distance instead of the GPS one. */
    val sensorDistanceMeters: Double? = null,
    val elevationGainedMeters: Double = 0.0,
    val elevationLostMeters: Double = 0.0,
    val barometerElevationGainedMeters: Double = 0.0,
    val barometerElevationLostMeters: Double = 0.0,
    val hasBarometerElevation: Boolean = false,
    val lastBarometerAltitudeMeters: Double? = null,
    val currentSpeedMetersPerSecond: Double = 0.0,
    val maxSpeedMetersPerSecond: Double = 0.0,
    val gpsStatus: ActivityGpsStatus = ActivityGpsStatus.WAITING_FOR_FIX,
    val keepScreenOnDuringRecording: Boolean = ActivityRecordingPreferences.DefaultKeepScreenOnDuringRecording,
    val autoIdleEnabled: Boolean = ActivityRecordingPreferences.DefaultAutoIdleEnabled,
    val autoIdleTimeoutMillis: Long = ActivityRecordingPreferences.DefaultAutoIdleTimeoutSeconds * 1_000L,
    val lastMovementAt: Instant? = null,
    val totalIdleMillis: Long = 0L,
    val repetitionCount: Long = 0L,
    val currentSetRepetitionCount: Long = 0L,
    val repetitionSets: List<ActivityRecordedRepetitionSet> = emptyList(),
    val repetitionRestSeconds: Long = 0L,
    val currentSetStartedAt: Instant? = null,
    val restStartedAt: Instant? = null,
    val accumulatedRestMillis: Long = 0L,
    /** The plan being walked through, if any. */
    val planId: String? = null,
    /** The goal set before the start, as [RecordingGoal] names it; null for none. */
    val goal: String? = null,
    /** Energy above rest so far for a calorie goal, estimated by the service; null for any other goal. */
    val goalKcal: Double? = null,
    /** When the goal was met; a pace goal met at 5 km stays met if the run goes on. Null until then. */
    val goalReachedAt: Instant? = null,
    val planTitle: String? = null,
    val planSteps: List<ActivityPlanRunStep> = emptyList(),
    /** Index of the step in progress; == planSteps.size once every step is done. */
    val planStepIndex: Int = 0,
    val lastAccuracyMeters: Double? = null,
    val lastLocationTime: Instant? = null,
    val droppedPointCount: Int = 0,
    val errorMessage: String? = null,
    val currentHeartRateBpm: Long? = null,
    val currentCyclingCadenceRpm: Long? = null,
    val currentPowerWatts: Double? = null,
    val currentSensorSpeedMetersPerSecond: Double? = null,
    val currentRunningCadenceRpm: Long? = null,
    val bleHeartRateNoSignal: Boolean = false,
    val bleDeviceStatuses: List<BleDeviceConnectionStatus> = emptyList(),
    val dashboardLayout: ActivityRecordingDashboardLayout = ActivityRecordingDashboardLayout(),
    val hrrPhase: ActivityRecordingHrrPhase = ActivityRecordingHrrPhase.NONE,
    val hrrConfig: HeartRateRecoveryTestConfig = HeartRateRecoveryTestConfig(),
    /**
     * The instant the effort stopped. Not persisted: the heart-rate samples do
     * not survive the process, and a rest segment claiming a recovery with no
     * heart rate behind it would be a fabricated measurement.
     */
    val hrrEffortEndedAt: Instant? = null,
    val motionPauseEnabled: Boolean = false,
    val pauseReason: ActivityRecordingPauseReason? = null,
    val armedStartMode: ActivityRecordingStartMode? = null,
    val startCountdownUntilMillis: Long = 0L,
    val inactivityFinishMinutes: Int? = null,
    val finishStatus: ActivityRecordingFinishStatus? = null,
) {
    val isActive: Boolean
        get() = armedStartMode != null || status == ActivityRecordingStatus.RECORDING ||
            status == ActivityRecordingStatus.RESTING ||
            status == ActivityRecordingStatus.PAUSED

    val isHeartRateRecoveryTest: Boolean
        get() = hrrPhase != ActivityRecordingHrrPhase.NONE

    /** What the current phase is counting down to, or null when nothing is. */
    fun hrrPhaseRemaining(now: Instant = Instant.now()): Duration? = when (hrrPhase) {
        ActivityRecordingHrrPhase.WARMUP -> {
            val from = startTime
            if (from == null || hrrConfig.warmupSeconds <= 0) {
                null
            } else {
                remainingUntil(from.plusSeconds(hrrConfig.warmupSeconds.toLong()), now)
            }
        }
        ActivityRecordingHrrPhase.RECOVERY -> {
            hrrEffortEndedAt?.let { from ->
                remainingUntil(from.plusSeconds(hrrConfig.recoverySeconds.toLong()), now)
            }
        }
        // The effort has no deadline, and COMPLETE is the end.
        ActivityRecordingHrrPhase.NONE,
        ActivityRecordingHrrPhase.EFFORT,
        ActivityRecordingHrrPhase.COMPLETE,
        -> null
    }

    private fun remainingUntil(until: Instant, now: Instant): Duration {
        val left = Duration.between(now, until)
        return if (left.isNegative) Duration.ZERO else left
    }
}

@Immutable
data class ActivityRecordedRepetitionSet(
    val repetitions: Long,
    val restSeconds: Long,
    val activeMillis: Long,
    /** The exercise, when it is not the session type's own. */
    val segmentType: Int? = null,
    val label: String? = null,
    /** A timed hold: [activeMillis] is the goal. */
    val isDuration: Boolean = false,
    /** Which plan step produced this set, for Back. */
    val planStepIndex: Int? = null,
    /** The plan's load for the step, kg; the review form can change it. */
    val weightKg: Double? = null,
)

@Immutable
data class ActivityRecordingSnapshot(
    val exerciseType: Int,
    val recordingKind: ActivityRecordingKind = ActivityRecordingKind.GPS_ROUTE,
    val activityTypeId: String? = null,
    val customSport: RecordingSportSnapshot? = null,
    val startTime: Instant,
    val endTime: Instant,
    val points: List<ExerciseRoutePoint>,
    val pauseIntervals: List<ActivityPauseInterval>,
    val routeBreakIndexes: List<Int> = emptyList(),
    val manualLaps: List<ActivityRecordingLap> = emptyList(),
    val markers: List<ActivityRecordingMarker> = emptyList(),
    val distanceMeters: Double,
    val elevationGainedMeters: Double,
    val repetitionCount: Long = 0L,
    val repetitionSets: List<ActivityRecordedRepetitionSet> = emptyList(),
    val planId: String? = null,
    val planTitle: String? = null,
    val bleSamples: BleRecordingSampleBuffer = BleRecordingSampleBuffer(),
    /** When the effort stopped in a recovery test. Written as a trailing rest segment. */
    val hrrEffortEndedAt: Instant? = null,
    /** CoMaps guidance banked during the recording. App-local only; empty unless enabled. */
    val coMapsNavigationSamples: List<CoMapsNavigationSnapshot> = emptyList(),
    /** The goal and whether it was met, as a note ("Goal 30 min, reached"); null for no goal. */
    val goalNote: String? = null,
)
