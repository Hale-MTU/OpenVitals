package tech.mmarca.openvitals.data.mirror

import android.util.Log
import androidx.health.connect.client.testing.FakeHealthConnectClient
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import tech.mmarca.openvitals.data.mirror.aggregate.MirrorAggregates
import tech.mmarca.openvitals.data.mirror.read.MirrorHealthConnectClient
import tech.mmarca.openvitals.data.mirror.sync.MirrorPullEngine
import tech.mmarca.openvitals.data.mirror.sync.MirrorPullResult
import tech.mmarca.openvitals.data.mirror.sync.MirrorTestAccess
import tech.mmarca.openvitals.healthconnect.ActivityHealthReader
import tech.mmarca.openvitals.healthconnect.AggregatingFakeHealthConnectClient
import tech.mmarca.openvitals.healthconnect.HcFixture
import tech.mmarca.openvitals.healthconnect.HealthConnectAggregates
import tech.mmarca.openvitals.healthconnect.HealthConnectCallCounters
import tech.mmarca.openvitals.healthconnect.HealthConnectDiagnostics
import tech.mmarca.openvitals.healthconnect.HealthConnectRateLimitBackoff
import tech.mmarca.openvitals.healthconnect.HealthConnectReaderSupport
import tech.mmarca.openvitals.healthconnect.HealthRecordInternals
import tech.mmarca.openvitals.healthconnect.HeartHealthReader
import tech.mmarca.openvitals.healthconnect.HydrationHealthReader
import tech.mmarca.openvitals.healthconnect.SleepHealthReader
import java.time.ZoneId

/**
 * The real readers over the real export, once straight from Health Connect and once from the
 * local copy filled by a pull. They must say the same. The second read from the copy asks
 * Health Connect nothing, and a refusal from Health Connect does not touch it.
 */
class MirrorReaderParityTest {

    private val database = openMirrorTestDatabase()
    private val fake = FakeHealthConnectClient()
    private val source = AggregatingFakeHealthConnectClient(fake, platformTimeRange = true)
    private val aggregates = MirrorAggregates(HealthConnectAggregates { source }, database.aggregateDao())
    private val mirror = MirrorHealthConnectClient(
        source = source,
        records = database.recordDao(),
        states = database.stateDao(),
        ownPackage = OwnPackage,
        aggregates = aggregates,
    )

    private fun diagnostics() = mockk<HealthConnectDiagnostics> { every { summary() } returns "test" }

    private val plain = HealthConnectReaderSupport(
        clientProvider = { source },
        diagnostics = diagnostics(),
        rateLimitMessage = { "rate limited" },
        pacingGapMillis = 0L,
    )
    private val copied = HealthConnectReaderSupport(
        clientProvider = { mirror },
        sourceProvider = { source },
        diagnostics = diagnostics(),
        rateLimitMessage = { "rate limited" },
        aggregates = aggregates,
        localFirst = true,
        pacingGapMillis = 0L,
    )

    @Before
    fun setUp() {
        HealthConnectRateLimitBackoff.resetForTest()
        HealthConnectCallCounters.resetForTest()
        mockkStatic(Log::class)
        every { Log.d(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>(), any()) } returns 0
        every { Log.e(any(), any<String>(), any()) } returns 0
        every { Log.e(any(), any<String>()) } returns 0
    }

    @After
    fun tearDown() {
        database.close()
        unmockkStatic(Log::class)
        HealthConnectRateLimitBackoff.resetForTest()
        HealthConnectCallCounters.resetForTest()
    }

    private suspend fun readEverything(support: HealthConnectReaderSupport): List<Any?> {
        val zone = ZoneId.systemDefault()
        val records = HcFixture.allRecords()
        val days = records.map { HealthRecordInternals.startTime(it).atZone(zone).toLocalDate() }
        val first = days.min()
        val last = days.max()
        val busiest = days.groupingBy { it }.eachCount().maxBy { it.value }.key
        val from = first.atStartOfDay(zone).toInstant()
        val to = last.plusDays(1).atStartOfDay(zone).toInstant()
        val dayStart = busiest.atStartOfDay(zone).toInstant()
        val dayEnd = busiest.plusDays(1).atStartOfDay(zone).toInstant()
        val activity = ActivityHealthReader(support, OwnPackage)
        val heart = HeartHealthReader(support, OwnPackage)
        return listOf(
            activity.readDailySteps(first, last, includeFloors = true, includeActiveCalories = true, includeElevation = true),
            activity.readExerciseSessions(from, to),
            activity.readExerciseSessionsWithMetrics(from, to, includeDistance = true, includeSpeed = true),
            activity.readActivityProgress(busiest, includeDistance = true, includeCalories = true, includeActiveCalories = true, includeWheelchairPushes = false, includeFloors = false, includeElevation = true),
            activity.readSpeedSamples(from, to),
            SleepHealthReader(support).readSleepSessions(from, to),
            SleepHealthReader(support).readLastSleepSession(),
            heart.readDailyHeartRateAggregates(first, last),
            heart.readRawHeartRateSamples(dayStart, dayEnd),
            heart.readHrvSamples(from, to),
            heart.readRestingHeartRateSamples(from, to),
            HydrationHealthReader(support, OwnPackage).readDailyHydration(first, last),
            HydrationHealthReader(support, OwnPackage).readHydrationEntries(from, to),
        )
    }

    private suspend fun fill() {
        HcFixture.allRecords().groupBy { it.metadata.dataOrigin.packageName }.forEach { (writer, written) ->
            fake.setPackageName(writer)
            fake.insertRecords(written)
        }
        val engine = MirrorPullEngine(database, plain, MirrorTestAccess(), aggregates = aggregates)
        repeat(MaxPulls) {
            if ((engine.pull() as MirrorPullResult.Pulled).backfillComplete) return
        }
        error("the copy was not filled in $MaxPulls pulls")
    }

    @Test
    fun `every reader says the same from the copy as from Health Connect, and the second time asks nothing`() =
        runTest {
            fill()
            val expected = readEverything(plain)

            val once = readEverything(copied)
            HealthConnectCallCounters.resetForTest()
            val twice = readEverything(copied)

            for (index in expected.indices) {
                assertWithMessage("read $index once").that(once[index]).isEqualTo(expected[index])
                assertWithMessage("read $index twice").that(twice[index]).isEqualTo(expected[index])
            }
            assertWithMessage("calls on the second read").that(HealthConnectCallCounters.summaryLines()).containsExactly("none")
        }

    @Test
    fun `a refusal from Health Connect does not hide what the copy holds`() = runTest {
        fill()
        val expected = readEverything(copied)

        HealthConnectRateLimitBackoff.markRateLimited(IllegalStateException("rate limited"), { "rate limited" })

        assertThat(readEverything(copied)).isEqualTo(expected)
    }

    @Test
    fun `while Health Connect is paused in the app, the screens still show the copy`() = runTest {
        fill()
        val expected = readEverything(copied)
        val paused = HealthConnectReaderSupport(
            clientProvider = { mirror },
            sourceProvider = { source },
            diagnostics = diagnostics(),
            rateLimitMessage = { "rate limited" },
            syncEnabled = { false },
            aggregates = aggregates,
            localFirst = true,
            pacingGapMillis = 0L,
        )

        assertThat(readEverything(paused)).isEqualTo(expected)
    }

    private companion object {
        const val OwnPackage = "tech.mmarca.openvitals"
        const val MaxPulls = 5
    }
}
