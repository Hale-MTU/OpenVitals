package tech.mmarca.openvitals.features.devicesync.store

import androidx.health.connect.client.records.ExerciseLap
import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Mass
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.time.Instant

/*
 * The fields older builds left off the wire: how a record was made, and a workout's segments,
 * laps and effort. Each is an extra key an older build reads past, and none is part of the
 * fingerprint, so a record keeps the key it had and two phones of different versions still
 * find each other's records.
 */

/** The extra keys for [record], to add beside its values. */
internal fun syncExtras(record: Record): Map<String, JsonElement> = buildMap {
    put(RecordingMethodKey, JsonPrimitive(record.metadata.recordingMethod))
    if (record !is ExerciseSessionRecord) return@buildMap
    if (record.segments.isNotEmpty()) {
        put(
            SegmentsKey,
            buildJsonArray {
                record.segments.forEach { segment ->
                    add(
                        buildJsonObject {
                            put("s", segment.startTime.toEpochMilli())
                            put("e", segment.endTime.toEpochMilli())
                            put("t", segment.segmentType)
                            put("r", segment.repetitions)
                            put("w", segment.weight?.inGrams)
                            put("i", segment.setIndex)
                            put("p", segment.rateOfPerceivedExertion)
                        },
                    )
                }
            },
        )
    }
    if (record.laps.isNotEmpty()) {
        put(
            LapsKey,
            buildJsonArray {
                record.laps.forEach { lap ->
                    add(
                        buildJsonObject {
                            put("s", lap.startTime.toEpochMilli())
                            put("e", lap.endTime.toEpochMilli())
                            put("l", lap.length?.inMeters)
                        },
                    )
                }
            },
        )
    }
    record.rateOfPerceivedExertion?.let { put(EffortKey, JsonPrimitive(it)) }
}

/**
 * The metadata a received record is written with: the client id and version this phone gives
 * it, the sender's device, and the way the sender's record was made when the wire says so.
 */
internal fun syncMetadataWith(
    json: JsonObject,
    clientRecordId: String,
    clientRecordVersion: Long,
    device: Device,
): Metadata = when ((json[RecordingMethodKey] as? JsonPrimitive)?.intOrNull) {
    Metadata.RECORDING_METHOD_ACTIVELY_RECORDED -> Metadata.activelyRecorded(device, clientRecordId, clientRecordVersion)
    Metadata.RECORDING_METHOD_AUTOMATICALLY_RECORDED -> Metadata.autoRecorded(device, clientRecordId, clientRecordVersion)
    Metadata.RECORDING_METHOD_UNKNOWN -> Metadata.unknownRecordingMethod(clientRecordId, clientRecordVersion, device)
    // Older builds send none: a received record was written as entered by hand, as before.
    else -> Metadata.manualEntry(clientRecordId, clientRecordVersion, device)
}

/** [record] with the segments, laps and effort the wire carried. A record of another type as it is. */
internal fun withSyncExtras(record: Record, json: JsonObject): Record {
    if (record !is ExerciseSessionRecord) return record
    val segments = (json[SegmentsKey] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.toSegment() }.orEmpty()
    val laps = (json[LapsKey] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.toLap() }.orEmpty()
    val effort = (json[EffortKey] as? JsonPrimitive)?.floatOrNull
    if (segments.isEmpty() && laps.isEmpty() && effort == null) return record
    // A segment or lap Health Connect would refuse on this phone loses the extras, not the workout.
    return runCatching {
        ExerciseSessionRecord(
            startTime = record.startTime,
            startZoneOffset = record.startZoneOffset,
            endTime = record.endTime,
            endZoneOffset = record.endZoneOffset,
            metadata = record.metadata,
            exerciseType = record.exerciseType,
            title = record.title,
            notes = record.notes,
            segments = segments,
            laps = laps,
            exerciseRoute = (record.exerciseRouteResult as? androidx.health.connect.client.records.ExerciseRouteResult.Data)
                ?.exerciseRoute,
            plannedExerciseSessionId = null,
            rateOfPerceivedExertion = effort,
        )
    }.getOrDefault(record)
}

private fun JsonObject.toSegment(): ExerciseSegment? {
    val start = long("s") ?: return null
    val end = long("e") ?: return null
    return ExerciseSegment(
        startTime = Instant.ofEpochMilli(start),
        endTime = Instant.ofEpochMilli(end),
        segmentType = int("t") ?: return null,
        repetitions = int("r") ?: 0,
        weight = double("w")?.let(Mass::grams),
        setIndex = int("i"),
        rateOfPerceivedExertion = (this["p"] as? JsonPrimitive)?.floatOrNull,
    )
}

private fun JsonObject.toLap(): ExerciseLap? {
    val start = long("s") ?: return null
    val end = long("e") ?: return null
    return ExerciseLap(Instant.ofEpochMilli(start), Instant.ofEpochMilli(end), double("l")?.let(Length::meters))
}

private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
private fun JsonObject.double(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull

private const val RecordingMethodKey = "rm"
private const val SegmentsKey = "segs"
private const val LapsKey = "laps"
private const val EffortKey = "rpe"
