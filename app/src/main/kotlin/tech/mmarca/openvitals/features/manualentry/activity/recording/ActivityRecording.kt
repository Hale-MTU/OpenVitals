package tech.mmarca.openvitals.features.manualentry.activity.recording

import tech.mmarca.openvitals.domain.preferences.UnitQuantity
import tech.mmarca.openvitals.domain.preferences.UnitSystem
import tech.mmarca.openvitals.features.manualentry.*
import tech.mmarca.openvitals.features.manualentry.activity.*
import tech.mmarca.openvitals.features.manualentry.activity.recording.*
import tech.mmarca.openvitals.features.manualentry.activity.routeimport.*
import tech.mmarca.openvitals.features.manualentry.body.*
import tech.mmarca.openvitals.features.manualentry.hydration.*
import tech.mmarca.openvitals.features.manualentry.mindfulness.*
import tech.mmarca.openvitals.features.manualentry.vitals.*

import android.annotation.SuppressLint
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.location.altitude.AltitudeConverter
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.ToneGenerator
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.content.ContextCompat
import androidx.health.connect.client.records.ExerciseSessionRecord
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Duration
import java.time.Instant
import tech.mmarca.openvitals.domain.model.BleHeartRateSample
import java.util.Base64
import java.util.UUID
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.comaps.CoMapsGuidanceFeed
import tech.mmarca.openvitals.core.performance.runCatchingCancellable
import tech.mmarca.openvitals.core.presentation.ScreenErrorHandler
import tech.mmarca.openvitals.data.repository.PreferencesRepository
import tech.mmarca.openvitals.data.repository.contract.CoMapsNavigationRepository
import tech.mmarca.openvitals.domain.model.CoMapsNavigationSnapshot
import tech.mmarca.openvitals.domain.model.CoMapsNavigationState
import tech.mmarca.openvitals.domain.model.CoMapsRoutePolyline
import tech.mmarca.openvitals.domain.model.sensorCapabilitiesForExercise
import tech.mmarca.healthcalculations.model.ActivityRecordingLap
import tech.mmarca.openvitals.domain.model.ActivityRecordingMarker
import tech.mmarca.openvitals.domain.model.ActivityRecordingMarkerType
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.openvitals.domain.model.BleRecordingMetrics
import tech.mmarca.openvitals.domain.model.BleRecordingSampleBuffer
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingDashboardLayout
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingPreferences
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingStartMode
import tech.mmarca.openvitals.domain.preferences.RecordingVoiceField
import tech.mmarca.openvitals.domain.model.PlannedExerciseData
import tech.mmarca.openvitals.features.workoutplans.toPlanRunSteps
import tech.mmarca.openvitals.sensors.ble.BleSensorCoordinator
import tech.mmarca.healthcalculations.insights.activityRecordingRouteDistanceMeters

