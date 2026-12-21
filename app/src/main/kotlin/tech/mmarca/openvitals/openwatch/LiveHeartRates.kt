package tech.mmarca.openvitals.openwatch

import java.time.Duration
import java.time.Instant

/** One heart rate reading a device streamed through OpenWatch. */
internal data class LiveHeartRate(
    val sourceId: String,
    val displayName: String,
    val bpm: Long,
    val at: Instant,
    /**
     * In Health Connect already: a strap's, which OpenWatch writes a minute at a time, or earbuds',
     * which their own app writes (LibrePods). Counted and shown, not written again.
     */
    val stored: Boolean = false,
    /** A chest strap's, the most exact source: it goes first. */
    val strap: Boolean = false,
) {
    /** Read back out of Health Connect, so it comes late: earbuds', not a strap's. */
    val late: Boolean get() = stored && !strap

    fun isFresh(now: Instant): Boolean =
        Duration.between(at, now) <= if (late) LateMaxAge else MaxAge

    /** Which source goes first: a strap, then one that streams as it measures, then one read back. */
    val rank: Int get() = when {
        strap -> 0
        late -> 2
        else -> 1
    }

    private companion object {
        /** A source streams about once a second; past this its value is no longer the wearer's. */
        val MaxAge: Duration = Duration.ofSeconds(10)

        /**
         * A read-back source's readings come in a batch about every ten seconds, the newest a
         * second or two old, as OpenWatch reads them back from Health Connect: past this, none came.
         */
        val LateMaxAge: Duration = Duration.ofSeconds(25)
    }
}

/**
 * Heart rate by source, the newest reading of each: a strap, a watch or a band streaming through
 * OpenWatch, or earbuds whose own app writes each reading to Health Connect, which OpenWatch reads
 * back. A strap goes first, then a source that streams as it measures. Not thread-safe: its owner
 * holds it under a lock.
 */
internal class LiveHeartRates {
    private val sources = linkedMapOf<String, LiveHeartRate>()

    val all: Collection<LiveHeartRate> get() = sources.values

    fun isEmpty(): Boolean = sources.isEmpty()

    fun clear() = sources.clear()

    /**
     * Keeps [reading] as its source's newest (a read-back source sends a batch at once, and an
     * older one in it does not replace a newer); true when it belongs in a recording's samples:
     * while no fresh source goes before it.
     */
    fun accept(reading: LiveHeartRate, now: Instant): Boolean {
        val previous = sources[reading.sourceId]
        if (previous == null || !reading.at.isBefore(previous.at)) sources[reading.sourceId] = reading
        return sources.values.none { it.rank < reading.rank && it.isFresh(now) }
    }

    /** The reading to show: the freshest of the sources that go first. */
    fun shown(now: Instant): LiveHeartRate? =
        sources.values.filter { it.isFresh(now) }
            .maxWithOrNull(compareBy<LiveHeartRate> { -it.rank }.thenBy { it.at })
}
