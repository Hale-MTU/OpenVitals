package tech.mmarca.openvitals.core.performance

import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * When the health data the app reads last changed, as far as this process knows: a pull of the
 * local copy that brought something new, or a write of this app's. Something computed from that
 * data before this moment may be out of date.
 *
 * Kept in memory. After a restart it knows of no change, and what reads it keeps its own rules.
 */
@Singleton
class HealthDataChangeTime @Inject constructor() {
    private val last = AtomicLong(0L)

    /** In epoch millis; 0 when nothing has changed in this process. */
    val lastMillis: Long
        get() = last.get()

    fun mark(atMillis: Long = System.currentTimeMillis()) {
        last.accumulateAndGet(atMillis, ::maxOf)
    }
}