@Singleton
class ActivityRecordingController @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val preferencesRepository: PreferencesRepository,
    private val bleSensorCoordinator: BleSensorCoordinator,
    private val coMapsNavigationRepository: CoMapsNavigationRepository,
    private val coMapsGuidanceFeed: CoMapsGuidanceFeed,
    private val recordingStore: ActivityRecordingStore = ActivityRecordingStore(context),
) {
    private val persistenceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * The one place the state is written from: the main thread. Every write is "read the
     * state, copy it, put it back", which loses an update when two threads do it at once.
     * The timers used to fire on Dispatchers.IO and a GPS fix landed on the location
     * executor, both racing the main thread's own writes. A lost update there is a lost
     * route point or a rest that never ends.
     */
    private val stateScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val locationProcessingDispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val locationProcessingScope = CoroutineScope(SupervisorJob() + locationProcessingDispatcher)
    private val altitudeConverter = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        AltitudeConverter()
    } else {
        null
    }
    private val _state = MutableStateFlow(recordingStore.restore())
    private var recordingGeneration = 0L
    private var finishWrite: Deferred<ActivityRecordingSnapshot?>? = null
    private var pendingFinish: PendingRecordingFinish? = null
    private var finishedSnapshot: ActivityRecordingSnapshot? = null
    private var gpsFixAfterElapsedNanos: Long? = null
    internal var pauseGeneration = UUID.randomUUID().mostSignificantBits
        private set
    private val motionPause = ActivityRecordingMotionPause()
    private val inactivityFinish = ActivityRecordingMotionPause()
    private var startGate: ActivityRecordingStartGate? = null
    private var recordingServiceActive = false
    internal var voiceAnnouncer: ActivityRecordingVoiceAnnouncer? = null
    private val _speechSilenced = MutableStateFlow(false)
    internal val speechSilenced = _speechSilenced.asStateFlow()
    internal fun setSpeechSilenced(silenced: Boolean) { _speechSilenced.value = silenced }
    internal fun resumeSpokenCues() { voiceAnnouncer?.resume() }
    private var initialPlanSpeech: ActivityPlanRunStep? = null
    internal fun voiceSamples(): BleRecordingSampleBuffer = bleSensorCoordinator.currentSampleBuffer()
    internal var controlToken: Long = UUID.randomUUID().mostSignificantBits
        private set
    /** The wheel sensor's last total and the recording it was read in. */
    private var wheelReading: Pair<Long, Double>? = null
    private var restCompletionJob: Job? = null
    private var planStepJob: Job? = null
    val state: StateFlow<ActivityRecordingState> = _state.asStateFlow()

    private val coMapsPrestartWatchRequested = MutableStateFlow(false)

    private val coMapsWatch = CoMapsRecordingWatch(
        repository = coMapsNavigationRepository,
        feed = coMapsGuidanceFeed,
        scope = stateScope,
        isEnabled = {
            preferencesRepository.activityRecordingPreferences().coMapsNavigationContextEnabled
        },
        isSavingEnabled = {
            preferencesRepository.activityRecordingPreferences().saveCoMapsNavigationContext
        },
        isPrestartWatchRequested = { coMapsPrestartWatchRequested.value },
    )

    /** Live CoMaps guidance, Disabled whenever the watch is not running. */
    val coMapsNavigation: StateFlow<CoMapsNavigationState> = coMapsWatch.navigation

    /** The route CoMaps is guiding along, never persisted. */
    val coMapsRoute: StateFlow<CoMapsRoutePolyline?> = coMapsWatch.route

    init {
        scheduleRestCompletion(_state.value)
        schedulePlanStepCompletion(_state.value)
        bleSensorCoordinator.metrics
            .onEach { metrics -> acceptBleMetrics(metrics) }
            .launchIn(stateScope)
        state
            .onEach { recording -> coMapsWatch.sync(recording) }
            .launchIn(stateScope)
        coMapsPrestartWatchRequested
            .onEach { coMapsWatch.sync(_state.value) }
            .launchIn(stateScope)
    }

    /** Re-reads guidance after a permission grant. */
    fun refreshCoMapsGuidance() {
        coMapsWatch.refresh()
    }

    /** Hands the map to CoMaps so the user can plan a route on it. */
    fun planInCoMaps() {
        val point = _state.value.points.lastOrNull()
        coMapsNavigationRepository.launchForPlanning(point?.latitude, point?.longitude)
    }

    /** The flavour-specific CoMaps permission to request, null without a CoMaps installed. */
    fun coMapsPermissionName(): String? = coMapsNavigationRepository.permissionName()

    /** Armed by the pre-start screen only. Lets a route set in CoMaps auto-start the recording. */
    fun setCoMapsPrestartWatch(active: Boolean) {
        coMapsPrestartWatchRequested.value = active
    }

    /** Whether a recording start should ask for the Bluetooth grant. */
    fun hasSavedBleSensors(): Boolean = bleSensorCoordinator.hasSavedSensors()

    fun startRecording(activityType: ActivityEntryType, initialFix: Location?): Boolean =
        startRecording(activityType, initialFix, repetitionRestSeconds = 0L)

    /** The goal for the next start; taken by one that starts, and kept by one that fails, as its chip still shows it. */
    var pendingGoal: String? = null

    fun startRecording(
        activityType: ActivityEntryType,
        initialFix: Location?,
        repetitionRestSeconds: Long,
        withoutGps: Boolean = false,
    ): Boolean {
        val goal = pendingGoal
        val started = startRecordingOf(activityType, initialFix, repetitionRestSeconds, withoutGps)
        if (started) {
            pendingGoal = null
            if (goal != null) updateAndPersist(_state.value.copy(goal = goal))
        }
        return started
    }

    private fun startRecordingOf(
        activityType: ActivityEntryType,
        initialFix: Location?,
        repetitionRestSeconds: Long,
        withoutGps: Boolean,
    ): Boolean =
        if (activityType.supportsGpsRoute && !withoutGps) {
            val mode = preferencesRepository.activityRecordingPreferences().gpsStartMode
            if (mode == ActivityRecordingStartMode.Manual) {
                startGpsRecording(activityType, initialFix)
            } else {
                armGpsRecording(activityType, mode)
            }
        } else if (activityType.supportsGpsRoute && withoutGps) {
            startTimedRecording(activityType)
        } else if (activityType.isRepetitionLike) {
            startRepetitionRecording(activityType, repetitionRestSeconds)
        } else if (activityType.recordingSensor == ActivityRecordingSensor.BLE) {
            startTimedRecording(activityType)
        } else {
            updateAndPersist(
                _state.value.copy(
                    errorMessage = context.getString(R.string.activity_recording_error_unsupported_type),
                )
            )
            false
        }

    fun startRecording(exerciseType: Int, initialFix: Location?): Boolean {
        val activityType = DefaultActivityEntryTypes.firstOrNull { it.exerciseType == exerciseType && it.supportsGpsRoute }
            ?: return false
        return startRecording(activityType, initialFix)
    }

    fun prepareRecordingDashboard(activityType: ActivityEntryType) {
        if (!canStartRecording()) return
        val recordingKind = activityType.recordingKind()
        persistenceScope.coroutineContext.cancelChildren()
        cancelTimers()
        recordingGeneration += 1
        updateAndPersist(
            ActivityRecordingState(
                status = ActivityRecordingStatus.IDLE,
                recordingKind = recordingKind,
                activityTypeId = activityType.id,
                customSport = activityType.customSport,
                exerciseType = activityType.exerciseType,
                dashboardLayout = preferencesRepository.activityRecordingDashboardLayout(activityType.id),
            ),
        )
        previewBleConnections(activityType.exerciseType)
    }

    internal val layoutLibrary = RecordingLayoutLibrary(preferencesRepository)

    fun updateDashboardLayout(layout: ActivityRecordingDashboardLayout) {
        val current = _state.value
        val typeId = current.activityTypeId ?: return
        val activityTypeId = if (current.recordingKind == ActivityRecordingKind.TIMED) current.resolvedActivityType()?.timedDashboardKey() ?: typeId else typeId
        if (current.status == ActivityRecordingStatus.RECORDING) return
        val normalized = layout.normalized()
        preferencesRepository.setActivityRecordingDashboardLayout(activityTypeId, normalized)
        updateAndPersist(current.copy(dashboardLayout = normalized, errorMessage = null))
    }

    fun clearPreparedRecording() {
        if (!canStartRecording()) return
        clearRecording()
    }

    internal fun hasUnreviewedRecording(): Boolean = recordingStore.hasUnreviewedRecording()

    private fun canStartRecording(): Boolean = _state.value.let {
        !it.isActive && it.finishStatus == null && !recordingStore.hasUnreviewedRecording()
    }

    private fun armGpsRecording(
        activityType: ActivityEntryType,
        mode: ActivityRecordingStartMode,
    ): Boolean = run {
        if (!canStartRecording()) return@run false
        context.motionResumeRejection()?.let {
            reportRecordingError(context.getString(it))
            return@run false
        }
        val gate = ActivityRecordingStartGate(mode, SystemClock.elapsedRealtime())
        val preferences = preferencesRepository.activityRecordingPreferences()
        controlToken += 1
        startGate = gate
        recordingStore.startArmed = true
        _state.value = ActivityRecordingState(
            activityTypeId = activityType.id,
            customSport = activityType.customSport,
            exerciseType = activityType.exerciseType,
            keepScreenOnDuringRecording = preferences.keepScreenOnDuringRecording,
            dashboardLayout = preferencesRepository.activityRecordingDashboardLayout(activityType.id),
            bleDeviceStatuses = _state.value.bleDeviceStatuses,
            armedStartMode = gate.mode,
            startCountdownUntilMillis = gate.countdownUntilMillis ?: 0L,
        )
        runCatching {
            // There is no foreground-start deadline if the user cancels or the slot is lost before promotion.
            context.startService(ActivityRecordingService.intent(context, ActivityRecordingService.ActionStart)) != null
        }.getOrDefault(false).also { started ->
            if (!started) cancelArmedStart(R.string.activity_recording_error_service)
        }
    }

    internal fun cancelArmedStart(errorRes: Int? = null) {
        if (startGate == null) return
        startGate = null
        recordingStore.startArmed = false
        _state.value = _state.value.copy(
            armedStartMode = null,
            startCountdownUntilMillis = 0L,
            errorMessage = errorRes?.let { context.getString(it) },
        )
        stopRecordingService()
    }

    internal fun expireArmedStart() {
        if (startGate?.expired(SystemClock.elapsedRealtime()) == true) {
            cancelArmedStart(R.string.recording_start_expired)
        }
    }

    private fun observeArmedStart(location: Location) {
        val gate = startGate ?: return
        val elapsed = SystemClock.elapsedRealtime()
        if (gate.expired(elapsed)) {
            cancelArmedStart(R.string.recording_start_expired)
            return
        }
        if (!recordingServiceActive) return
        val armed = _state.value
        val now = Instant.now()
        val quality = location.activityGpsFixQuality(
            now = now,
            requiredAccuracyMeters = preferencesRepository.recordingPreferencesFor(armed.activityTypeId).requiredGpsAccuracyMeters.toDouble(),
        )
        val fresh = location.freshStartFixMillis(quality, now)
        val motion = if (fresh == null) null else location.recordingMotionFix(quality, now, elapsed)
        if (!gate.accepts(elapsed, fresh, motion)) return
        // This is the already-running service, not a second start from the background.
        val type = armed.resolvedActivityType() ?: return
        context.motionResumeRejection()?.let {
            cancelArmedStart(it)
            return
        }
        val started = run {
            if (recordingStore.hasUnreviewedRecording()) return@run false
            beginGpsRecording(type, location, quality, now)
            true
        }
        if (!started) cancelArmedStart(R.string.activity_recording_error_service)
    }

    private fun refuseIfForegroundBusy(): Boolean {
        if (context.recordingForegroundSlotAvailable()) return false
        reportRecordingError(context.getString(R.string.activity_recording_error_service))
        return true
    }

    internal fun startGpsRecording(
        activityType: ActivityEntryType,
        initialFix: Location?,
        now: Instant = Instant.ofEpochMilli(System.currentTimeMillis()),
    ): Boolean = run {
        if (!canStartRecording() || refuseIfForegroundBusy()) return@run false
        val recordingPreferences = preferencesRepository.recordingPreferencesFor(activityType.id)
        if (!hasPreciseLocationPermission(context)) {
            updateAndPersist(
                _state.value.copy(
                    errorMessage = context.getString(R.string.activity_recording_error_precise_location_permission),
                )
            )
            return@run false
        }
        if (!hasNotificationPermission(context)) {
            updateAndPersist(
                _state.value.copy(
                    errorMessage = context.getString(R.string.activity_recording_error_notification_permission),
                )
            )
            return@run false
        }
        val lockedFix = initialFix?.takeIf { it.time > 0L }
        val initialFixQuality = lockedFix?.activityGpsFixQuality(
            now = now,
            requiredAccuracyMeters = recordingPreferences.requiredGpsAccuracyMeters.toDouble(),
        )
        val fixTime = initialFixQuality?.locationTime
        if (lockedFix == null || initialFixQuality?.isPrecise != true || fixTime == null || fixTime.isAfter(now)) {
            updateAndPersist(
                _state.value.copy(
                    errorMessage = context.getString(R.string.activity_recording_error_waiting_for_gps),
                )
            )
            return@run false
        }

        beginGpsRecording(activityType, lockedFix, initialFixQuality, now)
        requestRecordingForegroundService()
        true
    }

    private fun beginGpsRecording(
        activityType: ActivityEntryType,
        lockedFix: Location,
        initialFixQuality: ActivityGpsFixQuality,
        now: Instant,
    ) {
        val recordingPreferences = preferencesRepository.activityRecordingPreferences()
        val dashboardLayout = preferencesRepository.activityRecordingDashboardLayout(activityType.id)
        val fixTime = checkNotNull(initialFixQuality.locationTime)
        startGate = null
        recordingStore.startArmed = false
        persistenceScope.coroutineContext.cancelChildren()
        cancelTimers()
        recordingStore.clear()
        recordingGeneration += 1
        controlToken += 1
        gpsFixAfterElapsedNanos = null
        resetRecordingMotionEvidence()
        val motionPauseEnabled = recordingPreferences.motionPauseEnabled && supportsRecordingMotionPause(activityType.exerciseType)
        val initialPoint = lockedFix.toRoutePoint(fixTime)
        updateAndPersist(
            ActivityRecordingState(
                status = ActivityRecordingStatus.RECORDING,
                // A goal chosen before a countdown or GPS wait is kept by the armed state.
                goal = _state.value.goal,
                recordingKind = ActivityRecordingKind.GPS_ROUTE,
                activityTypeId = activityType.id,
                customSport = activityType.customSport,
                exerciseType = activityType.exerciseType,
                startTime = now,
                gpsStatus = ActivityGpsStatus.FIX,
                keepScreenOnDuringRecording = recordingPreferences.keepScreenOnDuringRecording,
                autoIdleEnabled = recordingPreferences.autoIdleEnabled && !motionPauseEnabled,
                autoIdleTimeoutMillis = recordingPreferences.autoIdleTimeoutSeconds * 1_000L,
                motionPauseEnabled = motionPauseEnabled,
                inactivityFinishMinutes = recordingPreferences.inactivityFinishMinutes?.takeIf {
                    supportsRecordingMotionPause(activityType.exerciseType)
                },
                lastMovementAt = now,
                lastAccuracyMeters = initialFixQuality.accuracyMeters,
                lastLocationTime = fixTime,
                latestUiPoint = initialPoint,
                dashboardLayout = dashboardLayout,
            ),
        )
        // A pre-tap fix can show position, but the stored route must be inside the workout.
        if (!fixTime.isBefore(now)) acceptRouteLocation(lockedFix)
        bleSensorCoordinator.startRecording(sensorCapabilitiesForExercise(activityType.exerciseType))
        acceptBleMetrics(bleSensorCoordinator.metrics.value)
    }

    /** Walks a plan inside a repetition recording. The cursor rides in the state and survives a kill. */
    fun startPlanRecording(plan: PlannedExerciseData, activityType: ActivityEntryType): Boolean {
        val steps = plan.toPlanRunSteps(localizedTitle = { context.getString(it.labelRes) })
        if (steps.isEmpty()) {
            updateAndPersist(
                _state.value.copy(errorMessage = context.getString(R.string.activity_recording_error_plan_empty)),
            )
            return false
        }
        val started = startRepetitionRecording(
            activityType = activityType,
            repetitionRestSeconds = steps.first().restSeconds,
            planSeed = PlanSeed(plan.id, plan.title, steps),
        )
        if (started) {
            if (voiceAnnouncer == null) initialPlanSpeech = steps.first()
            cuePlanStep(steps.first(), withBell = true)
        }
        return started
    }

    private data class PlanSeed(val id: String, val title: String?, val steps: List<ActivityPlanRunStep>)

    private fun startRepetitionRecording(
        activityType: ActivityEntryType,
        repetitionRestSeconds: Long,
        planSeed: PlanSeed? = null,
    ): Boolean = run {
        if (!canStartRecording() || refuseIfForegroundBusy()) return@run false
        if (!hasNotificationPermission(context)) {
            updateAndPersist(
                _state.value.copy(
                    errorMessage = context.getString(R.string.activity_recording_error_notification_permission),
                )
            )
            return@run false
        }

        val now = Instant.now()
        val recordingPreferences = preferencesRepository.activityRecordingPreferences()
        val dashboardLayout = preferencesRepository.activityRecordingDashboardLayout(activityType.id)
        persistenceScope.coroutineContext.cancelChildren()
        cancelTimers()
        recordingStore.clear()
        recordingGeneration += 1
        controlToken += 1
        updateAndPersist(
            ActivityRecordingState(
                status = ActivityRecordingStatus.RECORDING,
                recordingKind = ActivityRecordingKind.REPETITION,
                activityTypeId = activityType.id,
                customSport = activityType.customSport,
                exerciseType = activityType.exerciseType,
                startTime = now,
                // A plan run is read from the floor; a dark screen leaves only the bell.
                keepScreenOnDuringRecording = recordingPreferences.keepScreenOnDuringRecording || planSeed != null,
                currentSetStartedAt = now,
                repetitionRestSeconds = repetitionRestSeconds.coerceAtLeast(0L),
                planId = planSeed?.id,
                planTitle = planSeed?.title,
                planSteps = planSeed?.steps.orEmpty(),
                planStepIndex = 0,
                dashboardLayout = dashboardLayout,
            ),
            replaceRoutePoints = true,
        )
        bleSensorCoordinator.startRecording(sensorCapabilitiesForExercise(activityType.exerciseType))
        acceptBleMetrics(bleSensorCoordinator.metrics.value)
        requestRecordingForegroundService()
        true
    }

    private fun startTimedRecording(
        activityType: ActivityEntryType,
    ): Boolean = run {
        if (!canStartRecording() || refuseIfForegroundBusy()) return@run false
        if (!hasNotificationPermission(context)) {
            updateAndPersist(
                _state.value.copy(
                    errorMessage = context.getString(R.string.activity_recording_error_notification_permission),
                )
            )
            return@run false
        }

        val now = Instant.now()
        val recordingPreferences = preferencesRepository.activityRecordingPreferences()
        val dashboardLayout = preferencesRepository.activityRecordingDashboardLayout(activityType.timedDashboardKey())
        persistenceScope.coroutineContext.cancelChildren()
        cancelTimers()
        recordingStore.clear()
        recordingGeneration += 1
        controlToken += 1
        updateAndPersist(
            ActivityRecordingState(
                status = ActivityRecordingStatus.RECORDING,
                recordingKind = ActivityRecordingKind.TIMED,
                activityTypeId = activityType.id,
                customSport = activityType.customSport,
                exerciseType = activityType.exerciseType,
                startTime = now,
                keepScreenOnDuringRecording = recordingPreferences.keepScreenOnDuringRecording,
                dashboardLayout = dashboardLayout,
            ),
            replaceRoutePoints = true,
        )
        bleSensorCoordinator.startRecording(sensorCapabilitiesForExercise(activityType.exerciseType))
        acceptBleMetrics(bleSensorCoordinator.metrics.value)
        requestRecordingForegroundService()
        true
    }

    // Heart-rate recovery test: a timed recording with a protocol over it.
    // Warm up, go hard, then stop dead. The recorded abrupt stop is the point.

    private var hrrPhaseJob: Job? = null

    /** Consecutive samples at or above the target. One spurious reading must not end the effort. */
    private var hrrTargetHits = 0

    /** Starts a guided recovery test: warm up, go hard, stop dead. */
    fun startHeartRateRecoveryTest(
        activityType: ActivityEntryType,
        config: HeartRateRecoveryTestConfig,
    ): Boolean {
        if (!startTimedRecording(activityType)) return false
        hrrTargetHits = 0
        updateAndPersist(
            _state.value.copy(
                hrrPhase = if (config.warmupSeconds > 0) {
                    ActivityRecordingHrrPhase.WARMUP
                } else {
                    ActivityRecordingHrrPhase.EFFORT
                },
                hrrConfig = config,
            )
        )
        scheduleHrrPhase(_state.value)
        return true
    }

    /** Ends the effort and starts the recovery now. Always available during the effort. */
    fun endHeartRateRecoveryEffort() {
        val current = _state.value
        if (current.hrrPhase != ActivityRecordingHrrPhase.WARMUP &&
            current.hrrPhase != ActivityRecordingHrrPhase.EFFORT
        ) {
            return
        }
        enterHrrRecovery(current)
    }

    /** Stamps the stop before the cue fires, so a slow speech engine cannot delay the clock. */
    private fun enterHrrRecovery(current: ActivityRecordingState) {
        hrrTargetHits = 0
        updateAndPersist(
            current.copy(
                hrrPhase = ActivityRecordingHrrPhase.RECOVERY,
                hrrEffortEndedAt = Instant.now(),
            )
        )
        cueHrr(context.getString(R.string.activity_recording_hrr_cue_slow_down))
        scheduleHrrPhase(_state.value)
    }

    private fun scheduleHrrPhase(state: ActivityRecordingState) {
        hrrPhaseJob?.cancel()
        hrrPhaseJob = null

        val deadline = when (state.hrrPhase) {
            ActivityRecordingHrrPhase.WARMUP ->
                state.startTime?.plusSeconds(state.hrrConfig.warmupSeconds.toLong())
            ActivityRecordingHrrPhase.RECOVERY ->
                state.hrrEffortEndedAt?.plusSeconds(state.hrrConfig.recoverySeconds.toLong())
            // The effort has no deadline, and COMPLETE is the end.
            else -> null
        } ?: return

        val delayMillis = Duration.between(Instant.now(), deadline).toMillis().coerceAtLeast(0L)
        val scheduledPhase = state.hrrPhase
        val scheduledEffortEnd = state.hrrEffortEndedAt

        hrrPhaseJob = stateScope.launch {
            delay(delayMillis)
            val current = _state.value
            // A timer for a test that has already moved on must do nothing.
            if (current.hrrPhase != scheduledPhase || current.hrrEffortEndedAt != scheduledEffortEnd) {
                return@launch
            }
            hrrPhaseJob = null

            if (scheduledPhase == ActivityRecordingHrrPhase.WARMUP) {
                updateAndPersist(current.copy(hrrPhase = ActivityRecordingHrrPhase.EFFORT))
                cueHrr(context.getString(R.string.activity_recording_hrr_cue_effort))
            } else if (scheduledPhase == ActivityRecordingHrrPhase.RECOVERY) {
                // Not auto-finished: the rest segment runs to the session end, so a
                // slow save cannot break the measurement.
                updateAndPersist(current.copy(hrrPhase = ActivityRecordingHrrPhase.COMPLETE))
                cueHrr(context.getString(R.string.activity_recording_hrr_cue_complete))
            }
        }
    }

    /** Ends the effort when the heart rate reaches the target, if one was set. */
    private fun maybeEndHrrEffortOnTarget(state: ActivityRecordingState) {
        if (state.hrrPhase != ActivityRecordingHrrPhase.EFFORT) {
            hrrTargetHits = 0
            return
        }
        val target = state.hrrConfig.targetHeartRateBpm ?: return
        val bpm = state.currentHeartRateBpm ?: return
        if (bpm < target) {
            hrrTargetHits = 0
            return
        }
        hrrTargetHits += 1
        if (hrrTargetHits >= HrrTargetHitsToEndEffort) {
            enterHrrRecovery(state)
        }
    }

    /**
     * Keep the bell and hard buzz even if system speech is off.
     */
    private fun cueHrr(text: String) {
        playBell()
        voiceAnnouncer?.cue { text }
        vibrate(HrrCueVibrationMillis)
    }

    private fun spokenWeightUnit(): UnitSystem =
        preferencesRepository.unitOverride(UnitQuantity.WEIGHT) ?: preferencesRepository.unitSystem

    /** A plan step change: the rest bell, a short buzz, and the next step spoken if voice is on. */
    private fun cuePlanStep(step: ActivityPlanRunStep, withBell: Boolean) {
        if (withBell) playRestTimerBellIfEnabled()
        vibrate(PlanStepCueVibrationMillis)
        speakPlanStep(step)
    }

    internal fun recordingVoiceReady() {
        val step = initialPlanSpeech
        initialPlanSpeech = null
        if (step != null && _state.value.currentPlanStep == step) speakPlanStep(step)
    }

    private fun speakPlanStep(step: ActivityPlanRunStep) {
        voiceAnnouncer?.cue {
            val current = _state.value
            if (current.currentPlanStep != step || current.status != ActivityRecordingStatus.RECORDING) return@cue null
            val progress = context.getString(R.string.activity_recording_plan_cue_next, step.spokenGoal(context, spokenWeightUnit()))
            val bpm = if (RecordingVoiceField.HEART_RATE in preferencesRepository.activityRecordingPreferences().voice.fields) {
                current.voiceHeartRate(Instant.now(), voiceSamples())
            } else null
            if (bpm == null) progress else "$progress. ${context.getString(R.string.activity_recording_plan_cue_heart_rate, bpm)}"
        }
    }

    private var restCountdownJob: Job? = null

    /** One beep per second for the last [RestCountdownSeconds] of a rest. Same gate as the bell. */
    private fun scheduleRestCountdown(state: ActivityRecordingState) {
        restCountdownJob?.cancel()
        restCountdownJob = null
        if (!state.isPlanRun) return
        val restEnd = state.restEndTime() ?: return
        val scheduledStart = state.restStartedAt
        restCountdownJob = stateScope.launch {
            for (secondsLeft in RestCountdownSeconds downTo 1L) {
                val delayMillis = Duration.between(Instant.now(), restEnd.minusSeconds(secondsLeft)).toMillis()
                if (delayMillis < 0L) continue
                delay(delayMillis)
                val current = _state.value
                if (current.status != ActivityRecordingStatus.RESTING || current.restStartedAt != scheduledStart) return@launch
                if (preferencesRepository.activityRecordingPreferences().restTimerBellEnabled) playCountdownBeep()
                vibrate(CountdownVibrationMillis)
            }
        }
    }

    private fun playCountdownBeep() {
        runCatching {
            val tone = ToneGenerator(AudioManager.STREAM_MUSIC, CountdownBeepVolume)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP, CountdownBeepMillis)
            stateScope.launch {
                delay(CountdownBeepMillis.toLong() + 50L)
                runCatching { tone.release() }
            }
        }
    }

    private fun cuePlanRest(restSeconds: Long, next: ActivityPlanRunStep?, withBell: Boolean) {
        if (withBell) playRestTimerBellIfEnabled()
        vibrate(PlanStepCueVibrationMillis)
        voiceAnnouncer?.cue {
            val minutes = wholeMinutesOrNull(restSeconds)
            when {
                next != null && minutes != null -> context.resources.getQuantityString(
                    R.plurals.activity_recording_plan_cue_rest_minutes,
                    minutes.toInt(),
                    minutes,
                    next.spokenGoal(context, spokenWeightUnit()),
                )
                next != null -> context.getString(R.string.activity_recording_plan_cue_rest, restSeconds, next.spokenGoal(context, spokenWeightUnit()))
                minutes != null -> context.resources.getQuantityString(
                    R.plurals.activity_recording_plan_cue_rest_last_minutes,
                    minutes.toInt(),
                    minutes,
                )
                else -> context.getString(R.string.activity_recording_plan_cue_rest_last, restSeconds)
            }
        }
    }

    private fun cuePlanComplete() {
        playRestTimerBellIfEnabled()
        vibrate(PlanStepCueVibrationMillis)
        voiceAnnouncer?.cue { context.getString(R.string.activity_recording_plan_cue_complete) }
    }

    private fun vibrate(millis: Long) {
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE)
                    as VibratorManager
                manager.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            vibrator.vibrate(
                VibrationEffect.createOneShot(millis, VibrationEffect.DEFAULT_AMPLITUDE),
            )
        }
    }

    /** Connects the sensors the workout of [exerciseType] reads, so the setup card can show them. */
    fun previewBleConnections(exerciseType: Int) {
        if (_state.value.isActive) return
        bleSensorCoordinator.refreshConnections(sensorCapabilitiesForExercise(exerciseType))
        acceptBleMetrics(bleSensorCoordinator.metrics.value)
    }

    fun stopBlePreview() {
        if (_state.value.isActive) return
        bleSensorCoordinator.disconnectAll()
    }

    fun acceptBleMetrics(metrics: BleRecordingMetrics) {
        val current = _state.value
        acceptBleMetricsInternal(current, metrics)
        // Against the heart rate just taken.
        maybeEndHrrEffortOnTarget(_state.value)
    }

    private fun acceptBleMetricsInternal(current: ActivityRecordingState, metrics: BleRecordingMetrics) {
        // Tagged with the recording, so a new one never counts the wheel turns before its start.
        val previousWheelMeters = wheelReading?.takeIf { it.first == recordingGeneration }?.second
        wheelReading = metrics.cyclingDistanceMeters?.let { recordingGeneration to it }
        val next = current.withBleMetrics(metrics, previousWheelMeters)
        // BLE sensors re-emit unchanged values; do not re-serialize for them.
        if (next == current) return
        updateAndPersist(next, throttlePersist = true)
    }

    fun pauseRecording() = pauseRecording(ActivityRecordingPauseReason.MANUAL, Instant.now())

    private fun pauseRecording(reason: ActivityRecordingPauseReason, now: Instant) {
        val current = _state.value
        val next = current.pausedFor(reason, now)
        if (next == current) return
        motionPause.reset()
        if (reason == ActivityRecordingPauseReason.MANUAL) inactivityFinish.reset()
        pauseGeneration += 1
        updateAndPersist(next)
    }

    fun resumeRecording() {
        val state = _state.value
        if (state.status != ActivityRecordingStatus.PAUSED) return
        if (state.motionPauseEnabled) {
            context.requestMotionRecordingResume(pauseGeneration)?.let { reportRecordingError(context.getString(it)) }
        } else {
            if (state.canFinishAfterInactivity && !recordingServiceActive) {
                context.requestMotionRecordingResume(pauseGeneration)?.let { reportRecordingError(context.getString(it)) }
                return
            }
            resumeRecordingAt(Instant.now())
        }
    }

    internal fun resumeRecordingAt(now: Instant, confirmedFix: ActivityGpsFixQuality? = null) {
        val current = _state.value
        val next = current.resumedAt(now).let { resumed ->
            if (confirmedFix?.locationTime == null) resumed else resumed.withLocationMetadata(
                accuracyMeters = confirmedFix.accuracyMeters,
                locationTime = confirmedFix.locationTime,
                gpsStatus = ActivityGpsStatus.FIX,
            )
        }
        if (next == current) return
        resetRecordingMotionEvidence()
        pauseGeneration += 1
        if (current.motionPauseEnabled) wheelReading = null
        updateAndPersist(next)
    }

    fun addManualLap() {
        val current = _state.value
        if (!current.isActive || current.recordingKind != ActivityRecordingKind.GPS_ROUTE) return
        val start = current.manualLaps.maxByOrNull { it.endTime }?.endTime
            ?: current.startTime
            ?: return
        val end = Instant.now()
        if (!start.isBefore(end)) return
        val distanceMeters = activityRecordingRouteDistanceMeters(
            points = current.points,
            routeBreakIndexes = current.routeBreakIndexes,
            startTime = start,
            endTime = end,
        ).takeIf { it > 0.0 }
        updateAndPersist(
            current.copy(
                manualLaps = current.manualLaps + ActivityRecordingLap(
                    startTime = start,
                    endTime = end,
                    distanceMeters = distanceMeters,
                ),
                errorMessage = null,
            )
        )
    }

    internal fun allowsLocalControl(action: LocalRecordingAction): Boolean {
        val current = _state.value
        return when (action) {
            LocalRecordingAction.START -> canStartRecording() && context.recordingForegroundSlotAvailable()
            LocalRecordingAction.FINISH -> current.finishStatus == null && current.isActive && current.startTime != null
            LocalRecordingAction.MARKER -> localControlMarkerPoint() != null
        }
    }

    private fun localControlMarkerPoint(): ExerciseRoutePoint? = _state.value.let { current ->
        current.points.lastOrNull()?.takeIf {
            current.status == ActivityRecordingStatus.RECORDING && current.recordingKind == ActivityRecordingKind.GPS_ROUTE &&
                Duration.between(it.time, Instant.now()).toMillis() in 0L..MaxLocationAgeMillis
        }
    }

    internal fun addLocalControlMarker() {
        localControlMarkerPoint()?.let { addMarkerAt(_state.value, it) }
    }

    fun addMarker() {
        val current = _state.value
        if (!current.isActive || current.armedStartMode != null || current.recordingKind != ActivityRecordingKind.GPS_ROUTE) return
        val point = current.latestUiPoint ?: current.points.lastOrNull() ?: return
        addMarkerAt(current, point)
    }

    private fun addMarkerAt(current: ActivityRecordingState, point: ExerciseRoutePoint) {
        val start = current.startTime ?: return
        val markerTime = point.time.coerceIn(start, maxOf(start, Instant.now()))
        val markerNumber = current.markers.size + 1
        updateAndPersist(
            current.copy(
                markers = current.markers + ActivityRecordingMarker(
                    id = UUID.randomUUID().toString(),
                    time = markerTime,
                    latitude = point.latitude,
                    longitude = point.longitude,
                    altitudeMeters = point.altitudeMeters,
                    name = context.getString(R.string.activity_entry_recording_marker_default_name, markerNumber),
                    type = ActivityRecordingMarkerType.Generic.value,
                ),
                errorMessage = null,
            )
        )
    }

    fun updateMarker(marker: ActivityRecordingMarker) {
        val current = _state.value
        if (!current.isActive || current.recordingKind != ActivityRecordingKind.GPS_ROUTE) return
        updateAndPersist(
            current.copy(
                markers = current.markers.map { existing ->
                    if (existing.id == marker.id) marker else existing
                },
                errorMessage = null,
            )
        )
    }

    fun deleteMarker(markerId: String) {
        val current = _state.value
        if (!current.isActive || current.recordingKind != ActivityRecordingKind.GPS_ROUTE) return
        updateAndPersist(
            current.copy(
                markers = current.markers.filterNot { it.id == markerId },
                errorMessage = null,
            )
        )
    }

    fun discardRecording() {
        if (_state.value.finishStatus != null || recordingStore.hasUnreviewedRecording()) return
        if (startGate != null) {
            cancelArmedStart()
            return
        }
        bleSensorCoordinator.stopRecording()
        clearRecording()
        stopRecordingService()
    }

    suspend fun finishRecording(): ActivityRecordingSnapshot? = withContext(Dispatchers.Main.immediate) {
        // The recorder owns the write, not the screen that requested it.
        val write = finishWrite ?: stateScope.async(start = CoroutineStart.LAZY) { writeFinishedRecording() }
            .also { finishWrite = it }
        write.await()?.takeIf { it === finishedSnapshot }
    }

    private suspend fun writeFinishedRecording(): ActivityRecordingSnapshot? {
        try {
            val pending = pendingFinish ?: freezeRecording() ?: return null
            pendingFinish = pending
            voiceAnnouncer?.stopSpeech()
            _state.value = _state.value.copy(finishStatus = ActivityRecordingFinishStatus.WRITING)
            return runCatchingCancellable {
                // A running append must finish before replacing its file. Leave the live checkpoint
                // intact if the finished write fails before publishing its replacement.
                persistenceScope.coroutineContext[Job]!!.children.toList().joinAll()
                withContext(Dispatchers.IO) {
                    val (state, end, bleSamples, coMapsSamples) = pending
                    val snapshot = checkNotNull(state.finishedAt(end).toSnapshot(end, bleSamples, coMapsSamples))
                    recordingStore.storeFinished(state, end, bleSamples)
                    snapshot
                }
            }.fold(onSuccess = { snapshot ->
                pendingFinish = null
                finishedSnapshot = snapshot
                _state.value = ActivityRecordingState()
                snapshot
            }, onFailure = {
                ScreenErrorHandler.warn("ActivityRecording", "Unable to persist finished recording", it)
                _state.value = _state.value.copy(finishStatus = ActivityRecordingFinishStatus.FAILED)
                null
            }).also { stopRecordingService() }
        } finally {
            finishWrite = null
        }
    }

    private fun freezeRecording(): PendingRecordingFinish? {
        val current = _state.value
        if (!current.isActive || current.exerciseType == null) return null
        val start = current.startTime ?: return null
        val end = Instant.now().takeIf { it.isAfter(start) } ?: start.plusSeconds(1)
        val pending = PendingRecordingFinish(current, end, bleSensorCoordinator.stopRecording(), coMapsWatch.samples())
        resetRecording(ActivityRecordingFinishStatus.WRITING)
        return pending
    }

    private data class PendingRecordingFinish(
        val state: ActivityRecordingState,
        val end: Instant,
        val bleSamples: BleRecordingSampleBuffer,
        val coMapsSamples: List<CoMapsNavigationSnapshot>,
    )

    /** An unsaved finish survives process death; CoMaps guidance only survives in memory. */
    fun finishedRecording(): ActivityRecordingSnapshot? {
        val current = _state.value
        if (current.isActive || current.finishStatus != null) return null
        return finishedSnapshot
            ?: recordingStore.restoreFinished()?.let { it.state.toSnapshot(it.finishedAt, it.bleSamples, emptyList()) }
    }

    /** The entry was saved or the draft given up. */
    fun clearFinishedRecording() {
        if (_state.value.finishStatus != null) return
        finishedSnapshot = null
        recordingStore.clearFinished()
        cancelRecordingReviewNotification(context)
    }

    fun acceptLocation(location: Location) {
        if (startGate != null) {
            observeArmedStart(location)
            return
        }
        if (location.predatesGpsBreak()) return
        val current = _state.value
        if (current.canObserveRecordingMotion || current.canObserveInactivityFinish) {
            if (!hasPreciseLocationPermission(context)) {
                reportGpsDisabled()
                return
            }
            val now = Instant.now()
            val preferences = preferencesRepository.recordingPreferencesFor(current.activityTypeId)
            val quality = location.activityGpsFixQuality(current.startTime, now, preferences.requiredGpsAccuracyMeters.toDouble())
            val fix = location.recordingMotionFix(quality, now, SystemClock.elapsedRealtime(), current.motionFixAfter())
            val timeout = current.inactivityFinishMinutes
            if (current.canObserveInactivityFinish && timeout != null &&
                inactivityFinish.observe(fix?.takeUnless { location.isMockRecordingFix() }, false, timeout * 60_000L) ==
                RecordingMotionTransition.PAUSE && current.points.size >= MinRecordedRoutePoints
            ) {
                finishForReview()
                return
            }
            val transition = if (current.canObserveRecordingMotion) {
                motionPause.observe(fix, current.isMotionPaused, current.autoIdleTimeoutMillis)
            } else null
            when (transition) {
                RecordingMotionTransition.PAUSE -> pauseRecording(ActivityRecordingPauseReason.MOTION, now)
                RecordingMotionTransition.RESUME -> resumeRecordingAt(now, quality)
                null -> if (current.isMotionPaused) {
                    val status = if (fix != null) ActivityGpsStatus.FIX else ActivityGpsStatus.POOR_ACCURACY
                    if (status != current.gpsStatus) updateAndPersist(current.copy(gpsStatus = status))
                } else {
                    acceptRouteLocation(location)
                }
            }
        } else {
            acceptRouteLocation(location)
        }
    }

    private fun acceptRouteLocation(location: Location) {
        val current = _state.value
        if (current.status != ActivityRecordingStatus.RECORDING || current.recordingKind != ActivityRecordingKind.GPS_ROUTE) return
        val routeStart = current.pauseIntervals.lastOrNull()?.endTime ?: current.startTime
        if (routeStart != null && Instant.ofEpochMilli(location.time).isBefore(routeStart)) return
        if (current.motionPauseEnabled && location.time !in 1L..System.currentTimeMillis()) return
        val generation = recordingGeneration
        val pause = pauseGeneration
        val recordingPreferences = preferencesRepository.recordingPreferencesFor(current.activityTypeId)
        val quality = location.activityGpsFixQuality(
            startTime = current.startTime,
            requiredAccuracyMeters = recordingPreferences.requiredGpsAccuracyMeters.toDouble(),
        )
        updateGpsStatus(location, quality, recordingPreferences)
        locationProcessingScope.launch {
            // The altitude conversion can block, so it stays off the main thread. The state
            // change does not.
            val converted = location.withMslAltitude()
            withContext(Dispatchers.Main.immediate) {
                acceptConvertedLocation(
                    location = converted,
                    fixQuality = quality,
                    generation = generation,
                    pause = pause,
                    recordingPreferences = recordingPreferences,
                )
            }
        }
    }

    private fun acceptConvertedLocation(
        location: Location,
        fixQuality: ActivityGpsFixQuality,
        generation: Long,
        pause: Long,
        recordingPreferences: ActivityRecordingPreferences,
    ) {
        if (generation != recordingGeneration || pause != pauseGeneration || location.predatesGpsBreak()) return
        val current = _state.value
        if (current.status != ActivityRecordingStatus.RECORDING) return
        if (current.recordingKind != ActivityRecordingKind.GPS_ROUTE) return

        val point = location.toRoutePoint(fixQuality.locationTime)
        if (!fixQuality.isPrecise) {
            voiceAnnouncer?.freeRunLocation(current, null)
            updateAndPersist(
                current.withDroppedLocation(
                    fixQuality.accuracyMeters,
                    fixQuality.locationTime,
                    gpsStatus = if (fixQuality.accuracyMeters == null) {
                        ActivityGpsStatus.WAITING_FOR_FIX
                    } else {
                        ActivityGpsStatus.POOR_ACCURACY
                    },
                ).copy(latestUiPoint = point)
            )
            return
        }
        val accuracy = fixQuality.accuracyMeters ?: return

        val next = current.withAcceptedLocation(
            point = point,
            accuracyMeters = accuracy,
            recordingPreferences = recordingPreferences,
            smoothSpeed = preferencesRepository.smoothRecordingSpeed(current.activityTypeId),
        )
        val dropped = next.droppedPointCount > current.droppedPointCount
        voiceAnnouncer?.freeRunLocation(next, if (dropped) null else location.toPaceFix(accuracy))
        if (next.points.size <= current.points.size) {
            // Dropped, or shown live but not banked: nothing new to append.
            updateAndPersist(next)
            return
        }
        updateAndPersist(
            next,
            routePointToAppend = point,
            // The route grows every fix, so the full metadata re-serialize is throttled.
            throttlePersist = next.routeBreakIndexes == current.routeBreakIndexes,
        )
    }

    fun acceptRecognizedRepetition() {
        adjustRepetitionCount(1)
    }

    fun adjustRepetitionCount(delta: Long) {
        val current = _state.value
        if (current.status != ActivityRecordingStatus.RECORDING) {
            return
        }
        if (current.recordingKind != ActivityRecordingKind.REPETITION) {
            if (current.resolvedActivityType()?.supportsStepCounting != true) return
            val nextCount = (current.repetitionCount + delta).coerceAtLeast(0L)
            updateAndPersist(
                current.copy(
                    currentSetRepetitionCount = nextCount,
                    repetitionCount = nextCount,
                    errorMessage = null,
                )
            )
            return
        }

        val nextCurrentSetCount = (current.currentSetRepetitionCount + delta).coerceAtLeast(0L)
        val completedCount = current.repetitionSets.sumOf { it.repetitions }
        val next = current.copy(
            currentSetRepetitionCount = nextCurrentSetCount,
            repetitionCount = completedCount + nextCurrentSetCount,
            errorMessage = null,
        )
        // Reaching the target is "done"; counting past it via "+" is done too.
        val step = next.currentPlanStep
        if (delta > 0L && step != null && step.goalKind == ActivityPlanGoalKind.REPS && nextCurrentSetCount >= step.goalValue) {
            completePlanStep(next, Instant.now())
            return
        }
        updateAndPersist(next)
    }

    /** "Done" for the step in progress. A rep step with nothing counted is skipped. */
    fun completeCurrentPlanStep() {
        val current = _state.value
        if (current.status != ActivityRecordingStatus.RECORDING || !current.isPlanRun || current.isPlanComplete) return
        completePlanStep(current, Instant.now())
    }

    /** Back one step: the step just finished is reopened with its count restored. */
    fun undoPlanStep() {
        val current = _state.value
        if (!current.isPlanRun || current.status == ActivityRecordingStatus.PAUSED || !current.isActive) return
        val now = Instant.now()
        val previousIndex = when {
            current.isPlanComplete -> current.planSteps.lastIndex
            current.status == ActivityRecordingStatus.RESTING -> current.planStepIndex - 1
            else -> current.planStepIndex - 1
        }
        if (previousIndex < 0) return
        val previousStep = current.planSteps[previousIndex]
        val lastSet = current.repetitionSets.lastOrNull()?.takeIf { it.planStepIndex == previousIndex }
        val sets = if (lastSet != null) current.repetitionSets.dropLast(1) else current.repetitionSets
        val restoredCount = lastSet?.takeIf { !it.isDuration }?.repetitions ?: 0L
        updateAndPersist(
            current.copy(
                status = ActivityRecordingStatus.RECORDING,
                repetitionSets = sets,
                repetitionCount = sets.sumOf { it.repetitions } + restoredCount,
                currentSetRepetitionCount = restoredCount,
                accumulatedRestMillis = current.accumulatedRestMillis + current.openRestMillis(now),
                restStartedAt = null,
                currentSetStartedAt = now,
                repetitionRestSeconds = previousStep.restSeconds,
                planStepIndex = previousIndex,
                errorMessage = null,
            ),
        )
        cuePlanStep(previousStep, withBell = false)
    }

    fun skipPlanStep() {
        val current = _state.value
        if (current.status != ActivityRecordingStatus.RECORDING || !current.isPlanRun || current.isPlanComplete) return
        advancePlanStep(current, completedSet = null, now = Instant.now(), restAfter = 0L)
    }

    private fun completePlanStep(state: ActivityRecordingState, now: Instant) {
        val step = state.currentPlanStep ?: return
        val isTimed = step.goalKind == ActivityPlanGoalKind.SECONDS
        if (!isTimed && state.currentSetRepetitionCount <= 0L) {
            advancePlanStep(state, completedSet = null, now = now, restAfter = 0L)
            return
        }
        val activeMillis = Duration.between(state.currentSetStartedAt ?: state.startTime ?: now, now)
            .toMillis()
            .coerceAtLeast(1L)
        val completedSet = ActivityRecordedRepetitionSet(
            repetitions = if (isTimed) 0L else state.currentSetRepetitionCount,
            restSeconds = step.restSeconds,
            activeMillis = activeMillis,
            segmentType = step.segmentType,
            label = step.label,
            isDuration = isTimed,
            planStepIndex = state.planStepIndex,
            weightKg = step.weightKg,
        )
        advancePlanStep(state, completedSet, now, restAfter = step.restSeconds)
    }

    private fun advancePlanStep(
        state: ActivityRecordingState,
        completedSet: ActivityRecordedRepetitionSet?,
        now: Instant,
        restAfter: Long,
    ) {
        val nextIndex = state.planStepIndex + 1
        val sets = state.repetitionSets + listOfNotNull(completedSet)
        val completedCount = sets.sumOf { it.repetitions }
        val next = state.planSteps.getOrNull(nextIndex)
        when {
            next == null -> {
                // The last step has nothing to rest for.
                updateAndPersist(
                    state.copy(
                        status = ActivityRecordingStatus.RECORDING,
                        repetitionSets = sets.withLastRestSeconds(0L),
                        repetitionCount = completedCount,
                        currentSetRepetitionCount = 0L,
                        currentSetStartedAt = null,
                        restStartedAt = null,
                        planStepIndex = state.planSteps.size,
                        errorMessage = null,
                    ),
                )
                cuePlanComplete()
            }
            restAfter > 0L -> {
                updateAndPersist(
                    state.copy(
                        status = ActivityRecordingStatus.RESTING,
                        repetitionSets = sets,
                        repetitionCount = completedCount,
                        currentSetRepetitionCount = 0L,
                        restStartedAt = now,
                        // This step's rest, not the plan's first.
                        repetitionRestSeconds = restAfter,
                        currentSetStartedAt = null,
                        planStepIndex = nextIndex,
                        errorMessage = null,
                    ),
                )
                cuePlanRest(restAfter, next, withBell = true)
            }
            else -> {
                updateAndPersist(
                    state.copy(
                        status = ActivityRecordingStatus.RECORDING,
                        repetitionSets = sets,
                        repetitionCount = completedCount,
                        currentSetRepetitionCount = 0L,
                        restStartedAt = null,
                        repetitionRestSeconds = next.restSeconds,
                        currentSetStartedAt = now,
                        planStepIndex = nextIndex,
                        errorMessage = null,
                    ),
                )
                cuePlanStep(next, withBell = true)
            }
        }
    }

    fun endRepetitionSet() {
        val current = _state.value
        if (current.isPlanRun) {
            completeCurrentPlanStep()
            return
        }
        if (current.status != ActivityRecordingStatus.RECORDING ||
            current.recordingKind != ActivityRecordingKind.REPETITION ||
            current.currentSetRepetitionCount <= 0L
        ) {
            return
        }
        val now = Instant.now()
        val activeMillis = Duration.between(current.currentSetStartedAt ?: current.startTime ?: now, now)
            .toMillis()
            .coerceAtLeast(1L)
        val completedSet = ActivityRecordedRepetitionSet(
            repetitions = current.currentSetRepetitionCount,
            restSeconds = current.repetitionRestSeconds,
            activeMillis = activeMillis,
        )
        val nextState = if (current.repetitionRestSeconds > 0L) {
            current.copy(
                status = ActivityRecordingStatus.RESTING,
                repetitionSets = current.repetitionSets + completedSet,
                currentSetRepetitionCount = 0L,
                restStartedAt = now,
                currentSetStartedAt = null,
                errorMessage = null,
            )
        } else {
            current.copy(
                repetitionSets = current.repetitionSets + completedSet,
                currentSetRepetitionCount = 0L,
                currentSetStartedAt = now,
                errorMessage = null,
            )
        }
        updateAndPersist(nextState)
    }

    fun startNextRepetitionSet() {
        val current = _state.value
        if (current.status != ActivityRecordingStatus.RESTING ||
            current.recordingKind != ActivityRecordingKind.REPETITION
        ) {
            return
        }
        startNextRepetitionSet(current, Instant.now())
    }

    fun reportRecordingError(message: String) {
        updateAndPersist(_state.value.copy(errorMessage = message))
    }

    internal fun resetRecordingMotionEvidence() {
        motionPause.reset()
        inactivityFinish.reset()
    }

    internal fun finishForReview() {
        stateScope.launch {
            if (finishRecording() != null) postRecordingReviewNotification(context)
        }
    }

    fun reportGpsDisabled() {
        resetRecordingMotionEvidence()
        val current = _state.value
        if (!current.isActive || current.recordingKind != ActivityRecordingKind.GPS_ROUTE) return
        gpsFixAfterElapsedNanos = SystemClock.elapsedRealtimeNanos()
        voiceAnnouncer?.freeRunLocation(current, null)
        val next = current.copy(gpsStatus = ActivityGpsStatus.DISABLED)
        if (next != current) updateAndPersist(next)
    }

    fun reportGpsLost() {
        resetRecordingMotionEvidence()
        val current = _state.value
        if (current.recordingKind != ActivityRecordingKind.GPS_ROUTE ||
            (current.status != ActivityRecordingStatus.RECORDING && !current.isMotionPaused)
        ) return
        gpsFixAfterElapsedNanos = SystemClock.elapsedRealtimeNanos()
        voiceAnnouncer?.freeRunLocation(current, null)
        val next = current.copy(gpsStatus = ActivityGpsStatus.LOST)
        if (next != current) updateAndPersist(next)
    }

    private fun Location.predatesGpsBreak(): Boolean =
        gpsFixAfterElapsedNanos?.let { elapsedRealtimeNanos <= it } == true

    fun acceptBarometerPressure(pressureHpa: Float) {
        val current = _state.value
        if (current.status != ActivityRecordingStatus.RECORDING || current.recordingKind != ActivityRecordingKind.GPS_ROUTE) return
        if (!preferencesRepository.activityRecordingPreferences().barometerClimbEnabled) return
        // A 0 hPa glitch reads as 44 km up, and 30 % of it would be banked as climb.
        if (pressureHpa !in MinPlausiblePressureHpa..MaxPlausiblePressureHpa) return

        val altitudeMeters = android.hardware.SensorManager.getAltitude(
            android.hardware.SensorManager.PRESSURE_STANDARD_ATMOSPHERE,
            pressureHpa,
        ).toDouble()
        updateAndPersist(current.withBarometerAltitude(altitudeMeters))
    }

    private fun updateGpsStatus(
        location: Location,
        fixQuality: ActivityGpsFixQuality,
        recordingPreferences: ActivityRecordingPreferences,
    ) {
        val current = _state.value
        val gpsStatus = when {
            fixQuality.isPrecise -> ActivityGpsStatus.FIX
            fixQuality.accuracyMeters == null -> ActivityGpsStatus.WAITING_FOR_FIX
            else -> ActivityGpsStatus.POOR_ACCURACY
        }
        updateAndPersist(
            current.copy(
                gpsStatus = gpsStatus,
                latestUiPoint = fixQuality.locationTime?.let { location.toRoutePoint(it) } ?: current.latestUiPoint,
                keepScreenOnDuringRecording = recordingPreferences.keepScreenOnDuringRecording,
                autoIdleEnabled = recordingPreferences.autoIdleEnabled && !current.motionPauseEnabled,
                autoIdleTimeoutMillis = recordingPreferences.autoIdleTimeoutSeconds * 1_000L,
                lastAccuracyMeters = fixQuality.accuracyMeters ?: current.lastAccuracyMeters,
                lastLocationTime = fixQuality.locationTime ?: current.lastLocationTime,
            )
        )
    }

    private fun clearRecording() {
        resetRecording()
        recordingStore.clear()
    }

    /** The timers of the recording that is ending, or of one that came before. */
    private fun cancelTimers() {
        voiceAnnouncer?.stopSpeech()
        initialPlanSpeech = null
        restCompletionJob?.cancel()
        restCompletionJob = null
        planStepJob?.cancel()
        planStepJob = null
        restCountdownJob?.cancel()
        restCountdownJob = null
        hrrPhaseJob?.cancel()
        hrrPhaseJob = null
    }

    private fun resetRecording(finishStatus: ActivityRecordingFinishStatus? = null) {
        if (finishStatus == null) persistenceScope.coroutineContext.cancelChildren()
        cancelTimers()
        hrrTargetHits = 0
        recordingGeneration += 1
        controlToken += 1
        startGate = null
        recordingStore.startArmed = false
        resetRecordingMotionEvidence()
        finishedSnapshot = null
        _state.value = ActivityRecordingState(finishStatus = finishStatus)
    }

    internal fun setRecordingServiceActive(active: Boolean) {
        recordingServiceActive = active
        resetRecordingMotionEvidence()
    }

    /** The live energy estimate of a calorie goal; kept with the state, written at the persist rate. */
    fun setGoalKcal(kcal: Double) {
        updateAndPersist(_state.value.copy(goalKcal = kcal), throttlePersist = true)
    }

    /** The goal was met at [at]; the first time counts. */
    fun markGoalReached(at: Instant) {
        if (_state.value.goalReachedAt == null) updateAndPersist(_state.value.copy(goalReachedAt = at))
    }

    /** The heart rate the sensors recorded so far, for a live estimate made the way the saved workout's is. */
    fun recordedHeartRateSamples(): List<BleHeartRateSample> = bleSensorCoordinator.currentSampleBuffer().heartRateSamples

    private var lastMetadataPersistMillis = 0L

    private fun updateAndPersist(
        state: ActivityRecordingState,
        routePointToAppend: ExerciseRoutePoint? = null,
        replaceRoutePoints: Boolean = false,
        throttlePersist: Boolean = false,
    ) {
        val previous = _state.value
        if (previous.finishStatus != null) return
        val next = state
        if (previous.status != next.status) voiceAnnouncer?.stopSpeech()
        _state.value = next
        // Idle preview is transient; only explicit lifecycle actions clear a finished draft.
        if (!next.isActive || next.armedStartMode != null) return
        persistMetadata(next, throttle = throttlePersist)
        scheduleRestCompletion(next)
        schedulePlanStepCompletion(next)
        scheduleRestCountdown(next)
        if (replaceRoutePoints) {
            persistenceScope.launch {
                recordingStore.replaceRoutePoints(state.points)
            }
        }
        routePointToAppend?.let { point ->
            persistenceScope.launch {
                recordingStore.appendRoutePoint(point)
            }
        }
    }

    /**
     * Metadata is re-serialized on every persist, route included, so sensor
     * updates throttle it to once per [MetadataPersistThrottleMillis]. A crash
     * loses at most that much from the restored state.
     */
    private fun persistMetadata(state: ActivityRecordingState, throttle: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (throttle && now - lastMetadataPersistMillis < MetadataPersistThrottleMillis) {
            return
        }
        lastMetadataPersistMillis = now
        finishedSnapshot = null
        recordingStore.storeMetadata(state)
    }

    private fun scheduleRestCompletion(state: ActivityRecordingState) {
        restCompletionJob?.cancel()
        restCompletionJob = null
        val restEnd = state.restEndTime() ?: return
        val now = Instant.now()
        val delayMillis = Duration.between(now, restEnd).toMillis().coerceAtLeast(0L)
        restCompletionJob = stateScope.launch {
            delay(delayMillis)
            val current = _state.value
            if (current.status == ActivityRecordingStatus.RESTING &&
                current.restStartedAt == state.restStartedAt
            ) {
                restCompletionJob = null
                playRestTimerBellIfEnabled()
                startNextRepetitionSet(current, Instant.now(), cueBell = false)
            }
        }
    }

    private fun playRestTimerBellIfEnabled() {
        if (!preferencesRepository.activityRecordingPreferences().restTimerBellEnabled) return
        playBell()
    }

    /**
     * The bell, with no preference in front of it. Ducks other audio rather
     * than taking focus, so music dips and comes back.
     */
    private fun playBell() {
        val player = runCatching { MediaPlayer.create(context, R.raw.bowl_struck) }.getOrNull()
            ?: return
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val focusRequest = audioManager?.let {
            runCatching {
                AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .build()
                    .also { request -> it.requestAudioFocus(request) }
            }.getOrNull()
        }
        fun releaseFocus() {
            focusRequest?.let { request ->
                runCatching { audioManager?.abandonAudioFocusRequest(request) }
            }
        }
        player.setOnCompletionListener { completedPlayer ->
            completedPlayer.release()
            releaseFocus()
        }
        player.setOnErrorListener { errorPlayer, _, _ ->
            errorPlayer.release()
            releaseFocus()
            true
        }
        runCatching {
            player.setVolume(RestTimerBellVolume, RestTimerBellVolume)
            player.start()
        }.onFailure {
            player.release()
            releaseFocus()
        }
    }

    private fun startNextRepetitionSet(state: ActivityRecordingState, now: Instant, cueBell: Boolean = true) {
        val actualRestMillis = state.openRestMillis(now)
        val updatedSets = state.repetitionSets.withLastRestSeconds((actualRestMillis / 1_000L).coerceAtLeast(0L))
        val nextStep = state.currentPlanStep
        val nextState = state.copy(
            status = ActivityRecordingStatus.RECORDING,
            repetitionSets = updatedSets,
            accumulatedRestMillis = state.accumulatedRestMillis + actualRestMillis,
            restStartedAt = null,
            currentSetStartedAt = now,
            // The next step's own rest.
            repetitionRestSeconds = nextStep?.restSeconds ?: state.repetitionRestSeconds,
            errorMessage = null,
        )
        updateAndPersist(nextState)
        if (nextStep != null) cuePlanStep(nextStep, withBell = cueBell)
    }

    /** A timed step ends by itself. The deadline is checked against the state it was scheduled for. */
    private fun schedulePlanStepCompletion(state: ActivityRecordingState) {
        planStepJob?.cancel()
        planStepJob = null
        val deadline = state.planStepEndTime() ?: return
        val scheduledIndex = state.planStepIndex
        val scheduledStart = state.currentSetStartedAt
        val delayMillis = Duration.between(Instant.now(), deadline).toMillis().coerceAtLeast(0L)
        planStepJob = stateScope.launch {
            delay(delayMillis)
            val current = _state.value
            if (current.status == ActivityRecordingStatus.RECORDING &&
                current.planStepIndex == scheduledIndex &&
                current.currentSetStartedAt == scheduledStart
            ) {
                planStepJob = null
                completeCurrentPlanStep()
            }
        }
    }

    private fun requestRecordingForegroundService() {
        runCatching {
            ContextCompat.startForegroundService(
                context,
                ActivityRecordingService.intent(context, ActivityRecordingService.ActionStart),
            )
        }.onFailure { reportRecordingError(context.getString(R.string.activity_recording_error_service)) }
    }

    private fun stopRecordingService() {
        context.stopService(Intent(context, ActivityRecordingService::class.java))
    }

    @SuppressLint("NewApi")
    private fun Location.withMslAltitude(): Location {
        if (!hasAltitude()) return this
        val converter = altitudeConverter ?: return this
        val converted = Location(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching {
                converter.addMslAltitudeToLocation(context, converted)
            }
        }
        return converted
    }

    companion object {
        fun hasPreciseLocationPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED

        fun hasLocationPermission(context: Context): Boolean =
            hasPreciseLocationPermission(context) ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                ) == PackageManager.PERMISSION_GRANTED

        fun hasNotificationPermission(context: Context): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED

        fun hasActivityRecognitionPermission(context: Context): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.ACTIVITY_RECOGNITION,
                ) == PackageManager.PERMISSION_GRANTED
    }
}

