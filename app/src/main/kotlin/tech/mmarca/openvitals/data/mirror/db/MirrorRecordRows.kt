package tech.mmarca.openvitals.data.mirror.db

import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.records.metadata.Device
import tech.mmarca.openvitals.data.mirror.codec.EncodedRecord
import tech.mmarca.openvitals.data.mirror.codec.MirrorPayloadException
import tech.mmarca.openvitals.data.mirror.codec.MirrorRecordCodec
import tech.mmarca.openvitals.data.mirror.codec.MirrorRecordType
import tech.mmarca.openvitals.data.mirror.codec.RecordFrame
import tech.mmarca.openvitals.healthconnect.HealthRecordInternals
import java.time.Instant
import java.time.ZoneOffset

/**
 * The row for a record as Health Connect returned it: the record's own id is both the id the app
 * knows it by and Health Connect's.
 */
internal fun Record.toMirrorRow(): MirrorRecordEntity {
    val id = metadata.id
    require(id.isNotEmpty()) { "a record read from Health Connect has an id" }
    return MirrorRecordCodec.encode(this).toRow(mirrorId = id, hcId = id)
}

internal fun EncodedRecord.toRow(mirrorId: String, hcId: String?): MirrorRecordEntity {
    val metadata = frame.metadata
    return MirrorRecordEntity(
        mirrorId = mirrorId,
        hcId = hcId,
        type = type.code,
        startMillis = frame.start.toEpochMilli(),
        endMillis = frame.end.toEpochMilli(),
        startOffsetSeconds = frame.startOffset?.totalSeconds,
        endOffsetSeconds = frame.endOffset?.totalSeconds,
        originPackage = metadata.dataOrigin.packageName,
        lastModifiedMillis = metadata.lastModifiedTime.toEpochMilli(),
        clientRecordId = metadata.clientRecordId,
        clientRecordVersion = metadata.clientRecordVersion,
        recordingMethod = metadata.recordingMethod,
        deviceType = metadata.device?.type,
        deviceManufacturer = metadata.device?.manufacturer,
        deviceModel = metadata.device?.model,
        payloadVersion = MirrorRecordCodec.PayloadVersion,
        payload = body,
    )
}

/** The record this row holds, with [MirrorRecordEntity.mirrorId] as its id. */
internal fun MirrorRecordEntity.toRecord(): Record {
    val recordType = MirrorRecordType.ofCode(type)
        ?: throw MirrorPayloadException("row of unknown record type $type")
    val metadata = HealthRecordInternals.metadata(
        recordingMethod,
        mirrorId,
        DataOrigin(originPackage),
        Instant.ofEpochMilli(lastModifiedMillis),
        clientRecordId,
        clientRecordVersion,
        deviceType?.let { Device(type = it, manufacturer = deviceManufacturer, model = deviceModel) },
    )
    val frame = RecordFrame(
        start = Instant.ofEpochMilli(startMillis),
        startOffset = startOffsetSeconds?.let(ZoneOffset::ofTotalSeconds),
        end = Instant.ofEpochMilli(endMillis),
        endOffset = endOffsetSeconds?.let(ZoneOffset::ofTotalSeconds),
        metadata = metadata,
    )
    return MirrorRecordCodec.decode(recordType, frame, payload, payloadVersion)
}

/** This row as Health Connect stores a record this app wrote: the app as writer, [nowMillis] as last change. */
internal fun MirrorRecordEntity.stampedBy(ownPackage: String, nowMillis: Long) = copyRow(
    originPackage = ownPackage,
    lastModifiedMillis = nowMillis,
)

/** This row with some of its columns replaced. */
internal fun MirrorRecordEntity.copyRow(
    rowId: Long = this.rowId,
    mirrorId: String = this.mirrorId,
    hcId: String? = this.hcId,
    originPackage: String = this.originPackage,
    lastModifiedMillis: Long = this.lastModifiedMillis,
    clientRecordId: String? = this.clientRecordId,
    clientRecordVersion: Long = this.clientRecordVersion,
    syncState: Int = this.syncState,
    pushError: Int? = this.pushError,
    localId: String? = this.localId,
) = MirrorRecordEntity(
    rowId = rowId,
    mirrorId = mirrorId,
    hcId = hcId,
    type = type,
    startMillis = startMillis,
    endMillis = endMillis,
    startOffsetSeconds = startOffsetSeconds,
    endOffsetSeconds = endOffsetSeconds,
    originPackage = originPackage,
    lastModifiedMillis = lastModifiedMillis,
    clientRecordId = clientRecordId,
    clientRecordVersion = clientRecordVersion,
    recordingMethod = recordingMethod,
    deviceType = deviceType,
    deviceManufacturer = deviceManufacturer,
    deviceModel = deviceModel,
    payloadVersion = payloadVersion,
    payload = payload,
    syncState = syncState,
    pushError = pushError,
    localId = localId,
)
