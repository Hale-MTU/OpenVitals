package tech.mmarca.openvitals.healthconnect

import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import tech.mmarca.openvitals.domain.model.OwnActivityMetrics
import tech.mmarca.openvitals.domain.model.ActivityFormMetric
import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.FloorsClimbedRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.WheelchairPushesRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.testing.FakeHealthConnectClient
import androidx.health.connect.client.testing.stubs.MutableStub
import androidx.health.connect.client.time.TimeRangeFilter
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.time.Instant
import kotlin.reflect.KClass
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import tech.mmarca.openvitals.core.performance.DispatcherProvider
import tech.mmarca.openvitals.domain.model.ActivityRecordSource
import tech.mmarca.openvitals.domain.model.ActivityWriteRequest
import tech.mmarca.openvitals.domain.model.BleHeartRateSample
import tech.mmarca.openvitals.domain.model.BleRecordingSampleBuffer
import tech.mmarca.openvitals.domain.model.BleSpeedSample
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.openvitals.domain.model.importSessionClientRecordId

/** Write, edit and delete of an activity entry, on Google's fake client. */
class ActivityEntryWriteTest {

    private val fake = FakeHealthConnectClient().apply { setPackageName(APP_PACKAGE) }

    @Before
    fun setUp() {
        HealthConnectRateLimitBackoff.resetForTest()
        mockkStatic(Log::class)
        every { Log.d(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>(), any()) } returns 0
        every { Log.e(any(), any<String>(), any()) } returns 0
    }

    @After
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    @Test
    fun `deleting a workout keeps the metrics of one that starts inside its window`() = onTheTestClock {
        val client = client()
        val reader = reader(client)
        // Minute rounding makes this overlap easy: A ends 10:31, B starts 10:30.
        reader.writeActivityEntry(request(T10_00, T10_31, distanceMeters = 5_000.0, steps = 6_000))
        reader.writeActivityEntry(request(T10_30, T11_00, distanceMeters = 3_000.0, heartRate = listOf(T10_40 to 150L)))

        reader.deleteActivityEntry(client.sessionIdAt(T10_00))

        assertThat(client.all(ExerciseSessionRecord::class).map { it.startTime }).containsExactly(T10_30)
        assertThat(client.all(DistanceRecord::class).map { it.distance.inMeters }).containsExactly(3_000.0)
        assertThat(client.all(HeartRateRecord::class)).hasSize(1)
        assertThat(client.all(StepsRecord::class)).isEmpty()
    }

    @Test
    fun `a recording retry replaces its metrics without sweeping their new IDs`() = onTheTestClock {
        val client = client()
        val reader = reader(client)
        val request = request(
            T10_00, T11_00, distanceMeters = 5_000.0, steps = 6_000, heartRate = listOf(T10_40 to 150L),
        ).copy(recordingSessionClientId = "openvitals_activity_0_retry")
        reader.writeActivityEntry(request)
        val id = client.sessionIdAt(T10_00)
        reader.updateActivityEntry(id, request.copy(title = "Morning run"))

        assertThat(client.all(ExerciseSessionRecord::class).single().title).isEqualTo("Morning run")
        assertThat(client.all(DistanceRecord::class).single().distance.inMeters).isEqualTo(5_000.0)
        assertThat(client.all(StepsRecord::class).single().count).isEqualTo(6_000L)
        assertThat(client.all(HeartRateRecord::class).single().samples.single().beatsPerMinute).isEqualTo(150L)
    }

    @Test
    fun `editing a workout keeps the metrics of one that starts inside its window`() = onTheTestClock {
        val client = client()
        val reader = reader(client)
        reader.writeActivityEntry(request(T10_00, T10_31, distanceMeters = 5_000.0))
        reader.writeActivityEntry(request(T10_30, T11_00, distanceMeters = 3_000.0, heartRate = listOf(T10_40 to 150L)))

        reader.updateActivityEntry(client.sessionIdAt(T10_00), request(T10_00, T10_31, distanceMeters = 5_500.0))

        assertThat(client.all(DistanceRecord::class).map { it.distance.inMeters }).containsExactly(5_500.0, 3_000.0)
        assertThat(client.all(HeartRateRecord::class)).hasSize(1)
    }

