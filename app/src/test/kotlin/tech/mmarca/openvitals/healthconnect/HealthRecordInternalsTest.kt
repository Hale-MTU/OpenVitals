package tech.mmarca.openvitals.healthconnect

import androidx.health.connect.client.records.ExerciseRouteResult
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

/**
 * The local copy of Health Connect rebuilds records through [HealthRecordInternals]. These are the
 * fields the library's public factories cannot set.
 */
class HealthRecordInternalsTest {

    private val start = Instant.parse("2026-11-02T07:00:00Z")
    private val end = Instant.parse("2026-11-02T08:00:00Z")

    private fun metadata(id: String = "hc-record-1") = HealthRecordInternals.metadata(
        Metadata.RECORDING_METHOD_ACTIVELY_RECORDED,
        id,
        DataOrigin("com.example.watch"),
        Instant.parse("2026-11-02T08:05:00Z"),
        "client-7",
        3L,
        Device(type = Device.TYPE_WATCH, manufacturer = "Acme", model = "W1"),
    )

    @Test
    fun `metadata carries the id, the writing app and the last-modified time together`() {
        val metadata = metadata()

        assertThat(metadata.id).isEqualTo("hc-record-1")
        assertThat(metadata.dataOrigin.packageName).isEqualTo("com.example.watch")
        assertThat(metadata.lastModifiedTime).isEqualTo(Instant.parse("2026-11-02T08:05:00Z"))
        assertThat(metadata.clientRecordId).isEqualTo("client-7")
        assertThat(metadata.clientRecordVersion).isEqualTo(3L)
        assertThat(metadata.recordingMethod).isEqualTo(Metadata.RECORDING_METHOD_ACTIVELY_RECORDED)
        assertThat(metadata.device?.model).isEqualTo("W1")
    }

    @Test
    fun `metadata without a client id or a device`() {
        val metadata = HealthRecordInternals.metadata(
            Metadata.RECORDING_METHOD_UNKNOWN,
            "hc-record-2",
            DataOrigin("com.example.scale"),
            Instant.EPOCH,
            null,
            0L,
            null,
        )

        assertThat(metadata.clientRecordId).isNull()
        assertThat(metadata.device).isNull()
        assertThat(metadata.id).isEqualTo("hc-record-2")
    }

    @Test
    fun `a session keeps a route that needs consent`() {
        val session = HealthRecordInternals.exerciseSession(
            start,
            ZoneOffset.UTC,
            end,
            ZoneOffset.UTC,
            metadata(),
            ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
            "Morning run",
            null,
            emptyList(),
            emptyList(),
            ExerciseRouteResult.ConsentRequired(),
            "plan-1",
            6.5f,
        )

        assertThat(session.exerciseRouteResult).isInstanceOf(ExerciseRouteResult.ConsentRequired::class.java)
        assertThat(session.plannedExerciseSessionId).isEqualTo("plan-1")
        assertThat(session.rateOfPerceivedExertion).isEqualTo(6.5f)
        assertThat(session.metadata.dataOrigin.packageName).isEqualTo("com.example.watch")
    }

    @Test
    fun `a plan keeps the session that completed it`() {
        val plan = HealthRecordInternals.plannedExerciseSession(
            start,
            ZoneOffset.UTC,
            end,
            ZoneOffset.UTC,
            metadata("hc-plan-1"),
            true,
            ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
            "hc-session-9",
            emptyList(),
            "Intervals",
            null,
        )

        assertThat(plan.completedExerciseSessionId).isEqualTo("hc-session-9")
        assertThat(plan.hasExplicitTime).isTrue()
        assertThat(plan.metadata.id).isEqualTo("hc-plan-1")
    }
}
