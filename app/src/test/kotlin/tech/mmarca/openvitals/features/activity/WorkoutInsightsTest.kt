package tech.mmarca.openvitals.features.activity

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tech.mmarca.healthcalculations.insights.ActivitySplit
import tech.mmarca.healthcalculations.insights.ActivitySplits
import tech.mmarca.healthcalculations.insights.SplitSource
import tech.mmarca.healthcalculations.insights.HeartRateZones

class WorkoutInsightsTest {

    private val start = Instant.parse("2026-12-08T08:00:00Z")

    private fun splits(vararg seconds: Long, source: SplitSource = SplitSource.ROUTE) = ActivitySplits(
        source,
        seconds.mapIndexed { i, s ->
            ActivitySplit(
                index = i + 1, distanceMeters = 1000.0, elapsedMs = s * 1000,
                startTime = start.plusSeconds(i * 300L), endTime = start.plusSeconds(i * 300L + s), isPartial = false,
            )
        },
    )

    private fun zones(vararg minutes: Long) = ActivityHeartRateZoneTime(
        bounds = HeartRateZones.Bounds(listOf(100, 120, 140, 160, 175), 190),
        durations = minutes.map(Duration::ofMinutes),
    )

    @Test
    fun `a slower second half is a fade, a faster one a negative split, an even one even`() {
        assertEquals(WorkoutInsightKind.PACE_FADED, workoutInsights(splits(300, 300, 330, 330), null, null).single().kind)
        assertEquals(WorkoutInsightKind.PACE_NEGATIVE_SPLIT, workoutInsights(splits(330, 330, 300, 300), null, null).single().kind)
        assertEquals(WorkoutInsightKind.PACE_EVEN, workoutInsights(splits(300, 302, 299, 301), null, null).single().kind)
        assertEquals(10.0, paceChangePercent(splits(300, 300, 330, 330))!!, 0.001)
    }

    @Test
    fun `no pacing from too few splits or from splits nobody measured`() {
        assertNull(paceChangePercent(splits(300, 330, 360)))
        assertNull(paceChangePercent(splits(300, 300, 330, 330, source = SplitSource.ESTIMATED)))
    }

    @Test
    fun `the zones say easy, middle or hard by where most of the time went`() {
        assertEquals(WorkoutInsightKind.ZONES_EASY, workoutInsights(ActivitySplits.none(), zones(30, 20, 5, 3, 2), null).single().kind)
        assertEquals(WorkoutInsightKind.ZONES_MIDDLE, workoutInsights(ActivitySplits.none(), zones(5, 10, 30, 10, 5), null).single().kind)
        assertEquals(WorkoutInsightKind.ZONES_HARD, workoutInsights(ActivitySplits.none(), zones(2, 5, 10, 25, 18), null).single().kind)
        assertEquals(emptyList<WorkoutInsight>(), workoutInsights(ActivitySplits.none(), zones(10, 15, 20, 15, 10), null))
    }

    @Test
    fun `faster than usual at no higher heart rate is fitness, slower at a higher one a sign of fatigue`() {
        fun comparison(speed: Double, heartRate: Double) = WorkoutComparison(
            3,
            listOf(
                WorkoutDelta(WorkoutFigure.SPEED, 3.0, 3.0 / (1 + speed), speed, null),
                WorkoutDelta(WorkoutFigure.HEART_RATE, 150.0, 150.0 / (1 + heartRate), heartRate, null),
            ),
        )
        assertEquals(WorkoutInsightKind.FITNESS_UP, workoutInsights(ActivitySplits.none(), null, comparison(0.05, -0.01)).single().kind)
        assertEquals(WorkoutInsightKind.FATIGUE_SIGN, workoutInsights(ActivitySplits.none(), null, comparison(-0.05, 0.05)).single().kind)
        assertEquals(emptyList<WorkoutInsight>(), workoutInsights(ActivitySplits.none(), null, comparison(0.05, 0.08)))
    }

    @Test
    fun `at most the limit are returned`() {
        val all = workoutInsights(splits(300, 300, 330, 330), zones(30, 20, 5, 3, 2), null, limit = 1)
        assertEquals(1, all.size)
    }
}

class HeartRateDriftTest {
    private val start = java.time.Instant.parse("2026-12-08T16:00:00Z")

    private fun split(index: Int, bpm: Double) = ActivitySplit(
        index = index, distanceMeters = 1000.0, elapsedMs = 330_000,
        startTime = start.plusSeconds(index * 330L), endTime = start.plusSeconds(index * 330L + 330), isPartial = false,
        averageHeartRateBpm = bpm,
    )

    private fun splits(vararg rows: Pair<Double, Double>) = ActivitySplits(
        SplitSource.DEVICE_LAPS,
        rows.mapIndexed { i, (_, bpm) -> split(i + 1, bpm) },
    )

    @org.junit.Test
    fun `a heart rate that climbs at one pace is a drift`() {
        val drift = heartRateDriftPercent(splits(0.33 to 140.0, 0.33 to 141.0, 0.33 to 150.0, 0.33 to 152.0))
        org.junit.Assert.assertTrue(drift!! > 5.0)
    }

