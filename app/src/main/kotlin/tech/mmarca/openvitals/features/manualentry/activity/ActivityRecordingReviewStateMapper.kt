package tech.mmarca.openvitals.features.manualentry.activity

import tech.mmarca.openvitals.features.manualentry.activity.routeimport.RouteFileImport
import tech.mmarca.openvitals.features.manualentry.activity.recording.ActivityRecordingKind
import tech.mmarca.openvitals.core.geo.pauseRouteBreakIndexes
import tech.mmarca.openvitals.core.geo.routeGapsAt

import java.time.Clock
import java.time.Duration
import java.time.format.DateTimeFormatter
import kotlin.math.ceil
import tech.mmarca.healthcalculations.model.ActivityRecordingLap
import tech.mmarca.healthcalculations.model.ExerciseLapData
import tech.mmarca.openvitals.domain.preferences.UnitSystem
import tech.mmarca.openvitals.features.manualentry.activity.recording.ActivityRecordingSnapshot
import tech.mmarca.openvitals.features.manualentry.activity.recording.notesWithGoal

internal fun ActivityEntryUiState.withRecordingWithoutRoute(
    snapshot: ActivityRecordingSnapshot,
    distanceUnits: UnitSystem,
    elevationUnits: UnitSystem,
    clock: Clock,
    calorieContext: CalorieEstimateContext,
): ActivityEntryUiState {
    val start = snapshot.startTime.atZone(clock.zone)
    val durationMinutes = ceil(
        Duration.between(snapshot.startTime, snapshot.endTime).seconds
            .coerceAtLeast(1)
            .toDouble() / 60.0
    ).toLong().coerceIn(1, MaxActivityDurationMinutes)
    val selectedActivityType = activityEntryTypeById(snapshot.activityTypeId)
        ?: DefaultActivityEntryTypes.firstOrNull { it.exerciseType == snapshot.exerciseType && !it.isRepetitionLike }
        ?: DefaultActivityEntryTypes.firstOrNull { it.exerciseType == snapshot.exerciseType }
        ?: this.selectedActivityType
    // A wheel sensor measures distance without a position.
    val sensorDistanceMeters = snapshot.distanceMeters.takeIf { it > 0.0 && selectedActivityType.supportsDistance }
    val wantsCalorieEstimate = activeCaloriesText.isBlank() && totalCaloriesText.isBlank()
    val calorieEstimate = activityCalorieEstimate(
        activityType = selectedActivityType,
        distanceMeters = sensorDistanceMeters,
        durationMinutesText = durationMinutes.toString(),
        heartRateSamples = snapshot.bleSamples.heartRateSamples,
        context = calorieContext,
    ).takeIf { wantsCalorieEstimate }
    val recordedSets = snapshot.repetitionSets.map { set ->
        ActivityRepetitionSetInput(
            repetitionsText = if (set.isDuration) {
                (set.activeMillis / 1_000L).coerceAtLeast(1L).toString()
            } else {
                set.repetitions.toString()
            },
            restMinutesText = set.restSeconds.takeIf { it > 0L }?.toString().orEmpty(),
            segmentType = set.segmentType?.takeIf { it != selectedActivityType.segmentType },
            label = set.label,
            isDuration = set.isDuration,
            weightKgText = set.weightKg?.toWeightKgText().orEmpty(),
        )
    }
    val linkedPlan = snapshot.planId?.let { ActivityLinkedPlan(it, snapshot.planTitle) } ?: this.linkedPlan
    return copy(
        mode = ActivityEntryMode.MANUAL,
        selectedActivityType = selectedActivityType,
        linkedPlan = linkedPlan,
        guidedPlan = null,
        titleText = titleText.ifBlank { snapshot.planTitle.orEmpty() },
        importedRoute = null,
        recordedPauseIntervals = snapshot.pauseIntervals,
        recordedLaps = snapshot.manualLaps.map { it.toExerciseLapData() },
        recordedMarkers = snapshot.markers,
        isRecordingDraft = true,
        startDateText = DateTimeFormatter.ISO_LOCAL_DATE.format(start),
        startTimeText = TimeFormatter.format(start.toLocalTime()),
        durationMinutesText = durationMinutes.toString(),
        distanceText = sensorDistanceMeters?.toDistanceInputText(distanceUnits).orEmpty(),
        // Elevation came from the barometer, which never needed a position.
        elevationText = if (selectedActivityType.supportsElevation && snapshot.elevationGainedMeters > 0.0) {
            elevationInputText(
                snapshot.elevationGainedMeters,
                elevationUnits,
            )
        } else {
            ""
        },
        calorieEstimateMissingInputs = if (wantsCalorieEstimate) {
            calorieEstimateMissingInputs(selectedActivityType, calorieContext)
        } else {
            emptySet()
        },
        activeCaloriesText = calorieEstimate?.activeCaloriesText ?: activeCaloriesText,
        totalCaloriesText = calorieEstimate?.totalCaloriesText ?: totalCaloriesText,
        repetitionMode = if (recordedSets.isNotEmpty()) {
            ActivityRepetitionEntryMode.SETS
        } else {
            ActivityRepetitionEntryMode.TOTAL
        },
        repetitionTotalText = snapshot.repetitionCount.takeIf {
            selectedActivityType.isRepetitionLike && it > 0L && recordedSets.isEmpty()
        }?.toString().orEmpty(),
        repetitionSets = recordedSets.takeIf { it.isNotEmpty() } ?: listOf(ActivityRepetitionSetInput()),
        recordedBleSamples = snapshot.bleSamples,
        recordedRecoveryStartTime = snapshot.hrrEffortEndedAt,
        notesText = notesWithGoal(notesText, snapshot.goalNote),
        entryError = null,
        detailError = null,
        validationErrors = emptySet(),
    )
}

internal fun ActivityRecordingLap.toExerciseLapData(): ExerciseLapData =
    ExerciseLapData(
        startTime = startTime,
        endTime = endTime,
        lengthMeters = distanceMeters,
    )

internal fun ActivityRecordingSnapshot.recordedRouteForReview(): RouteFileImport? {
    if (recordingKind != ActivityRecordingKind.GPS_ROUTE || points.size < MinRecordedRoutePoints) return null
    val pauseBreaks = points.pauseRouteBreakIndexes(pauseIntervals).toSet()
    val gapBreaks = routeBreakIndexes.filter { it in 1 until points.size && it !in pauseBreaks }
        .distinct().sorted()
    return RouteFileImport(
        fileName = null,
        points = points,
        distanceMeters = distanceMeters,
        elevationGainedMeters = elevationGainedMeters,
        startTime = startTime,
        endTime = endTime,
        hasRecordedTimestamps = true,
        hasImportedTimeRange = true,
        routeGaps = points.routeGapsAt(gapBreaks),
        pauseIntervals = pauseIntervals,
    )
}
