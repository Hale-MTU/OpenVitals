package tech.mmarca.openvitals.features.body

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BodyPeriodStatisticsTest {

    private data class Reading(val time: Instant, val value: Double)

    private fun statistics(vararg readings: Reading): BodyPeriodStatistics? =
        bodyPeriodStatistics(readings.toList(), Reading::time, Reading::value)

    @Test
    fun `a period without readings has no statistics`() {
        // The latest reading on record can be older than the period, so the screen still opens.
        assertNull(statistics())
    }

    @Test
    fun `the latest is the newest reading, whatever order they come in`() {
        val stats = statistics(
            Reading(Instant.parse("2026-03-03T08:00:00Z"), 21.0),
            Reading(Instant.parse("2026-03-05T08:00:00Z"), 20.0),
            Reading(Instant.parse("2026-03-01T08:00:00Z"), 25.0),
        )!!

        assertEquals(20.0, stats.latest, 0.0)
        assertEquals(22.0, stats.average, 1e-9)
        assertEquals(20.0, stats.lowest, 0.0)
        assertEquals(25.0, stats.highest, 0.0)
        assertEquals(3, stats.readings)
    }
}
