package tech.mmarca.openvitals.features.activity

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.core.presentation.toScreenError
import tech.mmarca.openvitals.core.performance.DefaultDispatcherProvider
import tech.mmarca.openvitals.core.performance.DispatcherProvider
import tech.mmarca.openvitals.core.performance.LoadCoordinator
import tech.mmarca.openvitals.core.performance.runCatchingCancellable
import tech.mmarca.openvitals.data.mirror.sync.MirrorSync
import tech.mmarca.openvitals.data.repository.ActivityMarkerRepository
import tech.mmarca.openvitals.data.repository.contract.RunDynamicsRepository
import tech.mmarca.openvitals.data.repository.contract.VitalsRepository
import tech.mmarca.openvitals.data.repository.contract.ActivitySplitPreferences
import tech.mmarca.openvitals.data.repository.contract.BodyEnergyCalibrationPreferences
import tech.mmarca.openvitals.data.repository.contract.BodyProfilePreferences
import tech.mmarca.openvitals.data.repository.contract.ActivityRepository
import tech.mmarca.openvitals.domain.model.PlannedExerciseData
import tech.mmarca.openvitals.data.repository.contract.CoMapsNavigationRepository
import tech.mmarca.openvitals.data.repository.contract.HeartRepository
import tech.mmarca.openvitals.data.repository.contract.loadObservedMaxHeartRate
import tech.mmarca.healthcalculations.insights.ActivitySplits
import tech.mmarca.healthcalculations.insights.HeartRateRecoveryReading
import tech.mmarca.openvitals.core.geo.RouteGap
import tech.mmarca.openvitals.core.geo.buildActivitySplitsWithoutPauseBridges
import tech.mmarca.healthcalculations.insights.calculateHeartRateRecovery
import tech.mmarca.healthcalculations.insights.HeartRateZoneBasis
import tech.mmarca.healthcalculations.insights.HeartRateZones
import tech.mmarca.healthcalculations.insights.heartRateRecoveryWindowFor
import tech.mmarca.healthcalculations.preferences.BodyEnergyCalibration
import tech.mmarca.healthcalculations.preferences.BodyProfile
import tech.mmarca.healthcalculations.model.ActivityCadenceSample
import tech.mmarca.openvitals.domain.model.ActivityRecordingMarker
import tech.mmarca.openvitals.domain.model.CoMapsNavigationSnapshot
import tech.mmarca.openvitals.domain.model.PowerSample
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseRouteStatus
import tech.mmarca.healthcalculations.model.HeartRateSample
import tech.mmarca.healthcalculations.model.SpeedSample
import tech.mmarca.healthcalculations.model.withSampleBackfilledMetrics
import tech.mmarca.openvitals.domain.preferences.ActivitySplitDistance
import tech.mmarca.openvitals.navigation.ACTIVITY_DETAIL_ID_ARG
import javax.inject.Inject
import java.time.Duration
import java.time.ZoneId
import androidx.health.connect.client.records.ExerciseSessionRecord
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Immutable
internal data class ActivityDetailUiState(
    val isLoading: Boolean = true,
    val isDeleting: Boolean = false,
    val workout: ExerciseData? = null,
    val routeGaps: List<RouteGap>? = emptyList(),
    val routeAnalysis: SavedRouteAnalysis? = null,
    val heartRateSamples: List<HeartRateSample> = emptyList(),
    val speedSamples: List<SpeedSample> = emptyList(),
    val cadenceSamples: List<ActivityCadenceSample> = emptyList(),
    val powerSamples: List<PowerSample> = emptyList(),
    val markers: List<ActivityRecordingMarker> = emptyList(),

    /** CoMaps guidance saved beside the activity; app-local, empty for most. */
    val coMapsSamples: List<CoMapsNavigationSnapshot> = emptyList(),

    /** Splits cut against the user's split-distance preference. */
    val splits: ActivitySplits = ActivitySplits.none(),

    /** The distance the derived splits were cut at, for the card headers. */
    val splitDistanceMeters: Double = ActivitySplitDistance.defaultMeters,

    /** The slowest and fastest split in s/km, the pace-bar scale. Null leaves the bars unpainted. */
    val slowestSplitPaceSeconds: Double? = null,
    val fastestSplitPaceSeconds: Double? = null,

    /** Speed rebuilt from the splits, for a session that recorded none. */
    val splitSpeedTrace: ActivitySplitSpeedTrace? = null,

    /** The height profile of the session, oldest first. */
    val elevationSamples: List<ActivityElevationSample> = emptyList(),

    /** How the heart rate fell after the effort stopped, for a session that carries a stop mark. */
    val heartRateRecovery: HeartRateRecoveryReading? = null,

    /** How long the session's heart rate sat in each zone. Null without a basis or a reading. */
    val heartRateZones: ActivityHeartRateZoneTime? = null,

    /** The plan this session was logged against, when it still exists and can be read. */
    val linkedPlan: PlannedExerciseData? = null,

    /** The run's dynamics from a watch's motion sensors (OpenWatch); null for most sessions. */
    val runDynamics: ActivityRunDynamics? = null,

    /** The VO2 max a device measured during the session or just after it; null for most sessions. */
    val vo2Max: Double? = null,

    /** The workout against the mean of the ones like it before it; null with fewer than three. */
    val comparison: WorkoutComparison? = null,

    /** What the workout's own data says, a few plain observations. */
    val insights: List<WorkoutInsight> = emptyList(),

    val error: ScreenError? = null,
)

