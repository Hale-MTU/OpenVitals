package tech.mmarca.openvitals.features.manualentry.activity.recording

import androidx.health.connect.client.records.ExerciseSessionRecord
import java.time.Duration
import java.time.Instant
import kotlin.math.abs
import tech.mmarca.healthcalculations.insights.RouteElevation
import tech.mmarca.healthcalculations.insights.activityRecordingRouteDistanceMeters
import tech.mmarca.healthcalculations.model.ActivityRecordingLap
import tech.mmarca.openvitals.domain.model.BleRecordingMetrics
import tech.mmarca.openvitals.domain.model.BleRecordingSampleBuffer
import tech.mmarca.openvitals.domain.model.CoMapsNavigationSnapshot
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingPreferences
import tech.mmarca.openvitals.features.manualentry.activity.ActivityEntryType
import tech.mmarca.openvitals.features.manualentry.activity.isRepetitionLike

internal fun ActivityEntryType.recordingKind(): ActivityRecordingKind =
    when {
        supportsGpsRoute -> ActivityRecordingKind.GPS_ROUTE
        isRepetitionLike -> ActivityRecordingKind.REPETITION
        else -> ActivityRecordingKind.TIMED
    }

/** Whether focus mode has a session to focus on: an idle or repetition session has none. */
internal val ActivityRecordingState.canUseFocusMode: Boolean
    get() = isActive && recordingKind != ActivityRecordingKind.REPETITION

/** The distance to show and save: the wheel sensor's once it reported, else the GPS one. */
internal val ActivityRecordingState.liveDistanceMeters: Double
    get() = sensorDistanceMeters ?: distanceMeters

/**
 * Takes in one sensor reading. [previousWheelMeters] is the wheel total read
 * before it in this recording. Wheel distance and top speed count only while
 * recording, so turns made during a pause are left out.
 */
internal fun ActivityRecordingState.withBleMetrics(
    metrics: BleRecordingMetrics,
    previousWheelMeters: Double?,
): ActivityRecordingState {
    val recording = status == ActivityRecordingStatus.RECORDING
    val sensorSpeed = metrics.cyclingSpeedMetersPerSecond ?: metrics.runningSpeedMetersPerSecond
    val wheelMeters = metrics.cyclingDistanceMeters
    return copy(
        currentHeartRateBpm = metrics.heartRateBpm,
        currentCyclingCadenceRpm = metrics.cyclingCadenceRpm,
        currentPowerWatts = metrics.powerWatts,
        currentSensorSpeedMetersPerSecond = sensorSpeed,
        currentRunningCadenceRpm = metrics.runningCadenceRpm,
        bleHeartRateNoSignal = metrics.heartRateNoSignal && metrics.heartRateBpm == null,
        bleDeviceStatuses = metrics.deviceStatuses.ifEmpty { bleDeviceStatuses },
        sensorDistanceMeters = if (recording && wheelMeters != null) {
            (sensorDistanceMeters ?: 0.0) + wheelDistanceGain(previousWheelMeters, wheelMeters)
        } else {
            sensorDistanceMeters
        },
        maxSpeedMetersPerSecond = if (recording && sensorSpeed != null && sensorSpeed <= MaxPlausibleSpeedMetersPerSecond) {
            maxOf(maxSpeedMetersPerSecond, sensorSpeed)
        } else {
            maxSpeedMetersPerSecond
        },
    )
}

/** Metres gained since [previous]. A lower total means the sensor reconnected and started again at 0. */
internal fun wheelDistanceGain(previous: Double?, current: Double): Double = when {
    previous == null -> 0.0
    current >= previous -> current - previous
    else -> current
}

fun ActivityRecordingState.elapsedDuration(now: Instant = Instant.now()): Duration {
    val start = startTime ?: return Duration.ZERO
    val effectiveEnd = endTime
        ?: if (status == ActivityRecordingStatus.PAUSED) pausedStartedAt ?: now else now
    return Duration.ofMillis((effectiveEnd.toEpochMilli() - start.toEpochMilli()).coerceAtLeast(0L))
}