    @Test
    fun `heart rate in Health Connect already is not written again`() = onTheTestClock {
        val client = client()
        val reader = reader(client)

        // Earbuds' readings that LibrePods wrote, streamed by OpenWatch, beside a watch's.
        reader.writeActivityEntry(
            request(T10_00, T11_00, heartRate = listOf(T10_10 to 140L), storedHeartRate = listOf(T10_40 to 150L)),
        )
        assertThat(client.all(HeartRateRecord::class).single().samples.map { it.beatsPerMinute }).containsExactly(140L)

        reader.writeActivityEntry(request(T11_00, T11_30, storedHeartRate = listOf(T11_10 to 150L)))
        assertThat(client.all(HeartRateRecord::class)).hasSize(1)
    }

    @Test
    fun `editing the title keeps the recorded heart rate`() = onTheTestClock {
        val client = client()
        val reader = reader(client)
        reader.writeActivityEntry(
            request(T10_00, T11_00, distanceMeters = 5_000.0, heartRate = listOf(T10_10 to 140L, T10_40 to 150L)),
        )

        // The edit form never carries the stored series.
        reader.updateActivityEntry(
            client.sessionIdAt(T10_00),
            request(T10_00, T11_00, distanceMeters = 5_200.0, title = "Morning run"),
        )

        val heartRate = client.all(HeartRateRecord::class).single()
        assertThat(heartRate.samples.map { it.beatsPerMinute }).containsExactly(140L, 150L).inOrder()
        assertThat(client.all(DistanceRecord::class).map { it.distance.inMeters }).containsExactly(5_200.0)
        assertThat(client.all(ExerciseSessionRecord::class).single().title).isEqualTo("Morning run")
    }

    @Test
    fun `moving the window rebuilds the series inside it and a delete still finds it`() = onTheTestClock {
        val client = client()
        val reader = reader(client)
        reader.writeActivityEntry(request(T10_00, T11_00, heartRate = listOf(T10_10 to 140L, T10_40 to 150L)))

        reader.updateActivityEntry(client.sessionIdAt(T10_00), request(T10_05, T10_30))

        val heartRate = client.all(HeartRateRecord::class).single()
        assertThat(heartRate.startTime).isEqualTo(T10_05)
        assertThat(heartRate.endTime).isEqualTo(T10_30)
        assertThat(heartRate.samples.map { it.beatsPerMinute }).containsExactly(140L)

        reader.deleteActivityEntry(client.sessionIdAt(T10_05))
        assertThat(client.all(HeartRateRecord::class)).isEmpty()
    }

    @Test
    fun `an edit that carries samples replaces the series`() = onTheTestClock {
        val client = client()
        val reader = reader(client)
        reader.writeActivityEntry(request(T10_00, T11_00, heartRate = listOf(T10_10 to 140L)))

        reader.updateActivityEntry(
            client.sessionIdAt(T10_00),
            request(T10_00, T11_00, heartRate = listOf(T10_40 to 160L)),
        )

        assertThat(client.all(HeartRateRecord::class).single().samples.map { it.beatsPerMinute })
            .containsExactly(160L)
    }

    @Test
    fun `a failed write leaves the workout as it was`() = onTheTestClock {
        val client = client()
        val reader = reader(client)
        reader.writeActivityEntry(request(T10_00, T11_00, distanceMeters = 5_000.0, title = "Run"))
        fake.overrides.insertRecords = MutableStub { throw IllegalStateException("rate limited") }

        val failure = runCatching {
            reader.updateActivityEntry(
                client.sessionIdAt(T10_00),
                request(T10_00, T11_00, distanceMeters = 5_500.0, title = "Morning run"),
            )
        }.exceptionOrNull()

        assertThat(failure).hasMessageThat().contains("rate limited")
        // The old order updated the session and deleted the distance before this insert ran.
        assertThat(client.all(DistanceRecord::class).map { it.distance.inMeters }).containsExactly(5_000.0)
        assertThat(client.all(ExerciseSessionRecord::class).single().title).isEqualTo("Run")
    }

