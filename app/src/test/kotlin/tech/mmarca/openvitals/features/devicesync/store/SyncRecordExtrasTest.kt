package tech.mmarca.openvitals.features.devicesync.store

import androidx.health.connect.client.records.ExerciseLap
import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Mass
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

/** What older builds left off the wire: how a record was made, and a workout's segments, laps and effort. */
class SyncRecordExtrasTest {

    private val start = Instant.parse("2026-11-02T07:00:00Z")

    private fun run() = ExerciseSessionRecord(
        startTime = start,
        startZoneOffset = ZoneOffset.UTC,
        endTime = start.plusSeconds(1_800),
        endZoneOffset = ZoneOffset.UTC,
        metadata = Metadata.activelyRecorded(Device(type = Device.TYPE_WATCH)),
        exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
        title = "Intervals",
        segments = listOf(
            ExerciseSegment(start, start.plusSeconds(600), ExerciseSegment.EXERCISE_SEGMENT_TYPE_RUNNING, 0, Mass.kilograms(1.0), 2, 7f),
        ),
        laps = listOf(ExerciseLap(start, start.plusSeconds(300), Length.meters(1_000.0))),
        rateOfPerceivedExertion = 6.5f,
    )

    private fun roundTrip(record: androidx.health.connect.client.records.Record) =
        decodeSyncRecord(syncRecordTypeName(record), "sync_x", encodeSyncRecordPayload(record))

    @Test
    fun `a workout keeps its segments, laps and effort`() {
        val back = roundTrip(run()) as ExerciseSessionRecord

        assertThat(back.segments).isEqualTo(run().segments)
        assertThat(back.laps).isEqualTo(run().laps)
        assertThat(back.rateOfPerceivedExertion).isEqualTo(6.5f)
    }

    @Test
    fun `a record keeps how it was made`() {
        val back = roundTrip(run())

        assertThat(back.metadata.recordingMethod).isEqualTo(Metadata.RECORDING_METHOD_ACTIVELY_RECORDED)
        assertThat(back.metadata.clientRecordId).isEqualTo("sync_x")
    }

    @Test
    fun `a payload from an older build is read as before`() {
        val payload = encodeSyncRecordPayload(run())
        val json = Json.parseToJsonElement(payload.toString(Charsets.UTF_8)).jsonObject
        val older = JsonObject(json - setOf("rm", "segs", "laps", "rpe")).toString().toByteArray()

        val back = decodeSyncRecord("ExerciseSessionRecord", "sync_x", older) as ExerciseSessionRecord

        assertThat(back.metadata.recordingMethod).isEqualTo(Metadata.RECORDING_METHOD_MANUAL_ENTRY)
        assertThat(back.segments).isEmpty()
        assertThat(back.title).isEqualTo("Intervals")
    }

    @Test
    fun `the new fields do not move a record's key, so older phones still find it`() {
        val plain = ExerciseSessionRecord(
            startTime = start,
            startZoneOffset = ZoneOffset.UTC,
            endTime = start.plusSeconds(1_800),
            endZoneOffset = ZoneOffset.UTC,
            metadata = Metadata.manualEntry(),
            exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
            title = "Intervals",
        )

        assertThat(syncFingerprint(run())).isEqualTo(syncFingerprint(plain))
    }

    @Test
    fun `a reading keeps how it was made too`() {
        val weight = WeightRecord(start, ZoneOffset.UTC, Mass.kilograms(80.0), Metadata.autoRecorded(Device(type = Device.TYPE_SCALE)))

        assertThat(roundTrip(weight).metadata.recordingMethod).isEqualTo(Metadata.RECORDING_METHOD_AUTOMATICALLY_RECORDED)
    }
}