fun ActivityRecordingState.restDuration(now: Instant = Instant.now()): Duration =
    Duration.ofMillis((accumulatedRestMillis + openRestMillis(now)).coerceAtLeast(0L))

fun ActivityRecordingState.movingDuration(now: Instant = Instant.now()): Duration {
    val elapsedMillis = elapsedDuration(now).toMillis()
    // Elapsed already stops at the start of an open pause.
    val pausedMillis = totalPausedMillis
    val idleMillis = totalIdleMillis + openIdleMillis(endTime ?: now)
    val restMillis = restDuration(endTime ?: now).toMillis().takeIf {
        recordingKind == ActivityRecordingKind.REPETITION
    } ?: 0L
    return Duration.ofMillis((elapsedMillis - pausedMillis - idleMillis - restMillis).coerceAtLeast(0L))
}

internal fun ActivityRecordingState.pausedFor(reason: ActivityRecordingPauseReason, now: Instant): ActivityRecordingState =
    when {
        status == ActivityRecordingStatus.RECORDING -> copy(
            status = ActivityRecordingStatus.PAUSED,
            pauseReason = reason,
            pausedStartedAt = now,
            totalIdleMillis = totalIdleMillis + openIdleMillis(now),
            currentSpeedMetersPerSecond = 0.0,
            errorMessage = null,
        )
        isMotionPaused && reason == ActivityRecordingPauseReason.MANUAL -> copy(pauseReason = reason)
        else -> this
    }

internal fun ActivityRecordingState.finishedAt(end: Instant): ActivityRecordingState {
    val openPause = pausedStartedAt?.toPauseInterval(end)
    return copy(
        endTime = end,
        pausedStartedAt = null,
        totalPausedMillis = totalPausedMillis + (openPause?.let { Duration.between(it.startTime, it.endTime).toMillis() } ?: 0L),
        pauseIntervals = pauseIntervals + listOfNotNull(openPause),
    )
}

internal fun ActivityRecordingState.toSnapshot(
    end: Instant,
    bleSamples: BleRecordingSampleBuffer,
    coMapsSamples: List<CoMapsNavigationSnapshot>,
): ActivityRecordingSnapshot? {
    val start = startTime ?: return null
    return ActivityRecordingSnapshot(
        exerciseType = exerciseType ?: return null,
        recordingKind = recordingKind,
        activityTypeId = activityTypeId,
        customSport = customSport,
        startTime = start,
        endTime = end,
        points = points,
        pauseIntervals = pauseIntervals,
        routeBreakIndexes = routeBreakIndexes,
        manualLaps = closedManualLaps(end),
        markers = markers,
        distanceMeters = liveDistanceMeters,
        // The filtered figure the dashboard showed, not the raw running sum.
        elevationGainedMeters = displayElevationGainedMeters(),
        repetitionCount = repetitionCount,
        repetitionSets = recordedRepetitionSets(end),
        planId = planId,
        planTitle = planTitle,
        bleSamples = bleSamples,
        // Only with heart rate behind it, or the rest segment claims a measurement never taken.
        hrrEffortEndedAt = if (bleSamples.heartRateSamples.isEmpty()) null else hrrEffortEndedAt,
        coMapsNavigationSamples = coMapsSamples,
        goalNote = goalNote(end),
    )
}

internal fun ActivityRecordingState.resumedAt(now: Instant): ActivityRecordingState {
    if (status != ActivityRecordingStatus.PAUSED) return this
    val closedPause = pausedStartedAt?.toPauseInterval(now)
    val pausedMillis = closedPause?.let { Duration.between(it.startTime, it.endTime).toMillis() } ?: 0L
    return copy(
        status = ActivityRecordingStatus.RECORDING,
        pauseReason = null,
        pausedStartedAt = null,
        totalPausedMillis = totalPausedMillis + pausedMillis,
        pauseIntervals = pauseIntervals + listOfNotNull(closedPause),
        lastMovementAt = now.takeIf { recordingKind == ActivityRecordingKind.GPS_ROUTE } ?: lastMovementAt,
        lastBarometerAltitudeMeters = null,
        // A paused plank stops counting down.
        currentSetStartedAt = if (isPlanRun) currentSetStartedAt?.plusMillis(pausedMillis) else currentSetStartedAt,
        errorMessage = null,
    )
}

