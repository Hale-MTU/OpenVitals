package tech.mmarca.openvitals.data.local.rundynamics

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert

@Dao
interface RunDynamicsDao {
    @Upsert
    suspend fun upsert(minutes: List<RunDynamicsMinuteEntity>)

    /** The newest run's start, or null for none: where the next read from OpenWatch begins. */
    @Query("SELECT MAX(workout_start_millis) FROM run_dynamics_minutes")
    suspend fun latestWorkoutStart(): Long?

    /** The minutes of the runs that started in [fromMillis, toMillis], in time order. */
    @Query(
        "SELECT * FROM run_dynamics_minutes WHERE workout_start_millis BETWEEN :fromMillis AND :toMillis " +
            "ORDER BY workout_start_millis, minute_millis",
    )
    suspend fun minutesOfRunsStarted(fromMillis: Long, toMillis: Long): List<RunDynamicsMinuteEntity>

    @Query("DELETE FROM run_dynamics_minutes")
    suspend fun deleteAll()
}
