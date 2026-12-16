package tech.mmarca.openvitals.healthconnect

import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tech.mmarca.healthcalculations.model.SleepData
import tech.mmarca.healthcalculations.model.mergedSleepSessionComponentIds
import tech.mmarca.openvitals.domain.model.MaxSleepEntrySpan
import tech.mmarca.openvitals.domain.model.SleepWriteRequest

/**
 * The sleep sessions the user types. What can be edited is a session OpenVitals wrote, without
 * stages: the form holds a span alone, and a new span would leave stages outside it.
 */
internal class SleepEntryStore(
    private val support: HealthConnectReaderSupport,
    private val appPackageName: String,
) {
    /**
     * The editable sessions behind [session], oldest first. The app joins sessions close to each
     * other into one night, so there can be more than one.
     */
    suspend fun editableEntries(session: SleepData): List<SleepData> {
        if (!isOpenVitalsRecord(session.source, appPackageName)) return emptyList()
        val componentIds = mergedSleepSessionComponentIds(session.id)
            ?: return listOf(session).filter { it.isEditable() }
        return componentIds.mapNotNull { editableEntry(it) }.sortedBy { it.startTime }
    }

    /** The session with [id] when it can be edited, else null. */
    suspend fun editableEntry(id: String): SleepData? =
        support.withNullableLogging("readSleepEntry[$id]") {
            support.client().readRecord(SleepSessionRecord::class, id).record.toSleepData().takeIf { it.isEditable() }
        }

    suspend fun write(request: SleepWriteRequest): String = withContext(Dispatchers.IO) {
        val clientRecordId = "openvitals_sleep_${request.startTime.toEpochMilli()}_${UUID.randomUUID()}"
        val metadata = Metadata.manualEntry(
            clientRecordId = clientRecordId,
            device = Device(type = Device.TYPE_PHONE),
        )
        support.client().insertRecords(listOf(request.toRecord(metadata)))
        clientRecordId
    }

    suspend fun update(id: String, request: SleepWriteRequest) = withContext(Dispatchers.IO) {
        val existing = support.client().readRecord(SleepSessionRecord::class, id).record
        existing.requireOpenVitalsOrigin(appPackageName)
        require(existing.stages.isEmpty()) { "A sleep session with stages cannot be edited." }

        val device = existing.metadata.device ?: Device(type = Device.TYPE_PHONE)
        val clientRecordId = existing.metadata.clientRecordId
        if (clientRecordId != null) {
            // The same client id replaces the record and stays on it, so importing the file it came
            // from again finds it. The newer version keeps that import from undoing the edit.
            val metadata = Metadata.manualEntry(
                clientRecordId = clientRecordId,
                clientRecordVersion = maxOf(Instant.now().toEpochMilli(), existing.metadata.clientRecordVersion + 1),
                device = device,
            )
            support.client().insertRecords(listOf(request.toRecord(metadata, existing)))
        } else {
            val metadata = Metadata.manualEntryWithId(id = id, device = device)
            support.client().updateRecords(listOf(request.toRecord(metadata, existing)))
        }
    }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        val existing = support.client().readRecord(SleepSessionRecord::class, id).record
        existing.requireOpenVitalsOrigin(appPackageName)
        support.client().deleteRecords(
            recordType = SleepSessionRecord::class,
            recordIdsList = listOf(existing.metadata.id),
            clientRecordIdsList = emptyList(),
        )
    }

    private fun SleepData.isEditable(): Boolean =
        isOpenVitalsRecord(source, appPackageName) &&
            stages.isEmpty() &&
            Duration.between(startTime, endTime) < MaxSleepEntrySpan

    private fun SleepWriteRequest.toRecord(metadata: Metadata, existing: SleepSessionRecord? = null): SleepSessionRecord {
        require(startTime.isBefore(endTime)) { "Sleep start must be before its end." }
        // A clock change can make a day an hour longer.
        require(Duration.between(startTime, endTime) <= MaxSleepEntrySpan.plusHours(1)) {
            "A sleep entry cannot be longer than a day."
        }
        val zone = ZoneId.systemDefault()
        return SleepSessionRecord(
            startTime = startTime,
            startZoneOffset = zone.rules.getOffset(startTime),
            endTime = endTime,
            endZoneOffset = zone.rules.getOffset(endTime),
            metadata = metadata,
            title = existing?.title,
            notes = existing?.notes,
            stages = emptyList(),
        )
    }
}