    @org.junit.Test
    fun `a steady heart rate at one pace is no drift`() {
        val drift = heartRateDriftPercent(splits(0.33 to 140.0, 0.33 to 141.0, 0.33 to 141.0, 0.33 to 142.0))
        org.junit.Assert.assertTrue(drift!! < 3.0)
    }

    @org.junit.Test
    fun `too few splits give no answer`() {
        org.junit.Assert.assertNull(heartRateDriftPercent(splits(0.33 to 140.0, 0.33 to 150.0)))
    }
}

class WorkoutInsightsPacingTest {
    private val start = java.time.Instant.parse("2026-12-08T16:00:00Z")

    /** Laps of (metres, seconds, bpm), one after the other. */
    private fun laps(vararg rows: Triple<Double, Long, Double?>): ActivitySplits {
        var at = start
        return ActivitySplits(
            SplitSource.DEVICE_LAPS,
            rows.mapIndexed { i, (metres, seconds, bpm) ->
                ActivitySplit(
                    index = i + 1, distanceMeters = metres, elapsedMs = seconds * 1000,
                    startTime = at, endTime = at.plusSeconds(seconds).also { at = it }, isPartial = false,
                    averageHeartRateBpm = bpm,
                )
            },
        )
    }

    private fun km(seconds: Long, bpm: Double? = null) = Triple(1000.0, seconds, bpm)

    @org.junit.Test
    fun `a slower second half at one heart rate is the pace moving, not the heart`() {
        val faded = laps(km(300, 150.0), km(300, 150.0), km(330, 150.0), km(330, 150.0))

        assertNull(heartRateDriftPercent(faded))
        assertEquals(listOf(WorkoutInsightKind.PACE_FADED), workoutInsights(faded, null, null).map { it.kind })
    }

    @org.junit.Test
    fun `a heart rate that fell a long way is not a steady one`() {
        val falling = laps(km(330, 160.0), km(330, 160.0), km(330, 140.0), km(330, 140.0))

        val kinds = workoutInsights(falling, null, null).map { it.kind }

        org.junit.Assert.assertFalse(WorkoutInsightKind.HEART_RATE_STEADY in kinds)
        org.junit.Assert.assertFalse(WorkoutInsightKind.HEART_RATE_DRIFT in kinds)
    }

    @org.junit.Test
    fun `even halves with stretches far apart are not an even run`() {
        val hills = laps(km(300), km(370), km(300), km(370), km(300), km(370), km(300), km(370))

        val kinds = workoutInsights(hills, null, null).map { it.kind }

        org.junit.Assert.assertFalse(WorkoutInsightKind.PACE_EVEN in kinds)
        org.junit.Assert.assertTrue(WorkoutInsightKind.BEST_SPLIT in kinds)
    }

    @org.junit.Test
    fun `laps of unequal length, an interval session's, say nothing of the pacing`() {
        val intervals = laps(
            Triple(2000.0, 720L, 130.0),
            Triple(400.0, 96L, 165.0), Triple(200.0, 84L, 150.0),
            Triple(400.0, 96L, 168.0), Triple(200.0, 84L, 152.0),
            Triple(1000.0, 390L, 140.0),
        )

        assertNull(paceChangePercent(intervals))
        assertEquals(emptyList<WorkoutInsight>(), workoutInsights(intervals, null, null))
    }
}

class WorkoutInsightsMoreTest {
    private val start = java.time.Instant.parse("2026-12-08T16:00:00Z")

    private fun splits(vararg seconds: Long) = ActivitySplits(
        SplitSource.DEVICE_LAPS,
        seconds.mapIndexed { i, s ->
            ActivitySplit(
                index = i + 1, distanceMeters = 1000.0, elapsedMs = s * 1000,
                startTime = start.plusSeconds(i * 300L), endTime = start.plusSeconds(i * 300L + s), isPartial = false,
            )
        },
    )

    private fun kinds(vararg seconds: Long, asymmetry: Double? = null) =
        workoutInsights(splits(*seconds), null, null, impactAsymmetryPercent = asymmetry).map { it.kind }

    @org.junit.Test
    fun `one much faster stretch is named`() {
        org.junit.Assert.assertTrue(WorkoutInsightKind.BEST_SPLIT in kinds(330, 330, 330, 330, 280, 330))
    }

    @org.junit.Test
    fun `an even run names neither a best stretch nor an uneven pace`() {
        val found = kinds(330, 331, 330, 329)
        org.junit.Assert.assertFalse(WorkoutInsightKind.BEST_SPLIT in found || WorkoutInsightKind.PACE_UNEVEN in found)
    }

    @org.junit.Test
    fun `an impact imbalance over five percent is named, under it is not`() {
        org.junit.Assert.assertTrue(WorkoutInsightKind.IMPACT_ASYMMETRY in kinds(330, 330, 330, 330, asymmetry = 6.1))
        org.junit.Assert.assertFalse(WorkoutInsightKind.IMPACT_ASYMMETRY in kinds(330, 330, 330, 330, asymmetry = 4.0))
    }
}
