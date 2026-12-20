package tech.mmarca.openvitals.sensors.ble

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Heart rate from OpenWatch, by source: a watch that streams as it measures goes before earbuds read back from Health Connect. */
class ExternalHeartRatesTest {

    private val now: Instant = Instant.parse("2026-12-19T10:00:00Z")
    private val sources = ExternalHeartRates()

    private fun watch(secondsAgo: Long, bpm: Long = 150) = ExternalHeartRate("openwatch:watch", "Venu 3", bpm, now.minusSeconds(secondsAgo))

    private fun earbuds(secondsAgo: Long, bpm: Long = 140) =
        ExternalHeartRate("openwatch:earbuds", "AirPods Pro", bpm, now.minusSeconds(secondsAgo), stored = true)

    @Test
    fun `earbuds read back from Health Connect are recorded and shown while no watch streams`() {
        assertTrue(sources.accept(earbuds(secondsAgo = 12), now))

        // Ten seconds late is still the wearer's for a stored source; a watch's is not.
        assertEquals(140L, sources.shown(now)?.bpm)
    }

    @Test
    fun `a watch that streams goes first, and the earbuds' readings are neither recorded nor shown`() {
        assertTrue(sources.accept(watch(secondsAgo = 1), now))

        assertFalse(sources.accept(earbuds(secondsAgo = 3), now))
        assertEquals(150L, sources.shown(now)?.bpm)
    }

    @Test
    fun `once the watch falls silent, the earbuds take over`() {
        sources.accept(watch(secondsAgo = 11), now)

        assertTrue(sources.accept(earbuds(secondsAgo = 3), now))
        assertEquals(140L, sources.shown(now)?.bpm)
    }

    @Test
    fun `an older reading of a batch does not replace a source's newest, and is still recorded`() {
        sources.accept(earbuds(secondsAgo = 2, bpm = 141), now)

        assertTrue(sources.accept(earbuds(secondsAgo = 8, bpm = 135), now))
        assertEquals(141L, sources.shown(now)?.bpm)
    }

    @Test
    fun `nothing fresh is nothing shown`() {
        sources.accept(earbuds(secondsAgo = 26), now)

        assertNull(sources.shown(now))
        assertEquals(1, sources.all.size)
        sources.clear()
        assertTrue(sources.isEmpty())
    }
}
