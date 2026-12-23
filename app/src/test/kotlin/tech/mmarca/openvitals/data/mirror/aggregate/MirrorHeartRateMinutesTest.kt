package tech.mmarca.openvitals.data.mirror.aggregate

import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.testing.FakeHealthConnectClient
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import tech.mmarca.openvitals.data.mirror.MirrorSampleRecords
import tech.mmarca.openvitals.data.mirror.codec.MirrorRecordType
import tech.mmarca.openvitals.data.mirror.db.MirrorTypeStateEntity
import tech.mmarca.openvitals.data.mirror.db.toMirrorRow
import tech.mmarca.openvitals.data.mirror.openMirrorTestDatabase
import tech.mmarca.openvitals.healthconnect.AggregateDurationBucket
import tech.mmarca.openvitals.healthconnect.AggregatePeriodBucket
import tech.mmarca.openvitals.healthconnect.AggregateValues
import tech.mmarca.openvitals.healthconnect.AggregatingFakeHealthConnectClient
import tech.mmarca.openvitals.healthconnect.HealthAggregates
import tech.mmarca.openvitals.healthconnect.HealthConnectAggregates
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.Period
import java.time.ZoneOffset

/**
 * Heart rate's statistics from the copy's minutes against the same statistics over every sample
 * (the fake Health Connect's), at whole and cut minutes, after changes and deletions.
 */
class MirrorHeartRateMinutesTest {

    private val database = openMirrorTestDatabase()
    private val fake = FakeHealthConnectClient()
    private val client = AggregatingFakeHealthConnectClient(fake, platformTimeRange = true)
    private val plain = HealthConnectAggregates { client }
    private val asked = Counting(plain)
    private var covered = true
    private val minutes = MirrorHeartRateMinutes(database, coveredFrom = { covered })
    private val mirror = MirrorAggregates(asked, database.aggregateDao(), heartRate = minutes)

    private val metrics = MirrorHeartRateMinutes.Metrics
    private val day0 = Instant.parse("2026-11-01T00:00:00Z")

    @After
    fun tearDown() = database.close()

    /** Samples every [everySeconds] from [start] for [minutes]; bpm wander so every minute differs. */
    private fun heartRate(start: Instant, minutes: Int, everySeconds: Long, origin: String, id: String, base: Long) =
        HeartRateRecord(
            startTime = start,
            startZoneOffset = ZoneOffset.UTC,
            endTime = start.plusSeconds(minutes * 60L),
            endZoneOffset = ZoneOffset.UTC,
            samples = (0 until minutes * 60 / everySeconds).map { index ->
                HeartRateRecord.Sample(start.plusSeconds(index * everySeconds), base + (index * 7L) % 41)
            },
            metadata = MirrorSampleRecords.metadata(id = "hr-$id", clientRecordId = id, origin = origin),
        )

    private val watch = MirrorSampleRecords.WatchPackage
    private val phone = "com.example.phone"

    private fun seedRecords(): List<HeartRateRecord> = listOf(
        // An hour of 1 Hz, starting off the minute.
        heartRate(day0.plusSeconds(8 * 3_600L + 17), 60, 1, watch, "a", 70),
        // The same hour from another app, sparser.
        heartRate(day0.plusSeconds(8 * 3_600L + 600), 30, 45, phone, "b", 90),
        // Across midnight into the next day.
        heartRate(day0.plusSeconds(23 * 3_600L + 30 * 60), 90, 20, watch, "c", 55),
        heartRate(day0.plusSeconds(2 * 86_400L + 14 * 3_600L), 45, 5, watch, "d", 100),
    )

    private suspend fun seed(records: List<Record>) {
        records.groupBy { it.metadata.dataOrigin.packageName }.forEach { (writer, written) ->
            fake.setPackageName(writer)
            fake.insertRecords(written)
        }
        database.recordDao().upsert(records.map { it.toMirrorRow() })
        database.stateDao().putTypeState(MirrorTypeStateEntity(MirrorRecordType.HeartRate.code, null, complete = true))
    }

    private fun AggregateValues.heartRate(): List<Any?> = metrics.map { this[it] }

    private fun List<AggregateDurationBucket>.heartRate() =
        filter { it.result[HeartRateRecord.MEASUREMENTS_COUNT] != null }
            .map { Triple(it.startTime, it.endTime, it.result.heartRate()) }

    @Test
    fun `hourly, five-minute and cut spans give the numbers every sample gives`() = runTest {
        seed(seedRecords())
        minutes.forgetAll()
        assertThat(minutes.build(maxSteps = 100)).isTrue()
        val end = day0.plus(Duration.ofDays(3))
        val now = day0.plusSeconds(2 * 86_400L + 14 * 3_600L + 20 * 60 + 33)
        val before = asked.calls

        assertThat(mirror.aggregateGroupByDuration(metrics, day0, end, Duration.ofHours(1)).heartRate())
            .isEqualTo(plain.aggregateGroupByDuration(metrics, day0, end, Duration.ofHours(1)).heartRate())
        assertThat(mirror.aggregateGroupByDuration(metrics, day0, now, Duration.ofMinutes(5)).heartRate())
            .isEqualTo(plain.aggregateGroupByDuration(metrics, day0, now, Duration.ofMinutes(5)).heartRate())
        for ((from, to) in listOf(
            day0.plusSeconds(8 * 3_600L + 33) to day0.plusSeconds(8 * 3_600L + 1_799),
            day0.plusSeconds(8 * 3_600L + 20) to day0.plusSeconds(8 * 3_600L + 50),
            day0.minus(Duration.ofDays(365)) to now,
        )) {
            assertThat(mirror.aggregate(metrics, from, to).heartRate()).isEqualTo(plain.aggregate(metrics, from, to).heartRate())
        }
        assertThat(asked.calls).isEqualTo(before)
    }

    @Test
    fun `a record ending on an hour, its last sample on its end, counts that sample in the next hour`() = runTest {
        val hour = day0.plusSeconds(9 * 3_600L)
        val endsOnTheHour = HeartRateRecord(
            startTime = hour.minusSeconds(60),
            startZoneOffset = ZoneOffset.UTC,
            endTime = hour,
            endZoneOffset = ZoneOffset.UTC,
            samples = listOf(HeartRateRecord.Sample(hour.minusSeconds(60), 64), HeartRateRecord.Sample(hour, 66)),
            metadata = MirrorSampleRecords.metadata(id = "hr-edge", clientRecordId = "edge", origin = watch),
        )
        seed(listOf(endsOnTheHour))
        minutes.forgetAll()
        minutes.build(maxSteps = 100)
        val end = day0.plus(Duration.ofDays(1))

        assertThat(mirror.aggregateGroupByDuration(metrics, day0, end, Duration.ofHours(1)).heartRate())
            .isEqualTo(plain.aggregateGroupByDuration(metrics, day0, end, Duration.ofHours(1)).heartRate())
        assertThat(mirror.aggregate(metrics, hour, hour.plusSeconds(1)).heartRate())
            .isEqualTo(plain.aggregate(metrics, hour, hour.plusSeconds(1)).heartRate())
    }

    @Test
    fun `a record written or deleted later is in the next answer, its minutes built before it`() = runTest {
        seed(seedRecords())
        minutes.forgetAll()
        minutes.build(maxSteps = 100)
        val end = day0.plus(Duration.ofDays(3))

        val late = heartRate(day0.plusSeconds(8 * 3_600L + 1_200), 20, 10, watch, "late", 120)
        seed(listOf(late))
        mirror.recordsChanged(MirrorRecordType.HeartRate, late.startTime.toEpochMilli(), late.endTime.toEpochMilli())
        assertThat(mirror.aggregateGroupByDuration(metrics, day0, end, Duration.ofHours(1)).heartRate())
            .isEqualTo(plain.aggregateGroupByDuration(metrics, day0, end, Duration.ofHours(1)).heartRate())

        val gone = database.recordDao().pageAscending(
            MirrorRecordType.HeartRate.code, Long.MIN_VALUE, Long.MAX_VALUE, Long.MIN_VALUE, 0, 100,
        ).first { it.clientRecordId == "c" }
        database.recordDao().deleteByMirrorIds(listOf(gone.mirrorId))
        fake.setPackageName(watch)
        fake.deleteRecords(HeartRateRecord::class, emptyList(), listOf("c"))
        mirror.recordsChanged(MirrorRecordType.HeartRate, gone.startMillis, gone.endMillis)
        assertThat(mirror.aggregateGroupByDuration(metrics, day0, end, Duration.ofHours(1)).heartRate())
            .isEqualTo(plain.aggregateGroupByDuration(metrics, day0, end, Duration.ofHours(1)).heartRate())
    }

    @Test
    fun `minutes not built yet, or records not copied that far back, are asked of Health Connect`() = runTest {
        seed(seedRecords())
        minutes.forgetAll()
        val end = day0.plus(Duration.ofDays(3))

        mirror.aggregateGroupByDuration(metrics, day0, end, Duration.ofHours(1))
        val whileWaiting = asked.calls
        minutes.build(maxSteps = 100)
        covered = false
        mirror.aggregate(metrics, day0, end)
        val whileUncovered = asked.calls
        covered = true
        mirror.aggregate(metrics, day0.plusSeconds(1), end)

        assertThat(whileWaiting).isEqualTo(1)
        assertThat(whileUncovered).isEqualTo(2)
        assertThat(asked.calls).isEqualTo(2)
    }

    @Test
    fun `a wide span waiting is built in steps of a day, newest first`() = runTest {
        seed(seedRecords())
        val stepwise = MirrorHeartRateMinutes(database, coveredFrom = { true })
        stepwise.forgetAll()

        assertThat(stepwise.build(maxSteps = 1)).isFalse()
        val lastHour = day0.plusSeconds(2 * 86_400L + 14 * 3_600L).toEpochMilli()
        assertThat(stepwise.ready(lastHour, lastHour + 3_600_000L)).isTrue()
        assertThat(stepwise.build(maxSteps = 100)).isTrue()
        assertThat(database.heartRateDao().dirtyCount()).isEqualTo(0L)
    }

    @Test
    fun `records copied with no end to their span, as the first step of the history is, are built`() = runTest {
        seed(seedRecords())
        val from = day0.plusSeconds(3_600L + 17)
        mirror.recordsCopied(MirrorRecordType.HeartRate, from.toEpochMilli(), Long.MAX_VALUE)
        assertThat(minutes.build(maxSteps = 100)).isTrue()
        val end = day0.plus(Duration.ofDays(3))

        assertThat(mirror.aggregateGroupByDuration(metrics, day0, end, Duration.ofHours(1)).heartRate())
            .isEqualTo(plain.aggregateGroupByDuration(metrics, day0, end, Duration.ofHours(1)).heartRate())
        assertThat(asked.calls).isEqualTo(0)
    }

    @Test
    fun `a minute at either end of time stays there`() {
        assertThat(MirrorHeartRateMinutes.ceilMinute(Long.MAX_VALUE)).isEqualTo(Long.MAX_VALUE)
        assertThat(MirrorHeartRateMinutes.floorMinute(Long.MIN_VALUE)).isEqualTo(Long.MIN_VALUE)
        assertThat(MirrorHeartRateMinutes.ceilMinute(60_001L)).isEqualTo(120_000L)
        assertThat(MirrorHeartRateMinutes.ceilMinute(-60_001L)).isEqualTo(-60_000L)
        assertThat(MirrorHeartRateMinutes.floorMinute(-60_001L)).isEqualTo(-120_000L)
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
}
