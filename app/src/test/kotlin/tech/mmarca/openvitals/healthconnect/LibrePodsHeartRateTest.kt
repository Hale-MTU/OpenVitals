package tech.mmarca.openvitals.healthconnect

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.testing.FakeHealthConnectClient
import androidx.health.connect.client.testing.populatedWithTestValues
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.model.HeartRateSample
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.domain.model.HealthConnectAvailability

class LibrePodsHeartRateTest {
    private val now = Instant.parse("2026-10-24T12:00:30Z")
    private val origin = DataOrigin("me.kavishdevar.librepods")

    @Test fun `origin-filtered request includes a sample whose record starts before resume`() = runTest {
        val resumedAt = now.minusSeconds(2)
        val fake = FakeHealthConnectClient().apply { setPackageName(origin.packageName) }
        val client = AggregatingFakeHealthConnectClient(fake, platformTimeRange = true)
        val metadata = Metadata.autoRecorded(Device(type = Device.TYPE_HEARABLE))
        client.insertRecords(listOf(record(resumedAt, metadata = metadata)))
        fake.setPackageName("test.other.app")
        client.insertRecords(listOf(record(now.minusSeconds(1), metadata = metadata)))

        val request = librePodsHeartRateRequest(resumedAt, now)
        assertEquals(setOf(origin), request.dataOriginFilter)
        val record = client.readRecords(request).records.single()
        assertEquals(origin, record.metadata.dataOrigin)
        assertEquals(resumedAt.minusSeconds(1), record.startTime)
        assertEquals(resumedAt, record.samples.single().time)
        // Unlike the U platform conversion, the fake uses legacy proto and returns a non-null UNKNOWN.
        assertEquals(Device.TYPE_UNKNOWN, record.metadata.device?.type)
        assertNull(newestLibrePodsHeartRate(listOf(record), resumedAt, now))
    }

    @Test fun `accepts the normalized alpha4 metadata only from LibrePods during the fresh running segment`() {
        val resumedAt = now.minusSeconds(5)
        val fresh = now.minusSeconds(2)
        val normalized = metadata(deviceType = null)
        val watch = Metadata.autoRecorded(Device(type = Device.TYPE_WATCH)).populatedWithTestValues(dataOrigin = origin)
        val rejected = listOf(
            record(fresh, metadata = metadata(from = DataOrigin("test.other.app"), deviceType = null)),
            record(fresh, metadata = Metadata.manualEntry().populatedWithTestValues(dataOrigin = origin)),
            record(fresh, metadata = metadata(deviceType = null, clientRecordId = "another-record")),
            record(fresh, metadata = watch),
            record(resumedAt.minusMillis(1), end = now, metadata = normalized),
        )
        assertNull(normalized.device)
        assertNull(newestLibrePodsHeartRate(rejected, resumedAt, now))
        val expired = record(now.minusSeconds(20), end = now, metadata = normalized)
        assertNull(newestLibrePodsHeartRate(listOf(expired), now.minusSeconds(30), now))
        assertEquals(
            HeartRateSample(fresh, 123, origin.packageName),
            newestLibrePodsHeartRate(rejected + record(fresh, metadata = normalized), resumedAt, now),
        )
    }

    @Test fun `rejects other sources, devices, future and expired samples even if record ends now`() {
        val rejected = listOf(
            record(now.minusSeconds(1), metadata = metadata(from = DataOrigin("test.other.app"))),
            record(now.minusSeconds(1), metadata = metadata(deviceType = Device.TYPE_WATCH)),
            record(now.plusSeconds(1)),
            record(now.minusSeconds(20), end = now),
        )
        assertNull(newestLibrePodsHeartRate(rejected, now.minusSeconds(30), now))
        val fresh = now.minusSeconds(3)
        val records = rejected + listOf(record(fresh), record(fresh.minusSeconds(2), end = now))
        assertEquals(HeartRateSample(fresh, 123, origin.packageName), newestLibrePodsHeartRate(records, now.minusSeconds(30), now))
    }

    @Test fun `open pause or previous segment measurements are not accepted after resume`() {
        val resumedAt = now.minusSeconds(4)
        val beforeResume = resumedAt.minusMillis(1)
        assertNull(newestLibrePodsHeartRate(listOf(record(beforeResume, end = now)), resumedAt, now))
    }

    @Test fun `missing grants differ from no sample and only supported background access is offered`() = runTest {
        val manager = mockk<HealthConnectManager>()
        every { manager.availability() } returns HealthConnectAvailability.AVAILABLE
        every { manager.rateLimitRetryAfterMillis() } returns 0L
        coEvery { manager.hasPermission(LibrePodsHeartRatePermission) } returns false
        coEvery { manager.readsOtherAppsDataNow() } returns false
        coEvery { manager.isBackgroundReadGrantMissing() } returns true

        suspend fun deniedRead() = manager.readLibrePodsHeartRateWithAccess(enabled = true) {
            error("A denied read must not query Health Connect")
        }

        assertEquals(LibrePodsHeartRatePermission, manager.missingLibrePodsHeartRatePermission())
        assertEquals(ScreenError.PermissionDenied, deniedRead()?.error)

        coEvery { manager.hasPermission(LibrePodsHeartRatePermission) } returns true
        assertEquals(HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND, manager.missingLibrePodsHeartRatePermission())
        assertEquals(ScreenError.PermissionDenied, deniedRead()?.error)

        coEvery { manager.readsOtherAppsDataNow() } returns true
        var read = false
        assertNull(manager.readLibrePodsHeartRateWithAccess(enabled = true) {
            read = true
            null
        })
        assertTrue(read)

        coEvery { manager.readsOtherAppsDataNow() } returns false
        coEvery { manager.isBackgroundReadGrantMissing() } returns false
        assertNull(manager.missingLibrePodsHeartRatePermission())
        assertNull(deniedRead()) // No supported grant: still no reads in the background.
    }

    private fun record(
        time: Instant,
        end: Instant = time,
        metadata: Metadata = metadata(),
    ) = HeartRateRecord(
        startTime = time.minusSeconds(1),
        endTime = end,
        startZoneOffset = null,
        endZoneOffset = null,
        samples = listOf(HeartRateRecord.Sample(time, 123)),
        metadata = metadata,
    )

    // Public Metadata factories cannot construct the platform's auto-recorded result with no device.
    @Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")
    private fun metadata(
        from: DataOrigin = origin,
        deviceType: Int? = Device.TYPE_HEARABLE,
        clientRecordId: String? = null,
    ): Metadata = Metadata(
        recordingMethod = Metadata.RECORDING_METHOD_AUTOMATICALLY_RECORDED,
        dataOrigin = from,
        clientRecordId = clientRecordId,
        device = deviceType?.let { Device(type = it) },
    )
}