    @Test
    fun `importing the same file twice stores the workout once`() = onTheTestClock {
        val client = client()
        val reader = reader(client)
        val imported = request(
            T10_00,
            T11_00,
            distanceMeters = 5_000.0,
            heartRate = listOf(T10_00 to 140L, T11_00.minusSeconds(1) to 140L),
            floors = 3.0,
            pushes = 120L,
        ).copy(importKey = "9f2c1a7b3e5d4f60a1b2c3d4", source = ActivityRecordSource.FILE)

        reader.writeActivityEntries(listOf(imported))
        reader.writeActivityEntries(listOf(imported))

        // A random client id stored a second session, distance and heart rate each time.
        assertThat(client.all(ExerciseSessionRecord::class)).hasSize(1)
        assertThat(client.all(DistanceRecord::class)).hasSize(1)
        assertThat(client.all(HeartRateRecord::class)).hasSize(1)
        assertThat(client.all(FloorsClimbedRecord::class)).hasSize(1)
        assertThat(client.all(WheelchairPushesRecord::class)).hasSize(1)
        // The id an importer can look the session up by is the one the reader wrote.
        assertThat(client.all(ExerciseSessionRecord::class).single().metadata.clientRecordId)
            .isEqualTo(imported.importSessionClientRecordId())
    }

    @Test
    fun `floors and pushes are written beside the session and deleted with it`() = onTheTestClock {
        val client = client()
        val reader = reader(client)
        reader.writeActivityEntry(request(T10_00, T11_00, floors = 12.0, pushes = 340L))

        val floors = client.all(FloorsClimbedRecord::class).single()
        assertThat(floors.floors).isEqualTo(12.0)
        assertThat(floors.startTime).isEqualTo(T10_00)
        assertThat(floors.endTime).isEqualTo(T11_00)
        assertThat(client.all(WheelchairPushesRecord::class).single().count).isEqualTo(340L)
        assertThat(reader.readOwnActivityMetrics(client.sessionIdAt(T10_00)))
            .isEqualTo(OwnActivityMetrics(floorsClimbed = 12.0, wheelchairPushes = 340L))

        reader.deleteActivityEntry(client.sessionIdAt(T10_00))

        assertThat(client.all(FloorsClimbedRecord::class)).isEmpty()
        assertThat(client.all(WheelchairPushesRecord::class)).isEmpty()
    }

    @Test
    fun `an edit that has no field for floors or pushes keeps them, and they move with the window`() = onTheTestClock {
        val client = client()
        val reader = reader(client)
        reader.writeActivityEntry(request(T10_00, T11_00, distanceMeters = 5_000.0, floors = 12.0, pushes = 340L))

        // The form edits the distance only; it never carries floors or pushes.
        reader.updateActivityEntry(
            client.sessionIdAt(T10_00),
            request(T10_10, T11_00, distanceMeters = 5_500.0).copy(editedMetrics = setOf(ActivityFormMetric.DISTANCE)),
        )

        val floors = client.all(FloorsClimbedRecord::class).single()
        assertThat(floors.floors).isEqualTo(12.0)
        assertThat(floors.startTime).isEqualTo(T10_10)
        assertThat(client.all(WheelchairPushesRecord::class).single().count).isEqualTo(340L)
        assertThat(client.all(DistanceRecord::class).single().distance.inMeters).isEqualTo(5_500.0)

        // The next delete still finds them under the new start.
        reader.deleteActivityEntry(client.sessionIdAt(T10_10))
        assertThat(client.all(FloorsClimbedRecord::class)).isEmpty()
        assertThat(client.all(WheelchairPushesRecord::class)).isEmpty()
    }

    @Test
    fun `a watch file is stored as recorded by a watch, not typed in on a phone`() = onTheTestClock {
        val client = client()
        val reader = reader(client)

        reader.writeActivityEntry(
            request(T10_00, T11_00, distanceMeters = 5_000.0).copy(importKey = "k1", source = ActivityRecordSource.WATCH),
        )
        reader.writeActivityEntry(request(T10_00.plusSeconds(7_200), T11_00.plusSeconds(7_200)))

        val (watch, typed) = client.all(ExerciseSessionRecord::class).sortedBy { it.startTime }
        assertThat(watch.metadata.recordingMethod).isEqualTo(Metadata.RECORDING_METHOD_ACTIVELY_RECORDED)
        assertThat(watch.metadata.device?.type).isEqualTo(Device.TYPE_WATCH)
        assertThat(typed.metadata.recordingMethod).isEqualTo(Metadata.RECORDING_METHOD_MANUAL_ENTRY)
    }

