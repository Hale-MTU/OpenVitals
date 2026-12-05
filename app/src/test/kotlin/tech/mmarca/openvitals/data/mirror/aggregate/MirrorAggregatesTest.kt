package tech.mmarca.openvitals.data.mirror.aggregate

import android.util.Log
import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.testing.FakeHealthConnectClient
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import tech.mmarca.openvitals.data.mirror.MirrorSampleRecords
import tech.mmarca.openvitals.data.mirror.codec.MirrorRecordType
import tech.mmarca.openvitals.data.mirror.openMirrorTestDatabase
import tech.mmarca.openvitals.healthconnect.ActivityHealthReader
import tech.mmarca.openvitals.healthconnect.AggregateDurationBucket
import tech.mmarca.openvitals.healthconnect.AggregatePeriodBucket
import tech.mmarca.openvitals.healthconnect.AggregateValues
import tech.mmarca.openvitals.healthconnect.AggregatingFakeHealthConnectClient
import tech.mmarca.openvitals.healthconnect.HcFixture
import tech.mmarca.openvitals.healthconnect.HealthAggregates
import tech.mmarca.openvitals.healthconnect.HealthConnectAggregates
import tech.mmarca.openvitals.healthconnect.HealthConnectDiagnostics
import tech.mmarca.openvitals.healthconnect.HealthConnectRateLimitBackoff
import tech.mmarca.openvitals.healthconnect.HealthConnectReaderSupport
import tech.mmarca.openvitals.healthconnect.HealthRecordInternals
import tech.mmarca.openvitals.healthconnect.HeartHealthReader
import tech.mmarca.openvitals.healthconnect.HydrationHealthReader
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Period
import java.time.ZoneId

class MirrorAggregatesTest {

    private val database = openMirrorTestDatabase()
    private val fake = FakeHealthConnectClient()
    private val client = AggregatingFakeHealthConnectClient(fake, platformTimeRange = true)
    private val counted = Counting(HealthConnectAggregates { client })
    private var now = Instant.parse("2026-11-30T12:00:00Z").toEpochMilli()
    private val mirror = MirrorAggregates(counted, database.aggregateDao(), nowMillis = { now })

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
        database.close()
        unmockkStatic(Log::class)
    }

    private suspend fun seed(records: List<Record>) {
        records.groupBy { it.metadata.dataOrigin.packageName }.forEach { (writer, written) ->
            fake.setPackageName(writer)
            fake.insertRecords(written)
        }
    }

    private fun support(aggregates: HealthAggregates) = HealthConnectReaderSupport(
        clientProvider = { client },
        diagnostics = mockk<HealthConnectDiagnostics> { every { summary() } returns "test" },
        rateLimitMessage = { "rate limited" },
        aggregates = aggregates,
        pacingGapMillis = 0L,
    )

    private val steps = setOf<AggregateMetric<*>>(StepsRecord.COUNT_TOTAL)
    private val day = Duration.ofDays(1)
    private val from = Instant.parse("2026-11-01T00:00:00Z")
    private val to = Instant.parse("2026-11-08T00:00:00Z")

    private fun stepsAt(time: String, count: Long, id: String) = MirrorSampleRecords.steps(
        start = Instant.parse(time),
        end = Instant.parse(time).plusSeconds(600),
        count = count,
        metadata = MirrorSampleRecords.metadata(clientRecordId = id),
    )

    private fun List<AggregateDurationBucket>.totals() = map { it.startTime to it.result[StepsRecord.COUNT_TOTAL] }

    @Test
    fun `the readers give the same answers from kept totals as from Health Connect, the second time without asking`() =
        runTest {
            val records = HcFixture.allRecords()
            seed(records)
            val zone = ZoneId.systemDefault()
            val starts = records.map { HealthRecordInternals.startTime(it).atZone(zone).toLocalDate() }
            val first = starts.min()
            val last = starts.max()
            val busiest = starts.groupingBy { it }.eachCount().maxBy { it.value }.key
            val plain = support(HealthConnectAggregates { client })
            val kept = support(mirror)

            suspend fun readAll(support: HealthConnectReaderSupport) = listOf(
                ActivityHealthReader(support, "app").readDailySteps(
                    first, last, includeSteps = true, includeDistance = true, includeWheelchairPushes = true,
                    includeFloors = true, includeActiveCalories = true, includeElevation = true,
                ),
                ActivityHealthReader(support, "app").readSteps(busiest),
                HydrationHealthReader(support, "app").readDailyHydration(first, last),
                HeartHealthReader(support, "app").readDailyHeartRateAggregates(first, last),
                HeartHealthReader(support, "app").readDailyRestingHR(first, last),
            )

            val expected = readAll(plain)
            val once = readAll(kept)
            val askedOnce = counted.calls
            val twice = readAll(kept)

            assertThat(once).isEqualTo(expected)
            assertThat(twice).isEqualTo(expected)
            assertThat(askedOnce).isGreaterThan(0)
            assertThat(counted.calls).isEqualTo(askedOnce)
        }

    @Test
    fun `a changed record asks again for the buckets it falls in, and only those`() = runTest {
        seed(listOf(stepsAt("2026-11-02T10:00:00Z", 100, "a"), stepsAt("2026-11-05T10:00:00Z", 200, "b")))
        mirror.aggregateGroupByDuration(steps, from, to, day)
        val before = client.groupByDurationRequestRanges.size

        seed(listOf(stepsAt("2026-11-05T12:00:00Z", 50, "c")))
        mirror.recordsChanged(MirrorRecordType.Steps, Instant.parse("2026-11-05T12:00:00Z").toEpochMilli(), Instant.parse("2026-11-05T12:10:00Z").toEpochMilli())
        val after = mirror.aggregateGroupByDuration(steps, from, to, day)

        assertThat(after.totals()).isEqualTo(HealthConnectAggregates { client }.aggregateGroupByDuration(steps, from, to, day).totals())
        assertThat(client.groupByDurationRequestRanges.drop(before).first())
            .isEqualTo(Instant.parse("2026-11-05T00:00:00Z") to Instant.parse("2026-11-06T00:00:00Z"))
    }

    @Test
    fun `a change of another type leaves the totals kept`() = runTest {
        seed(listOf(stepsAt("2026-11-02T10:00:00Z", 100, "a")))
        mirror.aggregateGroupByDuration(steps, from, to, day)
        val calls = counted.calls

        mirror.recordsChanged(MirrorRecordType.Weight, from.toEpochMilli(), to.toEpochMilli())
        mirror.aggregateGroupByDuration(steps, from, to, day)

        assertThat(counted.calls).isEqualTo(calls)
    }

    @Test
    fun `today, asked up to now, is kept through a pull that brought nothing, and asked again for a later record`() =
        runTest {
            seed(listOf(stepsAt("2026-11-30T08:00:00Z", 300, "a")))
            val midnight = Instant.parse("2026-11-30T00:00:00Z")
            mirror.aggregate(steps, midnight, Instant.ofEpochMilli(now))
            val calls = counted.calls

            now += 30 * 60_000
            mirror.pulled()
            val later = mirror.aggregate(steps, midnight, Instant.ofEpochMilli(now))
            assertThat(counted.calls).isEqualTo(calls)
            assertThat(later[StepsRecord.COUNT_TOTAL]).isEqualTo(300L)

            // After the moment today was asked: outside the bucket's span, inside today.
            seed(listOf(stepsAt("2026-11-30T12:10:00Z", 40, "b")))
            mirror.recordsChanged(
                MirrorRecordType.Steps,
                Instant.parse("2026-11-30T12:10:00Z").toEpochMilli(),
                Instant.parse("2026-11-30T12:20:00Z").toEpochMilli(),
            )
            val afterRecord = mirror.aggregate(steps, midnight, Instant.ofEpochMilli(now))
            assertThat(counted.calls).isEqualTo(calls + 1)
            assertThat(afterRecord[StepsRecord.COUNT_TOTAL]).isEqualTo(340L)
        }

    @Test
    fun `today's total calories are asked again after every pull, their basal part grows with the clock`() = runTest {
        val calories = setOf<AggregateMetric<*>>(TotalCaloriesBurnedRecord.ENERGY_TOTAL)
        val midnight = Instant.parse("2026-11-30T00:00:00Z")
        mirror.aggregate(calories, midnight, Instant.ofEpochMilli(now))
        val calls = counted.calls

        now += 30 * 60_000
        mirror.aggregate(calories, midnight, Instant.ofEpochMilli(now))
        assertThat(counted.calls).isEqualTo(calls)

        mirror.pulled()
        mirror.aggregate(calories, midnight, Instant.ofEpochMilli(now))
        assertThat(counted.calls).isEqualTo(calls + 1)
    }

    @Test
    fun `while Health Connect cannot be asked, a kept total answers even stale, and one never asked stays out`() = runTest {
        seed(listOf(stepsAt("2026-11-02T10:00:00Z", 100, "a")))
        mirror.aggregateGroupByDuration(steps, from, to, day)
        mirror.recordsChanged(MirrorRecordType.Steps, from.toEpochMilli(), to.toEpochMilli())
        val calls = counted.calls

        val partial = kotlinx.coroutines.withContext(
            tech.mmarca.openvitals.healthconnect.LocalOnlyReads.Element +
                tech.mmarca.openvitals.healthconnect.PartialCopyReads.Element,
        ) {
            mirror.aggregateGroupByDuration(steps, from, to.plus(day), day)
        }

        assertThat(counted.calls).isEqualTo(calls)
        assertThat(partial.totals()).contains(Instant.parse("2026-11-02T00:00:00Z") to 100L)
        assertThat(partial.map { it.startTime }).doesNotContain(to)
    }

    @Test
    fun `a total older than a week is asked again`() = runTest {
        seed(listOf(stepsAt("2026-11-02T10:00:00Z", 100, "a")))
        mirror.aggregateGroupByDuration(steps, from, to, day)
        val calls = counted.calls

        now += MirrorAggregates.MaxAgeMillis + 1
        mirror.aggregateGroupByDuration(steps, from, to, day)

        assertThat(counted.calls).isEqualTo(calls + 1)
    }

    @Test
    fun `a calendar period bucket is kept by its local start`() = runTest {
        val sleep = setOf<AggregateMetric<*>>(SleepSessionRecord.SLEEP_DURATION_TOTAL)
        val periods = Periods()
        val kept = MirrorAggregates(periods, database.aggregateDao(), nowMillis = { now })
        val start = LocalDateTime.parse("2026-11-01T18:00")
        val end = LocalDateTime.parse("2026-11-04T18:00")

        val first = kept.aggregateGroupByPeriod(sleep, start, end, Period.ofDays(1))
        val second = kept.aggregateGroupByPeriod(sleep, start, end, Period.ofDays(1))

        assertThat(periods.calls).isEqualTo(1)
        assertThat(second.map { it.startTime to it.result[SleepSessionRecord.SLEEP_DURATION_TOTAL] })
            .isEqualTo(first.map { it.startTime to it.result[SleepSessionRecord.SLEEP_DURATION_TOTAL] })
        assertThat(second.map { it.startTime }).containsExactly(start, start.plusDays(2)).inOrder()
    }

    private class Counting(private val inner: HealthAggregates) : HealthAggregates {
        var calls = 0

        override suspend fun aggregate(metrics: Set<AggregateMetric<*>>, start: Instant, end: Instant): AggregateValues {
            calls++
            return inner.aggregate(metrics, start, end)
        }

        override suspend fun aggregateGroupByDuration(
            metrics: Set<AggregateMetric<*>>,
            start: Instant,
            end: Instant,
            slicer: Duration,
        ): List<AggregateDurationBucket> {
            calls++
            return inner.aggregateGroupByDuration(metrics, start, end, slicer)
        }

        override suspend fun aggregateGroupByPeriod(
            metrics: Set<AggregateMetric<*>>,
            start: LocalDateTime,
            end: LocalDateTime,
            slicer: Period,
        ): List<AggregatePeriodBucket> {
            calls++
            return inner.aggregateGroupByPeriod(metrics, start, end, slicer)
        }
    }

    /** Google's fake has no period aggregates: a night on the first and third days, none on the second. */
    private class Periods : HealthAggregates {
        var calls = 0

        override suspend fun aggregate(metrics: Set<AggregateMetric<*>>, start: Instant, end: Instant) = error("unused")

        override suspend fun aggregateGroupByDuration(
            metrics: Set<AggregateMetric<*>>,
            start: Instant,
            end: Instant,
            slicer: Duration,
        ) = error("unused")

        override suspend fun aggregateGroupByPeriod(
            metrics: Set<AggregateMetric<*>>,
            start: LocalDateTime,
            end: LocalDateTime,
            slicer: Period,
        ): List<AggregatePeriodBucket> {
            calls++
            return generateSequence(start) { it.plus(slicer) }.takeWhile { it.isBefore(end) }
                .filterIndexed { index, _ -> index != 1 }
                .map { bucketStart ->
                    AggregatePeriodBucket(bucketStart, bucketStart.plus(slicer), Values(Duration.ofHours(7)))
                }.toList()
        }
    }

    private class Values(private val sleep: Duration) : AggregateValues {
        @Suppress("UNCHECKED_CAST")
        override fun <T : Any> get(metric: AggregateMetric<T>): T? =
            if (metric == SleepSessionRecord.SLEEP_DURATION_TOTAL) sleep as T else null

        override val dataOrigins = setOf(androidx.health.connect.client.records.metadata.DataOrigin("com.example.sleep"))
    }
}