@HiltViewModel
internal class ActivityDetailViewModel @Inject constructor(
    private val repository: ActivityRepository,
    private val heartRepository: HeartRepository? = null,
    private val markerRepository: ActivityMarkerRepository? = null,
    private val bodyProfilePreferences: BodyProfilePreferences,
    private val calibrationPreferences: BodyEnergyCalibrationPreferences,
    private val splitPreferences: ActivitySplitPreferences,
    private val coMapsNavigationRepository: CoMapsNavigationRepository? = null,
    private val runDynamicsRepository: RunDynamicsRepository? = null,
    private val vitalsRepository: VitalsRepository? = null,
    private val mirrorSync: MirrorSync? = null,
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    /** The workout the route opened. Blank when it named none: the not-found state. */
    private val activityId: String = savedStateHandle[ACTIVITY_DETAIL_ID_ARG] ?: ""

    private val _uiState = MutableStateFlow(ActivityDetailUiState())
    val uiState: StateFlow<ActivityDetailUiState> = _uiState.asStateFlow()
    private val loadCoordinator = LoadCoordinator()
    private val markerRefreshCoordinator = LoadCoordinator()
    private var comparisonJob: Job? = null

    init {
        load()
        observeSplitDistance()
        observeHeldBackRoute()
    }

    /** A route Health Connect held back is read again once the app is on screen with the grant: show it then. */
    private fun observeHeldBackRoute() {
        val sync = mirrorSync ?: return
        viewModelScope.launch {
            sync.dataChanged.collect {
                if (_uiState.value.workout?.route?.status == ExerciseRouteStatus.CONSENT_REQUIRED) load()
            }
        }
    }

    fun load() {
        if (activityId.isBlank()) {
            _uiState.value = ActivityDetailUiState(
                isLoading = false,
                error = ScreenError.MissingArgument,
            )
            return
        }

        markerRefreshCoordinator.cancel()
        _uiState.value = _uiState.value.copy(isLoading = true, error = null)
        loadCoordinator.launch(viewModelScope) load@{
            runCatchingCancellable { loadDetail() }
                .onSuccess { loaded ->
                    if (!isCurrent) return@load
                    _uiState.value = loaded
                    loaded.workout?.let { launchComparison(it) }
                }
                .onFailure {
                    if (!isCurrent) return@load
                    _uiState.value = ActivityDetailUiState(
                        isLoading = false,
                        error = it.toScreenError(R.string.screen_error_load_activity),
                    )
                }
        }
    }

    /** The session first. The reads that hang on it then run together. */
    private suspend fun loadDetail(): ActivityDetailUiState {
        val splitDistanceMeters = currentSplitDistanceMeters()
        val (workout, routeGaps) = repository.loadWorkoutSnapshot(activityId)
            ?: return ActivityDetailUiState(isLoading = false, error = ScreenError.NotFound)
                .withSplitsCutAt(splitDistanceMeters)
        return coroutineScope {
            // Speed, cadence, power, markers and recovery degrade to empty on failure.
            // The session and the heart-rate read do not.
            val heartRateSamples = async {
                heartRepository?.loadHeartRateSamples(workout.startTime, workout.endTime).orEmpty()
            }
            val speedSamples = async {
                runCatchingCancellable {
                    repository.loadSpeedSamples(workout.startTime, workout.endTime)
                }.getOrDefault(emptyList())
            }
            val cadenceSamples = async {
                runCatchingCancellable {
                    repository.loadActivityCadenceSamples(workout.startTime, workout.endTime)
                }.getOrDefault(emptyList())
            }
            val powerSamples = async {
                runCatchingCancellable {
                    repository.loadPowerSamples(workout.startTime, workout.endTime)
                }.getOrDefault(emptyList())
            }
            val markers = async {
                runCatchingCancellable { loadMarkers(workout) }.getOrNull().orEmpty()
            }
            val coMapsSamples = async(dispatchers.io) {
                runCatchingCancellable { loadCoMapsSamples(workout) }.getOrNull().orEmpty()
            }
            // One read of the observed maximum serves the zones and the recovery.
            val zoneHeartRates = async {
                runCatchingCancellable { loadZoneHeartRates(workout) }.getOrNull() ?: ZoneHeartRates()
            }
            val heartRateRecovery = async {
                runCatchingCancellable {
                    loadHeartRateRecovery(workout, zoneHeartRates.await().observedMaxBpm)
                }.getOrNull()
            }
            val runDynamics = async(dispatchers.io) {
                runDynamicsRepository?.let { repo ->
                    runCatchingCancellable { loadActivityRunDynamics(repo, workout.startTime, workout.endTime) }.getOrNull()
                }
            }
            val vo2Max = async {
                vitalsRepository?.let { repo -> runCatchingCancellable { loadSessionVo2Max(repo, workout) }.getOrNull() }
            }
            val linkedPlan = async {
                workout.plannedExerciseSessionId?.let { planId ->
                    runCatchingCancellable { repository.loadPlannedWorkout(planId) }.getOrNull()
                }
            }
            val heartRate = heartRateSamples.await()
            val speed = speedSamples.await()
            val cadence = cadenceSamples.await()
            val power = powerSamples.await()
            val loadedMarkers = markers.await()
            val loadedCoMapsSamples = coMapsSamples.await()
            val recovery = heartRateRecovery.await()
            val profile = bodyProfilePreferences.bodyProfile()
            val calibration = calibrationPreferences.bodyEnergyCalibration().normalized()
            val plan = linkedPlan.await()
            // Backfill, height profile and splits walk every sample.
            withContext(dispatchers.default) {
                val backfilledWorkout = workout.withSampleBackfilledMetrics(
                    heartRateSamples = heartRate,
                    speedSamples = speed,
                    cadenceSamples = cadence,
                ).let {
                    if (routeGaps == null || routeGaps.isNotEmpty()) {
                        it.copy(totalDistanceMeters = workout.totalDistanceMeters)
                    } else it
                }
                val zoneTime = heartRateZoneTime(heartRate, profile, calibration, zoneHeartRates.await())
                ActivityDetailUiState(
                    isLoading = false,
                    workout = backfilledWorkout,
                    routeGaps = routeGaps,
                    routeAnalysis = routeGaps?.let { savedRouteAnalysis(backfilledWorkout, it, heartRate) },
                    heartRateSamples = heartRate,
                    speedSamples = speed,
                    cadenceSamples = cadence,
                    powerSamples = power,
                    markers = loadedMarkers,
                    coMapsSamples = loadedCoMapsSamples,
                    elevationSamples = elevationProfile(backfilledWorkout.route),
                    heartRateRecovery = recovery,
                    heartRateZones = zoneTime,
                    linkedPlan = plan,
                    runDynamics = runDynamics.await(),
                    vo2Max = vo2Max.await(),
                ).withSplitsCutAt(splitDistanceMeters)
            }
        }
    }

    /**
     * The VO2 max read in the session or within [VO2_MAX_AFTER] of its end, the one closest to the end: a watch
     * writes it as the workout ends. One read after a later workout began is that workout's, not this one's.
     */
    private suspend fun loadSessionVo2Max(repo: VitalsRepository, workout: ExerciseData): Double? {
        val zone = ZoneId.systemDefault()
        val until = workout.endTime.plus(VO2_MAX_AFTER)
        val lastDay = until.atZone(zone).toLocalDate()
        val reading = repo.loadVo2Max(workout.startTime.atZone(zone).toLocalDate(), lastDay)
            .filter { !it.time.isBefore(workout.startTime) && !it.time.isAfter(until) }
            .minByOrNull { Duration.between(workout.endTime, it.time).abs() }
            ?: return null
        val isLaterWorkouts = reading.time.isAfter(workout.endTime) &&
            repository.loadWorkouts(workout.endTime.atZone(zone).toLocalDate(), lastDay)
                .any { !it.startTime.isBefore(workout.endTime) && it.startTime.isBefore(reading.time) }
        return reading.vo2MaxMlPerKgPerMin.takeUnless { isLaterWorkouts }
    }

    /**
     * The comparison with the usual workout, after the screen has opened: it reads each earlier
     * workout's figures, which takes seconds the screen should not wait for. A failure leaves
     * the screen as it is, without the comparison; a new load cancels the one still running.
     */
    private fun launchComparison(workout: ExerciseData) {
        comparisonJob?.cancel()
        comparisonJob = viewModelScope.launch {
            val comparison = runCatchingCancellable {
                compareWithUsual(workout, loadComparableWorkouts(workout))
            }.getOrNull() ?: return@launch
            _uiState.update { current ->
                if (current.workout?.id != workout.id) current else current.copy(comparison = comparison).withInsights()
            }
        }
    }

    /**
     * The latest workouts like [workout] before it, read the way [workout] was ([ActivityRepository.loadWorkout]),
     * so both sides of the comparison carry the same figures. The sessions alone come first, which the local copy
     * answers; a session's figures cost an aggregate each, so only the latest [COMPARISON_CANDIDATES] of its type
     * are read in full. A workout that cannot be read is left out, never the rest.
     */
    private suspend fun loadComparableWorkouts(workout: ExerciseData): List<ExerciseData> = coroutineScope {
        val zone = ZoneId.systemDefault()
        val candidates = repository.loadWorkouts(
            comparisonWindowStart(workout).atZone(zone).toLocalDate(),
            workout.startTime.atZone(zone).toLocalDate(),
        ).filter(workout::isEarlierOfType).sortedByDescending { it.startTime }.take(COMPARISON_CANDIDATES)
        candidates.map { earlier ->
            async { runCatchingCancellable { repository.loadWorkout(earlier.id) }.getOrNull() }
        }.awaitAll().filterNotNull().filter(workout::isComparable).take(COMPARED_WORKOUTS)
    }

    fun deleteActivity(onDeleted: () -> Unit = {}) {
        val workout = _uiState.value.workout ?: return
        if (!workout.isOwnEntry || workout.id.isBlank() || _uiState.value.isDeleting) return

        _uiState.value = _uiState.value.copy(isDeleting = true, error = null)
        viewModelScope.launch {
            runCatching {
                repository.deleteActivityEntry(workout.id)
            }.onSuccess {
                markerRefreshCoordinator.cancel()
                _uiState.value = _uiState.value.copy(isDeleting = false, workout = null)
                onDeleted()
            }.onFailure { error ->
                _uiState.value = _uiState.value.copy(
                    isDeleting = false,
                    error = error.toScreenError(R.string.screen_error_delete_activity),
                )
            }
        }
    }

    fun refreshRouteGapState() {
        val state = _uiState.value
        val workout = state.workout ?: return
        if (state.isLoading || !workout.isOwnEntry || workout.clientRecordId == null) return
        viewModelScope.launch {
            val gaps = repository.routeGapsFor(workout)
            if (gaps != state.routeGaps && _uiState.value.workout === workout && !_uiState.value.isLoading) load()
        }
    }

    suspend fun routeGapsStillAvailable(workout: ExerciseData, expected: List<RouteGap>): Boolean =
        !workout.isOwnEntry || workout.clientRecordId == null || repository.routeGapsFor(workout) == expected

    fun refreshMarkers() {
        val state = _uiState.value
        val workout = state.workout ?: return
        if (state.isLoading || markerRepository == null || !workout.isOwnEntry) return
        markerRefreshCoordinator.launch(viewModelScope) refresh@{
            val markers = runCatchingCancellable { loadMarkers(workout) }.getOrNull() ?: return@refresh
            if (isCurrent) _uiState.update { if (it.workout?.id == workout.id) it.copy(markers = markers) else it }
        }
    }

    /** The recording marks of [workout], looked up by id and then by client id. */
    private suspend fun loadMarkers(workout: ExerciseData): List<ActivityRecordingMarker> = withContext(dispatchers.io) {
        val repository = markerRepository ?: return@withContext emptyList()
        if (!workout.isOwnEntry) return@withContext repository.markersForActivity(workout.id).map { it.copy(photoId = null) }
        val markers = repository.markersForActivity(workout.id, workout.clientRecordId)
        repository.recoverPhotoFiles()
        markers
    }

    /** The saved CoMaps guidance of [workout], looked up like the markers are. */
    private fun loadCoMapsSamples(workout: ExerciseData): List<CoMapsNavigationSnapshot> =
        coMapsNavigationRepository?.loadSamples(workout.id).orEmpty()
            .ifEmpty {
                workout.clientRecordId
                    ?.let { coMapsNavigationRepository?.loadSamples(it) }
                    .orEmpty()
            }

    /** The zones' observed maximum and resting rate; nothing without a heart repository. Two aggregate reads. */
    private suspend fun loadZoneHeartRates(workout: ExerciseData): ZoneHeartRates = coroutineScope {
        val heartRepository = heartRepository ?: return@coroutineScope ZoneHeartRates()
        val observed = async { heartRepository.loadObservedMaxHeartRate(workout.endTime)?.toInt() }
        val resting = async {
            heartRepository.loadRestingHeartRate(workout.endTime.atZone(ZoneId.systemDefault()).toLocalDate())?.toInt()
        }
        ZoneHeartRates(observed.await(), resting.await())
    }

    /** The recovery reading, or null without a stop mark, in which case no read is issued. */
    private suspend fun loadHeartRateRecovery(workout: ExerciseData, observedMaxBpm: Int?): HeartRateRecoveryReading? {
        val heartRepository = heartRepository ?: return null
        val window = heartRateRecoveryWindowFor(workout) ?: return null
        val samples = heartRepository.loadHeartRateSamples(window.readStart, window.readEnd)
        val profile = bodyProfilePreferences.bodyProfile()
        return calculateHeartRateRecovery(
            recoveryStart = window.recoveryStart,
            samples = samples,
            restingHeartRateBpm = profile.restingHeartRateBpm,
            ageYears = profile.ageYears(),
            // The same year-long observed maximum as the recovery screen, up to this workout.
            observedMaxHeartRateBpm = observedMaxBpm,
            explicitMaxHeartRateBpm = profile.maxHeartRateBpm,
            sex = profile.sex,
        )
    }

    private fun currentSplitDistanceMeters(): Double =
        ActivitySplitDistance.normalize(
            splitPreferences.activitySplitDistanceMeters,
        )

    /** Re-cuts the splits when the preference changes. A state update only. */
    private fun observeSplitDistance() {
        viewModelScope.launch {
            splitPreferences.activitySplitDistanceMetersFlow.collect { meters ->
                val normalized = ActivitySplitDistance.normalize(meters)
                // Set only over the state it was cut from: when a write came between (a load, the
                // comparison), cut again from that one.
                do {
                    val state = _uiState.value
                    if (state.splitDistanceMeters == normalized && state.workout == null) return@collect
                    val recut = withContext(dispatchers.default) { state.withSplitsCutAt(normalized) }
                } while (!_uiState.compareAndSet(state, recut))
            }
        }
    }

    /** The state with its splits re-cut at [splitDistanceMeters], and the insights read from them. */
    private fun ActivityDetailUiState.withSplitsCutAt(
        splitDistanceMeters: Double,
    ): ActivityDetailUiState {
        val workout = workout
        val gaps = routeGaps
        if (workout == null || gaps == null) return copy(
            splitDistanceMeters = splitDistanceMeters,
            splits = ActivitySplits.none(),
            slowestSplitPaceSeconds = null,
            fastestSplitPaceSeconds = null,
            splitSpeedTrace = null,
        )
        val routePoints = workout.route
            .takeIf { it.status == ExerciseRouteStatus.DATA }
            ?.points
            .orEmpty()
        val splits = buildActivitySplitsWithoutPauseBridges(
            workout = workout,
            routePoints = routePoints,
            speedSamples = speedSamples,
            heartRateSamples = heartRateSamples,
            splitDistanceMeters = splitDistanceMeters,
            routeGaps = gaps,
        )
        return copy(
            splitDistanceMeters = splitDistanceMeters,
            splits = splits,
            slowestSplitPaceSeconds = slowestSplitPaceSeconds(splits),
            fastestSplitPaceSeconds = fastestSplitPaceSeconds(splits),
            splitSpeedTrace = splitSpeedTrace(recordedSpeed = speedSamples, splits = splits),
        ).withInsights()
    }
}

