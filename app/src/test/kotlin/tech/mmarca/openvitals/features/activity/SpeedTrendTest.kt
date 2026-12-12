package tech.mmarca.openvitals.features.activity

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.model.ExerciseData

class SpeedTrendTest {
    private fun workouts(vararg speeds: Double): List<ExerciseData> = speeds.mapIndexed { i, v ->
        val start = java.time.Instant.parse("2026-11-01T10:00:00Z").plus(java.time.Duration.ofDays(i.toLong()))
        ExerciseData(
            id = "w$i", title = "t", exerciseType = 56, startTime = start, endTime = start.plusSeconds(3600), source = "x",
            totalDistanceMeters = v * 3600, durationMs = 3_600_000,
        )
    }

    @Test
    fun `later faster workouts give a positive trend`() {
        assertTrue(speedTrendPercent(workouts(2.5, 2.5, 2.8, 2.8))!! > 10.0)
        assertTrue(speedTrendPercent(workouts(2.8, 2.8, 2.5, 2.5))!! < -10.0)
    }

    @Test
    fun `too few workouts give none`() {
        assertNull(speedTrendPercent(workouts(2.5, 2.8, 3.0)))
    }
}
