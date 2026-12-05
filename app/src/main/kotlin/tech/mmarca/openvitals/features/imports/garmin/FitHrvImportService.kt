package tech.mmarca.openvitals.features.imports.garmin

import android.util.Log
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import tech.mmarca.openvitals.data.repository.AppleHealthImportRepository
import tech.mmarca.openvitals.data.repository.contract.HealthRepository
import tech.mmarca.openvitals.data.repository.isDuplicateClientRecordFailure
import tech.mmarca.openvitals.features.manualentry.activity.routeimport.FitHrvReading

/** File counts from one HRV write flush. */
internal data class FitHrvImportOutcome(
    val importedFiles: Int = 0,
    val failedFiles: Int = 0,
)

/**
 * Writes Garmin nightly HRV readings to Health Connect. The id is
 * deterministic per reading time, so a re-import dedups.
 */
@Singleton
class FitHrvImportService @Inject constructor(
    private val importRepository: AppleHealthImportRepository,
    private val healthRepository: HealthRepository,
) {
    private val writeHrvPermission =
        HealthPermission.getWritePermission(HeartRateVariabilityRmssdRecord::class)

    /**
     * Writes all files' readings in one insert call. A failed batch retries
     * file by file, so one bad file costs that file.
     */
    internal suspend fun writeFiles(files: List<List<FitHrvReading>>): FitHrvImportOutcome {
        if (files.isEmpty()) return FitHrvImportOutcome()
        if (writeHrvPermission !in healthRepository.grantedPermissions()) {
            throw SecurityException("Missing Health Connect HRV write permission.")
        }

        try {
            importRepository.insertImportedRecords(files.flatten().map { it.toRecord() })
            return FitHrvImportOutcome(importedFiles = files.size)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            Log.w(TAG, "HRV batch insert failed; retrying file by file", error)
        }

        var imported = 0
        var failed = 0
        for (readings in files) {
            try {
                importRepository.insertImportedRecords(readings.map { it.toRecord() })
                imported += 1
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                if (error.isDuplicateClientRecordFailure()) {
                    imported += 1
                } else {
                    failed += 1
                    Log.w(TAG, "HRV file insert failed", error)
                }
            }
        }
        return FitHrvImportOutcome(importedFiles = imported, failedFiles = failed)
    }

    private fun FitHrvReading.toRecord(): HeartRateVariabilityRmssdRecord =
        HeartRateVariabilityRmssdRecord(
            time = time,
            zoneOffset = null,
            heartRateVariabilityMillis = rmssdMillis,
            metadata = Metadata.manualEntry(
                clientRecordId = "garmin_fit_hrv_${time.toEpochMilli()}",
                device = Device(type = Device.TYPE_PHONE),
            ),
        )

    private companion object {
        private const val TAG = "FitHrvImportService"
    }
}