    @Test
    fun `an imported workout can still be deleted with all its records`() = onTheTestClock {
        val client = client()
        val reader = reader(client)
        reader.writeActivityEntry(
            request(T10_00, T11_00, distanceMeters = 5_000.0, heartRate = listOf(T10_10 to 140L))
                .copy(importKey = "k1", source = ActivityRecordSource.WATCH),
        )

        reader.deleteActivityEntry(client.sessionIdAt(T10_00))

        assertThat(client.all(ExerciseSessionRecord::class)).isEmpty()
        assertThat(client.all(DistanceRecord::class)).isEmpty()
        assertThat(client.all(HeartRateRecord::class)).isEmpty()
    }

    // A workout with a route reads over time as it went (#444).

    @Test
    fun `a recorded route stores its distance a minute at a time and its speed along it`() = onTheTestClock {
        val client = client()
        val reader = reader(client)
        // Ten minutes at 3 m/s from 10:00:30 in an eleven-minute session.
        reader.writeActivityEntry(request(T10_00, T10_11, distanceMeters = 1_850.0, route = run(T10_00.plusSeconds(30), 600)))

        val distances = client.all(DistanceRecord::class)
        assertThat(distances).hasSize(11)
        assertThat(distances.sumOf { it.distance.inMeters }).isWithin(1e-6).of(1_850.0)
        assertThat(distances.map { it.startTime }).containsExactlyElementsIn((0L..10L).map { T10_00.plusSeconds(it * 60) })
        // Health Sync read one session-long record as all of it in the first minute.
        assertThat(distances.maxOf { it.distance.inMeters }).isLessThan(200.0)
        val speed = client.all(SpeedRecord::class).single()
        assertThat(speed.samples.first().time).isEqualTo(T10_00.plusSeconds(30))
        assertThat(speed.samples.last().time).isEqualTo(T10_00.plusSeconds(630))
        assertThat(speed.samples[300].speed.inMetersPerSecond).isWithin(0.01).of(3.0)
    }

    @Test
    fun `a sensor's speed is not doubled by the route's`() = onTheTestClock {
        val client = client()
        val reader = reader(client)

        reader.writeActivityEntry(
            request(T10_00, T10_11, distanceMeters = 1_850.0, route = run(T10_00, 600), speed = listOf(T10_05 to 3.1)),
        )

        assertThat(client.all(SpeedRecord::class).single().samples.map { it.speed.inMetersPerSecond })
            .containsExactly(3.1)
    }

    @Test
    fun `without the grant to write speed the workout is saved without the route's speed`() = onTheTestClock {
        val client = client()
        val reader = reader(client)

        reader.writeActivityEntry(
            request(T10_00, T10_11, distanceMeters = 1_850.0, route = run(T10_00.plusSeconds(30), 600)),
            withRouteSpeed = false,
        )

        assertThat(client.all(SpeedRecord::class)).isEmpty()
        assertThat(client.all(DistanceRecord::class)).hasSize(11)
    }

    @Test
    fun `a route without a distance stores the speed along it and no distance`() = onTheTestClock {
        val client = client()
        val reader = reader(client)

        reader.writeActivityEntry(request(T10_00, T10_11, route = run(T10_00, 600)))

        assertThat(client.all(DistanceRecord::class)).isEmpty()
        assertThat(client.all(SpeedRecord::class)).hasSize(1)
    }

    @Test
    fun `importing a file with a route twice stores its series once`() = onTheTestClock {
        val client = client()
        val reader = reader(client)
        val imported = request(T10_00, T10_11, distanceMeters = 1_850.0, route = run(T10_00.plusSeconds(30), 600))
            .copy(importKey = "9f2c1a7b3e5d4f60a1b2c3d4", source = ActivityRecordSource.FILE)

        reader.writeActivityEntries(listOf(imported))
        reader.writeActivityEntries(listOf(imported))

        assertThat(client.all(DistanceRecord::class)).hasSize(11)
        assertThat(client.all(DistanceRecord::class).sumOf { it.distance.inMeters }).isWithin(1e-6).of(1_850.0)
        assertThat(client.all(SpeedRecord::class)).hasSize(1)
    }

