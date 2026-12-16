package tech.mmarca.openvitals.features.activity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WatchWorkoutFiguresTest {

    @Test
    fun `a run's note reads as its figures`() {
        val notes = "Heart rate avg 150, max 177 bpm. Zones (min) 0/0/7/50/0. TRIMP 63. Cadence 153 spm. " +
            "Stride 1.14 m. Power 233 W (estimated from pace, grade and weight). Best km 10 at 4:46/km. " +
            "Second half faster by 17 s/km. Decoupling 0.8%. Sweat loss 640 ml"
        assertEquals(
            WatchWorkoutFigures(
                maxHeartRateBpm = 177,
                trimp = 63,
                estimatedPowerWatts = 233,
                strideMeters = 1.14,
                bestKm = 10,
                bestKmPaceSeconds = 286,
                secondHalfDeltaSeconds = -17,
                decouplingPercent = 0.8,
                sweatLossMl = 640,
            ),
            WatchWorkoutFigures.parse(notes),
        )
    }

    @Test
    fun `a slower or even second half has its sign`() {
        assertEquals(12, WatchWorkoutFigures.parse("Second half slower by 12 s/km")?.secondHalfDeltaSeconds)
        assertEquals(0, WatchWorkoutFigures.parse("Second half at the same pace")?.secondHalfDeltaSeconds)
    }

    @Test
    fun `a note without the watch's figures reads as none`() {
        assertNull(WatchWorkoutFigures.parse("Felt good, windy"))
        assertNull(WatchWorkoutFigures.parse(null))
        assertNull(WatchWorkoutFigures.parse("Goal 30 min, reached"))
    }

    @Test
    fun `a number no watch writes reads as none`() {
        assertNull(WatchWorkoutFigures.parse("Best km 1 at 99999999999:00/km"))
        assertNull(WatchWorkoutFigures.parse("Second half faster by 99999999999 s/km. TRIMP 99999999999"))
    }

    @Test
    fun `the decoupling is given only for halves at an even pace`() {
        val even = WatchWorkoutFigures(secondHalfDeltaSeconds = -9, decouplingPercent = 0.8)
        assertEquals(0.8, even.evenPaceDecouplingPercent(averagePaceSecondsPerKm = 300.0)!!, 0.0)
        assertNull(even.copy(secondHalfDeltaSeconds = -17).evenPaceDecouplingPercent(averagePaceSecondsPerKm = 300.0))
        assertNull(even.copy(secondHalfDeltaSeconds = null).evenPaceDecouplingPercent(averagePaceSecondsPerKm = 300.0))
        assertNull(even.evenPaceDecouplingPercent(averagePaceSecondsPerKm = null))
    }
}
