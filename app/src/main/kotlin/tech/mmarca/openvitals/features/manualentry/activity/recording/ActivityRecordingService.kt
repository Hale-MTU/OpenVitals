package tech.mmarca.openvitals.features.manualentry.activity.recording

import tech.mmarca.openvitals.features.manualentry.*
import tech.mmarca.openvitals.features.manualentry.activity.*
import tech.mmarca.openvitals.features.manualentry.activity.recording.*
import tech.mmarca.openvitals.features.manualentry.activity.routeimport.*
import tech.mmarca.openvitals.features.manualentry.body.*
import tech.mmarca.openvitals.features.manualentry.hydration.*
import tech.mmarca.openvitals.features.manualentry.mindfulness.*
import tech.mmarca.openvitals.features.manualentry.vitals.*



import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.PowerManager
import android.os.Looper
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import dagger.hilt.android.AndroidEntryPoint
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.features.manualentry.activity.activityEntryTypeById
import tech.mmarca.openvitals.data.repository.contract.BodyProfilePreferences
import tech.mmarca.healthcalculations.insights.WorkoutEnergyResult
import tech.mmarca.healthcalculations.insights.estimateWorkoutEnergy
import tech.mmarca.healthcalculations.insights.timeWeightedMeanHeartRate
import java.time.LocalDate
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.data.repository.PreferencesRepository