    @Test
    fun `importing a file again replaces the one distance an earlier version stored`() = onTheTestClock {
        val client = client()
        val reader = reader(client)
        val key = "9f2c1a7b3e5d4f60a1b2c3d4"
        val withoutRoute = request(T10_00, T10_11, distanceMeters = 1_850.0)
            .copy(importKey = key, source = ActivityRecordSource.FILE)
        reader.writeActivityEntries(listOf(withoutRoute))

        reader.writeActivityEntries(listOf(withoutRoute.copy(routePoints = run(T10_00.plusSeconds(30), 600))))

        assertThat(client.all(DistanceRecord::class).sumOf { it.distance.inMeters }).isWithin(1e-6).of(1_850.0)
    }

    @Test
    fun `a title edit keeps the route's speed and its distance a minute at a time`() = onTheTestClock {
        val client = client()
        val reader = reader(client)
        val route = run(T10_00.plusSeconds(30), 600)
        reader.writeActivityEntry(request(T10_00, T10_11, distanceMeters = 1_850.0, route = route))

        // The edit form carries the route and the totals, never the stored series.
        reader.updateActivityEntry(
            client.sessionIdAt(T10_00),
            request(T10_00, T10_11, distanceMeters = 1_850.0, route = route, title = "Morning run"),
        )

        assertThat(client.all(DistanceRecord::class)).hasSize(11)
        assertThat(client.all(DistanceRecord::class).sumOf { it.distance.inMeters }).isWithin(1e-6).of(1_850.0)
        assertThat(client.all(SpeedRecord::class)).hasSize(1)
    }

    @Test
    fun `deleting a workout with a route deletes its speed and every piece of its distance`() = onTheTestClock {
        val client = client()
        val reader = reader(client)
        reader.writeActivityEntry(request(T10_00, T10_11, distanceMeters = 1_850.0, route = run(T10_00, 600)))

        reader.deleteActivityEntry(client.sessionIdAt(T10_00))

        assertThat(client.all(DistanceRecord::class)).isEmpty()
        assertThat(client.all(SpeedRecord::class)).isEmpty()
    }

    // An edit changes what the user changed, and nothing else.

    private suspend fun insertAsAnotherApp(record: Record) {
        fake.setPackageName("com.example.pedometer")
        fake.insertRecords(listOf(record))
        fake.setPackageName(APP_PACKAGE)
    }

    private fun otherAppsSteps(count: Long) = StepsRecord(
        startTime = T10_10,
        startZoneOffset = null,
        endTime = T10_40,
        endZoneOffset = null,
        count = count,
        metadata = Metadata.manualEntry(),
    )

    @Test
    fun `a title-only edit does not turn another app's steps into ours`() = onTheTestClock {
        val client = client()
        val reader = reader(client)
        reader.writeActivityEntry(request(T10_00, T11_00, distanceMeters = 5_000.0))
        insertAsAnotherApp(otherAppsSteps(800))

        // The old form was filled from every app's data, so it sent these values back.
        reader.updateActivityEntry(
            client.sessionIdAt(T10_00),
            request(T10_00, T11_00, distanceMeters = 5_300.0, steps = 800, title = "Morning run")
                .copy(editedMetrics = emptySet()),
        )

        val ownSteps = client.all(StepsRecord::class).filter { it.metadata.dataOrigin.packageName == APP_PACKAGE }
        assertThat(ownSteps).isEmpty()
        assertThat(client.all(DistanceRecord::class).map { it.distance.inMeters }).containsExactly(5_000.0)
        assertThat(client.all(ExerciseSessionRecord::class).single().title).isEqualTo("Morning run")
    }

