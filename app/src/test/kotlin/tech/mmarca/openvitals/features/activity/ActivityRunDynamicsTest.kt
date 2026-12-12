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
    private val hour = 3_600_000L

    private fun minute(start: Long, cadence: Double, contact: Double?) = DynamicsMinute(
        minuteStart = Instant.ofEpochMilli(start), steps = 150, cadenceSpm = cadence, stepTimeCvPercent = 3.0,
        contactMs = contact, flightMs = null, impactG = 5.0, swingDeg = 45.0, forearmTiltDeg = null,
        impactAsymmetryPercent = null, contactAsymmetryPercent = null,
    )

    private class Repo(val runs: Map<Instant, List<DynamicsMinute>>) : RunDynamicsRepository {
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

        val dynamics = loadActivityRunDynamics(repo, Instant.ofEpochMilli(now), Instant.ofEpochMilli(now + hour))!!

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

        assertNull(loadActivityRunDynamics(repo, Instant.ofEpochMilli(now), Instant.ofEpochMilli(now + hour))!!.usual)
        assertNull(loadActivityRunDynamics(repo, Instant.ofEpochMilli(now + day), Instant.ofEpochMilli(now + day + hour)))
    }

    @Test
    fun `a value reads with its unit and the usual one beside it`() {
        assertEquals("244 ms (Ø 251)", runDynamicsValue(244.2, 250.9, "%.0f", "ms", Locale.US))
        assertEquals("45°", runDynamicsValue(45.0, null, "%.0f", "°", Locale.US))
        assertEquals("1,5% (Ø 0)", runDynamicsValue(1.5, 0.0, "%.1f", "%", Locale.GERMANY))
    }

    @Test
    fun `a figure's chart has the minutes it has a value for, in time order, each at its middle`() {
        val minutes = listOf(minute(120_000, 152.0, null), minute(0, 150.0, 240.0), minute(60_000, 151.0, 238.0))
        val end = Instant.ofEpochMilli(140_000)

        // The last minute's middle would pass the session's end, so it sits on it.
        assertEquals(listOf(30_000L, 90_000L, 140_000L), runDynamicsPoints(minutes, RunDynamicsChartFigure.CADENCE, end).map { it.first.toEpochMilli() })
        assertEquals(listOf(240.0, 238.0), runDynamicsPoints(minutes, RunDynamicsChartFigure.CONTACT, end).map { it.second })
        assertEquals(emptyList<Any>(), runDynamicsPoints(minutes, RunDynamicsChartFigure.FLIGHT, end))
    }

    @Test
    fun `minutes after the session's end count for neither the card nor the charts`() = runTest {
        val now = 100 * day
        val run = listOf(minute(now, 160.0, 230.0), minute(now + 60_000, 162.0, 228.0), minute(now + 120_000, 120.0, 300.0))
        val repo = Repo(mapOf(Instant.ofEpochMilli(now) to run))

        val dynamics = loadActivityRunDynamics(repo, Instant.ofEpochMilli(now), Instant.ofEpochMilli(now + 120_000))!!

        assertEquals(2, dynamics.minutes.size)
        assertEquals(161.0, dynamics.summary.cadenceSpm, 1e-9)
    }

    @Test
    fun `the cadence is charted once, by Health Connect's own step cadence where there is one`() {
        assertEquals(false, RunDynamicsChartFigure.CADENCE in runDynamicsChartFigures(hasStepCadenceChart = true))
        assertEquals(RunDynamicsChartFigure.entries, runDynamicsChartFigures(hasStepCadenceChart = false))
    }

    @Test
    fun `a figure is shown with its unit, the degree and percent sign close to the number`() {
        assertEquals("151 spm", RunDynamicsChartFigure.CADENCE.format(151.2, Locale.US))
        assertEquals("3.4%", RunDynamicsChartFigure.STEP_VARIABILITY.format(3.42, Locale.US))
        assertEquals("47°", RunDynamicsChartFigure.SWING.format(46.6, Locale.US))
    }
}
