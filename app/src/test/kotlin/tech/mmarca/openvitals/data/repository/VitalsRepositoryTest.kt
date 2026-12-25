package tech.mmarca.openvitals.data.repository

import tech.mmarca.openvitals.domain.model.RefreshMode
import android.util.Log
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.BodyTemperatureRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.SkinTemperatureRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import tech.mmarca.openvitals.core.period.PeriodLoadQuery
import tech.mmarca.openvitals.core.period.TimeRange
import tech.mmarca.openvitals.data.sync.HistoryLookbackDays
import tech.mmarca.healthcalculations.model.DailyBloodPressurePoint
import tech.mmarca.healthcalculations.model.DailyVitalPoint
import tech.mmarca.openvitals.domain.model.HealthConnectAvailability
import tech.mmarca.openvitals.domain.model.PhoneSensorMeasurement
import tech.mmarca.healthcalculations.model.SkinTemperatureDeltaSample
import tech.mmarca.healthcalculations.model.SkinTemperatureEntry
import tech.mmarca.healthcalculations.model.SpO2Entry
import tech.mmarca.healthcalculations.model.VitalsMeasurementEntry
import tech.mmarca.healthcalculations.model.VitalsMeasurementType
import tech.mmarca.healthcalculations.model.VitalsMeasurementWriteRequest
import tech.mmarca.openvitals.healthconnect.HealthConnectManager

class VitalsRepositoryTest {

    private val today = LocalDate.of(2026, 6, 15)

