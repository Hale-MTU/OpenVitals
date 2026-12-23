package tech.mmarca.openvitals.features.settings

import android.net.Uri
import android.util.Log
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.work.WorkInfo
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import tech.mmarca.healthcalculations.preferences.StrideLength
import tech.mmarca.openvitals.core.geo.HgtResolution
import tech.mmarca.openvitals.core.geo.HgtTileKey
import tech.mmarca.openvitals.data.repository.PreferencesRepository
import tech.mmarca.openvitals.data.repository.contract.SessionDistancePreferences
import tech.mmarca.openvitals.data.sync.StepDistanceBackfillService
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingPreferences
import tech.mmarca.openvitals.domain.preferences.AutoIdleMode
import tech.mmarca.openvitals.domain.preferences.UnitSystem
import tech.mmarca.openvitals.features.activity.elevation.ElevationTile
import tech.mmarca.openvitals.features.activity.elevation.ElevationTileLibraryState
import tech.mmarca.openvitals.features.activity.elevation.ElevationTileRepository
import tech.mmarca.openvitals.features.activity.maps.OfflineMapImportResult
import tech.mmarca.openvitals.features.activity.maps.OfflineMapImportWorkController
import tech.mmarca.openvitals.features.activity.maps.OfflineMapLibraryState
import tech.mmarca.openvitals.features.activity.maps.OfflineMapOriginalDeletion
import tech.mmarca.openvitals.features.activity.maps.OfflineMapPack
import tech.mmarca.openvitals.features.activity.maps.OfflineMapRepository
import tech.mmarca.openvitals.features.manualentry.activity.recording.RecordingVoiceCheck
import tech.mmarca.openvitals.features.manualentry.activity.recording.SpeechOutcome
import tech.mmarca.openvitals.features.manualentry.activity.recording.VoiceCheckResult
import tech.mmarca.openvitals.util.MainDispatcherRule

