package tech.mmarca.openvitals.data.repository

import android.content.Context
import android.content.SharedPreferences
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import tech.mmarca.healthcalculations.model.ActivityProgressPoint
import tech.mmarca.healthcalculations.model.DailySteps
import tech.mmarca.openvitals.core.period.PeriodLoadQuery
import tech.mmarca.openvitals.core.period.TimeRange
import tech.mmarca.openvitals.data.local.WorkoutRouteGapStore
import tech.mmarca.openvitals.data.repository.contract.CoMapsNavigationRepository
import tech.mmarca.openvitals.domain.model.DailyNutrition
import tech.mmarca.openvitals.domain.model.HealthConnectAvailability
import tech.mmarca.openvitals.healthconnect.HealthConnectManager

class ActivityRepositoryTest {

    private val stepsPermission = HealthPermission.getReadPermission(StepsRecord::class)
    private val distancePermission = HealthPermission.getReadPermission(DistanceRecord::class)
    private val totalCaloriesPermission = HealthPermission.getReadPermission(TotalCaloriesBurnedRecord::class)
    private val activeCaloriesPermission = HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class)
    private val bmrPermission = HealthPermission.getReadPermission(BasalMetabolicRateRecord::class)
    private val historyPermission = HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY

    @Test
    fun `a failed marker removal retries locally without deleting the workout again`() = runTest {
        val hc = hc(granted = setOf(HealthPermission.getWritePermission(ExerciseSessionRecord::class)))
        val markerStore = mockk<ActivityMarkerRepository>()
        coEvery { hc.deleteActivityEntry("workout-id") } returns "client-id"
        every { hc.workoutRouteGapStore } returns mockk(relaxUnitFun = true)
        coEvery { markerStore.deleteMarkersForActivity("workout-id", "client-id") } throws IllegalStateException("I/O")
        val repository = ActivityRepositoryImpl(hc, markerRepository = markerStore)

        assertEquals("I/O", runCatching { repository.deleteActivityEntry("workout-id") }.exceptionOrNull()?.message)
        coEvery { markerStore.deleteMarkersForActivity("workout-id", "client-id") } returns Unit
        repository.deleteActivityEntry("workout-id")

        coVerify(exactly = 1) { hc.deleteActivityEntry("workout-id") }
        coVerify(exactly = 2) { markerStore.deleteMarkersForActivity("workout-id", "client-id") }
    }

    @Test
    fun `failed gap cleanup retries the commit and keeps the client ID for marker and photo cleanup`() = runTest {
        val id = "workout-id"
        val clientId = "client-id"
        val hc = hc(granted = setOf(HealthPermission.getWritePermission(ExerciseSessionRecord::class)))
        val markers = mockk<ActivityMarkerRepository>(relaxUnitFun = true)
        val navigation = mockk<CoMapsNavigationRepository>(relaxUnitFun = true)
        val context = mockk<Context>()
        val prefs = mockk<SharedPreferences>()
        val editor = mockk<SharedPreferences.Editor>()
        var cachedGap = true
        every { context.getSharedPreferences(any(), Context.MODE_PRIVATE) } returns prefs
        every { prefs.contains(any()) } answers { firstArg<String>() == clientId && cachedGap }
        every { prefs.edit() } returns editor
        every { editor.remove(clientId) } answers { cachedGap = false; editor }
        every { editor.commit() } returnsMany listOf(false, true)
        every { hc.workoutRouteGapStore } returns WorkoutRouteGapStore(context)
        coEvery { hc.deleteActivityEntry(id) } returns clientId
        val repository = ActivityRepositoryImpl(hc, markerRepository = markers, coMapsNavigationRepository = navigation)

        val failure = runCatching { repository.deleteActivityEntry(id) }.exceptionOrNull()
        assertEquals("Unable to save workout route boundaries.", failure?.message)
        coVerify(exactly = 0) { markers.deleteMarkersForActivity(any(), any()) }
        verify(exactly = 0) { navigation.deleteSamples(any()) }

        repository.deleteActivityEntry(id)

        coVerify(exactly = 1) { hc.deleteActivityEntry(id) }
        verify(exactly = 2) { editor.commit() }
        coVerify(exactly = 1) { markers.deleteMarkersForActivity(id, clientId) }
        verify(exactly = 1) { navigation.deleteSamples(id) }
    }

    @Test
    fun `loadDailySteps reads steps when distance permission is missing`() = runTest {
        val start = LocalDate.of(2026, 5, 1)
        val end = LocalDate.of(2026, 5, 7)
        val dailySteps = listOf(DailySteps(date = end, steps = 4_000, distanceMeters = 0.0))
        val hc = hc(granted = setOf(stepsPermission), dailySteps = dailySteps)

        val result = ActivityRepositoryImpl(hc).loadDailySteps(start, end)

        assertEquals(dailySteps, result)
        coVerify {
            hc.readDailySteps(
                startDate = start,
                endDate = end,
                includeDistance = false,
                includeFloors = false,
                includeActiveCalories = false,
                includeElevation = false,
            )
        }
    }

    @Test
    fun `loadDailySteps clamps to recent days when history permission is required but missing`() = runTest {
        val start = LocalDate.of(2009, 1, 1)
        val end = LocalDate.of(2026, 6, 1)
        val hc = hc(
            granted = setOf(stepsPermission, distancePermission),
            additionalDataAccessPermissions = setOf(historyPermission),
        )

        ActivityRepositoryImpl(hc).loadDailySteps(start, end)

        coVerify {
            hc.readDailySteps(
                startDate = end.minusDays(29),
                endDate = end,
                includeDistance = true,
                includeFloors = false,
                includeActiveCalories = false,
                includeElevation = false,
            )
        }
    }

    @Test
    fun `loadDailySteps keeps full range when history permission is granted`() = runTest {
        val start = LocalDate.of(2009, 1, 1)
        val end = LocalDate.of(2026, 6, 1)
        val hc = hc(
            granted = setOf(stepsPermission, distancePermission, historyPermission),
            additionalDataAccessPermissions = setOf(historyPermission),
        )

        ActivityRepositoryImpl(hc).loadDailySteps(start, end)

        coVerify {
            hc.readDailySteps(
                startDate = start,
                endDate = end,
                includeDistance = true,
                includeFloors = false,
                includeActiveCalories = false,
                includeElevation = false,
            )
        }
    }

    @Test
    fun `DAY activity metric progress uses raw full data for selected day graph`() = runTest {
        val date = LocalDate.of(2026, 6, 1)
        val progress = listOf(
            ActivityProgressPoint(
                time = Instant.parse("2026-06-01T08:15:00Z"),
                totalSteps = 250L,
                totalDistanceMeters = 180.0,
                totalCaloriesBurnedKcal = 32.0,
                totalActiveCaloriesKcal = 18.0,
            ),
            ActivityProgressPoint(
                time = Instant.parse("2026-06-01T08:20:00Z"),
                totalSteps = 430L,
                totalDistanceMeters = 310.0,
                totalCaloriesBurnedKcal = 49.0,
                totalActiveCaloriesKcal = 30.0,
            ),
        )
        val hc = hc(
            granted = setOf(
                stepsPermission,
                distancePermission,
                totalCaloriesPermission,
                activeCaloriesPermission,
            ),
            activityProgress = progress,
        )

        val result = ActivityRepositoryImpl(hc).loadActivityPeriod(
            query = PeriodLoadQuery(range = TimeRange.DAY, anchorDate = date),
            includeSteps = true,
            includeNutrition = false,
        )

        assertEquals(progress, result.activityProgress)
        coVerify {
            hc.readActivityProgress(
                date = date,
                includeSteps = true,
                includeDistance = true,
                includeCalories = true,
                includeActiveCalories = true,
                includeCaloriesEstimate = false,
                includeWheelchairPushes = false,
                includeFloors = false,
                includeElevation = false,
            )
        }
    }

    @Test
    fun `loadDailyNutrition reads plain Health Connect total calories by default`() = runTest {
        val start = LocalDate.of(2026, 6, 1)
        val end = LocalDate.of(2026, 6, 7)
        val nutrition = listOf(DailyNutrition(date = start, hydrationLiters = 0.0, caloriesBurnedKcal = 123.0))
        val hc = mockk<HealthConnectManager>()
        every { hc.availability() } returns HealthConnectAvailability.AVAILABLE
        coEvery { hc.grantedPermissions() } returns setOf(
            totalCaloriesPermission,
            activeCaloriesPermission,
            bmrPermission,
        )
        coEvery {
            hc.readDailyNutrition(
                startDate = start,
                endDate = end,
                includeHydration = false,
                includeEstimatedCalories = false,
            )
        } returns nutrition

        val result = ActivityRepositoryImpl(hc).loadDailyNutrition(start, end)

        assertEquals(nutrition, result)
        coVerify(exactly = 0) {
            hc.readDailyNutrition(
                startDate = start,
                endDate = end,
                includeHydration = false,
                includeEstimatedCalories = true,
            )
        }
    }

    @Test
    fun `loadDailyNutrition enables OpenVitals calorie calculations when preference is on`() = runTest {
        val start = LocalDate.of(2026, 6, 1)
        val end = LocalDate.of(2026, 6, 7)
        val nutrition = listOf(DailyNutrition(date = start, hydrationLiters = 0.0, caloriesBurnedKcal = 456.0))
        val hc = mockk<HealthConnectManager>()
        val prefs = mockk<PreferencesRepository>()
        every { prefs.showOpenVitalsCalculatedCalories } returns true
        every { hc.availability() } returns HealthConnectAvailability.AVAILABLE
        coEvery { hc.grantedPermissions() } returns setOf(
            totalCaloriesPermission,
            activeCaloriesPermission,
            bmrPermission,
        )
        coEvery {
            hc.readDailyNutrition(
                startDate = start,
                endDate = end,
                includeHydration = false,
                includeEstimatedCalories = true,
            )
        } returns nutrition

        val result = ActivityRepositoryImpl(
            hc = hc,
            preferencesRepository = prefs,
        ).loadDailyNutrition(start, end)

        assertEquals(nutrition, result)
    }

    @Test
    fun `comparison-window opt-out reads only the current window`() = runTest {
        val date = LocalDate.of(2026, 6, 1)
        val hc = hc(granted = setOf(stepsPermission, totalCaloriesPermission))
        coEvery { hc.readDailyNutrition(any(), any(), any(), any(), any()) } returns emptyList()

        val result = ActivityRepositoryImpl(hc).loadActivityPeriod(
            query = PeriodLoadQuery(range = TimeRange.YEAR, anchorDate = date),
            includeSteps = true,
            includeNutrition = true,
            includeComparisonWindows = false,
        )

        // The comparison series come back empty rather than absent…
        assertEquals(emptyList<DailySteps>(), result.previousDailySteps)
        assertEquals(emptyList<DailySteps>(), result.baselineDailySteps)
        assertEquals(emptyList<DailyNutrition>(), result.previousNutrition)
        assertEquals(emptyList<DailyNutrition>(), result.baselineNutrition)
        // Only the current window was paid for; on Year the other windows are each another long read.
        coVerify(exactly = 1) {
            hc.readDailySteps(
                startDate = any(),
                endDate = any(),
                includeDistance = any(),
                includeFloors = any(),
                includeActiveCalories = any(),
                includeElevation = any(),
            )
        }
        coVerify(exactly = 1) { hc.readDailyNutrition(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `comparison windows are read by default`() = runTest {
        val date = LocalDate.of(2026, 6, 1)
        val hc = hc(granted = setOf(stepsPermission, totalCaloriesPermission))
        coEvery { hc.readDailyNutrition(any(), any(), any(), any(), any()) } returns emptyList()

        ActivityRepositoryImpl(hc).loadActivityPeriod(
            query = PeriodLoadQuery(range = TimeRange.WEEK, anchorDate = date),
            includeSteps = true,
            includeNutrition = true,
        )

        coVerify(exactly = 3) {
            hc.readDailySteps(
                startDate = any(),
                endDate = any(),
                includeDistance = any(),
                includeFloors = any(),
                includeActiveCalories = any(),
                includeElevation = any(),
            )
        }
        coVerify(exactly = 3) { hc.readDailyNutrition(any(), any(), any(), any(), any()) }
    }

    private fun hc(
        granted: Set<String>,
        dailySteps: List<DailySteps> = emptyList(),
        activityProgress: List<ActivityProgressPoint> = emptyList(),
        additionalDataAccessPermissions: Set<String> = emptySet(),
    ): HealthConnectManager =
        mockk<HealthConnectManager>().also { hc ->
            every { hc.availability() } returns HealthConnectAvailability.AVAILABLE
            every { hc.additionalDataAccessPermissions } returns additionalDataAccessPermissions
            coEvery { hc.grantedPermissions() } returns granted
            coEvery {
                hc.readDailySteps(
                    startDate = any(),
                    endDate = any(),
                    includeDistance = any(),
                    includeFloors = any(),
                    includeActiveCalories = any(),
                    includeElevation = any(),
                )
            } returns dailySteps
            coEvery {
                hc.readActivityProgress(
                    date = any(),
                    includeSteps = any(),
                    includeDistance = any(),
                    includeCalories = any(),
                    includeActiveCalories = any(),
                    includeCaloriesEstimate = any(),
                    includeWheelchairPushes = any(),
                    includeFloors = any(),
                    includeElevation = any(),
                )
            } returns activityProgress
        }
}