    @Test
    fun `a total the form does not show survives an edit`() = onTheTestClock {
        // A run from a watch file has steps. The form shows steps only for step-counting types.
        val client = client()
        val reader = reader(client)
        reader.writeActivityEntry(request(T10_00, T11_00, distanceMeters = 5_000.0, steps = 6_200))

        reader.updateActivityEntry(
            client.sessionIdAt(T10_00),
            request(T10_00, T11_00, title = "Morning run").copy(editedMetrics = emptySet()),
        )

        assertThat(client.all(StepsRecord::class).map { it.count }).containsExactly(6_200L)
        assertThat(client.all(DistanceRecord::class).map { it.distance.inMeters }).containsExactly(5_000.0)
    }

    @Test
    fun `a total the user changed is replaced, and one the user cleared is removed`() = onTheTestClock {
        val client = client()
        val reader = reader(client)
        reader.writeActivityEntry(request(T10_00, T11_00, distanceMeters = 5_000.0, steps = 6_200))

        reader.updateActivityEntry(
            client.sessionIdAt(T10_00),
            request(T10_00, T11_00, distanceMeters = 5_400.0, steps = null)
                .copy(editedMetrics = setOf(ActivityFormMetric.DISTANCE, ActivityFormMetric.STEPS)),
        )

        assertThat(client.all(DistanceRecord::class).map { it.distance.inMeters }).containsExactly(5_400.0)
        assertThat(client.all(StepsRecord::class)).isEmpty()
    }

    @Test
    fun `untouched totals move with the window`() = onTheTestClock {
        val client = client()
        val reader = reader(client)
        reader.writeActivityEntry(request(T10_00, T11_00, distanceMeters = 5_000.0))

        reader.updateActivityEntry(
            client.sessionIdAt(T10_00),
            request(T10_10, T11_00).copy(editedMetrics = emptySet()),
        )

        val distance = client.all(DistanceRecord::class).single()
        assertThat(distance.distance.inMeters).isEqualTo(5_000.0)
        assertThat(distance.startTime).isEqualTo(T10_10)
        // The next edit or delete must still find it.
        reader.deleteActivityEntry(client.sessionIdAt(T10_10))
        assertThat(client.all(DistanceRecord::class)).isEmpty()
    }

    @Test
    fun `a workout we wrote shows its own calories, not every app's in its window`() = onTheTestClock {
        val client = client()
        val reader = reader(client)
        reader.writeActivityEntry(
            request(T10_00, T11_00).copy(activeCaloriesKcal = 250.0, totalCaloriesKcal = 290.0),
        )
        // A watch's all-day burn over the same hour.
        insertAsAnotherApp(
            ActiveCaloriesBurnedRecord(
                startTime = T10_10,
                startZoneOffset = null,
                endTime = T10_40,
                endZoneOffset = null,
                energy = Energy.kilocalories(10.0),
                metadata = Metadata.manualEntry(),
            ),
        )
        insertAsAnotherApp(
            TotalCaloriesBurnedRecord(
                startTime = T10_10,
                startZoneOffset = null,
                endTime = T10_40,
                endZoneOffset = null,
                energy = Energy.kilocalories(40.0),
                metadata = Metadata.manualEntry(),
            ),
        )

        val read = reader.readExerciseSession(
            id = client.sessionIdAt(T10_00),
            includeSteps = false,
            includeDistance = false,
            includeTotalCalories = true,
            includeActiveCalories = true,
            includeWheelchairPushes = false,
            includeFloors = false,
            includeElevation = false,
            includeSpeed = false,
            includePower = false,
            includeStepsCadence = false,
            includeCyclingCadence = false,
        )

        assertThat(read!!.activeCaloriesKcal).isEqualTo(250.0)
        assertThat(read.totalCaloriesKcal).isEqualTo(290.0)
    }

    @Test
    fun `the edit form is filled with our own totals only`() = onTheTestClock {
        val client = client()
        val reader = reader(client)
        reader.writeActivityEntry(request(T10_00, T11_00, distanceMeters = 5_000.0))
        insertAsAnotherApp(otherAppsSteps(800))

        val own = reader.readOwnActivityMetrics(client.sessionIdAt(T10_00))

        assertThat(own).isEqualTo(OwnActivityMetrics(distanceMeters = 5_000.0))
    }

    private val testDispatcher = StandardTestDispatcher()
    private val testDispatchers = object : DispatcherProvider {
        override val main = testDispatcher
        override val io = testDispatcher
        override val default = testDispatcher
    }

