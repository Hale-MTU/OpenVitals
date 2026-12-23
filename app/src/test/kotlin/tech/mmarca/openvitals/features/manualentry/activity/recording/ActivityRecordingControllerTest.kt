package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import android.os.Vibrator
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.health.connect.client.records.ExerciseSessionRecord
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import java.io.File
import java.nio.file.Files
import java.time.Duration
import java.time.Instant
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import kotlinx.coroutines.flow.MutableStateFlow
import tech.mmarca.healthcalculations.model.ActivityRecordingLap
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.data.repository.PreferencesRepository
import tech.mmarca.openvitals.util.FakeSharedPreferences
import tech.mmarca.openvitals.domain.model.BleRecordingMetrics
import tech.mmarca.openvitals.domain.model.BleHeartRateSample
import tech.mmarca.openvitals.domain.model.BleRecordingSampleBuffer
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingDashboardLayout
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingPreferences
import tech.mmarca.openvitals.domain.preferences.AutoIdleMode
import tech.mmarca.openvitals.features.manualentry.activity.DefaultActivityEntryTypes
import tech.mmarca.openvitals.openwatch.OpenWatchSensors
import tech.mmarca.openvitals.util.MainDispatcherRule

/**
 * The notification buttons land on [ActivityRecordingController.pauseRecording],
 * `resumeRecording` and `discardRecording`, and the restore-from-store path runs at construction.
 * Timed recordings, and GPS ones restored from the store and fed synthetic fixes.
 */
class ActivityRecordingControllerTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    /** A type with no GPS route and no repetition unit -> a timed recording. */
    private val stationaryBike = DefaultActivityEntryTypes.single { it.id == "stationary_bike" }

    private lateinit var filesDir: File
    private lateinit var preferences: FakeSharedPreferences
    private lateinit var context: Context
    private lateinit var preferencesRepository: PreferencesRepository
    private lateinit var ble: OpenWatchSensors

    @Before fun setUp() {
        mockkStatic(Log::class)
        every { Log.d(any(), any()) } returns 0
        every { Log.i(any(), any()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.e(any(), any()) } returns 0
        every { Log.e(any(), any(), any()) } returns 0
        mockkStatic(SystemClock::class)
        every { SystemClock.elapsedRealtime() } returns 0L
        mockkStatic(ContextCompat::class)
        every { ContextCompat.startForegroundService(any(), any()) } returns Unit
        mockkObject(ActivityRecordingService.Companion)
        every { ActivityRecordingService.intent(any(), any()) } returns mockk(relaxed = true)
        mockkConstructor(Intent::class)

        filesDir = Files.createTempDirectory("activity-recording-controller").toFile()
        preferences = FakeSharedPreferences()
        context = mockk(relaxed = true)
        every { context.getSharedPreferences(any(), any()) } returns preferences
        every { context.filesDir } returns filesDir
        every { context.getString(any()) } returns "recording error"
        preferencesRepository = mockk()
        every { preferencesRepository.activityRecordingPreferences() } returns ActivityRecordingPreferences()
        every { preferencesRepository.activityRecordingDashboardLayout(any()) } returns
            ActivityRecordingDashboardLayout()
        ble = bleCoordinator()
    }

    @After fun tearDown() {
        filesDir.deleteRecursively()
        unmockkAll()
    }

    private fun bleCoordinator() = mockk<OpenWatchSensors>(relaxed = true).also { coordinator ->
        every { coordinator.metrics } returns MutableStateFlow(BleRecordingMetrics())
        every { coordinator.stopRecording() } returns BleRecordingSampleBuffer()
    }

    private fun controller(
        sensors: OpenWatchSensors = ble,
    ) = ActivityRecordingController(
        context = context,
        preferencesRepository = preferencesRepository,
        sensors = sensors,
        coMapsNavigationRepository = mockk(relaxed = true),
        coMapsGuidanceFeed = tech.mmarca.openvitals.comaps.CoMapsGuidanceFeed(mockk(relaxed = true)),
        recordingStore = ActivityRecordingStore(context),
    )

    @Test fun `pause, resume and discard drive the recording`() {
        val recorder = controller()
        assertTrue(recorder.startRecording(stationaryBike, null))
        assertEquals(ActivityRecordingStatus.RECORDING, recorder.state.value.status)

        recorder.pauseRecording()
        assertEquals(ActivityRecordingStatus.PAUSED, recorder.state.value.status)
        assertNotNull(recorder.state.value.pausedStartedAt)

        // The pause has to be measurably long, or the closed interval is empty and dropped.
        Thread.sleep(5)
        recorder.resumeRecording()
        assertEquals(ActivityRecordingStatus.RECORDING, recorder.state.value.status)
        // Resume must close the open pause interval.
        assertNull(recorder.state.value.pausedStartedAt)
        assertEquals(1, recorder.state.value.pauseIntervals.size)

        recorder.discardRecording()
        assertFalse(recorder.state.value.isActive)
    }

    @Test fun `a resume moves the last movement past the pause, so auto-idle does not take the pause again`() {
        val recorder = controller()
        recorder.startRecording(stationaryBike, null)
        val start = requireNotNull(recorder.state.value.startTime)

        recorder.pauseRecording()
        Thread.sleep(20)
        recorder.resumeRecording()

        val resumed = recorder.state.value
        assertTrue(resumed.totalPausedMillis >= 20)
        // Moving time already leaves the pause out; idle now counts from after it.
        assertEquals(start.plusMillis(resumed.totalPausedMillis), resumed.lastMovementAt)
    }

    @Test fun `a finished recording is still there after the process is killed`() {
        val heartRate = BleRecordingSampleBuffer(
            heartRateSamples = listOf(BleHeartRateSample(Instant.parse("2026-05-26T08:31:00Z"), 142L)),
        )
        every { ble.stopRecording() } returns heartRate
        val recorder = controller()
        recorder.startRecording(stationaryBike, null)
        Thread.sleep(5)

        val finished = recorder.finishRecording()

        // Finish used to wipe the store. The workout then lived in memory until Save, and a
        // process killed on the way to the permission screen took it along.
        val afterRestart = controller()
        assertFalse(afterRestart.state.value.isActive)
        val restored = afterRestart.finishedRecording()
        assertNotNull(restored)
        // The store keeps milliseconds.
        assertEquals(finished!!.startTime.toEpochMilli(), restored!!.startTime.toEpochMilli())
        assertEquals(finished.endTime.toEpochMilli(), restored.endTime.toEpochMilli())
        assertEquals(finished.exerciseType, restored.exerciseType)
        assertEquals(listOf(142L), restored.bleSamples.heartRateSamples.map { it.beatsPerMinute })
    }

    @Test fun `a sensor reading after Finish does not drop the finished recording`() {
        val recorder = controller()
        recorder.startRecording(stationaryBike, null)
        Thread.sleep(5)
        recorder.finishRecording()

        // OpenWatch hears of the end a moment later and sends on until then.
        every { SystemClock.elapsedRealtime() } returns MetadataPersistThrottleMillis
        recorder.acceptBleMetrics(BleRecordingMetrics(heartRateBpm = 141))

        assertNotNull(recorder.finishedRecording())
        assertNotNull(controller().finishedRecording())
    }

    @Test fun `saving or discarding the entry drops the finished recording`() {
        val recorder = controller()
        recorder.startRecording(stationaryBike, null)
        Thread.sleep(5)
        recorder.finishRecording()

        recorder.clearFinishedRecording()

        assertNull(controller().finishedRecording())
    }

    @Test fun `clearing a finished recording leaves a live one alone`() {
        val recorder = controller()
        recorder.startRecording(stationaryBike, null)

        // The entry form clears its draft on many user actions, some while a recording runs.
        recorder.clearFinishedRecording()

        assertTrue(ActivityRecordingStore(context).restore().isActive)
    }

    @Test fun `a new recording replaces a finished one that was never saved`() {
        val recorder = controller()
        recorder.startRecording(stationaryBike, null)
        Thread.sleep(5)
        recorder.finishRecording()

        recorder.startRecording(stationaryBike, null)

        assertNull(recorder.finishedRecording())
        assertTrue(ActivityRecordingStore(context).restore().isActive)
    }

    @Test fun `discard clears the persisted draft, so a restart stays idle`() {
        val recorder = controller()
        recorder.startRecording(stationaryBike, null)

        recorder.discardRecording()

        assertFalse(ActivityRecordingStore(context).restore().isActive)
        verify { ble.stopRecording() }
    }

    @Test fun `a denied notification permission refuses to start and says why`() {
        // A foreground service cannot post its notification without the permission; starting anyway would die with the activity.
        mockkObject(ActivityRecordingController.Companion)
        every { ActivityRecordingController.hasNotificationPermission(any()) } returns false
        val recorder = controller()

        assertFalse(recorder.startRecording(stationaryBike, null))
        assertFalse(recorder.state.value.isActive)
        assertNotNull(recorder.state.value.errorMessage)
    }

    @Test fun `a start that fails keeps the goal for the next one`() {
        mockkObject(ActivityRecordingController.Companion)
        every { ActivityRecordingController.hasNotificationPermission(any()) } returns false
        val recorder = controller()
        recorder.pendingGoal = "time:1800"

        assertFalse(recorder.startRecording(stationaryBike, null))
        every { ActivityRecordingController.hasNotificationPermission(any()) } returns true
        assertTrue(recorder.startRecording(stationaryBike, null))

        assertEquals("time:1800", recorder.state.value.goal)
        assertNull(recorder.pendingGoal)
    }

    @Test fun `finishRecording snapshots the session and hands back the BLE buffer`() {
        val recorder = controller()
        recorder.startRecording(stationaryBike, null)

        val snapshot = recorder.finishRecording()

        assertNotNull(snapshot)
        assertEquals(ActivityRecordingKind.TIMED, snapshot!!.recordingKind)
        // A zero-length session is clamped to at least one second.
        assertTrue(snapshot.endTime.isAfter(snapshot.startTime))
        verify { ble.stopRecording() }
    }

    @Test fun `a timed ride counts wheel distance outside pauses and saves it`() {
        val recorder = controller()
        recorder.startRecording(stationaryBike, null)

        // The first total is the baseline: turns before the start do not count.
        recorder.acceptBleMetrics(BleRecordingMetrics(cyclingDistanceMeters = 50.0))
        recorder.acceptBleMetrics(BleRecordingMetrics(cyclingDistanceMeters = 150.0))
        recorder.pauseRecording()
        recorder.acceptBleMetrics(BleRecordingMetrics(cyclingDistanceMeters = 180.0))
        // A pause writes the state at once, so a killed process keeps the distance.
        val restored = controller(sensors = bleCoordinator())
        assertEquals(100.0, restored.state.value.sensorDistanceMeters!!, 1e-3)

        recorder.resumeRecording()
        recorder.acceptBleMetrics(BleRecordingMetrics(cyclingDistanceMeters = 200.0))
        assertEquals(120.0, recorder.state.value.sensorDistanceMeters!!, 1e-9)

        assertEquals(120.0, recorder.finishRecording()!!.distanceMeters, 1e-9)
    }

    /** The restore half. The controller re-subscribes to BLE metrics on construction but never calls `startRecording()` again. */
    @Test fun `a recording restored after process death comes up already recording`() {
        val first = controller()
        first.startRecording(stationaryBike, null)

        // A second controller booting on the survived preferences.
        val second = controller(sensors = bleCoordinator())

        assertEquals(ActivityRecordingStatus.RECORDING, second.state.value.status)
        assertEquals(stationaryBike.id, second.state.value.activityTypeId)
    }

    private fun restoreMotionRecording(
        state: ActivityRecordingState,
        points: List<ExerciseRoutePoint> = emptyList(),
        longStopFinishMinutes: Int? = null,
    ): ActivityRecordingController {
        every { preferencesRepository.activityRecordingPreferences() } returns ActivityRecordingPreferences(
            autoIdleMode = AutoIdleMode.PAUSE_RECORDING,
            longStopFinishMinutes = longStopFinishMinutes,
        )
        val store = ActivityRecordingStore(context)
        store.storeMetadata(state.copy(exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, motionPauseEnabled = true))
        store.replaceRoutePoints(points)
        return controller()
    }

    /** A GPS fix [second] seconds after [clock], with [speed] as GPS reports it. */
    private fun deliver(recorder: ActivityRecordingController, clock: Long, second: Long, speed: Float, latitude: Double): Instant {
        val elapsedNanos = second * 1_000_000_000L
        every { SystemClock.elapsedRealtime() } returns elapsedNanos / 1_000_000L
        every { SystemClock.elapsedRealtimeNanos() } returns elapsedNanos
        val fix = mockk<Location>(relaxed = true)
        every { fix.elapsedRealtimeNanos } returns elapsedNanos
        val time = Instant.ofEpochMilli(clock + second * 1_000L)
        every { fix.time } returns time.toEpochMilli()
        every { fix.provider } returns LocationManager.GPS_PROVIDER
        every { fix.hasAccuracy() } returns true
        every { fix.accuracy } returns 5f
        every { fix.latitude } returns latitude
        every { fix.hasSpeed() } returns true
        every { fix.hasSpeedAccuracy() } returns true
        every { fix.speed } returns speed
        every { fix.speedAccuracyMetersPerSecond } returns 0.2f
        recorder.acceptLocation(fix)
        return time
    }

    @Test fun `an automatic resume starts a new leg at the first moving fix and keeps the movement that confirmed it`() {
        mockkStatic(Location::class)
        every { Location.distanceBetween(any(), any(), any(), any(), any()) } answers {
            arg<FloatArray>(4)[0] = (kotlin.math.abs(arg<Double>(2) - arg<Double>(0)) * MetersPerDegree).toFloat()
        }
        val start = Instant.ofEpochMilli(System.currentTimeMillis() - 60_000L)
        val beforeStop = ExerciseRoutePoint(start.plusSeconds(10), -0.001, 0.0, null, 5.0, null)
        val recorder = restoreMotionRecording(
            ActivityRecordingState(
                status = ActivityRecordingStatus.PAUSED,
                startTime = start,
                pausedStartedAt = start.plusSeconds(20),
                pauseReason = ActivityRecordingPauseReason.MOTION,
                lastMovementAt = start.plusSeconds(10),
            ),
            points = listOf(beforeStop),
        )
        // 6 m/s north, a fix a second: each fix is a leg of its own.
        val step = 6.0 / MetersPerDegree
        // Still standing: neither this fix nor the 5 m the wheel turns before the next one count.
        recorder.acceptBleMetrics(BleRecordingMetrics(cyclingDistanceMeters = 95.0))
        deliver(recorder, System.currentTimeMillis() - 1_000L, second = 1, speed = 0f, latitude = 0.0)
        // The first moving fix is taken now, the last 3 s ahead: inside the skew a phone clock is allowed.
        val clock = System.currentTimeMillis() - 2_000L
        val times = (2L..5L).map { second ->
            assertTrue(recorder.state.value.isMotionPaused)
            recorder.acceptBleMetrics(BleRecordingMetrics(cyclingDistanceMeters = 100.0 + (second - 2) * 6.0))
            deliver(recorder, clock, second, speed = 6f, latitude = second * step)
        }

        val resumed = recorder.state.value
        assertEquals(ActivityRecordingStatus.RECORDING, resumed.status)
        assertEquals(start.plusSeconds(20), resumed.pauseIntervals.single().startTime)
        assertEquals(times.first(), resumed.pauseIntervals.single().endTime)
        // The fixes are banked off the main thread.
        val deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos()
        while (recorder.state.value.points.size < 5 && System.nanoTime() < deadline) Thread.sleep(10)
        val banked = recorder.state.value
        // The first moving fix opens the leg, not joined to the stop 111 m back; the rest follow it.
        assertEquals(listOf(beforeStop.time) + times, banked.points.map { it.time })
        assertEquals(listOf(1), banked.routeBreakIndexes)
        assertEquals(18.0, banked.distanceMeters, 0.01)
        // The wheel counts from the first moving fix too: 18 m to the resume and 6 m after it.
        recorder.acceptBleMetrics(BleRecordingMetrics(cyclingDistanceMeters = 124.0))
        assertEquals(24.0, recorder.state.value.sensorDistanceMeters!!, 1e-9)
    }

    /** Paused by itself 15 minutes ago, 5 minutes into the run. */
    private fun longStop(start: Instant) = ActivityRecordingState(
        status = ActivityRecordingStatus.PAUSED,
        startTime = start,
        pausedStartedAt = start.plusSeconds(300),
        pauseReason = ActivityRecordingPauseReason.MOTION,
    )

    private fun routeTo(start: Instant) = listOf(
        ExerciseRoutePoint(start.plusSeconds(1), -0.01, 0.0, null, 5.0, null),
        ExerciseRoutePoint(start.plusSeconds(290), 0.0, 0.0, null, 5.0, null),
    )

    @Test fun `a long stop finishes the workout where it began and keeps it for the review`() {
        val start = Instant.ofEpochMilli(System.currentTimeMillis() - 20 * 60_000L)
        val stop = start.plusSeconds(300)
        every { ble.currentSampleBuffer() } returns BleRecordingSampleBuffer(
            heartRateSamples = listOf(BleHeartRateSample(start.plusSeconds(60), 142L), BleHeartRateSample(stop.plusSeconds(60), 90L)),
        )
        val recorder = restoreMotionRecording(longStop(start), routeTo(start), longStopFinishMinutes = 10)
        var activeAtVibration = false
        every { context.getSystemService(Context.VIBRATOR_SERVICE) } answers {
            activeAtVibration = recorder.state.value.isActive
            mockk<Vibrator>(relaxed = true)
        }

        deliver(recorder, System.currentTimeMillis() - 1_000L, second = 1, speed = 0f, latitude = 0.0001)

        assertFalse(recorder.state.value.isActive)
        // Once it is not, the service has left the foreground and Android drops the vibration.
        assertTrue(activeAtVibration)
        verify { ble.stopRecording() }
        // The same from memory and, after a restart, from the store.
        for (finished in listOf(recorder.finishedRecording(), controller(sensors = bleCoordinator()).finishedRecording())) {
            assertEquals(stop, finished!!.endTime)
            assertTrue(finished.pauseIntervals.isEmpty())
            assertEquals(2, finished.points.size)
            assertEquals(listOf(142L), finished.bleSamples.heartRateSamples.map { it.beatsPerMinute })
        }
        recorder.clearFinishedRecording()
        assertNull(recorder.finishedRecording())
    }

    @Test fun `a lap marked during a long stop is kept, and the workout ends there`() {
        val start = Instant.ofEpochMilli(System.currentTimeMillis() - 20 * 60_000L)
        val lapEnd = start.plusSeconds(400)
        val recorder = restoreMotionRecording(
            longStop(start).copy(manualLaps = listOf(ActivityRecordingLap(start, lapEnd, 1_100.0))),
            routeTo(start),
            longStopFinishMinutes = 10,
        )
        every { ble.currentSampleBuffer() } returns BleRecordingSampleBuffer()

        deliver(recorder, System.currentTimeMillis() - 1_000L, second = 1, speed = 0f, latitude = 0.0)

        val finished = recorder.finishedRecording()!!
        assertEquals(lapEnd, finished.endTime)
        assertEquals(lapEnd, finished.manualLaps.single().endTime)
        assertEquals(start.plusSeconds(300), finished.pauseIntervals.single().startTime)
    }

    @Test fun `a long stop that cannot be stored keeps the recording, paused until the user resumes it`() {
        val start = Instant.ofEpochMilli(System.currentTimeMillis() - 20 * 60_000L)
        every { ble.currentSampleBuffer() } returns BleRecordingSampleBuffer()
        val recorder = restoreMotionRecording(longStop(start), routeTo(start), longStopFinishMinutes = 10)
        filesDir.deleteRecursively()

        deliver(recorder, System.currentTimeMillis() - 1_000L, second = 1, speed = 0f, latitude = 0.0)

        assertEquals(ActivityRecordingStatus.PAUSED, recorder.state.value.status)
        assertEquals(ActivityRecordingPauseReason.MANUAL, recorder.state.value.pauseReason)
        assertEquals(2, recorder.state.value.points.size)
        assertNull(recorder.finishedRecording())
        verify(exactly = 0) { ble.stopRecording() }
    }

    @Test fun `Stay paused, then Resume works without GPS or a location grant`() {
        val start = Instant.ofEpochMilli(System.currentTimeMillis() - 60_000L)
        val recorder = restoreMotionRecording(
            ActivityRecordingState(
                status = ActivityRecordingStatus.PAUSED,
                startTime = start,
                pausedStartedAt = start.plusSeconds(20),
                pauseReason = ActivityRecordingPauseReason.MOTION,
            ),
        )
        every { ContextCompat.checkSelfPermission(any(), Manifest.permission.ACCESS_FINE_LOCATION) } returns
            PackageManager.PERMISSION_DENIED

        recorder.pauseRecording()
        assertEquals(ActivityRecordingPauseReason.MANUAL, recorder.state.value.pauseReason)
        assertEquals(start.plusSeconds(20), recorder.state.value.pausedStartedAt)
        // GPS stops, and nothing but a tap resumes a pause the user chose.
        assertFalse(recorder.state.value.canObserveRecordingMotion)

        recorder.resumeRecording()
        assertEquals(ActivityRecordingStatus.RECORDING, recorder.state.value.status)
        assertEquals(start.plusSeconds(20), recorder.state.value.pauseIntervals.single().startTime)
        recorder.pauseRecording()
        recorder.resumeRecording()
        assertEquals(ActivityRecordingStatus.RECORDING, recorder.state.value.status)
    }

    @Test fun `a recording restored after the app is killed keeps counting moving time`() {
        val start = Instant.ofEpochMilli(System.currentTimeMillis() - 60_000L)
        val recorder = restoreMotionRecording(
            ActivityRecordingState(
                status = ActivityRecordingStatus.RECORDING,
                startTime = start,
                autoIdleEnabled = true,
                autoIdleTimeoutMillis = 10_000L,
                lastMovementAt = start.plusSeconds(20),
            ),
        )

        val restored = recorder.state.value
        assertTrue(restored.motionPauseEnabled)
        assertTrue(restored.autoIdleEnabled)
        // 60 s since the start, idle from 10 s after the last movement: 30 s of moving time.
        assertEquals(30.0, restored.movingDuration(start.plusSeconds(60)).toMillis() / 1_000.0, 0.01)
    }

    @Test fun `idle voice cues announce a motion pause once and its resume once`() {
        val tracker = ActivityRecordingAnnouncementTracker()
        val now = Instant.now()
        val prefs = ActivityRecordingPreferences(voiceIdleAnnouncementsEnabled = true)
        val units = mockk<UnitFormatter>()
        val paused = ActivityRecordingState(
            startTime = now, status = ActivityRecordingStatus.PAUSED, pausedStartedAt = now,
            motionPauseEnabled = true, pauseReason = ActivityRecordingPauseReason.MOTION,
        )
        every { context.getString(R.string.activity_recording_voice_idle) } returns "Idle"
        every { context.getString(R.string.activity_recording_voice_resumed) } returns "Resumed"
        fun cue(state: ActivityRecordingState) = tracker.announcementFor(state, prefs, now, context, units)

        assertEquals("Idle", cue(paused))
        assertNull(cue(paused))
        assertNull(cue(paused.pausedFor(ActivityRecordingPauseReason.MANUAL, now)))
        assertEquals("Resumed", cue(paused.resumedAt(now.plusSeconds(1))))
    }
}

private const val MetersPerDegree = 111_320.0
