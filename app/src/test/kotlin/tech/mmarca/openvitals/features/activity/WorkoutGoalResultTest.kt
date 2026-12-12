package tech.mmarca.openvitals.features.activity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WorkoutGoalResultTest {
    @Test
    fun `each goal sentence of the watch reads back`() {
        assertEquals(WorkoutGoalResult(WorkoutGoalResult.Kind.TIME_MINUTES, 30, true), WorkoutGoalResult.parse("Heart rate avg 1. Goal 30 min, reached"))
        assertEquals(WorkoutGoalResult(WorkoutGoalResult.Kind.DISTANCE_KM, 5, false), WorkoutGoalResult.parse("Goal 5 km, not reached"))
        assertEquals(WorkoutGoalResult(WorkoutGoalResult.Kind.CALORIES, 400, true), WorkoutGoalResult.parse("Goal 400 kcal, reached. TRIMP 3"))
        assertEquals(WorkoutGoalResult(WorkoutGoalResult.Kind.ZONE, 2, true), WorkoutGoalResult.parse("Goal stay in zone 2, reached"))
        assertEquals(WorkoutGoalResult(WorkoutGoalResult.Kind.INTERVAL, 8, false, 60), WorkoutGoalResult.parse("Goal 8 x 60 s hard, 60 s easy, not reached"))
        assertEquals(WorkoutGoalResult(WorkoutGoalResult.Kind.PACE, 10, true, 55), WorkoutGoalResult.parse("Goal 10 km in 55 min, reached"))
        assertNull(WorkoutGoalResult.parse("no goal here"))
        assertNull(WorkoutGoalResult.parse(null))
    }

    @Test
    fun `a zone goal reads without a verdict, which its time in the zone gives`() {
        assertEquals(WorkoutGoalResult(WorkoutGoalResult.Kind.ZONE, 3, false), WorkoutGoalResult.parse("Goal stay in zone 3"))
    }

    @Test
    fun `a number too long for a goal is no goal, not a crash`() {
        assertNull(WorkoutGoalResult.parse("Goal 99999999999 min, reached"))
        assertNull(WorkoutGoalResult.parse("Goal 5 km in 99999999999 min, reached"))
    }
}
