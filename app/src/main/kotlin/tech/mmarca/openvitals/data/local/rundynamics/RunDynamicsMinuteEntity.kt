package tech.mmarca.openvitals.data.local.rundynamics

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index

/**
 * One minute of a run's dynamics as OpenWatch handed it over OpenLink (`getRunDynamics`): figures
 * worked out on the watch from its motion sensors, which Health Connect has no record type for.
 * [workoutStartMillis] is the start of the run's exercise session, which joins it to the session.
 */
@Entity(
    tableName = "run_dynamics_minutes",
    primaryKeys = ["device_id", "minute_millis"],
    indices = [Index(value = ["workout_start_millis"])],
)
data class RunDynamicsMinuteEntity(
    /** OpenWatch's device id; empty when the host named none. */
    @ColumnInfo(name = "device_id") val deviceId: String,
    @ColumnInfo(name = "minute_millis") val minuteMillis: Long,
    @ColumnInfo(name = "workout_start_millis") val workoutStartMillis: Long,
    @ColumnInfo(name = "steps") val steps: Int,
    @ColumnInfo(name = "cadence_spm") val cadenceSpm: Double,
    @ColumnInfo(name = "step_time_cv_percent") val stepTimeCvPercent: Double,
    @ColumnInfo(name = "contact_ms") val contactMs: Double?,
    @ColumnInfo(name = "flight_ms") val flightMs: Double?,
    @ColumnInfo(name = "impact_g") val impactG: Double,
    @ColumnInfo(name = "swing_deg") val swingDeg: Double?,
    @ColumnInfo(name = "forearm_tilt_deg") val forearmTiltDeg: Double?,
    @ColumnInfo(name = "impact_asymmetry_percent") val impactAsymmetryPercent: Double?,
    @ColumnInfo(name = "contact_asymmetry_percent") val contactAsymmetryPercent: Double?,
)
