package tech.mmarca.openvitals.sensors.ble

import java.time.Duration
import java.time.Instant

/** One heart rate reading from outside Bluetooth GATT. */
internal data class ExternalHeartRate(
    val sourceId: String,
    val displayName: String,
    val bpm: Long,
    val at: Instant,
    /**
     * In Health Connect already, written by the device's own app (earbuds through LibrePods): it
     * comes late, by the time OpenWatch takes to read it back, and is not written again.
     */
    val stored: Boolean = false,
) {
    fun isFresh(now: Instant): Boolean =
        Duration.between(at, now) <= if (stored) StoredMaxAge else MaxAge

    private companion object {
        /** A watch streams about once a second; past this its value is no longer the wearer's. */
        val MaxAge: Duration = Duration.ofSeconds(10)

        /**
         * A stored source's readings come in a batch about every ten seconds, the newest a second
         * or two old, as OpenWatch reads them back from Health Connect: past this, none came.
         */
        val StoredMaxAge: Duration = Duration.ofSeconds(25)
    }
}

/**
 * Heart rate from outside Bluetooth GATT, by source, the newest reading of each: a watch
 * streaming through OpenWatch, or earbuds whose own app writes each reading to Health Connect,
 * which OpenWatch reads back. A source that streams as it measures wins over a stored one. Not
 * thread-safe: the coordinator holds it under its lock.
 */
internal class ExternalHeartRates {
    private val sources = linkedMapOf<String, ExternalHeartRate>()

    val all: Collection<ExternalHeartRate> get() = sources.values

    fun isEmpty(): Boolean = sources.isEmpty()

    fun clear() = sources.clear()

    /**
     * Keeps [reading] as its source's newest (a stored source sends a batch at once, and an older
     * one in it does not replace a newer); true when it belongs in a recording's samples: a stored
     * one only while no source that streams as it measures is fresh.
     */
    fun accept(reading: ExternalHeartRate, now: Instant): Boolean {
        val previous = sources[reading.sourceId]
        if (previous == null || !reading.at.isBefore(previous.at)) sources[reading.sourceId] = reading
        return !reading.stored || sources.values.none { !it.stored && it.isFresh(now) }
    }

    /** The reading to show: a fresh one that streams as measured, else a fresh stored one; the newest of those. */
    fun shown(now: Instant): ExternalHeartRate? =
        sources.values.filter { it.isFresh(now) }
            .maxWithOrNull(compareBy<ExternalHeartRate> { !it.stored }.thenBy { it.at })
}
