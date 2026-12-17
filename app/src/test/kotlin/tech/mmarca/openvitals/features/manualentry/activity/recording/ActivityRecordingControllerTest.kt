package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.Manifest
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.health.connect.client.records.ExerciseSessionRecord
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.spyk
import io.mockk.unmockkAll
import io.mockk.verify
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.time.Duration
import java.time.temporal.ChronoUnit
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.data.repository.PreferencesRepository
import tech.mmarca.openvitals.util.FakeSharedPreferences
import tech.mmarca.openvitals.domain.model.BleRecordingMetrics
import tech.mmarca.openvitals.domain.model.BleHeartRateSample
import tech.mmarca.openvitals.domain.model.BleRecordingSampleBuffer
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingDashboardLayout
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingPreferences
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingStartMode
import tech.mmarca.openvitals.features.manualentry.activity.DefaultActivityEntryTypes
import tech.mmarca.openvitals.sensors.ble.BleSensorCoordinator
import tech.mmarca.openvitals.util.MainDispatcherRule

/**
 * The notification buttons land on [ActivityRecordingController.pauseRecording],
 * `resumeRecording` and `discardRecording`, and the restore-from-store path runs at construction.
 * The GPS recovery path uses synthetic fixes; no satellite is needed.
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
    private lateinit var ble: BleSensorCoordinator

    @Before fun setUp() {
        mockkStatic(Log::class)
        every { Log.d(any(), any()) } returns 0
        every { Log.i(any(), any()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.e(any(), any()) } returns 0
        every { Log.e(any(), any(), any()) } returns 0
        mockkStatic(SystemClock::class)
        every { SystemClock.elapsedRealtime() } returns 0L
        every { SystemClock.elapsedRealtimeNanos() } returns 0L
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
        val activityManager = mockk<ActivityManager>()
        every { context.getSystemService(ActivityManager::class.java) } returns activityManager
        every { activityManager.getRunningServices(any()) } returns emptyList()
        every { context.getString(any()) } returns "recording error"
        preferencesRepository = mockk()
        every { preferencesRepository.recordingSampling(any()) } returns tech.mmarca.openvitals.domain.preferences.RecordingSamplingOverrides()
        every { preferencesRepository.activityRecordingPreferences() } returns ActivityRecordingPreferences()
        every { preferencesRepository.activityRecordingDashboardLayout(any()) } returns
            ActivityRecordingDashboardLayout()
        ble = bleCoordinator()
    }

    @After fun tearDown() {
        filesDir.deleteRecursively()
        unmockkAll()
    }

    private fun bleCoordinator() = mockk<BleSensorCoordinator>(relaxed = true).also { coordinator ->
        every { coordinator.metrics } returns MutableStateFlow(BleRecordingMetrics())
        every { coordinator.stopRecording() } returns BleRecordingSampleBuffer()
    }

    private fun controller(
        bleSensorCoordinator: BleSensorCoordinator = ble,
        recordingStore: ActivityRecordingStore = ActivityRecordingStore(context),
    ) = ActivityRecordingController(
        context = context,
        preferencesRepository = preferencesRepository,
        bleSensorCoordinator = bleSensorCoordinator,
        coMapsNavigationRepository = mockk(relaxed = true),
        coMapsGuidanceFeed = tech.mmarca.openvitals.comaps.CoMapsGuidanceFeed(mockk(relaxed = true)),
        recordingStore = recordingStore,
    )

    @Test fun `countdown arms without a draft and cancel or expiry cannot start or recover a workout`() {
        val store = ActivityRecordingStore(context)
        val recorder = controller(recordingStore = store)
        val countdown = ActivityRecordingStartMode.Countdown(117)
        every { preferencesRepository.activityRecordingPreferences() } returns ActivityRecordingPreferences(gpsStartMode = countdown)
        val gps = mockk<LocationManager>()
        every { context.getSystemService(LocationManager::class.java) } returns gps
        every { gps.isProviderEnabled(LocationManager.GPS_PROVIDER) } returns true
        every { ContextCompat.checkSelfPermission(context, any()) } returns PackageManager.PERMISSION_GRANTED
        every { context.startService(any()) } returns mockk<ComponentName>()
        var elapsed = 1_000L
        every { SystemClock.elapsedRealtime() } answers { elapsed }
        fun fix() = gpsFix(Instant.now().minusMillis(50), elapsed)
        fun arm() {
            assertTrue(recorder.startRecording(runType(), null))
            assertEquals(countdown, recorder.state.value.armedStartMode)
            assertNull(recorder.state.value.startTime)
            assertTrue(store.startArmed)
            assertFalse(controller().state.value.isActive)
        }
        fun assertCanceled() {
            recorder.acceptLocation(fix())
            assertFalse(recorder.state.value.isActive)
            assertFalse(store.startArmed)
            assertNull(recorder.state.value.startTime)
            assertFalse(controller().state.value.isActive)
            assertNull(recorder.finishedRecording())
        }
        for (cancelAtSeconds in listOf(1, countdown.seconds + 1)) {
            arm()
            recorder.setRecordingServiceActive(true)
            elapsed += cancelAtSeconds * 1_000L
            recorder.cancelArmedStart()
            assertCanceled()
        }
        arm()
        elapsed += (countdown.seconds + 120) * 1_000L
        recorder.expireArmedStart()
        assertCanceled()
        assertNotNull(recorder.state.value.errorMessage)

        arm()
        recorder.setRecordingServiceActive(false)
        elapsed += countdown.seconds * 1_000L
        recorder.acceptLocation(fix())
        assertNull(recorder.state.value.startTime)
        recorder.setRecordingServiceActive(true)
        recorder.acceptLocation(fix())
        assertNotNull(recorder.state.value.startTime)
        assertTrue(recorder.state.value.points.isEmpty())
        assertNull(recorder.state.value.armedStartMode)
        assertFalse(store.startArmed)
        verify(exactly = 0) { ContextCompat.startForegroundService(any(), any()) }
    }

    @Test fun `GPS-free walking reports counted steps but does not count them during a pause`() {
        val recorder = controller()
        val walking = DefaultActivityEntryTypes.first { it.exerciseType == ExerciseSessionRecord.EXERCISE_TYPE_WALKING }
        assertTrue(recorder.startRecording(walking, null, repetitionRestSeconds = 0, withoutGps = true))
        assertNull(recorder.state.value.voiceSteps())
        recorder.acceptRecognizedRepetition()
        assertEquals(1L, recorder.state.value.voiceSteps())
        recorder.pauseRecording()
        recorder.acceptRecognizedRepetition()
        assertEquals(1L, recorder.state.value.voiceSteps())
    }

    @Test fun `continuous inactivity in a motion pause publishes a restartable unfinished draft`() = runTest {
        val store = ActivityRecordingStore(context)
        val start = Instant.now().minusSeconds(1_000L)
        val points = listOf(
            tech.mmarca.healthcalculations.model.ExerciseRoutePoint(start.plusSeconds(5), 1.0, 1.0, null, 5.0, null),
            tech.mmarca.healthcalculations.model.ExerciseRoutePoint(start.plusSeconds(8), 1.0001, 1.0, null, 5.0, null),
        )
        store.storeMetadata(ActivityRecordingState(
            status = ActivityRecordingStatus.PAUSED,
            startTime = start,
            exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
            motionPauseEnabled = true,
            pauseReason = ActivityRecordingPauseReason.MOTION,
            pausedStartedAt = start.plusSeconds(20),
            inactivityFinishMinutes = 5,
        ))
        store.replaceRoutePoints(points)
        every { ContextCompat.checkSelfPermission(context, any()) } returns PackageManager.PERMISSION_GRANTED
        mockkStatic(::postRecordingReviewNotification)
        every { postRecordingReviewNotification(context) } returns Unit
        val recorder = controller(recordingStore = store)
        recorder.setRecordingServiceActive(true)
        var elapsed = 0L
        every { SystemClock.elapsedRealtime() } answers { elapsed }
        every { SystemClock.elapsedRealtimeNanos() } answers { elapsed * 1_000_000L }
        val fix = gpsFix(Instant.now())
        every { fix.speed } returns 0f
        every { fix.time } answers { System.currentTimeMillis() - 50L }
        every { fix.elapsedRealtimeNanos } answers { elapsed * 1_000_000L }
        for (sampleTime in 3_000L..303_000L step 3_000L) {
            elapsed = sampleTime
            recorder.acceptLocation(fix)
        }
        assertFalse("Inactivity must end the session without a tap", recorder.state.value.isActive)
        val snapshot = requireNotNull(recorder.finishRecording() ?: recorder.finishedRecording())
        assertEquals(points.map { it.time.toEpochMilli() }, snapshot.points.map { it.time.toEpochMilli() })
        assertTrue(snapshot.pauseIntervals.isNotEmpty())
        val restored = controller()
        assertNotNull(restored.finishedRecording())
        assertFalse(restored.startRecording(stationaryBike, null))
        verify(exactly = 1) { postRecordingReviewNotification(context) }
        verify { context.stopService(any()) }
    }

    @Test fun `notification buttons drive the recording - pause, resume, discard`() {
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

    @Test fun `a fresh pre-tap GPS fix is shown with its real time but is not written to the route`() {
        val recorder = controller()
        val start = Instant.parse("2026-05-26T08:31:00Z")
        val capturedAt = start.minusSeconds(2)
        every { ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) } returns
            PackageManager.PERMISSION_GRANTED

        assertTrue(recorder.startGpsRecording(runType(), gpsFix(capturedAt), now = start))

        val state = recorder.state.value
        assertEquals(start, state.startTime)
        assertEquals(capturedAt, state.lastLocationTime)
        assertEquals(capturedAt, state.latestUiPoint?.time)
        assertEquals(5.0, state.lastAccuracyMeters!!, 0.0)
        assertEquals(ActivityGpsStatus.FIX, state.gpsStatus)
        assertTrue(state.points.isEmpty())
        assertEquals(0, state.droppedPointCount)
    }

    @Test fun `a marker before the first in-session fix is inside the finished workout`() = runTest {
        val start = Instant.now().minusSeconds(1).truncatedTo(ChronoUnit.MILLIS)
        val capturedAt = start.minusSeconds(2)
        every { ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) } returns
            PackageManager.PERMISSION_GRANTED
        every { context.getString(R.string.activity_entry_recording_marker_default_name, 1) } returns "Marker 1"
        val store = ActivityRecordingStore(context)
        val recorder = controller(recordingStore = store)
        assertTrue(recorder.startGpsRecording(runType(), gpsFix(capturedAt), now = start))

        recorder.addMarker()

        assertEquals(capturedAt, recorder.state.value.latestUiPoint?.time)
        val finished = requireNotNull(recorder.finishRecording())
        assertTrue(finished.points.isEmpty())
        assertTrue(finished.markers.single().time in finished.startTime..finished.endTime)
        assertEquals(start, requireNotNull(store.restoreFinished()).state.markers.single().time)
    }

    @Test fun `a fix at the recording start is stored without rewriting its time`() {
        val start = Instant.now().truncatedTo(ChronoUnit.MILLIS)
        val persisted = CountDownLatch(1)
        val recorder = controller(recordingStore = routeStore(ActivityRecordingState(), start, persisted))
        every { ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) } returns
            PackageManager.PERMISSION_GRANTED
        assertFalse(recorder.startGpsRecording(runType(), gpsFix(start.minusSeconds(11)), now = start))

        assertTrue(recorder.startGpsRecording(runType(), gpsFix(start, 1_000L), now = start))
        assertTrue("start fix was not persisted", persisted.await(5, TimeUnit.SECONDS))

        val point = recorder.state.value.points.single()
        assertEquals(start, point.time)
        assertEquals(5.0, point.horizontalAccuracyMeters!!, 0.0)
        assertEquals(0.0, recorder.state.value.liveDistanceMeters, 0.0)
    }

    @Test fun `disable and loss ignore pre-break callbacks and a fresh motion fix recovers`() {
        val start = Instant.now().minusSeconds(60)
        ActivityRecordingStore(context).storeMetadata(ActivityRecordingState(
            status = ActivityRecordingStatus.PAUSED,
            exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
            startTime = start,
            pausedStartedAt = start.plusSeconds(20),
            motionPauseEnabled = true,
            pauseReason = ActivityRecordingPauseReason.MOTION,
        ))
        every { ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) } returns
            PackageManager.PERMISSION_GRANTED
        val recorder = controller()
        val freshTime = Instant.now().minusMillis(20)
        val oldFix = gpsFix(freshTime, 9_000L)
        every { SystemClock.elapsedRealtimeNanos() } returns 10_000_000_000L
        recorder.reportGpsLost()
        recorder.acceptLocation(oldFix)
        assertEquals(ActivityGpsStatus.LOST, recorder.state.value.gpsStatus)
        recorder.reportGpsDisabled()
        recorder.acceptLocation(oldFix)
        assertEquals(ActivityGpsStatus.DISABLED, recorder.state.value.gpsStatus)

        every { SystemClock.elapsedRealtimeNanos() } returns 11_000_000_000L
        every { SystemClock.elapsedRealtime() } returns 11_000L
        recorder.acceptLocation(gpsFix(freshTime, 11_000L))
        assertEquals(ActivityGpsStatus.FIX, recorder.state.value.gpsStatus)
        assertTrue(recorder.state.value.isMotionPaused)
        assertTrue(recorder.state.value.points.isEmpty())
    }

    @Test fun `a fix already converting cannot rejoin the route after GPS is disabled`() {
        val start = Instant.now().minusSeconds(60)
        val oldTime = Instant.now().minusMillis(200).truncatedTo(ChronoUnit.MILLIS)
        val freshTime = oldTime.plusMillis(100)
        val persisted = CountDownLatch(1)
        val current = ActivityRecordingState(
            status = ActivityRecordingStatus.RECORDING,
            exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
            startTime = start,
        )
        val recorder = controller(recordingStore = routeStore(current, freshTime, persisted))
        val stale = gpsFix(oldTime, 9_000L)
        val caller = Thread.currentThread()
        val conversionStarted = CountDownLatch(1)
        val convert = CountDownLatch(1)
        every { stale.hasAltitude() } answers {
            if (Thread.currentThread() != caller) {
                conversionStarted.countDown()
                check(convert.await(5, TimeUnit.SECONDS))
            }
            false
        }
        every { SystemClock.elapsedRealtimeNanos() } returns 10_000_000_000L
        try {
            recorder.acceptLocation(stale)
            assertTrue(conversionStarted.await(5, TimeUnit.SECONDS))
            recorder.reportGpsDisabled()
            assertEquals(ActivityGpsStatus.DISABLED, recorder.state.value.gpsStatus)
        } finally {
            convert.countDown()
        }
        every { SystemClock.elapsedRealtimeNanos() } returns 11_000_000_000L
        recorder.acceptLocation(gpsFix(freshTime, 11_000L))
        assertTrue("post-disable fix was not persisted", persisted.await(5, TimeUnit.SECONDS))
        assertEquals(listOf(freshTime), recorder.state.value.points.map { it.time })
        assertEquals(ActivityGpsStatus.FIX, recorder.state.value.gpsStatus)
    }

    private fun routeStore(state: ActivityRecordingState, time: Instant, persisted: CountDownLatch) =
        mockk<ActivityRecordingStore>(relaxUnitFun = true) {
            every { restore() } returns state
            every { hasUnreviewedRecording() } returns false
            every { appendRoutePoint(match { it.time == time }) } answers { persisted.countDown() }
        }

    private fun runType() = DefaultActivityEntryTypes.first {
        it.exerciseType == ExerciseSessionRecord.EXERCISE_TYPE_RUNNING && it.supportsGpsRoute
    }

    private fun gpsFix(time: Instant, elapsedMillis: Long = 0L) = mockk<Location>(relaxed = true).also { fix ->
        every { fix.time } returns time.toEpochMilli()
        every { fix.elapsedRealtimeNanos } returns elapsedMillis * 1_000_000L
        every { fix.provider } returns LocationManager.GPS_PROVIDER
        every { fix.hasAccuracy() } returns true
        every { fix.accuracy } returns 5f
        every { fix.hasSpeed() } returns true
        every { fix.hasSpeedAccuracy() } returns true
        every { fix.speed } returns 1.6f
        every { fix.speedAccuracyMetersPerSecond } returns 0.2f
    }

    @Test fun `restored motion pause requires fresh evidence after loss and manual pause always wins`() {
        val start = Instant.now().minusSeconds(60)
        ActivityRecordingStore(context).storeMetadata(ActivityRecordingState(
            status = ActivityRecordingStatus.PAUSED,
            exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
            startTime = start,
            pausedStartedAt = start.plusSeconds(20),
            motionPauseEnabled = true,
            pauseReason = ActivityRecordingPauseReason.MOTION,
        ))
        val recorder = controller()
        var permission = PackageManager.PERMISSION_GRANTED
        every { ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) } answers { permission }
        fun deliver(second: Long) {
            val elapsedMillis = second * 1_000
            every { SystemClock.elapsedRealtime() } returns elapsedMillis
            every { SystemClock.elapsedRealtimeNanos() } returns elapsedMillis * 1_000_000
            val fix = mockk<Location>(relaxed = true)
            every { fix.elapsedRealtimeNanos } returns elapsedMillis * 1_000_000
            every { fix.time } returns Instant.now().minusMillis(10).toEpochMilli()
            every { fix.provider } returns LocationManager.GPS_PROVIDER
            every { fix.hasAccuracy() } returns true
            every { fix.accuracy } returns 5f
            every { fix.hasSpeed() } returns true
            every { fix.hasSpeedAccuracy() } returns true
            every { fix.speed } returns 1.6f
            every { fix.speedAccuracyMetersPerSecond } returns 0.2f
            recorder.acceptLocation(fix)
        }

        deliver(1)
        deliver(2)
        recorder.reportGpsLost()
        assertTrue(recorder.state.value.isMotionPaused)
        deliver(3)
        permission = PackageManager.PERMISSION_DENIED
        deliver(4)
        assertEquals(ActivityGpsStatus.DISABLED, recorder.state.value.gpsStatus)
        permission = PackageManager.PERMISSION_GRANTED
        (5L..7L).forEach(::deliver)
        assertTrue(recorder.state.value.isMotionPaused)
        deliver(8)
        assertEquals(ActivityRecordingStatus.RECORDING, recorder.state.value.status)
        assertEquals(1, recorder.state.value.pauseIntervals.size)
        assertTrue(recorder.state.value.points.isEmpty())

        recorder.pauseRecording()
        (9L..14L).forEach(::deliver)
        assertEquals(ActivityRecordingPauseReason.MANUAL, recorder.state.value.pauseReason)
        assertEquals(ActivityRecordingStatus.PAUSED, recorder.state.value.status)
    }

    @Test fun `explicit rearm keeps the pause until foreground GPS tracking accepts it`() {
        val start = Instant.now().minusSeconds(60)
        ActivityRecordingStore(context).storeMetadata(ActivityRecordingState(
            status = ActivityRecordingStatus.PAUSED,
            exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
            startTime = start,
            pausedStartedAt = start.plusSeconds(20),
            motionPauseEnabled = true,
            pauseReason = ActivityRecordingPauseReason.MANUAL,
        ))
        val recorder = controller()
        val gps = mockk<LocationManager>()
        val services = mockk<ActivityManager>()
        every { context.getSystemService(LocationManager::class.java) } returns gps
        every { context.getSystemService(ActivityManager::class.java) } returns services
        every { services.getRunningServices(any()) } returns emptyList()
        var granted = false
        every { ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) } answers {
            if (granted) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
        }
        every { gps.isProviderEnabled(LocationManager.GPS_PROVIDER) } returns true
        val resumeIntent = mockk<Intent>()
        every { resumeIntent.putExtra(ActivityRecordingService.ExtraPauseGeneration, recorder.pauseGeneration) } returns resumeIntent
        every { ActivityRecordingService.intent(context, ActivityRecordingService.ActionResume) } returns resumeIntent

        recorder.resumeRecording()
        verify(exactly = 0) { context.startService(any()) }
        assertEquals(ActivityRecordingStatus.PAUSED, recorder.state.value.status)

        granted = true
        every { context.startService(resumeIntent) } throws IllegalStateException()
        recorder.resumeRecording()
        assertEquals(ActivityRecordingPauseReason.MANUAL, recorder.state.value.pauseReason)
        every { context.startService(resumeIntent) } throws SecurityException()
        recorder.resumeRecording()
        assertEquals(ActivityRecordingPauseReason.MANUAL, recorder.state.value.pauseReason)
        every { context.startService(resumeIntent) } returns null
        recorder.resumeRecording()
        assertEquals(ActivityRecordingStatus.PAUSED, recorder.state.value.status)

        every { context.startService(resumeIntent) } returns mockk<ComponentName>()
        recorder.resumeRecording()
        verify(exactly = 4) { context.startService(resumeIntent) }
        verify(exactly = 0) { ContextCompat.startForegroundService(any(), any()) }
        assertEquals(ActivityRecordingStatus.PAUSED, recorder.state.value.status)
        recorder.resumeRecordingAt(start.plusSeconds(60))
        assertEquals(ActivityRecordingStatus.RECORDING, recorder.state.value.status)
        assertEquals(start.plusSeconds(20).toEpochMilli(), recorder.state.value.pauseIntervals.single().startTime.toEpochMilli())
    }

    @Test fun `finish drains live writes and publishes off main even when the first caller is cancelled`() = runTest {
        val store = spyk(ActivityRecordingStore(context))
        val appendEntered = CompletableDeferred<Unit>()
        val releaseAppend = CountDownLatch(1)
        val finishEntered = CompletableDeferred<Thread>()
        val releaseFinish = CountDownLatch(1)
        every { store.appendRoutePoint(any()) } answers {
            appendEntered.complete(Unit)
            assertTrue("test did not release the live append", releaseAppend.await(5, TimeUnit.SECONDS))
            callOriginal()
        }
        every { store.storeFinished(any(), any(), any()) } answers {
            finishEntered.complete(Thread.currentThread())
            assertTrue("test did not release the finish write", releaseFinish.await(5, TimeUnit.SECONDS))
            callOriginal()
        }
        val stateThread = Thread.currentThread()
        val start = Instant.now().minusSeconds(1).truncatedTo(ChronoUnit.MILLIS)
        val samples = BleRecordingSampleBuffer(heartRateSamples = listOf(BleHeartRateSample(start, 142L)))
        every { ble.stopRecording() } answers {
            assertEquals(stateThread, Thread.currentThread())
            samples
        }
        every { ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) } returns
            PackageManager.PERMISSION_GRANTED
        val recorder = controller(recordingStore = store)
        try {
            assertTrue(recorder.startGpsRecording(runType(), gpsFix(start, 1_000L), now = start))
            appendEntered.await()
            val firstCaller = async(start = CoroutineStart.UNDISPATCHED) { recorder.finishRecording() }

            assertEquals(ActivityRecordingFinishStatus.WRITING, recorder.state.value.finishStatus)
            assertFalse(recorder.state.value.isActive)
            verify(exactly = 0) { context.stopService(any()) }
            assertFalse(finishEntered.isCompleted)
            releaseAppend.countDown()
            assertNotEquals(stateThread, finishEntered.await())
            assertFalse(firstCaller.isCompleted)

            assertNull(recorder.finishedRecording())
            recorder.clearFinishedRecording()
            recorder.discardRecording()
            assertFalse(recorder.startRecording(stationaryBike, null))
            assertFalse(store.hasUnreviewedRecording())
            firstCaller.cancelAndJoin()
            val secondCaller = async(start = CoroutineStart.UNDISPATCHED) { recorder.finishRecording() }
            assertFalse(secondCaller.isCompleted)

            releaseFinish.countDown()
            val finished = requireNotNull(secondCaller.await())
            verify(exactly = 1) { context.stopService(any()) }
            assertEquals(listOf(start), finished.points.map { it.time })
            val restored = requireNotNull(store.restoreFinished())
            assertEquals(finished.points, restored.state.points)
            assertEquals(samples, restored.bleSamples)
            assertTrue(store.hasUnreviewedRecording())
            verify(exactly = 1) { ble.stopRecording() }
            verify(exactly = 1) { store.storeFinished(any(), any(), any()) }
            recorder.clearFinishedRecording()
            assertNull(store.restoreFinished())
        } finally {
            releaseAppend.countDown()
            releaseFinish.countDown()
        }
    }

    @Test fun `a failed finish keeps the live checkpoint and retries with the same BLE samples`() = runTest {
        val samplesFile = File(filesDir, FinishedRecordingSamplesFileName)
        assertTrue(samplesFile.mkdir())
        File(samplesFile, "block-replacement").writeText("test")
        val start = Instant.now().minusSeconds(10).truncatedTo(ChronoUnit.MILLIS)
        val samples = BleRecordingSampleBuffer(heartRateSamples = listOf(BleHeartRateSample(start, 142L)))
        every { ble.stopRecording() } returns samples
        val store = ActivityRecordingStore(context)
        store.storeMetadata(ActivityRecordingState(
            status = ActivityRecordingStatus.RECORDING,
            recordingKind = ActivityRecordingKind.TIMED,
            exerciseType = stationaryBike.exerciseType,
            startTime = start,
        ))
        val recorder = controller(recordingStore = store)

        assertNull(recorder.finishRecording())
        assertEquals(ActivityRecordingFinishStatus.FAILED, recorder.state.value.finishStatus)
        assertNull(recorder.finishedRecording())
        assertTrue(store.restore().isActive)
        assertFalse(recorder.startRecording(stationaryBike, null))

        assertTrue(samplesFile.deleteRecursively())
        val finished = requireNotNull(recorder.finishRecording())
        assertEquals(start, finished.startTime)
        assertEquals(samples, requireNotNull(store.restoreFinished()).bleSamples)
        verify(exactly = 1) { ble.stopRecording() }
    }

    @Test fun `a finished recording is still there after the process is killed`() = runTest {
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

    @Test fun `idle sensor preview keeps a finished route and samples until discard`() = runTest {
        val start = Instant.now().minusSeconds(1).truncatedTo(ChronoUnit.MILLIS)
        val samples = BleRecordingSampleBuffer(heartRateSamples = listOf(BleHeartRateSample(start, 142L)))
        every { ble.stopRecording() } returns samples
        every { ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) } returns
            PackageManager.PERMISSION_GRANTED
        val routeAppended = CompletableDeferred<Unit>()
        val store = spyk(ActivityRecordingStore(context))
        every { store.appendRoutePoint(any()) } answers {
            callOriginal()
            routeAppended.complete(Unit)
        }
        val recorder = controller(recordingStore = store)
        assertTrue(recorder.startGpsRecording(runType(), gpsFix(start, 1_000L), now = start))
        routeAppended.await()
        val finished = requireNotNull(recorder.finishRecording())
        assertEquals(listOf(start), finished.points.map { it.time })

        every { SystemClock.elapsedRealtime() } returns 10_000L
        recorder.acceptBleMetrics(BleRecordingMetrics(heartRateBpm = 160L))
        assertEquals(160L, recorder.state.value.currentHeartRateBpm)
        assertEquals(finished, recorder.finishedRecording())

        val reopenedStore = ActivityRecordingStore(context)
        val restarted = controller(bleSensorCoordinator = bleCoordinator(), recordingStore = reopenedStore)
        restarted.acceptBleMetrics(BleRecordingMetrics(heartRateBpm = 170L))
        assertEquals(170L, restarted.state.value.currentHeartRateBpm)
        restarted.prepareRecordingDashboard(runType())
        val restored = requireNotNull(restarted.finishedRecording())
        assertEquals(finished.points, restored.points)
        assertEquals(samples, restored.bleSamples)

        restarted.discardRecording()
        assertNotNull(controller().finishedRecording())
        restarted.clearFinishedRecording()
        assertNull(controller().finishedRecording())
    }

    @Test fun `finishing an interrupted pause closes it once and preserves moving time after restore`() = runTest {
        val start = Instant.now().minusSeconds(60).truncatedTo(ChronoUnit.MILLIS)
        val pausedAt = start.plusSeconds(10)
        val store = ActivityRecordingStore(context)
        store.storeMetadata(ActivityRecordingState(
            status = ActivityRecordingStatus.PAUSED,
            exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
            startTime = start,
            pausedStartedAt = pausedAt,
            motionPauseEnabled = true,
            pauseReason = ActivityRecordingPauseReason.MOTION,
        ))
        val finished = requireNotNull(controller().finishRecording())
        val restored = requireNotNull(controller().finishedRecording())
        assertEquals(pausedAt, finished.pauseIntervals.single().startTime)
        assertEquals(finished.endTime, finished.pauseIntervals.single().endTime)
        assertEquals(restored.endTime, restored.pauseIntervals.single().endTime)
        val restoredState = requireNotNull(store.restoreFinished()).state
        assertNull(restoredState.pausedStartedAt)
        assertEquals(restored.endTime, restoredState.endTime)
        assertEquals(Duration.ofSeconds(10), restoredState.movingDuration())
    }

    @Test fun `saving or discarding the entry drops the finished recording`() = runTest {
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

    @Test fun `a new recording starts only after the finished draft is cleared`() = runTest {
        val recorder = controller()
        assertTrue(recorder.startRecording(stationaryBike, null))
        Thread.sleep(5)
        val finished = requireNotNull(recorder.finishRecording())

        assertFalse(recorder.startRecording(stationaryBike, null))
        assertEquals(finished, recorder.finishedRecording())
        assertFalse(ActivityRecordingStore(context).restore().isActive)

        recorder.clearFinishedRecording()
        assertTrue(recorder.startRecording(stationaryBike, null))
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

    @Test fun `finishRecording snapshots the session and hands back the BLE buffer`() = runTest {
        val recorder = controller()
        recorder.startRecording(stationaryBike, null)

        val snapshot = recorder.finishRecording()

        assertNotNull(snapshot)
        assertEquals(ActivityRecordingKind.TIMED, snapshot!!.recordingKind)
        // A zero-length session is clamped to at least one second.
        assertTrue(snapshot.endTime.isAfter(snapshot.startTime))
        verify { ble.stopRecording() }
    }

    @Test fun `a timed ride counts wheel distance outside pauses and saves it`() = runTest {
        val recorder = controller()
        recorder.startRecording(stationaryBike, null)

        // The first total is the baseline: turns before the start do not count.
        recorder.acceptBleMetrics(BleRecordingMetrics(cyclingDistanceMeters = 50.0))
        recorder.acceptBleMetrics(BleRecordingMetrics(cyclingDistanceMeters = 150.0))
        recorder.pauseRecording()
        recorder.acceptBleMetrics(BleRecordingMetrics(cyclingDistanceMeters = 180.0))
        // A pause writes the state at once, so a killed process keeps the distance.
        val restored = controller(bleSensorCoordinator = bleCoordinator())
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
        val second = controller(bleSensorCoordinator = bleCoordinator())

        assertEquals(ActivityRecordingStatus.RECORDING, second.state.value.status)
        assertEquals(stationaryBike.id, second.state.value.activityTypeId)
    }
}