@AndroidEntryPoint
class ActivityRecordingService : Service() {
    @Inject lateinit var controller: ActivityRecordingController
    @Inject lateinit var unitFormatter: UnitFormatter
    @Inject lateinit var preferencesRepository: PreferencesRepository
    @Inject lateinit var bodyProfilePreferences: BodyProfilePreferences
    @Inject lateinit var recordingVoice: RecordingVoice

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val locationManager: LocationManager by lazy {
        getSystemService(Context.LOCATION_SERVICE) as LocationManager
    }
    private val sensorManager: SensorManager by lazy {
        getSystemService(Context.SENSOR_SERVICE) as SensorManager
    }
    private var locationUpdatesStarted = false
    private var sensorUpdatesStarted = false
    /** The entry type whose recognizers are registered right now; a plan run swaps them per step. */
    private var activeSensorTypeId: String? = null
    private var notificationTickerJob: Job? = null
    private var observingRecordingState = false
    private var pressureUpdatesStarted = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pushUpRecognizer: PushUpProximityRecognizer? = null
    private var stepRecognizer: StepDetectorRepetitionRecognizer? = null
    private var jumpRecognizer: JumpRepetitionRecognizer? = null
    private var pullUpRecognizer: PullUpRepetitionRecognizer? = null
    private var foregroundStarted = false
    private var armedOwner: Long? = null
    private var speechTicker: Job? = null

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (!locationManager.isEnabled(LocationManager.GPS_PROVIDER)) {
                if (controller.state.value.armedStartMode != null) {
                    controller.cancelArmedStart(R.string.activity_recording_error_provider)
                } else controller.reportGpsDisabled()
                return
            }
            scheduleGpsLostTimeout()
            controller.acceptLocation(location)
        }

        override fun onProviderDisabled(provider: String) {
            if (provider == LocationManager.GPS_PROVIDER) {
                mainHandler.removeCallbacks(gpsLostRunnable)
                if (controller.state.value.armedStartMode != null) {
                    controller.cancelArmedStart(R.string.activity_recording_error_provider)
                } else controller.reportGpsDisabled()
            }
        }
    }

    private val gpsLostRunnable = Runnable {
        controller.reportGpsLost()
    }

    private val sensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val now = System.currentTimeMillis()
            val recognized = when (event.sensor.type) {
                Sensor.TYPE_PROXIMITY -> pushUpRecognizer?.onProximity(event.values.firstOrNull() ?: return, now)
                Sensor.TYPE_STEP_DETECTOR -> stepRecognizer?.onStep(now)
                Sensor.TYPE_ACCELEROMETER -> {
                    val x = event.values.getOrNull(0) ?: return
                    val y = event.values.getOrNull(1) ?: return
                    val z = event.values.getOrNull(2) ?: return
                    jumpRecognizer?.onAcceleration(x, y, z, now)
                        ?: pullUpRecognizer?.onAcceleration(x, y, z, now)
                }
                else -> null
            }
            if (recognized != null) {
                controller.acceptRecognizedRepetition()
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private val pressureSensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (event.sensor.type == Sensor.TYPE_PRESSURE) {
                event.values.firstOrNull()?.let(controller::acceptBarometerPressure)
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action in NotificationActions && intent?.hasExtra(ExtraRecordingToken) == true && !allowsNotificationAction(intent)) {
            if (!foregroundStarted) stopSelf()
            return if (foregroundStarted) START_STICKY else START_NOT_STICKY
        }
        when (action) {
            ActionCancelStart -> controller.cancelArmedStart()
            ActionPause -> controller.pauseRecording()
            ActionResume -> {
                val resumeIntent = intent ?: return START_NOT_STICKY
                if (controller.state.value.motionPauseEnabled || controller.state.value.canFinishAfterInactivity) {
                    resumeGpsRecording(resumeIntent)
                    // A stale or rejected tap must not promote a newly created service.
                    if (!foregroundStarted) {
                        stopSelf()
                        return START_NOT_STICKY
                    }
                } else {
                    controller.resumeRecording()
                }
            }
            ActionCompletePlanStep -> controller.completeCurrentPlanStep()
            ActionSkipPlanRest -> controller.startNextRepetitionSet()
            ActionStop -> {
                stopLocationUpdates()
                stopSelf()
                return START_NOT_STICKY
            }
        }

        val state = controller.state.value
        if (state.isActive) {
            armedOwner = controller.controlToken.takeIf { state.armedStartMode != null }
            ensureForeground(state)
            if (foregroundStarted && !observingRecordingState) {
                observingRecordingState = true
                observeRecordingState()
                observeNotificationPrivacy()
            }
        } else {
            stopSelf()
        }
        return if (foregroundStarted) START_STICKY else START_NOT_STICKY
    }

    private fun allowsNotificationAction(intent: Intent): Boolean =
        foregroundStarted && controller.state.value.finishStatus == null && recorderDeviceUnlocked() && !preferencesRepository.appLockEnabled &&
            intent.getLongExtra(ExtraRecordingToken, controller.controlToken.inv()) == controller.controlToken &&
            intent.getLongExtra(ExtraPauseGeneration, controller.pauseGeneration.inv()) == controller.pauseGeneration

    private fun resumeGpsRecording(intent: Intent) {
        val state = controller.state.value
        val generation = controller.pauseGeneration
        state.resumeMotionIfCurrent(
            requestedGeneration = intent.getLongExtra(ExtraPauseGeneration, generation.inv()),
            pauseGeneration = generation,
            prepareForegroundGps = { prepareMotionResume(state) },
        ) { controller.resumeRecordingAt(Instant.now()) }
    }

    private fun prepareMotionResume(state: ActivityRecordingState): Boolean {
        motionResumeRejection()?.let { error ->
            controller.reportRecordingError(getString(error))
            return false
        }
        ensureForeground(state)
        if (!foregroundStarted) return false
        startLocationUpdates(freshOnly = true, allowDisabled = false)
        val ready = locationUpdatesStarted && locationManager.isEnabled(LocationManager.GPS_PROVIDER)
        if (!ready && !state.isMotionPaused) stopLocationUpdates()
        return ready
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        if (armedOwner == controller.controlToken) controller.cancelArmedStart()
        controller.setRecordingServiceActive(false)
        releaseWakeLock()
        stopLocationUpdates()
        stopSensorUpdates()
        stopPressureUpdates()
        controller.voiceAnnouncer?.shutdown()
        controller.voiceAnnouncer = null
        controller.setSpeechSilenced(false)
        serviceScope.cancel()
        foregroundStarted = false
        super.onDestroy()
    }

    private fun observeNotificationPrivacy() {
        combine(preferencesRepository.recordingLockScreenStatusFlow, preferencesRepository.appLockEnabledFlow) { _, _ -> Unit }
            .onEach { controller.state.value.takeIf { it.isActive }?.let(::updateNotification) }
            .launchIn(serviceScope)
    }

    private val goalCoach by lazy {
        RecordingGoalCoach(
            estimateKcal = ::estimateGoalKcal,
            publishKcal = controller::setGoalKcal,
            markReached = controller::markGoalReached,
            cue = ::playGoalCue,
        )
    }
    private var goalTickerJob: Job? = null

    /**
     * Energy above rest so far, made the way the saved workout's estimate is: the heart rate the sensors
     * recorded, weighted by time, the distance, the profile. Null without a weight in the profile.
     */
    private fun estimateGoalKcal(state: ActivityRecordingState, now: Instant): Double? {
        val type = activityEntryTypeById(state.activityTypeId) ?: return null
        val result = estimateWorkoutEnergy(
            exerciseType = type.exerciseType,
            durationMinutes = state.elapsedDuration(now).toMillis() / 60_000.0,
            meanHeartRateBpm = timeWeightedMeanHeartRate(controller.recordedHeartRateSamples().map { it.time to it.beatsPerMinute }),
            profile = bodyProfilePreferences.bodyProfile(),
            today = LocalDate.now(),
            distanceMeters = state.liveDistanceMeters.takeIf { it > 0.0 },
        )
        return (result as? WorkoutEnergyResult.Estimate)?.activeKcal
    }

    /** A pattern of its own for each cue, and the voice for a goal met where announcements are on. */
    private fun playGoalCue(cue: RecordingGoalCue) {
        vibrate(cue)
        if (cue == RecordingGoalCue.REACHED) controller.voiceAnnouncer?.cue { getString(R.string.recording_goal_voice) }
    }

    /** A goal's cues are about time; state emits are not per second, so a ticker runs while a goal does. */
    private fun syncGoalTicker(state: ActivityRecordingState) {
        if (state.goal == null) {
            goalTickerJob?.cancel()
            goalTickerJob = null
            return
        }
        if (goalTickerJob?.isActive == true) return
        goalTickerJob = serviceScope.launch {
            while (isActive) {
                goalCoach.tick(controller.state.value, Instant.now())
                delay(GoalTickMillis)
            }
        }
    }

    private fun observeRecordingState() {
        controller.state
            .onEach { state ->
                val writingReview = state.finishStatus == ActivityRecordingFinishStatus.WRITING
                if (state.status.needsCpuAwake() || state.armedStartMode != null || writingReview) holdWakeLock() else releaseWakeLock()
                if (!state.isActive) {
                    controller.voiceAnnouncer?.onRecordingState(state)
                    syncSpeechTicker(state)
                    goalTickerJob?.cancel()
                    goalTickerJob = null
                    goalCoach.reset()
                    stopLocationUpdates()
                    stopSensorUpdates()
                    stopPressureUpdates()
                    if (writingReview) return@onEach
                    if (foregroundStarted) {
                        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    }
                    stopSelf()
                    return@onEach
                }

                ensureForeground(state)
                if (!foregroundStarted) return@onEach
                val plan = recordingSensorPlan(
                    status = state.status,
                    kind = state.recordingKind,
                    activityType = state.resolvedActivityType(),
                    pauseReason = state.pauseReason?.takeIf { state.canObserveRecordingMotion },
                )
                if (plan.location || state.armedStartMode != null) {
                    startLocationUpdates(
                        freshOnly = state.canObserveRecordingMotion || state.canObserveInactivityFinish || state.armedStartMode != null,
                        allowDisabled = state.canObserveRecordingMotion || state.canObserveInactivityFinish,
                    )
                } else stopLocationUpdates()
                if (plan.pressure) startPressureUpdates() else stopPressureUpdates()
                when (plan.sensor) {
                    RecordingSensorUse.OFF -> stopSensorUpdates()
                    RecordingSensorUse.STEPS -> startSensorUpdates(state)
                    RecordingSensorUse.PER_STEP_RECOGNIZER -> {
                        // In a plan run the recognizer changes per step.
                        val wanted = state.sensorActivityType()
                        if (wanted?.id != activeSensorTypeId) stopSensorUpdates()
                        if (wanted != null) startSensorUpdates(state) else stopSensorUpdates()
                    }
                }
                updateNotification(state)
                syncNotificationTicker(state)
                controller.voiceAnnouncer?.onRecordingState(controller.state.value)
                syncSpeechTicker(state)
                syncGoalTicker(state)
            }
            .launchIn(serviceScope)
    }

    /**
     * A foreground service keeps the process, not the CPU. With the screen off an indoor
     * recording has nothing to wake it: its timers are delays and its sensors do not wake the
     * phone. Rest countdowns stalled and sensor samples arrived in late batches.
     */
    private fun holdWakeLock() {
        if (wakeLock?.isHeld == true) return
        val power = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WakeLockTag).apply {
            setReferenceCounted(false)
            // The limit is a net under a bug, not a plan. A recording releases it long before.
            acquire(WakeLockLimitMillis)
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
    }

    /** A plan run's notification carries a countdown; state emits are not per second, so a ticker is. */
    private fun syncNotificationTicker(state: ActivityRecordingState) {
        val wantsTicker = state.armedStartMode != null || state.isPlanRun &&
            (state.status == ActivityRecordingStatus.RESTING || state.planStepEndTime() != null)
        if (!wantsTicker) {
            notificationTickerJob?.cancel()
            notificationTickerJob = null
            return
        }
        if (notificationTickerJob?.isActive == true) return
        notificationTickerJob = serviceScope.launch {
            while (isActive) {
                delay(NotificationTickMillis)
                controller.expireArmedStart()
                controller.state.value.takeIf { it.isActive }?.let(::updateNotification)
            }
        }
    }

    private fun ActivityRecordingState.sensorActivityType(): ActivityEntryType? =
        if (isPlanRun) {
            activityEntryTypeById(currentPlanStep?.sensorTypeId)
        } else {
            resolvedActivityType()
        }

    private fun syncSpeechTicker(state: ActivityRecordingState) {
        if (controller.voiceAnnouncer == null || state.finishStatus != null || !state.status.needsCpuAwake()) {
            speechTicker?.cancel()
            speechTicker = null
        } else if (speechTicker?.isActive != true) {
            speechTicker = serviceScope.launch {
                while (isActive) {
                    delay(1_000L)
                    controller.voiceAnnouncer?.onRecordingState(controller.state.value)
                }
            }
        }
    }

    private fun ensureForeground(state: ActivityRecordingState) {
        if (foregroundStarted) return
        if (!recordingForegroundSlotAvailable()) {
            reportServiceStartFailure(state)
            return
        }
        runCatching {
            ServiceCompat.startForeground(
                this,
                NotificationId,
                buildNotification(state),
                state.foregroundServiceType(),
            )
            foregroundStarted = true
            controller.setRecordingServiceActive(true)
        }.onFailure { reportServiceStartFailure(state) }
        if (!foregroundStarted) return
        // A missing speech engine or route monitor must never prevent recording.
        controller.voiceAnnouncer = runCatching {
            ActivityRecordingVoiceAnnouncer(
                this, unitFormatter, recordingVoice, { controller.state.value },
                preferencesRepository::activityRecordingPreferences, controller::voiceSamples,
                preferencesRepository::wasRecordingSpeechDisconnected, preferencesRepository::setRecordingSpeechDisconnected,
                controller::setSpeechSilenced,
            )
        }.getOrNull()?.also { it.onRecordingState(controller.state.value) }
        controller.recordingVoiceReady()
    }

    private fun reportServiceStartFailure(state: ActivityRecordingState) {
        if (state.armedStartMode != null) controller.cancelArmedStart(R.string.activity_recording_error_service)
        else controller.reportRecordingError(getString(R.string.activity_recording_error_service))
        stopSelf()
    }

    private fun buildNotification(state: ActivityRecordingState) = recordingNotification(
        state = state,
        formatter = unitFormatter,
        showRedactedStatus = preferencesRepository.recordingLockScreenStatusFlow.value,
        appLocked = preferencesRepository.appLockEnabled,
        actionIntent = ::servicePendingIntent,
    )

    private fun servicePendingIntent(action: String, requestCode: Int): PendingIntent {
        val recordingToken = controller.controlToken
        val pauseToken = controller.pauseGeneration
        return PendingIntent.getService(
            this,
            requestCode,
            recordingNotificationActionIntent(this, action, recordingToken, pauseToken),
            PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun ActivityRecordingState.foregroundServiceType(): Int =
        recordingForegroundServiceType(
            kind = recordingKind,
            countsSteps = resolvedActivityType()?.supportsStepCounting == true,
            hasBleDevices = bleDeviceStatuses.isNotEmpty(),
            sdkInt = Build.VERSION.SDK_INT,
        )

    private fun startSensorUpdates(state: ActivityRecordingState) {
        if (sensorUpdatesStarted) return
        val activityType = state.sensorActivityType() ?: return
        val sensorKind = if (activityType.supportsStepCounting) {
            ActivityRecordingSensor.STEP_DETECTOR
        } else {
            activityType.recordingSensor
        }
        if (
            sensorKind == ActivityRecordingSensor.STEP_DETECTOR &&
            !ActivityRecordingController.hasActivityRecognitionPermission(this)
        ) {
            controller.reportRecordingError(getString(R.string.activity_recording_error_activity_recognition_permission))
            return
        }
        val sensorType = sensorKind.toAndroidSensorType() ?: return
        val sensor = sensorManager.getDefaultSensor(sensorType)
        if (sensor == null) {
            controller.reportRecordingError(recordingSensorUnavailableMessage(sensorKind))
            return
        }
        pushUpRecognizer = if (sensorKind == ActivityRecordingSensor.PROXIMITY) {
            PushUpProximityRecognizer()
        } else {
            null
        }
        stepRecognizer = if (sensorKind == ActivityRecordingSensor.STEP_DETECTOR) {
            StepDetectorRepetitionRecognizer()
        } else {
            null
        }
        jumpRecognizer = when (activityType.id) {
            "rope_skipping" -> JumpRepetitionRecognizer(maxJumpDurationMillis = 1_250L)
            "trampoline_jumping" -> JumpRepetitionRecognizer(maxJumpDurationMillis = 2_500L)
            else -> null
        }
        pullUpRecognizer = if (activityType.id == "pull_ups") PullUpRepetitionRecognizer() else null
        sensorManager.registerListener(sensorListener, sensor, SensorManager.SENSOR_DELAY_NORMAL)
        sensorUpdatesStarted = true
        activeSensorTypeId = activityType.id
    }

    private fun stopSensorUpdates() {
        if (!sensorUpdatesStarted) return
        runCatching {
            sensorManager.unregisterListener(sensorListener)
        }
        sensorUpdatesStarted = false
        activeSensorTypeId = null
        pushUpRecognizer = null
        stepRecognizer = null
        jumpRecognizer = null
        pullUpRecognizer = null
    }

    private fun startPressureUpdates() {
        if (pressureUpdatesStarted) return
        val sensor = sensorManager.getDefaultSensor(Sensor.TYPE_PRESSURE) ?: return
        sensorManager.registerListener(pressureSensorListener, sensor, SensorManager.SENSOR_DELAY_NORMAL)
        pressureUpdatesStarted = true
    }

    private fun stopPressureUpdates() {
        if (!pressureUpdatesStarted) return
        runCatching {
            sensorManager.unregisterListener(pressureSensorListener)
        }
        pressureUpdatesStarted = false
    }

    @SuppressLint("MissingPermission")
    private fun updateNotification(state: ActivityRecordingState) {
        if (!foregroundStarted) return
        NotificationManagerCompat.from(this).notify(NotificationId, buildNotification(state))
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates(freshOnly: Boolean, allowDisabled: Boolean) {
        if (!freshOnly && locationUpdatesStarted) return
        if (!ActivityRecordingController.hasPreciseLocationPermission(this)) {
            if (controller.state.value.armedStartMode != null) {
                controller.cancelArmedStart(R.string.activity_recording_error_precise_location_permission)
                return
            }
            if (freshOnly) {
                stopLocationUpdates()
                controller.reportGpsDisabled()
            }
            controller.reportRecordingError(getString(R.string.activity_recording_error_precise_location_permission))
            return
        }
        if (locationUpdatesStarted) return

        if (!locationManager.isEnabled(LocationManager.GPS_PROVIDER)) {
            controller.reportGpsDisabled()
            if (!allowDisabled) {
                if (controller.state.value.armedStartMode != null) {
                    controller.cancelArmedStart(R.string.activity_recording_error_provider)
                } else controller.reportRecordingError(getString(R.string.activity_recording_error_provider))
                return
            }
        }

        runCatching {
            locationManager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                controller.state.value.activityTypeId?.let { preferencesRepository.recordingSampling(it).timeMillis }
                    ?.toLong()?.coerceAtMost(LocationSamplingIntervalMillis) ?: LocationSamplingIntervalMillis,
                LocationSamplingDistanceMeters,
                locationListener,
                Looper.getMainLooper(),
            )
            locationUpdatesStarted = true
            scheduleGpsLostTimeout()
            // Cached fixes never arm motion detection, including after a sticky restart.
            if (!freshOnly) {
                val lastTime = controller.state.value.lastLocationTime?.toEpochMilli()
                locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                    ?.takeIf { lastTime == null || it.time > lastTime }
                    ?.let(controller::acceptLocation)
            }
        }.onFailure { error ->
            if (controller.state.value.armedStartMode != null) {
                controller.cancelArmedStart(R.string.activity_recording_error_provider)
            } else controller.reportRecordingError(error.message ?: getString(R.string.activity_recording_error_provider))
        }
    }

    private fun stopLocationUpdates() {
        if (!locationUpdatesStarted) return
        runCatching {
            locationManager.removeUpdates(locationListener)
        }
        mainHandler.removeCallbacks(gpsLostRunnable)
        locationUpdatesStarted = false
        controller.resetRecordingMotionEvidence()
    }

    private fun scheduleGpsLostTimeout() {
        mainHandler.removeCallbacks(gpsLostRunnable)
        mainHandler.postDelayed(gpsLostRunnable, GpsLostTimeoutMillis)
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            ChannelId,
            getString(R.string.activity_recording_notification_channel),
            NotificationManager.IMPORTANCE_LOW,
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun LocationManager.isEnabled(provider: String): Boolean =
        runCatching { isProviderEnabled(provider) }.getOrDefault(false)

    companion object {
        const val ActionStart = "tech.mmarca.openvitals.action.START_ACTIVITY_RECORDING"
        const val ActionPause = "tech.mmarca.openvitals.action.PAUSE_ACTIVITY_RECORDING"
        const val ActionResume = "tech.mmarca.openvitals.action.RESUME_ACTIVITY_RECORDING"
        internal const val ExtraPauseGeneration = "activity_recording_pause_generation"
        internal const val ActionCancelStart = "tech.mmarca.openvitals.action.CANCEL_ACTIVITY_RECORDING_START"
        private const val ExtraRecordingToken = "activity_recording_token"
        const val ActionStop = "tech.mmarca.openvitals.action.STOP_ACTIVITY_RECORDING"
        const val ActionCompletePlanStep = "tech.mmarca.openvitals.action.COMPLETE_PLAN_STEP"
        const val ActionSkipPlanRest = "tech.mmarca.openvitals.action.SKIP_PLAN_REST"
        private val NotificationActions = setOf(ActionPause, ActionResume, ActionCancelStart, ActionCompletePlanStep, ActionSkipPlanRest)

        fun intent(context: Context, action: String): Intent =
            Intent(context, ActivityRecordingService::class.java).setAction(action)

        internal fun recordingNotificationActionIntent(context: Context, action: String, token: Long, pause: Long): Intent =
            intent(context, action)
                .setData(Uri.fromParts("openvitals-recorder", "$token:$pause", null))
                .putExtra(ExtraRecordingToken, token)
                .putExtra(ExtraPauseGeneration, pause)
    }
}

internal fun ActivityRecordingSensor.toAndroidSensorType(): Int? =
    when (this) {
        ActivityRecordingSensor.PROXIMITY -> Sensor.TYPE_PROXIMITY
        ActivityRecordingSensor.ACCELEROMETER -> Sensor.TYPE_ACCELEROMETER
        ActivityRecordingSensor.STEP_DETECTOR -> Sensor.TYPE_STEP_DETECTOR
        ActivityRecordingSensor.GPS,
        ActivityRecordingSensor.BLE,
        ActivityRecordingSensor.NONE -> null
    }

private fun Context.recordingSensorUnavailableMessage(sensor: ActivityRecordingSensor): String =
    when (sensor) {
        ActivityRecordingSensor.PROXIMITY -> getString(R.string.activity_recording_error_proximity_sensor)
        ActivityRecordingSensor.ACCELEROMETER -> getString(R.string.activity_recording_error_accelerometer)
        ActivityRecordingSensor.STEP_DETECTOR -> getString(R.string.activity_recording_error_step_detector)
        ActivityRecordingSensor.GPS,
        ActivityRecordingSensor.BLE,
        ActivityRecordingSensor.NONE -> getString(R.string.activity_recording_error_unsupported_type)
    }

internal const val ChannelId = "activity_recording"
private const val NotificationId = 4027
private const val LocationSamplingIntervalMillis = 1_000L
private const val LocationSamplingDistanceMeters = 0f
private const val GpsLostTimeoutMillis = 30_000L
private const val NotificationTickMillis = 1_000L

/** How often a goal is looked at: its cues are to the second. */
private const val GoalTickMillis = 1_000L

/**
 * Whether the service must keep the CPU running. A recording and a timed rest both count
 * seconds and read sensors. A pause does neither, and may last an hour at a café.
 */
internal fun ActivityRecordingStatus.needsCpuAwake(): Boolean =
    this == ActivityRecordingStatus.RECORDING || this == ActivityRecordingStatus.RESTING

private const val WakeLockTag = "OpenVitals:recording"

/** As long as the longest activity the app accepts. */
private const val WakeLockLimitMillis = 7L * 24 * 60 * 60 * 1000
