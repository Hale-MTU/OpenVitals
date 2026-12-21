package tech.mmarca.openvitals.openwatch

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Heart rate from OpenWatch, by source: a strap first, then a watch that streams, then earbuds read back from Health Connect. */
class LiveHeartRatesTest {

    private val now: Instant = Instant.parse("2026-12-19T10:00:00Z")
    private val sources = LiveHeartRates()

    private fun watch(secondsAgo: Long, bpm: Long = 150) = LiveHeartRate("openwatch:watch", "Venu 3", bpm, now.minusSeconds(secondsAgo))

    private fun earbuds(secondsAgo: Long, bpm: Long = 140) =
        LiveHeartRate("openwatch:earbuds", "AirPods Pro", bpm, now.minusSeconds(secondsAgo), stored = true)

    private fun strap(secondsAgo: Long, bpm: Long = 152) =
        LiveHeartRate("openwatch:strap", "HRM-Pro", bpm, now.minusSeconds(secondsAgo), stored = true, strap = true)

    @Test
    fun `earbuds read back from Health Connect are recorded and shown while no watch streams`() {
        assertTrue(sources.accept(earbuds(secondsAgo = 12), now))

        // Ten seconds late is still the wearer's for a read-back source; a watch's is not.
        assertEquals(140L, sources.shown(now)?.bpm)
    }

    @Test
    fun `a watch that streams goes first, and the earbuds' readings are neither recorded nor shown`() {
        assertTrue(sources.accept(watch(secondsAgo = 1), now))

        assertFalse(sources.accept(earbuds(secondsAgo = 3), now))
        assertEquals(150L, sources.shown(now)?.bpm)
    }

    @Test
    fun `a strap goes before a watch, though its heart rate is in Health Connect already`() {
        assertTrue(sources.accept(watch(secondsAgo = 0), now))
        assertTrue(sources.accept(strap(secondsAgo = 1), now))

        assertFalse(sources.accept(watch(secondsAgo = 0, bpm = 149), now))
        assertEquals(152L, sources.shown(now)?.bpm)
        // Off the chest: the watch takes over once the strap's last reading is old.
        assertTrue(sources.accept(watch(secondsAgo = 0, bpm = 148), now.plusSeconds(11)))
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