fun ActivityRecordingState.restRemainingDuration(now: Instant = Instant.now()): Duration {
    val restEnd = restEndTime() ?: return Duration.ZERO
    return Duration.ofMillis(Duration.between(now, restEnd).toMillis().coerceAtLeast(0L))
}

/** Whether this recording walks through a plan. */
val ActivityRecordingState.isPlanRun: Boolean
    get() = planSteps.isNotEmpty()

val ActivityRecordingState.currentPlanStep: ActivityPlanRunStep?
    get() = planSteps.getOrNull(planStepIndex)

val ActivityRecordingState.nextPlanStep: ActivityPlanRunStep?
    get() = planSteps.getOrNull(planStepIndex + 1)

val ActivityRecordingState.isPlanComplete: Boolean
    get() = isPlanRun && planStepIndex >= planSteps.size

/** When a timed step ends, or null when the step in progress is not timed. */
internal fun ActivityRecordingState.planStepEndTime(): Instant? {
    val step = currentPlanStep ?: return null
    if (status != ActivityRecordingStatus.RECORDING || step.goalKind != ActivityPlanGoalKind.SECONDS) return null
    return currentSetStartedAt?.plusSeconds(step.goalValue)
}

fun ActivityRecordingState.planStepRemaining(now: Instant = Instant.now()): Duration? {
    val end = planStepEndTime() ?: return null
    return Duration.ofMillis(Duration.between(now, end).toMillis().coerceAtLeast(0L))
}

internal fun ActivityRecordingState.restEndTime(): Instant? =
    restStartedAt
        ?.takeIf { status == ActivityRecordingStatus.RESTING && repetitionRestSeconds > 0L }
        ?.plusSeconds(repetitionRestSeconds)

internal fun ActivityRecordingState.openRestMillis(now: Instant): Long =
    restStartedAt
        ?.takeIf { status == ActivityRecordingStatus.RESTING }
        ?.let { Duration.between(it, now).toMillis().coerceAtLeast(0L) }
        ?: 0L

internal fun ActivityRecordingState.recordedRepetitionSets(end: Instant): List<ActivityRecordedRepetitionSet> {
    val sets = if (status == ActivityRecordingStatus.RESTING) {
        repetitionSets.withLastRestSeconds((openRestMillis(end) / 1_000L).coerceAtLeast(0L))
    } else {
        repetitionSets
    }
    if (status != ActivityRecordingStatus.RECORDING) return sets
    val step = currentPlanStep
    val openTimedStep = step?.goalKind == ActivityPlanGoalKind.SECONDS
    if (currentSetRepetitionCount <= 0L && !openTimedStep) return sets
    val activeMillis = Duration.between(currentSetStartedAt ?: startTime ?: end, end)
        .toMillis()
        .coerceAtLeast(1L)
    return sets + ActivityRecordedRepetitionSet(
        repetitions = if (openTimedStep) 0L else currentSetRepetitionCount,
        restSeconds = 0L,
        activeMillis = activeMillis,
        segmentType = step?.segmentType,
        label = step?.label,
        isDuration = openTimedStep,
    )
}

internal fun List<ActivityRecordedRepetitionSet>.withLastRestSeconds(restSeconds: Long): List<ActivityRecordedRepetitionSet> =
    if (isEmpty()) {
        this
    } else {
        dropLast(1) + last().copy(restSeconds = restSeconds.coerceAtLeast(0L))
    }

/**
 * Elevation gain to show and to save. The raw running sum is not used: GPS
 * noise reported a 750 m climb as 15 km. The barometer figure wins when present.
 */
fun ActivityRecordingState.displayElevationGainedMeters(): Double =
    if (hasBarometerElevation) {
        barometerElevationGainedMeters
    } else {
        RouteElevation.routeElevationGain(points)
    }

/**
 * The barometer accumulator, one reading at a time. Pure: the controller owns
 * the sensor. The anchor moves only once a smoothed step clears
 * [MinBarometerElevationStepMeters], and a reading too far from it to be a
 * movement re-anchors without banking anything.
 */
