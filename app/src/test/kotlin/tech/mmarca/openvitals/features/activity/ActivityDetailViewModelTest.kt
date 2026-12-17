package tech.mmarca.openvitals.features.activity

import kotlinx.coroutines.flow.MutableSharedFlow
import tech.mmarca.openvitals.data.mirror.sync.MirrorSync
import tech.mmarca.openvitals.navigation.ACTIVITY_DETAIL_ID_ARG
import tech.mmarca.openvitals.data.repository.contract.FakePreferences
import androidx.lifecycle.SavedStateHandle
import androidx.health.connect.client.records.ExerciseSegment
import tech.mmarca.openvitals.core.geo.RouteGap
import tech.mmarca.openvitals.core.geo.WorkoutRouteSnapshot
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.data.repository.ActivityMarkerRepository
import tech.mmarca.openvitals.domain.model.ActivityRecordingMarker
import tech.mmarca.openvitals.data.repository.contract.ActivityRepository
import tech.mmarca.openvitals.data.repository.contract.HeartRepository
import tech.mmarca.openvitals.data.repository.contract.VitalsRepository
import tech.mmarca.openvitals.domain.model.PowerSample
import tech.mmarca.healthcalculations.insights.SplitSource
import tech.mmarca.healthcalculations.model.ActivityCadenceKind
import tech.mmarca.healthcalculations.model.ActivityCadenceSample
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseRouteData
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.healthcalculations.model.ExerciseRouteStatus
import tech.mmarca.healthcalculations.model.ExerciseSegmentData
import tech.mmarca.healthcalculations.insights.HeartRateZones
import tech.mmarca.healthcalculations.model.HeartRateSample
import tech.mmarca.healthcalculations.preferences.BodyProfile
import tech.mmarca.healthcalculations.preferences.HeartZoneThresholds
import tech.mmarca.healthcalculations.preferences.BodyEnergyCalibration
import tech.mmarca.healthcalculations.model.SpeedSample
import tech.mmarca.healthcalculations.model.Vo2MaxEntry
import tech.mmarca.openvitals.util.MainDispatcherRule
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ActivityDetailViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test fun `initial load fetches selected activity`() = runTest {
        val workout = workout(id = "activity-1")
        val repo = mockk<ActivityRepository>()
        coEvery { repo.loadWorkoutSnapshot("activity-1") } returns workout.snapshot()
        stubMetricSamples(repo)

        val vm = activityDetailViewModel(repo, "activity-1")

        assertFalse(vm.uiState.value.isLoading)
        assertEquals(workout, vm.uiState.value.workout)
        assertNull(vm.uiState.value.error)
        coVerify(exactly = 1) { repo.loadWorkoutSnapshot("activity-1") }
    }

    @Test fun `detail keeps a withheld snapshot when pending clears and reloads the confirmed route`() = runTest {
        val start = Instant.EPOCH
        val route = ExerciseRouteData(ExerciseRouteStatus.DATA, listOf(
            ExerciseRoutePoint(start, 40.0, -3.0, null, null, null),
            ExerciseRoutePoint(start.plusSeconds(60), 41.0, -3.0, null, null, null),
        ))
        val workout = workout(id = "pending", isOwnEntry = true).copy(clientRecordId = "client", route = route)
        val repo = mockk<ActivityRepository>()
        val gap = RouteGap(start, start.plusSeconds(60))
        val withheld = workout.copy(route = ExerciseRouteData())
        coEvery { repo.loadWorkoutSnapshot(workout.id) } returnsMany listOf(
            withheld.snapshot(null), workout.snapshot(listOf(gap)),
        )
        // The writer has already committed by the time a separate lookup could see the sidecar.
        coEvery { repo.routeGapsFor(any()) } returns emptyList()
        stubMetricSamples(repo)
        coEvery { repo.loadSpeedSamples(any(), any()) } returns listOf(
            SpeedSample(start, 2.0, "test"), SpeedSample(start.plusSeconds(60), 3.0, "test"),
        )
        val vm = activityDetailViewModel(repo, workout.id)
        val state = vm.uiState.first { !it.isLoading }

        assertEquals(workout.title, state.workout?.title)
        assertEquals(workout.durationMs, state.workout?.durationMs)
        assertNull(state.error)
        assertNull(state.routeGaps)
        assertNull(state.workout?.totalDistanceMeters)
        assertTrue(state.workout?.route?.points.orEmpty().isEmpty())
        assertEquals(2, state.speedSamples.size)
        assertFalse(state.splits.isNotEmpty)
        coVerify(exactly = 0) { repo.routeGapsFor(any()) }

        vm.refreshRouteGapState()
        val confirmed = vm.uiState.first { !it.isLoading && it.routeGaps != null }
        assertEquals(listOf(gap), confirmed.routeGaps)
        assertEquals(route.points, confirmed.workout?.route?.points)
    }

    @Test fun `a route that was held back is shown once the copy has it`() = runTest {
        val workout = workout(id = "activity-1")
        val heldBack = workout.copy(route = ExerciseRouteData(status = ExerciseRouteStatus.CONSENT_REQUIRED))
        val withRoute = workout.copy(route = ExerciseRouteData(status = ExerciseRouteStatus.DATA))
        val repo = mockk<ActivityRepository>()
        stubMetricSamples(repo)
        coEvery { repo.loadWorkoutSnapshot("activity-1") } returnsMany listOf(heldBack.snapshot(), withRoute.snapshot())
        val pulls = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val viewModel = activityDetailViewModel(repo, "activity-1", mirrorSync = mockk { every { dataChanged } returns pulls })
        assertEquals(ExerciseRouteStatus.CONSENT_REQUIRED, viewModel.uiState.value.workout?.route?.status)

        pulls.emit(Unit)
        // A workout with its route is not loaded again by a later pull.
        pulls.emit(Unit)

        assertEquals(ExerciseRouteStatus.DATA, viewModel.uiState.value.workout?.route?.status)
        coVerify(exactly = 2) { repo.loadWorkoutSnapshot("activity-1") }
    }

    @Test fun `initial load backfills missing averages from samples`() = runTest {
        val workout = workout(id = "activity-1")
        val repo = mockk<ActivityRepository>()
        val heartRepo = mockk<HeartRepository>()
        val heartSamples = listOf(
            HeartRateSample(workout.startTime, 100L, "test"),
            HeartRateSample(workout.startTime.plusSeconds(60), 110L, "test"),
        )
        val speedSamples = listOf(
            SpeedSample(workout.startTime, 2.0, "test"),
            SpeedSample(workout.startTime.plusSeconds(60), 4.0, "test"),
        )
        val cadenceSamples = listOf(
            ActivityCadenceSample(workout.startTime, 160.0, ActivityCadenceKind.STEPS, "test"),
            ActivityCadenceSample(workout.startTime.plusSeconds(60), 180.0, ActivityCadenceKind.STEPS, "test"),
            ActivityCadenceSample(workout.startTime, 80.0, ActivityCadenceKind.CYCLING, "test"),
            ActivityCadenceSample(workout.startTime.plusSeconds(60), 100.0, ActivityCadenceKind.CYCLING, "test"),
        )
        coEvery { repo.loadWorkoutSnapshot("activity-1") } returns workout.snapshot()
        coEvery { heartRepo.loadHeartRateSamples(workout.startTime, workout.endTime) } returns heartSamples
        coEvery { repo.loadSpeedSamples(workout.startTime, workout.endTime) } returns speedSamples
        coEvery { repo.loadActivityCadenceSamples(workout.startTime, workout.endTime) } returns cadenceSamples

        val vm = activityDetailViewModel(repo, "activity-1", heartRepository = heartRepo)
        val backfilled = requireNotNull(vm.uiState.value.workout)

        assertEquals(105L, backfilled.averageHeartRateBpm)
        // No DistanceRecord was written: 60 s between 2 and 4 m/s implies 180 m.
        assertEquals(180.0, backfilled.totalDistanceMeters ?: 0.0, 0.001)
        assertEquals(3.0, backfilled.averageSpeedMetersPerSecond ?: 0.0, 0.001)
        assertEquals(170.0, backfilled.averageStepsCadenceRate ?: 0.0, 0.001)
        assertEquals(90.0, backfilled.averageCyclingCadenceRpm ?: 0.0, 0.001)
        assertEquals(heartSamples, vm.uiState.value.heartRateSamples)
        assertEquals(speedSamples, vm.uiState.value.speedSamples)
        assertEquals(cadenceSamples, vm.uiState.value.cadenceSamples)
    }

    @Test fun `the session's power series is loaded for its chart`() = runTest {
        val workout = workout(id = "activity-1")
        val repo = mockk<ActivityRepository>()
        val power = listOf(
            PowerSample(workout.startTime, 0.0),
            PowerSample(workout.startTime.plusSeconds(1), 245.0),
        )
        coEvery { repo.loadWorkoutSnapshot("activity-1") } returns workout.snapshot()
        stubMetricSamples(repo)
        coEvery { repo.loadPowerSamples(workout.startTime, workout.endTime) } returns power

        val vm = activityDetailViewModel(repo, "activity-1")

        assertEquals(power, vm.uiState.value.powerSamples)
    }

    @Test fun `heart rate zones are placed on the profile's maximum and resting rate`() = runTest {
        val workout = workout(id = "activity-1")
        val repo = mockk<ActivityRepository>()
        val heartRepo = mockk<HeartRepository>()
        coEvery { repo.loadWorkoutSnapshot("activity-1") } returns workout.snapshot()
        stubMetricSamples(repo)
        coEvery { heartRepo.loadHeartRateSamples(workout.startTime, workout.endTime) } returns listOf(
            HeartRateSample(workout.startTime, 150L, "test"),
            HeartRateSample(workout.startTime.plusSeconds(30), 150L, "test"),
        )
        val preferences = FakePreferences(initialProfile = BodyProfile(maxHeartRateBpm = 190, restingHeartRateBpm = 50))

        val vm = activityDetailViewModel(repo, "activity-1", heartRepository = heartRepo, preferences = preferences)

        val zones = requireNotNull(vm.uiState.value.heartRateZones)
        assertEquals(HeartRateZones.Basis(190, 50).boundsBpm, zones.bounds.lowerBpm)
        assertEquals(190, zones.bounds.maxBpm)
        // 150 bpm is 71 % of the reserve: ACSM's vigorous class, zone 4.
        assertEquals(Duration.ofSeconds(30), zones.durations[3])
    }

    @Test fun `a believable observed maximum of the year wins over the age formula`() = runTest {
        val workout = workout(id = "activity-1")
        val repo = mockk<ActivityRepository>()
        val heartRepo = mockk<HeartRepository>()
        coEvery { repo.loadWorkoutSnapshot("activity-1") } returns workout.snapshot()
        stubMetricSamples(repo)
        coEvery { heartRepo.loadHeartRateSamples(workout.startTime, workout.endTime) } returns listOf(
            HeartRateSample(workout.startTime, 150L, "test"),
            HeartRateSample(workout.startTime.plusSeconds(30), 150L, "test"),
        )
        coEvery { heartRepo.loadMaxHeartRate(workout.endTime.minus(Duration.ofDays(365)), workout.endTime) } returns 195L
        coEvery { heartRepo.loadRestingHeartRate(any()) } returns 55L
        // Tanaka at 30 would say 187; 195 clears the 150 / resting + 60 bar.
        val preferences = FakePreferences(initialProfile = BodyProfile(birthYear = LocalDate.now().year - 30))

        val vm = activityDetailViewModel(repo, "activity-1", heartRepository = heartRepo, preferences = preferences)

        val zones = requireNotNull(vm.uiState.value.heartRateZones)
        assertEquals(195, zones.bounds.maxBpm)
        // No resting rate entered: the measured one stands in, so the zones are shares of the reserve.
        assertEquals(HeartRateZones.Basis(195, 55).boundsBpm, zones.bounds.lowerBpm)
    }

    @Test fun `the user's own zone limits win over the profile`() = runTest {
        val workout = workout(id = "activity-1")
        val repo = mockk<ActivityRepository>()
        val heartRepo = mockk<HeartRepository>()
        coEvery { repo.loadWorkoutSnapshot("activity-1") } returns workout.snapshot()
        stubMetricSamples(repo)
        coEvery { heartRepo.loadHeartRateSamples(workout.startTime, workout.endTime) } returns listOf(
            HeartRateSample(workout.startTime, 150L, "test"),
            HeartRateSample(workout.startTime.plusSeconds(30), 150L, "test"),
        )
        val preferences = FakePreferences(
            initialProfile = BodyProfile(maxHeartRateBpm = 190, restingHeartRateBpm = 50),
            initialCalibration = BodyEnergyCalibration(
                manualZoneThresholdsBpm = HeartZoneThresholds(100, 120, 140, 160, 180),
                useManualZones = true,
            ),
        )

        val vm = activityDetailViewModel(repo, "activity-1", heartRepository = heartRepo, preferences = preferences)

        val zones = requireNotNull(vm.uiState.value.heartRateZones)
        assertEquals(listOf(100, 120, 140, 160, 180), zones.bounds.lowerBpm)
        assertNull(zones.bounds.maxBpm)
        assertEquals(Duration.ofSeconds(30), zones.durations[2])
    }

    @Test fun `no profile gives no heart rate zones`() = runTest {
        val workout = workout(id = "activity-1")
        val repo = mockk<ActivityRepository>()
        val heartRepo = mockk<HeartRepository>()
        coEvery { repo.loadWorkoutSnapshot("activity-1") } returns workout.snapshot()
        stubMetricSamples(repo)
        coEvery { heartRepo.loadHeartRateSamples(workout.startTime, workout.endTime) } returns listOf(
            HeartRateSample(workout.startTime, 150L, "test"),
            HeartRateSample(workout.startTime.plusSeconds(30), 150L, "test"),
        )

        val vm = activityDetailViewModel(repo, "activity-1", heartRepository = heartRepo)

        assertNull(vm.uiState.value.heartRateZones)
    }

    @Test fun `missing activity sets not found error`() = runTest {
        val repo = mockk<ActivityRepository>()
        coEvery { repo.loadWorkoutSnapshot("missing") } returns null

        val vm = activityDetailViewModel(repo, "missing")

        assertFalse(vm.uiState.value.isLoading)
        assertNull(vm.uiState.value.workout)
        assertEquals(ScreenError.NotFound, vm.uiState.value.error)
    }

    @Test fun `blank activity id fails without calling repository`() = runTest {
        val repo = mockk<ActivityRepository>(relaxed = true)

        val vm = activityDetailViewModel(repo, "")

        assertFalse(vm.uiState.value.isLoading)
        assertEquals(ScreenError.MissingArgument, vm.uiState.value.error)
        coVerify(exactly = 0) { repo.loadWorkoutSnapshot(any()) }
    }

    @Test fun `load failure sets error and clears loading`() = runTest {
        val repo = mockk<ActivityRepository>()
        coEvery { repo.loadWorkoutSnapshot("activity-1") } throws RuntimeException("timeout")
        stubMetricSamples(repo)

        val vm = activityDetailViewModel(repo, "activity-1")

        assertFalse(vm.uiState.value.isLoading)
        assertNull(vm.uiState.value.workout)
        assertEquals(ScreenError.Message("timeout"), vm.uiState.value.error)
    }

    @Test fun `deleteActivity deletes OpenVitals activity and reports completion`() = runTest {
        val workout = workout(id = "activity-1", isOwnEntry = true)
        val repo = mockk<ActivityRepository>()
        coEvery { repo.loadWorkoutSnapshot("activity-1") } returns workout.snapshot()
        coEvery { repo.deleteActivityEntry("activity-1") } returns Unit
        stubMetricSamples(repo)
        val vm = activityDetailViewModel(repo, "activity-1")
        var deleted = false

        vm.deleteActivity { deleted = true }

        assertFalse(vm.uiState.value.isDeleting)
        assertNull(vm.uiState.value.workout)
        assertEquals(true, deleted)
        coVerify(exactly = 1) { repo.deleteActivityEntry("activity-1") }
    }

    @Test fun `keeps the screen and records the error when the delete fails`() = runTest {
        val workout = workout(id = "activity-1", isOwnEntry = true)
        val repo = mockk<ActivityRepository>()
        coEvery { repo.loadWorkoutSnapshot("activity-1") } returns workout.snapshot()
        coEvery { repo.deleteActivityEntry("activity-1") } throws
            IllegalStateException("the write was rejected")
        stubMetricSamples(repo)
        val vm = activityDetailViewModel(repo, "activity-1")
        var deleted = false

        vm.deleteActivity { deleted = true }

        // A failed delete must not look like a successful one.
        assertFalse(vm.uiState.value.isDeleting)
        assertEquals(workout, vm.uiState.value.workout)
        assertEquals(false, deleted)
        assertEquals(ScreenError.Message("the write was rejected"), vm.uiState.value.error)
    }

    @Test fun `deleteActivity ignores workout not created by OpenVitals`() = runTest {
        val workout = workout(id = "activity-1", isOwnEntry = false)
        val repo = mockk<ActivityRepository>(relaxed = true)
        coEvery { repo.loadWorkoutSnapshot("activity-1") } returns workout.snapshot()
        stubMetricSamples(repo)
        val vm = activityDetailViewModel(repo, "activity-1")

        vm.deleteActivity()

        assertEquals(workout, vm.uiState.value.workout)
        coVerify(exactly = 0) { repo.deleteActivityEntry(any()) }
    }

    @Test fun `load cuts splits at the preferred distance`() = runTest {
        val workout = workout(id = "activity-1", totalDistanceMeters = 3_000.0)
        val repo = mockk<ActivityRepository>()
        coEvery { repo.loadWorkoutSnapshot("activity-1") } returns workout.snapshot()
        stubMetricSamples(repo)

        val vm = activityDetailViewModel(
            repo,
            "activity-1",
            preferences = FakePreferences(initialSplitDistanceMeters = 1_000.0),
        )

        val state = vm.uiState.value
        assertEquals(SplitSource.ESTIMATED, state.splits.source)
        assertEquals(3, state.splits.splits.size)
        assertEquals(1_000.0, state.splitDistanceMeters, 0.001)
        // The estimated source spreads the average over every split, so the scale collapses.
        assertEquals(state.slowestSplitPaceSeconds, state.fastestSplitPaceSeconds)
        // …and the split-speed trace must refuse to draw the flat line.
        assertNull(state.splitSpeedTrace)
    }

    @Test fun `split distance preference change re-cuts splits without reloading`() = runTest {
        val workout = workout(id = "activity-1", totalDistanceMeters = 3_000.0)
        val repo = mockk<ActivityRepository>()
        coEvery { repo.loadWorkoutSnapshot("activity-1") } returns workout.snapshot()
        stubMetricSamples(repo)
        val preferences = FakePreferences(initialSplitDistanceMeters = 1_000.0)
        val vm = activityDetailViewModel(repo, "activity-1", preferences = preferences)
        assertEquals(3, vm.uiState.value.splits.splits.size)

        preferences.activitySplitDistanceMeters = 500.0

        assertEquals(6, vm.uiState.value.splits.splits.size)
        assertEquals(500.0, vm.uiState.value.splitDistanceMeters, 0.001)
        // A preference change is a state update, not a Health Connect reload.
        coVerify(exactly = 1) { repo.loadWorkoutSnapshot("activity-1") }
    }

    @Test fun `the comparison reads in full only the earlier workouts of the type`() = runTest {
        val open = workout(id = "activity-1", totalDistanceMeters = 10_000.0)
        val earlier = (1L..3L).map { days ->
            val start = Instant.EPOCH.minus(Duration.ofDays(days * 3))
            workout(id = "run-$days", totalDistanceMeters = 10_000.0)
                .copy(startTime = start, endTime = start.plusSeconds(3_900), durationMs = 3_900_000)
        }
        val ride = workout(id = "ride", totalDistanceMeters = 10_000.0)
            .copy(exerciseType = 8, startTime = Instant.EPOCH.minus(Duration.ofDays(2)))
        val repo = mockk<ActivityRepository>()
        coEvery { repo.loadWorkoutSnapshot("activity-1") } returns open.snapshot()
        coEvery { repo.loadWorkouts(any(), any()) } returns earlier + ride
        earlier.forEach { coEvery { repo.loadWorkout(it.id) } returns it }
        stubMetricSamples(repo)

        val vm = activityDetailViewModel(repo, "activity-1")

        assertEquals(3, vm.uiState.value.comparison?.workouts)
        coVerify(exactly = 0) { repo.loadWorkout("ride") }
        coVerify(exactly = 0) { repo.loadWorkoutsWithMetrics(any(), any()) }
    }

    @Test fun `the reads that hang on the session run together`() = runTest {
        val repo = mockk<ActivityRepository>()
        val speedRead = CompletableDeferred<List<SpeedSample>>()
        coEvery { repo.loadWorkoutSnapshot("activity-1") } returns workout(id = "activity-1").snapshot()
        coEvery { repo.loadSpeedSamples(any(), any()) } coAnswers { speedRead.await() }
        coEvery { repo.loadActivityCadenceSamples(any(), any()) } returns emptyList()

        val vm = activityDetailViewModel(repo, "activity-1")

        // The cadence read used to wait for the speed read to finish.
        assertTrue(vm.uiState.value.isLoading)
        coVerify(exactly = 1) { repo.loadActivityCadenceSamples(any(), any()) }

        speedRead.complete(emptyList())
        assertFalse(vm.uiState.value.isLoading)
    }

    @Test fun `a failing heart rate read shows an error`() = runTest {
        // It used to leave the load coroutine uncaught, which ends the process.
        val repo = mockk<ActivityRepository>()
        val heartRepo = mockk<HeartRepository>()
        coEvery { repo.loadWorkoutSnapshot("activity-1") } returns workout(id = "activity-1").snapshot()
        stubMetricSamples(repo)
        coEvery { heartRepo.loadHeartRateSamples(any<Instant>(), any<Instant>()) } throws
            IllegalStateException("rate limited")

        val vm = activityDetailViewModel(repo, "activity-1", heartRepository = heartRepo)

        assertFalse(vm.uiState.value.isLoading)
        assertEquals(ScreenError.Message("rate limited"), vm.uiState.value.error)
    }

    @Test fun `a failing cadence read costs the card, not the screen`() = runTest {
        val workout = workout(id = "activity-1", totalDistanceMeters = 3_000.0)
        val repo = mockk<ActivityRepository>()
        coEvery { repo.loadWorkoutSnapshot("activity-1") } returns workout.snapshot()
        coEvery { repo.loadSpeedSamples(any(), any()) } returns listOf(
            SpeedSample(workout.startTime, 2.0, "test"),
            SpeedSample(workout.startTime.plusSeconds(60), 4.0, "test"),
        )
        coEvery { repo.loadActivityCadenceSamples(any(), any()) } throws
            SecurityException("no cadence permission")

        val vm = activityDetailViewModel(repo, "activity-1")

        // The cadence card is empty, the speed card is not, and the screen renders.
        val state = vm.uiState.value
        assertTrue(state.cadenceSamples.isEmpty())
        assertEquals(2, state.speedSamples.size)
        assertEquals(workout.id, state.workout?.id)
        assertNull(state.error)
    }

    @Test fun `a failing speed read degrades to estimated splits instead of blowing up the screen`() = runTest {
        val workout = workout(id = "activity-1", totalDistanceMeters = 3_000.0)
        val repo = mockk<ActivityRepository>()
        coEvery { repo.loadWorkoutSnapshot("activity-1") } returns workout.snapshot()
        coEvery { repo.loadActivityCadenceSamples(any(), any()) } returns emptyList()
        coEvery { repo.loadSpeedSamples(any(), any()) } throws
            SecurityException("no speed permission")

        val vm = activityDetailViewModel(
            repo,
            "activity-1",
            preferences = FakePreferences(initialSplitDistanceMeters = 1_000.0),
        )

        val state = vm.uiState.value
        assertTrue(state.speedSamples.isEmpty())
        assertEquals(SplitSource.ESTIMATED, state.splits.source)
        assertEquals(3, state.splits.splits.size)
        assertNull(state.error)
    }

    @Test fun `a failing marker read costs the marks, not the screen`() = runTest {
        // Kotlin folds the session metrics into loadWorkout, so the marker read is the degrading read.
        val workout = workout(id = "activity-1")
        val repo = mockk<ActivityRepository>()
        val markerRepo = mockk<ActivityMarkerRepository>()
        coEvery { repo.loadWorkoutSnapshot("activity-1") } returns workout.snapshot()
        stubMetricSamples(repo)
        every { markerRepo.markersForActivity(any()) } throws
            IllegalStateException("the marker store is corrupt")

        val vm = activityDetailViewModel(repo, "activity-1", markerRepository = markerRepo)

        val state = vm.uiState.value
        assertTrue(state.markers.isEmpty())
        assertEquals(workout.id, state.workout?.id)
        assertNull(state.error)
    }

    @Test fun `an older marker refresh never replaces markers loaded by a reload`() = runTest {
        val workout = workout(id = "activity-1", isOwnEntry = true)
        val repo = mockk<ActivityRepository>()
        val markerRepo = mockk<ActivityMarkerRepository>()
        val old = listOf(ActivityRecordingMarker("marker", Instant.EPOCH, 0.0, 0.0, null, "Old"))
        val new = old.map { it.copy(name = "New") }
        coEvery { repo.loadWorkoutSnapshot(workout.id) } returns workout.snapshot()
        stubMetricSamples(repo)
        every { markerRepo.markersForActivity(workout.id, null) } returns old
        coEvery { markerRepo.recoverPhotoFiles() } returns Unit
        val vm = activityDetailViewModel(repo, workout.id, markerRepository = markerRepo)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        coEvery { markerRepo.recoverPhotoFiles() } coAnswers {
            entered.complete(Unit)
            withContext(NonCancellable) { release.await() }
        }
        vm.refreshMarkers()
        entered.await()
        every { markerRepo.markersForActivity(workout.id, null) } returns new
        coEvery { markerRepo.recoverPhotoFiles() } returns Unit

        vm.load()
        vm.uiState.first { !it.isLoading && it.markers == new }
        release.complete(Unit)
        yield()

        assertEquals(new, vm.uiState.value.markers)
    }

    @Test fun `a failed recovery read costs the card, not the screen`() = runTest {
        val workout = workout(
            id = "activity-1",
            segments = listOf(trailingRestSegment(Instant.EPOCH.plusSeconds(3_600))),
        )
        val recoveryStart = Instant.EPOCH.plusSeconds(3_600 - 120)
        val sessionSamples = listOf(HeartRateSample(workout.startTime, 120L, "test"))
        val repo = mockk<ActivityRepository>()
        val heartRepo = mockk<HeartRepository>()
        coEvery { repo.loadWorkoutSnapshot("activity-1") } returns workout.snapshot()
        stubMetricSamples(repo)
        coEvery {
            heartRepo.loadHeartRateSamples(workout.startTime, workout.endTime)
        } returns sessionSamples
        coEvery {
            heartRepo.loadHeartRateSamples(recoveryStart.minusSeconds(60), any())
        } throws SecurityException("no heart rate permission")

        val vm = activityDetailViewModel(repo, "activity-1", heartRepository = heartRepo)

        // The workout still loads, its own samples are there, and the recovery
        // card simply has nothing to draw.
        val state = vm.uiState.value
        assertEquals(workout.id, state.workout?.id)
        assertEquals(sessionSamples, state.heartRateSamples)
        assertNull(state.heartRateRecovery)
        assertNull(state.error)
    }

    @Test fun `the VO2 max is the reading closest to the workout's end`() = runTest {
        val workout = workout(id = "activity-1")
        val repo = mockk<ActivityRepository>()
        coEvery { repo.loadWorkoutSnapshot("activity-1") } returns workout.snapshot()
        stubMetricSamples(repo)
        val vitals = vitalsWithVo2Max(workout.endTime to 45.0, workout.endTime.plusSeconds(25 * 60) to 41.0)

        val vm = activityDetailViewModel(repo, "activity-1", vitalsRepository = vitals)

        assertEquals(45.0, vm.uiState.value.vo2Max!!, 0.0)
    }

    @Test fun `a VO2 max written after the end is the workout's unless a later workout began before it`() = runTest {
        val workout = workout(id = "activity-1")
        val next = workout(id = "activity-2").copy(
            startTime = workout.endTime.plusSeconds(5 * 60),
            endTime = workout.endTime.plusSeconds(25 * 60),
        )
        val repo = mockk<ActivityRepository>()
        coEvery { repo.loadWorkoutSnapshot("activity-1") } returns workout.snapshot()
        stubMetricSamples(repo)
        val vitals = vitalsWithVo2Max(workout.endTime.plusSeconds(25 * 60) to 41.0)

        coEvery { repo.loadWorkouts(any<LocalDate>(), any<LocalDate>()) } returns listOf(workout)
        assertEquals(41.0, activityDetailViewModel(repo, "activity-1", vitalsRepository = vitals).uiState.value.vo2Max!!, 0.0)

        coEvery { repo.loadWorkouts(any<LocalDate>(), any<LocalDate>()) } returns listOf(workout, next)
        assertNull(activityDetailViewModel(repo, "activity-1", vitalsRepository = vitals).uiState.value.vo2Max)
    }

    private fun vitalsWithVo2Max(vararg readings: Pair<Instant, Double>) = mockk<VitalsRepository> {
        coEvery { loadVo2Max(any(), any()) } returns readings.map { (time, value) ->
            Vo2MaxEntry(time = time, vo2MaxMlPerKgPerMin = value, source = "test")
        }
    }

    private fun activityDetailViewModel(
        repo: ActivityRepository,
        activityId: String,
        heartRepository: HeartRepository? = null,
        markerRepository: ActivityMarkerRepository? = null,
        vitalsRepository: VitalsRepository? = null,
        mirrorSync: MirrorSync? = null,
        preferences: FakePreferences = FakePreferences(),
    ) = ActivityDetailViewModel(
        repository = repo,
        heartRepository = heartRepository,
        markerRepository = markerRepository,
        vitalsRepository = vitalsRepository,
        mirrorSync = mirrorSync,
        bodyProfilePreferences = preferences,
        calibrationPreferences = preferences,
        splitPreferences = preferences,
        dispatchers = mainDispatcherRule.dispatcherProvider,
        savedStateHandle = SavedStateHandle(mapOf(ACTIVITY_DETAIL_ID_ARG to activityId)),
    )

    private fun ExerciseData.snapshot(gaps: List<RouteGap>? = emptyList()) = WorkoutRouteSnapshot(this, gaps)

    private fun stubMetricSamples(repo: ActivityRepository) {
        coEvery { repo.loadSpeedSamples(any(), any()) } returns emptyList()
        coEvery { repo.loadActivityCadenceSamples(any(), any()) } returns emptyList()
        coEvery { repo.loadPowerSamples(any(), any()) } returns emptyList()
    }

    private fun workout(
        id: String,
        isOwnEntry: Boolean = false,
        totalDistanceMeters: Double? = null,
        segments: List<ExerciseSegmentData> = emptyList(),
    ) = ExerciseData(
        id = id,
        title = "Morning run",
        exerciseType = 56,
        startTime = Instant.EPOCH,
        endTime = Instant.EPOCH.plusSeconds(3_600),
        durationMs = 3_600_000,
        source = "test",
        isOwnEntry = isOwnEntry,
        totalDistanceMeters = totalDistanceMeters,
        segments = segments,
    )

    @Test fun `recovery window issues its own heart rate read and exposes the reading`() = runTest {
        val workout = workout(
            id = "activity-1",
            segments = listOf(trailingRestSegment(Instant.EPOCH.plusSeconds(3_600))),
        )
        val recoveryStart = Instant.EPOCH.plusSeconds(3_600 - 120)
        val readStart = recoveryStart.minusSeconds(60)
        val readEnd = recoveryStart.plusSeconds(5 * 60 + 30)
        val repo = mockk<ActivityRepository>()
        val heartRepo = mockk<HeartRepository>()
        coEvery { repo.loadWorkoutSnapshot("activity-1") } returns workout.snapshot()
        stubMetricSamples(repo)
        coEvery {
            heartRepo.loadHeartRateSamples(workout.startTime, workout.endTime)
        } returns emptyList()
        coEvery { heartRepo.loadHeartRateSamples(readStart, readEnd) } returns listOf(
            HeartRateSample(recoveryStart.minusSeconds(4), 176L, "test"),
            HeartRateSample(recoveryStart.minusSeconds(2), 178L, "test"),
            HeartRateSample(recoveryStart.plusSeconds(60), 140L, "test"),
        )
        coEvery { heartRepo.loadMaxHeartRate(any(), any()) } returns null
        coEvery { heartRepo.loadRestingHeartRate(any()) } returns null

        val vm = activityDetailViewModel(repo, "activity-1", heartRepository = heartRepo)

        val reading = requireNotNull(vm.uiState.value.heartRateRecovery)
        assertEquals(178L, reading.peakBpm)
        assertEquals(38L, reading.headlineDropBpm)
        coVerify(exactly = 1) { heartRepo.loadHeartRateSamples(readStart, readEnd) }
        // The year-long observed maximum up to the workout's end, read once for the zones and the recovery.
        coVerify(exactly = 1) { heartRepo.loadMaxHeartRate(workout.endTime.minus(Duration.ofDays(365)), workout.endTime) }
    }

    @Test fun `no recovery window issues no extra heart rate read`() = runTest {
        val workout = workout(id = "activity-1")
        val repo = mockk<ActivityRepository>()
        val heartRepo = mockk<HeartRepository>()
        coEvery { repo.loadWorkoutSnapshot("activity-1") } returns workout.snapshot()
        stubMetricSamples(repo)
        coEvery {
            heartRepo.loadHeartRateSamples(workout.startTime, workout.endTime)
        } returns emptyList()

        val vm = activityDetailViewModel(repo, "activity-1", heartRepository = heartRepo)

        assertNull(vm.uiState.value.heartRateRecovery)
        coVerify(exactly = 1) { heartRepo.loadHeartRateSamples(any<Instant>(), any<Instant>()) }
    }

    private fun trailingRestSegment(sessionEnd: Instant) = ExerciseSegmentData(
        startTime = sessionEnd.minusSeconds(120),
        endTime = sessionEnd,
        segmentType = ExerciseSegment.EXERCISE_SEGMENT_TYPE_REST,
        repetitions = 0,
    )
}