    private val allVitalsPermissions = setOf(
        HealthPermission.getReadPermission(BloodPressureRecord::class),
        HealthPermission.getReadPermission(OxygenSaturationRecord::class),
        HealthPermission.getReadPermission(RespiratoryRateRecord::class),
        HealthPermission.getReadPermission(BodyTemperatureRecord::class),
        HealthPermission.getReadPermission(Vo2MaxRecord::class),
        HealthPermission.getReadPermission(BloodGlucoseRecord::class),
        HealthPermission.getReadPermission(SkinTemperatureRecord::class),
    )

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>(), any()) } returns 0
    }

    @After
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    private fun hc(granted: Set<String> = allVitalsPermissions): HealthConnectManager {
        val hc = mockk<HealthConnectManager>()
        every { hc.phase3Permissions } returns allVitalsPermissions
        coEvery { hc.availability() } returns HealthConnectAvailability.AVAILABLE
        coEvery { hc.grantedPermissions() } returns granted
        coEvery { hc.isSkinTemperatureAvailable() } returns true
        coEvery { hc.readDailyBloodPressure(any(), any()) } returns emptyList()
        coEvery { hc.readDailySpO2(any(), any()) } returns emptyList()
        coEvery { hc.readDailyRespiratoryRate(any(), any()) } returns emptyList()
        coEvery { hc.readDailyBodyTemperature(any(), any()) } returns emptyList()
        coEvery { hc.readDailyVo2Max(any(), any()) } returns emptyList()
        coEvery { hc.readDailyBloodGlucose(any(), any()) } returns emptyList()
        coEvery { hc.readDailySkinTemperature(any(), any()) } returns emptyList()
        coEvery { hc.readLatestBloodPressureInWindow(any(), any()) } returns null
        coEvery { hc.readLatestSpO2InWindow(any(), any()) } returns null
        coEvery { hc.readLatestRespiratoryRateInWindow(any(), any()) } returns null
        coEvery { hc.readLatestBodyTemperatureInWindow(any(), any()) } returns null
        coEvery { hc.readLatestVo2MaxInWindow(any(), any()) } returns null
        coEvery { hc.readLatestBloodGlucoseInWindow(any(), any()) } returns null
        coEvery { hc.readLatestSkinTemperatureInWindow(any(), any()) } returns null
        return hc
    }

    private fun weekQuery() = PeriodLoadQuery(
        range = TimeRange.WEEK,
        anchorDate = today,
        today = today,
    )

    @Test fun `non-day ALL load returns daily points and window latest instead of raw entries`() = runTest {
        val hc = hc()
        val point = DailyVitalPoint(date = today.minusDays(1), value = 97.5, count = 12)
        val latest = SpO2Entry(time = Instant.parse("2026-06-14T08:00:00Z"), percent = 98.0, source = "watch")
        coEvery { hc.readDailySpO2(any(), any()) } returns listOf(point)
        coEvery { hc.readLatestSpO2InWindow(any(), any()) } returns latest
        val repository = VitalsRepositoryImpl(hc)

        val result = repository.loadVitalsPeriod(weekQuery(), VitalsPeriodMetric.ALL)

        assertEquals(listOf(point), result.spO2Daily)
        assertEquals(latest, result.latestSpO2)
        assertTrue(result.spO2.isEmpty())
        assertTrue(result.timedOutMetrics.isEmpty())
        coVerify(exactly = 0) { hc.readSpO2Entries(any(), any()) }
    }

    @Test fun `daily read that blows its budget lands in timedOutMetrics and stays empty`() = runTest {
        val hc = hc()
        coEvery { hc.readDailySpO2(any(), any()) } coAnswers {
            delay(60_000)
            listOf(DailyVitalPoint(date = today, value = 97.0, count = 1))
        }
        val repository = VitalsRepositoryImpl(hc)

        val result = repository.loadVitalsPeriod(weekQuery(), VitalsPeriodMetric.ALL)

        assertEquals(setOf(VitalsPeriodMetric.SPO2), result.timedOutMetrics)
        assertTrue(result.spO2Daily.isEmpty())
    }

    @Test fun `slow metric does not block the others`() = runTest {
        val hc = hc()
        coEvery { hc.readDailySpO2(any(), any()) } coAnswers {
            delay(60_000)
            emptyList()
        }
        val point = DailyVitalPoint(date = today, value = 16.0, count = 4)
        coEvery { hc.readDailyRespiratoryRate(any(), any()) } returns listOf(point)
        val repository = VitalsRepositoryImpl(hc)

        val result = repository.loadVitalsPeriod(weekQuery(), VitalsPeriodMetric.ALL)

        assertEquals(listOf(point), result.respiratoryRateDaily)
        assertEquals(setOf(VitalsPeriodMetric.SPO2), result.timedOutMetrics)
    }

    @Test fun `missing permission skips the daily and latest reads for that metric`() = runTest {
        val spO2Permission = HealthPermission.getReadPermission(OxygenSaturationRecord::class)
        val hc = hc(granted = allVitalsPermissions - spO2Permission)
        val repository = VitalsRepositoryImpl(hc)

        val result = repository.loadVitalsPeriod(weekQuery(), VitalsPeriodMetric.ALL)

        assertTrue(result.spO2Daily.isEmpty())
        assertEquals(setOf(spO2Permission), result.missingVitalsPermissions)
        coVerify(exactly = 0) { hc.readDailySpO2(any(), any()) }
        coVerify(exactly = 0) { hc.readLatestSpO2InWindow(any(), any()) }
    }

    @Test fun `day ALL load keeps the raw entry path`() = runTest {
        val hc = hc()
        val entry = SpO2Entry(time = Instant.parse("2026-06-15T08:00:00Z"), percent = 98.0, source = "watch")
        coEvery { hc.readBloodPressureEntries(any(), any()) } returns emptyList()
        coEvery { hc.readSpO2Entries(any(), any()) } returns listOf(entry)
        coEvery { hc.readRespiratoryRateEntries(any(), any()) } returns emptyList()
        coEvery { hc.readBodyTemperatureEntries(any(), any()) } returns emptyList()
        coEvery { hc.readVo2MaxEntries(any(), any()) } returns emptyList()
        coEvery { hc.readBloodGlucoseEntries(any(), any()) } returns emptyList()
        coEvery { hc.readSkinTemperatureEntries(any(), any()) } returns emptyList()
        val repository = VitalsRepositoryImpl(hc)

        val result = repository.loadVitalsPeriod(
            PeriodLoadQuery(range = TimeRange.DAY, anchorDate = today, today = today),
            VitalsPeriodMetric.ALL,
        )

        assertEquals(listOf(entry), result.spO2)
        assertTrue(result.spO2Daily.isEmpty())
        coVerify(exactly = 0) { hc.readDailySpO2(any(), any()) }
    }

    // The range reads behind the health report.

    @Test fun `loadDailyVitals returns empty without reading when the permission is missing`() = runTest {
        val spO2Permission = HealthPermission.getReadPermission(OxygenSaturationRecord::class)
        val hc = hc(granted = allVitalsPermissions - spO2Permission)
        val repository = VitalsRepositoryImpl(hc)

        val points = repository.loadDailyVitals(VitalsPeriodMetric.SPO2, today.minusDays(30), today)

        assertTrue(points.isEmpty())
        coVerify(exactly = 0) { hc.readDailySpO2(any(), any()) }
    }

    @Test fun `loadDailyVitals returns empty when the provider lacks skin temperature`() = runTest {
        val hc = hc()
        coEvery { hc.isSkinTemperatureAvailable() } returns false
        val repository = VitalsRepositoryImpl(hc)

        val points = repository.loadDailyVitals(VitalsPeriodMetric.SKIN_TEMPERATURE, today.minusDays(30), today)

        assertTrue(points.isEmpty())
        coVerify(exactly = 0) { hc.readDailySkinTemperature(any(), any()) }
    }

    @Test fun `skin temperature samples travel for a day window only`() = runTest {
        // A record holds a sample a minute. The day view draws them; a 90-day baseline window must not carry them.
        val hc = hc()
        val sample = SkinTemperatureDeltaSample(Instant.parse("2026-06-15T08:00:00Z"), -0.3)
        val entry = SkinTemperatureEntry(
            startTime = sample.time,
            endTime = sample.time,
            baselineCelsius = 33.0,
            averageDeltaCelsius = -0.3,
            minDeltaCelsius = -0.3,
            maxDeltaCelsius = -0.3,
            measurementLocation = 0,
            source = "watch",
            deltas = listOf(sample),
        )
        coEvery { hc.readSkinTemperatureEntries(any(), any()) } returns listOf(entry)
        val repository = VitalsRepositoryImpl(hc)

        val day = repository.loadVitalsPeriod(
            PeriodLoadQuery(range = TimeRange.DAY, anchorDate = today, today = today),
            VitalsPeriodMetric.SKIN_TEMPERATURE,
        )
        assertEquals(listOf(sample), day.skinTemperature.single().deltas)
        assertTrue(day.previousSkinTemperature.single().deltas.isEmpty())
        assertTrue(day.baselineSkinTemperature.single().deltas.isEmpty())

        val week = repository.loadVitalsPeriod(weekQuery(), VitalsPeriodMetric.SKIN_TEMPERATURE)
        assertTrue(week.skinTemperature.single().deltas.isEmpty())
        assertEquals(-0.3, week.skinTemperature.single().averageDeltaCelsius!!, 1e-9)
    }

    @Test fun `loadDailyVitals rejects the pseudo metrics`() = runTest {
        val repository = VitalsRepositoryImpl(hc())

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.loadDailyVitals(VitalsPeriodMetric.ALL, today.minusDays(7), today) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.loadDailyVitals(VitalsPeriodMetric.BLOOD_PRESSURE, today.minusDays(7), today) }
        }
    }

    @Test fun `loadDailyBloodPressure returns empty without reading when the permission is missing`() = runTest {
        val bpPermission = HealthPermission.getReadPermission(BloodPressureRecord::class)
        val hc = hc(granted = allVitalsPermissions - bpPermission)
        val repository = VitalsRepositoryImpl(hc)

        val points = repository.loadDailyBloodPressure(today.minusDays(30), today)

        assertTrue(points.isEmpty())
        coVerify(exactly = 0) { hc.readDailyBloodPressure(any(), any()) }
    }

    // Writes.

    private val anchor = LocalDate.of(2026, 7, 16)

    private val allVitalsWritePermissions = setOf(
        HealthPermission.getWritePermission(BloodPressureRecord::class),
        HealthPermission.getWritePermission(OxygenSaturationRecord::class),
        HealthPermission.getWritePermission(RespiratoryRateRecord::class),
        HealthPermission.getWritePermission(BodyTemperatureRecord::class),
    )

    private fun writeHc(granted: Set<String> = allVitalsPermissions + allVitalsWritePermissions) =
        hc(granted = granted).also { hc ->
            coEvery { hc.writeVitalsMeasurementEntry(any()) } returns "new-id"
            coEvery { hc.updateVitalsMeasurementEntry(any(), any()) } returns Unit
            coEvery { hc.deleteVitalsMeasurementEntry(any(), any()) } returns Unit
            coEvery { hc.readVitalsMeasurementEntry(any(), any()) } returns null
        }

    private fun req(
        type: VitalsMeasurementType,
        day: LocalDate,
        value: Double = 18.0,
        secondary: Double? = null,
    ) = VitalsMeasurementWriteRequest(
        type = type,
        time = day.atTime(8, 0).atZone(ZoneId.systemDefault()).toInstant(),
        value = value,
        secondaryValue = secondary,
    )

    private fun Instant.localDate(): LocalDate = atZone(ZoneId.systemDefault()).toLocalDate()

    @Test fun `a phone sensor measurement is saved without its HRV when HRV may not be written`() = runTest {
        val measurement = PhoneSensorMeasurement(Instant.EPOCH, heartRateBpm = 64, spo2Percent = 98, hrvMillis = 38)
        val heartRate = HealthPermission.getWritePermission(HeartRateRecord::class)
        val hrv = HealthPermission.getWritePermission(HeartRateVariabilityRmssdRecord::class)
        suspend fun saved(granted: Set<String>): PhoneSensorMeasurement {
            val hc = writeHc(granted)
            val written = slot<PhoneSensorMeasurement>()
            coEvery { hc.writePhoneSensorMeasurement(capture(written)) } returns Unit
            val repository = VitalsRepositoryImpl(hc)
            assertTrue(repository.hasPhoneSensorWritePermission())
            repository.writePhoneSensorMeasurement(measurement)
            return written.captured
        }

        assertEquals(measurement.copy(hrvMillis = null), saved(allVitalsWritePermissions + heartRate))
        assertEquals(measurement, saved(allVitalsWritePermissions + heartRate + hrv))

        val refused = VitalsRepositoryImpl(writeHc(allVitalsWritePermissions + hrv))
        assertFalse(refused.hasPhoneSensorWritePermission())
        assertTrue(runCatching { refused.writePhoneSensorMeasurement(measurement) }.exceptionOrNull() is SecurityException)
    }

    @Test fun `a reading with a pulse needs heart rate write access, a reading alone does not`() = runTest {
        val withoutHeartRate = VitalsRepositoryImpl(writeHc())
        val reading = req(VitalsMeasurementType.BLOOD_PRESSURE, anchor, value = 120.0, secondary = 80.0)

        withoutHeartRate.writeVitalsMeasurementEntry(reading)
        val refused = runCatching { withoutHeartRate.writeVitalsMeasurementEntry(reading.copy(bpPulseBpm = 68)) }
        assertTrue(refused.exceptionOrNull() is SecurityException)
        assertFalse(withoutHeartRate.hasBpPulseWritePermission())

        val heartRateWrite = HealthPermission.getWritePermission(HeartRateRecord::class)
        val hc = writeHc(granted = allVitalsPermissions + allVitalsWritePermissions + heartRateWrite)
        val withHeartRate = VitalsRepositoryImpl(hc)

        withHeartRate.writeVitalsMeasurementEntry(reading.copy(bpPulseBpm = 68))

        assertTrue(withHeartRate.hasBpPulseWritePermission())
        assertEquals(setOf(heartRateWrite), withHeartRate.bpPulseWritePermissions)
        coVerify(exactly = 1) { hc.writeVitalsMeasurementEntry(match { it.bpPulseBpm == 68 }) }
    }

    @Test fun `a write reaches Health Connect's writer and returns its id`() = runTest {
        val hc = writeHc()
        val repository = VitalsRepositoryImpl(hc)

        val id = repository.writeVitalsMeasurementEntry(req(VitalsMeasurementType.RESPIRATORY_RATE, anchor))

        assertEquals("new-id", id)
        coVerify(exactly = 1) { hc.writeVitalsMeasurementEntry(any()) }
    }

}