internal fun ActivityRecordingState.withBarometerAltitude(altitudeMeters: Double): ActivityRecordingState {
    val previousAltitude = lastBarometerAltitudeMeters
        ?.takeIf { abs(altitudeMeters - it) <= MaxBarometerJumpMeters }
        ?: return copy(hasBarometerElevation = true, lastBarometerAltitudeMeters = altitudeMeters)

    val smoothedAltitude = previousAltitude + ((altitudeMeters - previousAltitude) * BarometerSmoothingAlpha)
    val delta = smoothedAltitude - previousAltitude
    val gainedMeters = if (delta >= MinBarometerElevationStepMeters) delta else 0.0
    val lostMeters = if (delta <= -MinBarometerElevationStepMeters) -delta else 0.0
    return copy(
        hasBarometerElevation = true,
        barometerElevationGainedMeters = barometerElevationGainedMeters + gainedMeters,
        barometerElevationLostMeters = barometerElevationLostMeters + lostMeters,
        lastBarometerAltitudeMeters = if (gainedMeters > 0.0 || lostMeters > 0.0) {
            smoothedAltitude
        } else {
            previousAltitude
        },
    )
}

fun ActivityRecordingState.closedManualLaps(endTime: Instant): List<ActivityRecordingLap> {
    if (manualLaps.isEmpty()) return emptyList()
    val openStart = manualLaps.maxByOrNull { it.endTime }?.endTime ?: startTime ?: return manualLaps
    val finalLap = if (openStart.isBefore(endTime)) {
        ActivityRecordingLap(
            startTime = openStart,
            endTime = endTime,
            distanceMeters = activityRecordingRouteDistanceMeters(
                points = points,
                routeBreakIndexes = routeBreakIndexes,
                startTime = openStart,
                endTime = endTime,
            ).takeIf { it > 0.0 },
        )
    } else {
        null
    }
    return manualLaps + listOfNotNull(finalLap)
}

fun ActivityRecordingState.effectiveCurrentSpeedMetersPerSecond(now: Instant = Instant.now()): Double =
    if (
        status != ActivityRecordingStatus.RECORDING ||
        isAutoIdle(now) ||
        gpsStatus == ActivityGpsStatus.POOR_ACCURACY ||
        gpsStatus == ActivityGpsStatus.LOST ||
        gpsStatus == ActivityGpsStatus.DISABLED
    ) {
        0.0
    } else {
        currentSpeedMetersPerSecond
    }

fun ActivityRecordingState.isAutoIdle(now: Instant = Instant.now()): Boolean =
    status == ActivityRecordingStatus.RECORDING &&
        autoIdleEnabled &&
        lastMovementAt?.plusMillis(autoIdleTimeoutMillis)?.let { !now.isBefore(it) } == true

internal fun ActivityRecordingState.openIdleMillis(now: Instant): Long {
    if (status != ActivityRecordingStatus.RECORDING || !autoIdleEnabled) return 0L
    val movementAt = lastMovementAt ?: return 0L
    val idleStartedAt = movementAt.plusMillis(autoIdleTimeoutMillis)
    return if (now.isAfter(idleStartedAt)) {
        Duration.between(idleStartedAt, now).toMillis().coerceAtLeast(0L)
    } else {
        0L
    }
}

internal fun ActivityRecordingState.minimumSampleDistanceMeters(
    recordingPreferences: ActivityRecordingPreferences,
): Double =
    recordingPreferences.recordingDistanceIntervalMeters?.toDouble() ?: when (exerciseType) {
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING,
        ExerciseSessionRecord.EXERCISE_TYPE_SKIING,
        ExerciseSessionRecord.EXERCISE_TYPE_SNOWBOARDING,
        ExerciseSessionRecord.EXERCISE_TYPE_SAILING -> 10.0
        ExerciseSessionRecord.EXERCISE_TYPE_ROWING,
        ExerciseSessionRecord.EXERCISE_TYPE_PADDLING,
        ExerciseSessionRecord.EXERCISE_TYPE_SKATING,
        ExerciseSessionRecord.EXERCISE_TYPE_SURFING -> 7.0
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER -> 4.0
        else -> 5.0
    }