internal const val MaxLocationAgeMillis = 10_000L
internal const val MaxLocationFutureSkewSeconds = 5L
internal const val MaxPlausibleSpeedMetersPerSecond = 55.0
internal const val MinSampleIntervalMillis = 500L
internal const val MinElevationGainIncrementMeters = 1.0
internal const val BarometerSmoothingAlpha = 0.3
internal const val MinBarometerElevationStepMeters = 3.0
// Everest summit to below the Dead Sea, with margin; outside it the sensor is wrong.
internal const val MinPlausiblePressureHpa = 300f
internal const val MaxPlausiblePressureHpa = 1_100f
// Readings arrive several times a second, and the anchor lags by at most ~10 m.
internal const val MaxBarometerJumpMeters = 50.0
internal const val RestTimerBellVolume = 0.42f
internal const val HrrTargetHitsToEndEffort = 2
internal const val PlanStepCueVibrationMillis = 150L
internal const val CountdownVibrationMillis = 60L
// Five, not three: three gave barely enough time to get back into position (#285).
internal const val RestCountdownSeconds = 5L
internal const val CountdownBeepMillis = 120
internal const val CountdownBeepVolume = 70
internal const val HrrCueVibrationMillis = 400L
internal const val MetadataPersistThrottleMillis = 2_000L
internal const val MissingInt = Int.MIN_VALUE
internal const val MissingLong = Long.MIN_VALUE
internal const val MissingFloat = -1f
internal const val KeyStatus = "status"
internal const val KeyRecordingKind = "recording_kind"
internal const val KeyActivityTypeId = "activity_type_id"
internal const val KeyExerciseType = "exercise_type"
internal const val KeyStartTime = "start_time"
internal const val KeyEndTime = "end_time"
internal const val KeyPausedStartedAt = "paused_started_at"
internal const val KeyTotalPausedMillis = "total_paused_millis"
internal const val KeyPauseIntervals = "pause_intervals"
internal const val KeyPoints = "points"
internal const val KeyRouteBreakIndexes = "route_break_indexes"
internal const val KeyManualLaps = "manual_laps"
internal const val KeyMarkers = "markers"
internal const val KeyDistanceMeters = "distance_meters"
internal const val KeySensorDistanceMeters = "sensor_distance_meters"
internal const val KeyElevationMeters = "elevation_meters"
internal const val KeyElevationLostMeters = "elevation_lost_meters"
internal const val KeyBarometerElevationGainedMeters = "barometer_elevation_gained_meters"
internal const val KeyBarometerElevationLostMeters = "barometer_elevation_lost_meters"
internal const val KeyHasBarometerElevation = "has_barometer_elevation"
internal const val KeyLastBarometerAltitudeMeters = "last_barometer_altitude_meters"
internal const val KeyCurrentSpeedMetersPerSecond = "current_speed_meters_per_second"
internal const val KeyMaxSpeedMetersPerSecond = "max_speed_meters_per_second"
internal const val KeyGpsStatus = "gps_status"
internal const val KeyKeepScreenOnDuringRecording = "keep_screen_on_during_recording"
internal const val KeyAutoIdleEnabled = "auto_idle_enabled"
internal const val KeyAutoIdleTimeoutMillis = "auto_idle_timeout_millis"
internal const val KeyLastMovementAt = "last_movement_at"
internal const val KeyTotalIdleMillis = "total_idle_millis"
internal const val KeyRepetitionCount = "repetition_count"
internal const val KeyCurrentSetRepetitionCount = "current_set_repetition_count"
internal const val KeyRepetitionSets = "repetition_sets"
internal const val KeyRepetitionRestSeconds = "repetition_rest_seconds"
internal const val KeyCurrentSetStartedAt = "current_set_started_at"
internal const val KeyRestStartedAt = "rest_started_at"
internal const val KeyAccumulatedRestMillis = "accumulated_rest_millis"
internal const val KeyPlanId = "plan_id"
internal const val KeyPlanTitle = "plan_title"
internal const val KeyGoal = "goal"
internal const val KeyGoalKcal = "goal_kcal"
internal const val KeyGoalReachedAt = "goal_reached_at"
internal const val KeyPlanSteps = "plan_steps"
internal const val KeyPlanStepIndex = "plan_step_index"
internal const val KeyLastAccuracyMeters = "last_accuracy_meters"
internal const val KeyLastLocationTime = "last_location_time"
internal const val KeyDroppedPointCount = "dropped_point_count"
internal const val KeyErrorMessage = "error_message"
internal const val KeyDashboardTemplate = "dashboard_template"
internal const val KeyDashboardFields = "dashboard_fields"
