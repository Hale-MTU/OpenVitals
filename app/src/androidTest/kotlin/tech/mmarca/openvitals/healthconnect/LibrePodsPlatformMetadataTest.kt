package tech.mmarca.openvitals.healthconnect

import android.annotation.SuppressLint
import android.health.connect.datatypes.DataOrigin as PlatformDataOrigin
import android.health.connect.datatypes.Device as PlatformDevice
import android.health.connect.datatypes.HeartRateRecord as PlatformHeartRateRecord
import android.health.connect.datatypes.Metadata as PlatformMetadata
import android.os.Build
import android.os.ext.SdkExtensions
import androidx.health.connect.client.impl.platform.records.toPlatformRecord
import androidx.health.connect.client.impl.platform.records.toSdkRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import tech.mmarca.healthcalculations.model.HeartRateSample

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 34)
class LibrePodsPlatformMetadataTest {
    @SuppressLint("RestrictedApi") // Exercise the converters used by the real AndroidX platform client.
    @Test fun alpha4PlatformRoundTripAndPersistedDefaultDevice() {
        val extension = SdkExtensions.getExtensionVersion(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        assumeTrue(extension >= 7)
        val packageName = "me.kavishdevar.librepods"
        val now = Instant.now()
        val sampleTime = now.minusSeconds(1)
        val start = sampleTime.minusSeconds(1)
        val written = HeartRateRecord(
            startTime = start,
            endTime = sampleTime,
            startZoneOffset = null,
            endZoneOffset = null,
            samples = listOf(HeartRateRecord.Sample(sampleTime, 123)),
            metadata = Metadata.autoRecorded(Device(type = Device.TYPE_HEARABLE)),
        ).toPlatformRecord() as PlatformHeartRateRecord
        val defaultDevice = PlatformDevice.Builder().build()
        if (extension < 19) assertEquals(defaultDevice, written.metadata.device)

        fun assertRead(device: PlatformDevice, expectedType: Int?) {
            // Return the device as stored, with the origin that Health Connect assigns on insert.
            val metadata = PlatformMetadata.Builder()
                .setDataOrigin(PlatformDataOrigin.Builder().setPackageName(packageName).build())
                .setRecordingMethod(written.metadata.recordingMethod)
                .setDevice(device)
                .build()
            val read = PlatformHeartRateRecord.Builder(metadata, start, sampleTime, written.samples)
                .build().toSdkRecord() as HeartRateRecord
            assertEquals(expectedType, read.metadata.device?.type)
            assertEquals(
                HeartRateSample(sampleTime, 123, packageName),
                newestLibrePodsHeartRate(listOf(read), start, now),
            )
        }

        assertRead(written.metadata.device, if (extension >= 19) Device.TYPE_HEARABLE else null)
        // A default device stored on ext 7–18 stays the default after an update to ext 19+.
        assertRead(defaultDevice, expectedType = null)
    }
}