/**
 * The state with its insights read again from its splits, zones and comparison. The workout is the
 * sample-backfilled one, so its cadence is there when the session's own aggregate was missing.
 */
private fun ActivityDetailUiState.withInsights(): ActivityDetailUiState {
    val workout = workout ?: return copy(insights = emptyList())
    return copy(
        insights = workoutInsights(
            // The pacing sentences and tips speak of running.
            splits = if (workout.isRun()) splits else ActivitySplits.none(),
            zoneTime = heartRateZones,
            comparison = comparison,
            runCadenceSpm = workout.averageStepsCadenceRate?.takeIf { workout.isRun() },
            impactAsymmetryPercent = runDynamics?.summary?.impactAsymmetryPercent,
        ),
    )
}

/**
 * What the zones' basis reads besides the profile: the year's observed maximum up
 * to the workout, and the resting rate of its day, which only judges whether that
 * maximum is believable. The same two inputs OpenWatch's zone sync reads.
 */
private data class ZoneHeartRates(val observedMaxBpm: Int? = null, val nightRestingBpm: Int? = null)

/** The time in each zone: on the user's own limits when set, else on the profile's basis. Null when there is neither. */
private fun heartRateZoneTime(
    samples: List<HeartRateSample>,
    profile: BodyProfile,
    calibration: BodyEnergyCalibration,
    heartRates: ZoneHeartRates,
): ActivityHeartRateZoneTime? {
    if (samples.size < 2) return null
    val manual = calibration.manualZoneThresholdsBpm.takeIf { calibration.useManualZones }
    val basis = HeartRateZoneBasis.of(
        profile,
        observedMaxBpm = heartRates.observedMaxBpm,
        nightRestingBpm = heartRates.nightRestingBpm,
    )
    val bounds = HeartRateZones.boundsOf(manual, basis) ?: return null
    return ActivityHeartRateZoneTime(bounds, HeartRateZones.timeInZones(samples, bounds.lowerBpm))
}

/** How many earlier workouts like this one the comparison's mean is taken over. */
private const val COMPARED_WORKOUTS = 8

/** How many earlier workouts of the type are read in full to find [COMPARED_WORKOUTS] of a like size. */
private const val COMPARISON_CANDIDATES = 16

/** How long after a session a VO2 max still belongs to it: a watch writes it as the workout is saved. */
private val VO2_MAX_AFTER: Duration = Duration.ofMinutes(30)

private fun ExerciseData.isRun(): Boolean =
    exerciseType == ExerciseSessionRecord.EXERCISE_TYPE_RUNNING ||
        exerciseType == ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL
