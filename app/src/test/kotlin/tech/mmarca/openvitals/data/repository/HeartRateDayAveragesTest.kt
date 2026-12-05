package tech.mmarca.openvitals.data.repository

import android.util.Log
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.time.LocalDate
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import tech.mmarca.healthcalculations.model.HeartRateDayAggregate
import tech.mmarca.healthcalculations.model.HeartRateSummary
import tech.mmarca.openvitals.domain.model.HealthConnectAvailability
import tech.mmarca.openvitals.healthconnect.HealthConnectManager

/**
 * Week, month and year bars must show the day view's average. Health Connect's hourly average is
 * sample-weighted, so a 1 Hz workout hour reads high. The repository replaces it with the mean of
 * the day's minutes: from the local copy's heart rate minutes, or read from samples until they are
 * built.
 */
class HeartRateDayAveragesTest {

    @Before
    fun mockLog() {
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>(), any()) } returns 0
    }

    @After
    fun unmockLog() {
        unmockkStatic(Log::class)
    }

    private val today = LocalDate.of(2026, 9, 24)
    private val hc = mockk<HealthConnectManager>().also { hc ->
        every { hc.availability() } returns HealthConnectAvailability.AVAILABLE
        coEvery { hc.grantedPermissions() } returns setOf(HealthPermission.getReadPermission(HeartRateRecord::class))
    }

    private fun day(date: LocalDate, hourlyAvg: Long, samples: Long = 2_000L) =
        HeartRateDayAggregate(
            summary = HeartRateSummary(date = date, avgBpm = hourlyAvg, minBpm = 51L, maxBpm = 137L),
            sampleCount = samples,
            signature = "",
        )

    @Test
    fun `the copy's minutes give every day at once and no sample is read`() = runTest {
        val days = (0L until 30L).map { back -> day(today.minusDays(back), hourlyAvg = 71L) }
        coEvery { hc.readDailyHeartRateAggregates(any(), any()) } returns days
        coEvery { hc.readDailyHeartRateMeans(today.minusDays(29), today) } returns
            days.associate { it.summary.date to 65.2 }

        val summaries = HeartRepositoryImpl(hc).loadDailyHeartRateSummaries(today.minusDays(29), today)

        assertEquals(List(30) { 65L }, summaries.map { it.avgBpm })
        coVerify(exactly = 0) { hc.readDailyHeartRateAverages(any(), any()) }
    }

    @Test
    fun `before the minutes are built, the newest days are read from samples within the load's budget`() = runTest {
        // Four days, each half the load budget: the newest two fit.
        val samples = HeartRepositoryImpl.RawDayLoadSamples / 2
        val days = (0L until 4L).map { back -> day(today.minusDays(back), hourlyAvg = 80L, samples = samples) }
        coEvery { hc.readDailyHeartRateAggregates(any(), any()) } returns days
        coEvery { hc.readDailyHeartRateMeans(any(), any()) } returns null
        coEvery { hc.readDailyHeartRateAverages(any(), any()) } answers {
            val from = firstArg<LocalDate>()
            val to = secondArg<LocalDate>()
            generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }.associateWith { 70.0 }
        }

        val summaries = HeartRepositoryImpl(hc)
            .loadDailyHeartRateSummaries(today.minusDays(3), today)
            .associate { it.date to it.avgBpm }

        assertEquals(70L, summaries.getValue(today))
        assertEquals(70L, summaries.getValue(today.minusDays(1)))
        assertEquals(80L, summaries.getValue(today.minusDays(2)))
        assertEquals(80L, summaries.getValue(today.minusDays(3)))
        coVerify(exactly = 0) { hc.readDailyHeartRateAverages(today.minusDays(2), any()) }
    }

    @Test
    fun `a copy that fails is read around, and a failed sample read keeps the hourly average`() = runTest {
        coEvery { hc.readDailyHeartRateAggregates(today, today) } returns listOf(day(today, hourlyAvg = 71L))
        coEvery { hc.readDailyHeartRateMeans(any(), any()) } throws IllegalStateException("disk")
        coEvery { hc.readDailyHeartRateAverages(today, today) } returns emptyMap()

        val summary = HeartRepositoryImpl(hc).loadDailyHeartRateSummaries(today, today).single()

        assertEquals(71L, summary.avgBpm)
        coVerify(exactly = 1) { hc.readDailyHeartRateAverages(today, today) }
    }

    @Test
    fun `a read spans neighbouring stale days and stops at a fresh one or at its size`() {
        val days = (0L until 6L).map { back -> day(today.minusDays(back), 70L, samples = 20_000L) }
        val stale = days.map { it.summary.date }.toSet() - today.minusDays(3)

        val reads = planRawDayReads(days, stale, readSamples = 50_000L, loadSamples = 1_000_000L)
            .map { read -> read.map { it.summary.date } }

        assertEquals(
            listOf(
                listOf(today, today.minusDays(1)),
                listOf(today.minusDays(2)),
                listOf(today.minusDays(4), today.minusDays(5)),
            ),
            reads,
        )
    }

    @Test
    fun `a day without a sample count is planned as a full 1 Hz day`() {
        val days = listOf(day(today, 70L, samples = 0L), day(today.minusDays(1), 70L, samples = 0L))

        val reads = planRawDayReads(days, days.map { it.summary.date }.toSet(), 50_000L, loadSamples = 100_000L)

        assertEquals(listOf(listOf(today)), reads.map { read -> read.map { it.summary.date } })
    }
}