@OptIn(ExperimentalCoroutinesApi::class)
class ActivitiesSettingsViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.d(any(), any()) } returns 0
        every { Log.e(any(), any()) } returns 0
        every { Log.e(any(), any(), any()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>(), any()) } returns 0
    }

    @After
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    @Test fun `the voice check runs once at a time and keeps what came of it`() = runTest {
        val result = VoiceCheckResult(SpeechOutcome.NO_ENGINE, mediaVolumeOff = false)
        val check = mockk<RecordingVoiceCheck>()
        coEvery { check.run() } coAnswers {
            delay(1_000)
            result
        }
        val vm = viewModel(voiceCheck = check)

        vm.checkVoice()
        vm.checkVoice()
        assertEquals(VoiceCheckState.Running, vm.uiState.value.voiceCheck)
        advanceUntilIdle()

        assertEquals(VoiceCheckState.Done(result), vm.uiState.value.voiceCheck)
        coVerify(exactly = 1) { check.run() }
    }

    @Test fun `the original of an imported map is offered until it is deleted`() = runTest {
        val controller = importedMapController()
        val outcomes = ArrayDeque(listOf(OfflineMapOriginalDeletion.KEPT, OfflineMapOriginalDeletion.DELETED))
        coEvery { controller.deleteOriginal(any()) } coAnswers {
            delay(1_000)
            outcomes.removeFirst()
        }
        val vm = viewModel(offlineMapRepository = offlineMapRepository(listOf(importedMap)), offlineMapImportWorkController = controller)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.offersOfflineMapOriginal)

        vm.deleteOfflineMapOriginal()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.offersOfflineMapOriginal)
        assertTrue(vm.uiState.value.offlineMapOriginalDeleteFailed)

        // A double tap deletes once.
        vm.deleteOfflineMapOriginal()
        vm.deleteOfflineMapOriginal()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.offersOfflineMapOriginal)
        assertFalse(vm.uiState.value.offlineMapOriginalDeleteFailed)
        coVerify(exactly = 2) { controller.deleteOriginal(any()) }
    }

    @Test fun `an original the user removed meanwhile is not a failure`() = runTest {
        val controller = importedMapController()
        coEvery { controller.deleteOriginal(any()) } returns OfflineMapOriginalDeletion.GONE
        val vm = viewModel(offlineMapRepository = offlineMapRepository(listOf(importedMap)), offlineMapImportWorkController = controller)
        advanceUntilIdle()

        vm.deleteOfflineMapOriginal()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.offersOfflineMapOriginal)
        assertFalse(vm.uiState.value.offlineMapOriginalDeleteFailed)
    }

    @Test fun `an original that was replaced is not offered again, and the card says it was not deleted`() = runTest {
        val controller = importedMapController()
        coEvery { controller.deleteOriginal(any()) } returns OfflineMapOriginalDeletion.KEPT
        coEvery { controller.hasOriginal(any()) } returnsMany listOf(true, false)
        val vm = viewModel(offlineMapRepository = offlineMapRepository(listOf(importedMap)), offlineMapImportWorkController = controller)
        advanceUntilIdle()

        vm.deleteOfflineMapOriginal()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.offersOfflineMapOriginal)
        assertTrue(vm.uiState.value.offlineMapOriginalDeleteFailed)
    }

    @Test fun `a refused delete does not offer the original again once the imported map is being deleted`() = runTest {
        val repository = offlineMapRepository(listOf(importedMap))
        coEvery { repository.deleteMap(any()) } coAnswers { awaitCancellation() }
        val controller = importedMapController()
        coEvery { controller.deleteOriginal(any()) } coAnswers {
            delay(1_000)
            OfflineMapOriginalDeletion.KEPT
        }
        val vm = viewModel(offlineMapRepository = repository, offlineMapImportWorkController = controller)
        advanceUntilIdle()

        vm.deleteOfflineMapOriginal()
        vm.deleteOfflineMap(importedMap.id)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.offersOfflineMapOriginal)
        assertFalse(vm.uiState.value.offlineMapOriginalDeleteFailed)
    }

    @Test fun `the original is withdrawn the moment the imported map is deleted, not when that is done`() = runTest {
        val repository = offlineMapRepository(listOf(importedMap))
        coEvery { repository.deleteMap(any()) } coAnswers { awaitCancellation() }
        val controller = importedMapController()
        val vm = viewModel(offlineMapRepository = repository, offlineMapImportWorkController = controller)
        advanceUntilIdle()

        vm.deleteOfflineMap("another-map")
        assertTrue(vm.uiState.value.offersOfflineMapOriginal)
        vm.deleteOfflineMap(importedMap.id)
        vm.deleteOfflineMapOriginal()
        advanceUntilIdle()
        coVerify(exactly = 0) { controller.deleteOriginal(any()) }
    }

    @Test fun `the original is not offered once the imported map was deleted, since it is the last copy`() = runTest {
        val maps = MutableStateFlow(OfflineMapLibraryState(listOf(importedMap)))
        val repository = offlineMapRepository().also { every { it.state } returns maps }
        val controller = importedMapController()
        val vm = viewModel(offlineMapRepository = repository, offlineMapImportWorkController = controller)
        advanceUntilIdle()

        maps.value = OfflineMapLibraryState()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.offersOfflineMapOriginal)
        vm.deleteOfflineMapOriginal()
        advanceUntilIdle()
        coVerify(exactly = 0) { controller.deleteOriginal(any()) }
    }

    private val importedMap = OfflineMapPack("estonia-1", "estonia", "estonia.map", 512, 0, "/estonia-1.map")

    private fun importedMapController() = offlineMapImportController().also { controller ->
        every { controller.workInfos } returns flowOf(listOf(mockk { every { state } returns WorkInfo.State.SUCCEEDED }))
        every { controller.resultFor(any()) } returns OfflineMapImportResult("estonia-1", "estonia", 512)
        coEvery { controller.hasOriginal(any()) } returns true
    }

    @Test fun `saving the step distance backfill normalizes and kicks a sync`() = runTest {
        val prefs = prefs()
        val service = mockk<StepDistanceBackfillService>(relaxed = true)
        val vm = viewModel(preferencesRepository = prefs, stepDistanceBackfillService = service)

        vm.saveStepDistanceBackfill(enabled = true, strideMeters = 9.0)
        advanceUntilIdle()

        verify { prefs.strideLengthMeters = StrideLength.maxMeters }
        verify { prefs.stepDistanceBackfillEnabled = true }
        coVerify(exactly = 1) { service.syncNow() }
        coVerify(exactly = 0) { service.purgeDerivedRecords() }
        assertEquals(StrideLength.maxMeters, vm.uiState.value.strideLengthMeters, 0.0)
    }

    @Test fun `disabling the step distance backfill purges derived records`() = runTest {
        val prefs = prefs()
        every { prefs.stepDistanceBackfillEnabled } returns true
        val service = mockk<StepDistanceBackfillService>(relaxed = true)
        val vm = viewModel(preferencesRepository = prefs, stepDistanceBackfillService = service)

        vm.saveStepDistanceBackfill(enabled = false, strideMeters = 0.7)
        advanceUntilIdle()

        coVerify(exactly = 1) { service.purgeDerivedRecords() }
        coVerify(exactly = 0) { service.syncNow() }
    }

    @Test fun `updateActivityRecordingPreferences persists preference and updates ui state`() = runTest {
        val prefs = prefs()
        val vm = viewModel(preferencesRepository = prefs)
        val recordingPreferences = ActivityRecordingPreferences(
            autoIdleMode = AutoIdleMode.OFF,
            autoIdleTimeoutSeconds = 30,
            keepScreenOnDuringRecording = true,
            requiredGpsAccuracyMeters = 50,
            routeGapMeters = null,
            barometerClimbEnabled = false,
        )

        vm.updateActivityRecordingPreferences(recordingPreferences)

        verify { prefs.setActivityRecordingPreferences(recordingPreferences) }
        assertEquals(recordingPreferences, vm.uiState.value.activityRecordingPreferences)
    }

    @Test fun `selectFavoriteActivity persists preference and updates ui state`() = runTest {
        val prefs = prefs()
        val vm = viewModel(preferencesRepository = prefs)

        vm.selectFavoriteActivity(ExerciseSessionRecord.EXERCISE_TYPE_BIKING)

        verify { prefs.favoriteActivityExerciseType = ExerciseSessionRecord.EXERCISE_TYPE_BIKING }
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_BIKING, vm.uiState.value.favoriteActivityExerciseType)
    }

    @Test fun `refresh reads the elevation correction preference`() = runTest {
        val prefs = prefs()
        every { prefs.elevationCorrectionEnabled } returns false
        val vm = viewModel(preferencesRepository = prefs)
        advanceUntilIdle()

        assertFalse(vm.uiState.value.elevationCorrectionEnabled)
    }

    @Test fun `toggling elevation correction writes the preference and the state`() = runTest {
        val prefs = prefs()
        val vm = viewModel(preferencesRepository = prefs)

        vm.setElevationCorrectionEnabled(false)

        verify { prefs.elevationCorrectionEnabled = false }
        assertFalse(vm.uiState.value.elevationCorrectionEnabled)
    }

    @Test fun `the route distance setting is read and written through its own store`() = runTest {
        val distancePrefs = object : SessionDistancePreferences {
            override var preferRouteDistance = true
        }
        val vm = viewModel(sessionDistancePreferences = distancePrefs)
        assertTrue(vm.uiState.value.preferRouteDistance)

        vm.setPreferRouteDistance(false)

        assertFalse(distancePrefs.preferRouteDistance)
        assertFalse(vm.uiState.value.preferRouteDistance)
    }

    @Test fun `importing an elevation tile reports the result and clears the busy flag`() = runTest {
        val repository = elevationTileRepository()
        val tile = elevationTile()
        coEvery { repository.importTile(any()) } returns tile
        val vm = viewModel(elevationTileRepository = repository)

        vm.importElevationTile(mockk<Uri>())
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isImportingElevationTile)
        assertEquals(tile, vm.uiState.value.elevationTileImportResult)
        assertNull(vm.uiState.value.elevationTileImportError)
    }

    @Test fun `a failed tile import surfaces the message`() = runTest {
        val repository = elevationTileRepository()
        coEvery { repository.importTile(any()) } throws IllegalArgumentException("Not an SRTM tile")
        val vm = viewModel(elevationTileRepository = repository)

        vm.importElevationTile(mockk<Uri>())
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isImportingElevationTile)
        assertEquals("Not an SRTM tile", vm.uiState.value.elevationTileImportError)
        assertNull(vm.uiState.value.elevationTileImportResult)
    }

    @Test fun `a second tile import while one runs is ignored`() = runTest {
        val repository = elevationTileRepository()
        coEvery { repository.importTile(any()) } coAnswers {
            delay(1_000)
            elevationTile()
        }
        val vm = viewModel(elevationTileRepository = repository)

        vm.importElevationTile(mockk<Uri>())
        vm.importElevationTile(mockk<Uri>())
        advanceUntilIdle()

        coVerify(exactly = 1) { repository.importTile(any()) }
    }

    @Test fun `deleting a tile delegates to the repository and reports a failure`() = runTest {
        val repository = elevationTileRepository()
        val key = HgtTileKey(45, 7)
        val vm = viewModel(elevationTileRepository = repository)

        vm.deleteElevationTile(key)
        advanceUntilIdle()
        coVerify(exactly = 1) { repository.deleteTile(key) }

        coEvery { repository.deleteTile(key) } throws IllegalStateException("locked")
        vm.deleteElevationTile(key)
        advanceUntilIdle()
        assertEquals("locked", vm.uiState.value.elevationTileImportError)
    }

    private fun elevationTile() = ElevationTile(
        key = HgtTileKey(45, 7),
        resolution = HgtResolution.THREE_ARC_SECOND,
        sizeBytes = HgtResolution.THREE_ARC_SECOND.byteSize,
        importedAtMillis = 0L,
        path = "/tiles/N45E007.hgt",
    )

    private fun viewModel(
        preferencesRepository: PreferencesRepository = prefs(),
        stepDistanceBackfillService: StepDistanceBackfillService = mockk(relaxed = true),
        offlineMapRepository: OfflineMapRepository = offlineMapRepository(),
        offlineMapImportWorkController: OfflineMapImportWorkController = offlineMapImportController(),
        elevationTileRepository: ElevationTileRepository = elevationTileRepository(),
        sessionDistancePreferences: SessionDistancePreferences = mockk(relaxed = true),
        voiceCheck: RecordingVoiceCheck = mockk(),
    ): ActivitiesSettingsViewModel =
        ActivitiesSettingsViewModel(
            preferencesRepository = preferencesRepository,
            stepDistanceBackfillService = stepDistanceBackfillService,
            offlineMapRepository = offlineMapRepository,
            offlineMapImportWorkController = offlineMapImportWorkController,
            elevationTileRepository = elevationTileRepository,
            coMapsNavigationRepository = mockk(relaxed = true),
            sessionDistancePreferences = sessionDistancePreferences,
            voiceCheck = voiceCheck,
        )

    private fun prefs(): PreferencesRepository =
        mockk<PreferencesRepository>().also { prefs ->
            every { prefs.unitSystem } returns UnitSystem.METRIC
            every { prefs.unitOverride(any()) } returns null
            every { prefs.favoriteActivityExerciseType } returns null
            every { prefs.favoriteActivityExerciseType = any() } just runs
            every { prefs.activitySplitDistanceMeters } returns 1000.0
            every { prefs.activitySplitDistanceMeters = any() } just runs
            every { prefs.stepDistanceBackfillEnabled } returns false
            every { prefs.stepDistanceBackfillEnabled = any() } just runs
            every { prefs.strideLengthMeters } returns 0.7
            every { prefs.strideLengthMeters = any() } just runs
            every { prefs.activityRecordingPreferences() } returns ActivityRecordingPreferences()
            every { prefs.setActivityRecordingPreferences(any()) } just runs
            every { prefs.elevationCorrectionEnabled } returns true
            every { prefs.elevationCorrectionEnabled = any() } just runs
        }

    private fun offlineMapRepository(maps: List<OfflineMapPack> = emptyList()): OfflineMapRepository =
        mockk<OfflineMapRepository>(relaxed = true).also { repository ->
            every { repository.state } returns MutableStateFlow(OfflineMapLibraryState(maps))
        }

    private fun elevationTileRepository(): ElevationTileRepository =
        mockk<ElevationTileRepository>(relaxed = true).also { repository ->
            every { repository.state } returns MutableStateFlow(ElevationTileLibraryState())
        }

    private fun offlineMapImportController(): OfflineMapImportWorkController =
        mockk<OfflineMapImportWorkController>(relaxed = true).also { controller ->
            every { controller.workInfos } returns emptyFlow()
        }
}
