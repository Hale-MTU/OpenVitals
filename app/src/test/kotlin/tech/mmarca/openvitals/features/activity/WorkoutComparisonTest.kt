package tech.mmarca.openvitals.features.activity

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.model.ExerciseData

class WorkoutComparisonTest {

    private val now = Instant.parse("2026-12-08T08:00:00Z")

    private fun workout(
        id: String,
        daysAgo: Long,
        type: Int = 56,
        meters: Double? = 10_000.0,
        minutes: Long = 60,
        heartRate: Long? = 150,
    ) = ExerciseData(
        id = id, title = null, exerciseType = type,
        startTime = now.minus(Duration.ofDays(daysAgo)), endTime = now.minus(Duration.ofDays(daysAgo)).plus(Duration.ofMinutes(minutes)),
        durationMs = minutes * 60_000, source = "test", totalDistanceMeters = meters, averageHeartRateBpm = heartRate,
    )

    @Test
    fun `workouts of the same type and size before it make the usual one, once there are three`() {
        val today = workout("today", 0, minutes = 55, heartRate = 150)
        val earlier = listOf(workout("a", 3), workout("b", 8), workout("c", 15), workout("other-type", 4, type = 8), workout("far", 5, meters = 30_000.0))

        val comparison = compareWithUsual(today, earlier)!!

        assertEquals(3, comparison.workouts)
        val speed = comparison.deltas.single { it.figure == WorkoutFigure.SPEED }
        // 10 km in 55 min against 10 km in 60: 9.1 % faster.
        assertEquals(0.0909, speed.change, 0.001)
        assertEquals(true, speed.better)
    }

    @Test
    fun `fewer than three like workouts, or ones outside the window, give no usual`() {
        val today = workout("today", 0)
        assertNull(compareWithUsual(today, listOf(workout("a", 3), workout("b", 8))))
        assertNull(compareWithUsual(today, listOf(workout("a", 3), workout("b", 8), workout("old", 120))))
        assertFalse(today.isComparable(today))
    }

    @Test
    fun `a lower heart rate is better, a longer workout neither, and a small change nothing`() {
        val today = workout("today", 0, minutes = 61, heartRate = 140)
        val earlier = (1L..3L).map { workout("e$it", it * 4, heartRate = 150) }

        val deltas = compareWithUsual(today, earlier)!!.deltas.associateBy { it.figure }

        assertEquals(true, deltas.getValue(WorkoutFigure.HEART_RATE).better)
        assertNull("a duration is what the workouts were matched on", deltas[WorkoutFigure.DURATION])
        assertNull("1.7 % is inside the noise", deltas.getValue(WorkoutFigure.SPEED).better)
    }

    @Test
    fun `a lower heart rate while slower is what the pace explains, not a better one`() {
        val today = workout("today", 0, minutes = 66, heartRate = 140)
        val earlier = (1L..3L).map { workout("e$it", it * 4, heartRate = 150) }

        val deltas = compareWithUsual(today, earlier)!!.deltas.associateBy { it.figure }

        assertEquals(false, deltas.getValue(WorkoutFigure.SPEED).better)
        assertNull(deltas.getValue(WorkoutFigure.HEART_RATE).better)
    }

    @Test
    fun `a higher heart rate at no higher speed is a worse one`() {
        val today = workout("today", 0, minutes = 60, heartRate = 160)
        val earlier = (1L..3L).map { workout("e$it", it * 4, heartRate = 150) }

        val heartRate = compareWithUsual(today, earlier)!!.deltas.single { it.figure == WorkoutFigure.HEART_RATE }

        assertEquals(false, heartRate.better)
    }

    @Test
    fun `without a distance a workout is sized by its duration`() {
        val today = workout("today", 0, meters = null, minutes = 45)
        val like = (1L..3L).map { workout("e$it", it * 4, meters = null, minutes = 40) }
        val tooLong = workout("long", 2, meters = null, minutes = 120)

        assertTrue(today.isComparable(like.first()))
        assertFalse(today.isComparable(tooLong))
    }

    @Test
    fun `a heart rate without a pace is a number, not a good or a bad`() {
        val today = workout("today", 0, meters = null, minutes = 45, heartRate = 140)
        val like = (1L..3L).map { workout("e$it", it * 4, meters = null, minutes = 45, heartRate = 120) }

        val heartRate = compareWithUsual(today, like)!!.deltas.single { it.figure == WorkoutFigure.HEART_RATE }

        assertEquals(0.1667, heartRate.change, 0.001)
        assertNull(heartRate.better)
    }

    @Test
    fun `a comparison of only duration and distance is no comparison`() {
        val today = workout("today", 0, meters = null, minutes = 45, heartRate = null)
        val like = (1L..3L).map { workout("e$it", it * 4, meters = null, minutes = 45, heartRate = null) }

        assertNull(compareWithUsual(today, like))
    }
}