    /** Every read hops to the support's dispatcher, so on this one the whole read is test time. */
    private fun onTheTestClock(body: suspend CoroutineScope.() -> Unit) = runTest(testDispatcher) { body() }

    private fun request(
        start: Instant,
        end: Instant,
        distanceMeters: Double? = null,
        steps: Long? = null,
        heartRate: List<Pair<Instant, Long>> = emptyList(),
        storedHeartRate: List<Pair<Instant, Long>> = emptyList(),
        title: String? = null,
        floors: Double? = null,
        pushes: Long? = null,
        route: List<ExerciseRoutePoint> = emptyList(),
        speed: List<Pair<Instant, Double>> = emptyList(),
    ) = ActivityWriteRequest(
        exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
        startTime = start,
        endTime = end,
        title = title,
        routePoints = route,
        distanceMeters = distanceMeters,
        stepsCount = steps,
        floorsClimbed = floors,
        wheelchairPushes = pushes,
        bleSamples = BleRecordingSampleBuffer(
            heartRateSamples = (
                heartRate.map { (time, bpm) -> BleHeartRateSample(time, bpm) } +
                    storedHeartRate.map { (time, bpm) -> BleHeartRateSample(time, bpm, stored = true) }
                ).sortedBy { it.time },
            speedSamples = speed.map { (time, metersPerSecond) -> BleSpeedSample(time, metersPerSecond, isRunning = true) },
        ),
    )

    /** A fix a second for [seconds] seconds from [from], 3 m further north each time. */
    private fun run(from: Instant, seconds: Long): List<ExerciseRoutePoint> = (0L..seconds).map { second ->
        ExerciseRoutePoint(
            time = from.plusSeconds(second),
            latitude = 41.0 + second * 3.0 / 111_194.926644,
            longitude = 2.0,
            altitudeMeters = null,
            horizontalAccuracyMeters = 5.0,
            verticalAccuracyMeters = null,
        )
    }

    private suspend fun <T : Record> HealthConnectClient.all(type: KClass<T>): List<T> =
        readRecords(ReadRecordsRequest(type, TimeRangeFilter.between(DAY_START, DAY_END))).records

    private suspend fun HealthConnectClient.sessionIdAt(start: Instant): String =
        all(ExerciseSessionRecord::class).single { it.startTime == start }.metadata.id

    /** The wrapper reads by record id and matches ranges on start time, as Health Connect does. */
    private fun client(): HealthConnectClient =
        AggregatingFakeHealthConnectClient(fake, platformTimeRange = true)

    private fun reader(client: HealthConnectClient): ActivityHealthReader {
        val diagnostics = mockk<HealthConnectDiagnostics>()
        every { diagnostics.summary() } returns "test"
        val support = HealthConnectReaderSupport(
            clientProvider = { client },
            diagnostics = diagnostics,
            rateLimitMessage = { "rate limited" },
            dispatchers = testDispatchers,
        )
        return ActivityHealthReader(support, APP_PACKAGE)
    }

    private companion object {
        const val APP_PACKAGE = "tech.mmarca.openvitals"
        val DAY_START: Instant = Instant.parse("2026-03-10T00:00:00Z")
        val DAY_END: Instant = Instant.parse("2026-03-11T00:00:00Z")
        val T10_00: Instant = Instant.parse("2026-03-10T10:00:00Z")
        val T10_05: Instant = Instant.parse("2026-03-10T10:05:00Z")
        val T10_10: Instant = Instant.parse("2026-03-10T10:10:00Z")
        val T10_11: Instant = Instant.parse("2026-03-10T10:11:00Z")
        val T10_30: Instant = Instant.parse("2026-03-10T10:30:00Z")
        val T10_31: Instant = Instant.parse("2026-03-10T10:31:00Z")
        val T10_40: Instant = Instant.parse("2026-03-10T10:40:00Z")
        val T11_00: Instant = Instant.parse("2026-03-10T11:00:00Z")
        val T11_10: Instant = Instant.parse("2026-03-10T11:10:00Z")
        val T11_30: Instant = Instant.parse("2026-03-10T11:30:00Z")
    }
}
