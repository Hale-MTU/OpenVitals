package tech.mmarca.openvitals.features.activity

import java.time.Instant
import java.util.Locale
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tech.mmarca.healthcalculations.insights.DynamicsMinute
import tech.mmarca.openlink.OpenLinkRunDynamics
import tech.mmarca.openvitals.data.repository.contract.RunDynamicsRepository

class ActivityRunDynamicsTest {

    private val day = 86_400_000L

    private fun minute(start: Long, cadence: Double, contact: Double?) = DynamicsMinute(
        minuteStart = Instant.ofEpochMilli(start), steps = 150, cadenceSpm = cadence, stepTimeCvPercent = 3.0,
        contactMs = contact, flightMs = null, impactG = 5.0, swingDeg = 45.0, forearmTiltDeg = null,
        impactAsymmetryPercent = null, contactAsymmetryPercent = null,
    )

    private class Repo(val runs: Map<Instant, List<DynamicsMinute>>) : RunDynamicsRepository {
        override suspend fun readFromMillis() = 0L
        override suspend fun store(runs: List<OpenLinkRunDynamics>) = Unit
        override suspend fun minutesOf(sessionStart: Instant) = runs[sessionStart].orEmpty()
        override suspend fun runsBetween(from: Instant, until: Instant) =
            runs.filterKeys { it >= from && it < until }
    }

    @Test
    fun `a run is compared with the mean of the runs before it, once there are three`() = runTest {
        val now = 100 * day
        val earlier = (1..3).associate { n ->
            Instant.ofEpochMilli(now - n * day) to listOf(minute(now - n * day, 150.0 + n, 240.0 + n))
        }
        val repo = Repo(earlier + (Instant.ofEpochMilli(now) to listOf(minute(now, 160.0, 230.0))))

        val dynamics = loadActivityRunDynamics(repo, Instant.ofEpochMilli(now))!!

        assertEquals(160.0, dynamics.summary.cadenceSpm, 1e-9)
        assertEquals(3, dynamics.usualRuns)
        assertEquals(152.0, dynamics.usual!!.cadenceSpm, 1e-9)
        assertEquals(242.0, dynamics.usual!!.contactMs!!, 1e-9)
        assertNull(dynamics.usual!!.flightMs)
    }

    @Test
    fun `no usual figure before three runs, and nothing for a session without dynamics`() = runTest {
        val now = 100 * day
        val repo = Repo(mapOf(Instant.ofEpochMilli(now) to listOf(minute(now, 160.0, null)), Instant.ofEpochMilli(now - day) to listOf(minute(now - day, 150.0, null))))

        assertNull(loadActivityRunDynamics(repo, Instant.ofEpochMilli(now))!!.usual)
        assertNull(loadActivityRunDynamics(repo, Instant.ofEpochMilli(now + day)))
    }

    @Test
    fun `a value reads with its unit and the usual one beside it`() {
        assertEquals("244 ms (Ø 251)", runDynamicsValue(244.2, 250.9, "%.0f", "ms", Locale.US))
        assertEquals("45°", runDynamicsValue(45.0, null, "%.0f", "°", Locale.US))
        assertEquals("1,5% (Ø 0)", runDynamicsValue(1.5, 0.0, "%.1f", "%", Locale.GERMANY))
    }
}
