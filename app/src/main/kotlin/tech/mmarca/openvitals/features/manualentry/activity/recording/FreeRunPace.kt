package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.location.Location
import tech.mmarca.healthcalculations.geo.haversineMeters
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.domain.preferences.RecordingPaceBounds

internal enum class PaceBand { TOO_SLOW, IN_RANGE, TOO_FAST }

/** What the voice says for a pace outside the range; nothing for one inside it. */
internal val PaceBand.cueRes: Int?
    get() = when (this) {
        PaceBand.TOO_SLOW -> R.string.outdoor_coach_speed_up
        PaceBand.TOO_FAST -> R.string.outdoor_coach_slow_down
        PaceBand.IN_RANGE -> null
    }

/** One GPS fix on the monotonic clock, with the accuracy the recorder accepted it at. */
internal data class PaceFix(
    val elapsedMillis: Long,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Double,
    val speedMetersPerSecond: Double? = null,
) {
    fun distanceTo(other: PaceFix): Double = haversineMeters(latitude, longitude, other.latitude, other.longitude)
}

internal fun Location.toPaceFix(accuracyMeters: Double): PaceFix? {
    if (elapsedRealtimeNanos <= 0L) return null
    val trustedSpeed = speed.toDouble().takeIf {
        hasSpeed() && hasSpeedAccuracy() && speedAccuracyMetersPerSecond in 0f..MaxSpeedAccuracyMetersPerSecond
    }
    return PaceFix(elapsedRealtimeNanos / 1_000_000L, latitude, longitude, accuracyMeters, trustedSpeed)
}

/**
 * Too fast or too slow on an unplanned run. A warning needs a pace held outside the range for
 * [WarningHoldMillis] on fixes that follow one another closely, and the next waits
 * [WarningCooldownMillis]. A stale, inaccurate or jumping fix starts the evidence over, so a
 * tunnel or a pause never carries a warning into the next stretch. Main thread only.
 */
internal class FreeRunPaceTracker {
    data class Warning(val sequence: Long, val band: PaceBand)

    private var bounds: RecordingPaceBounds? = null
    private var notBefore = 0L
    private var lastFix: PaceFix? = null
    private var anchor: PaceFix? = null
    private var measuredAt: Long? = null
    private var band: PaceBand? = null
    private var candidateBand: PaceBand? = null
    private var candidateSince = 0L
    private var lastWarningAt: Long? = null
    private var sequence = 0L
    var currentWarning: Warning? = null
        private set

    /** [now] and the fix share the monotonic clock. Returns a warning the moment it becomes due. */
    fun location(config: RecordingPaceBounds?, fix: PaceFix?, now: Long): Warning? {
        if (bounds != config) {
            reset()
            bounds = config
            notBefore = now
        }
        if (config == null) return null
        val before = sequence
        accept(fix, now, config.metersPerUnit / config.slowSeconds, config.metersPerUnit / config.fastSeconds)
        val outside = band?.takeIf { it != PaceBand.IN_RANGE }
        if (currentWarning?.band != outside) currentWarning = null
        if (before == sequence || outside == null) return null
        return Warning(sequence, outside).also { currentWarning = it }
    }

    fun reset() {
        bounds = null
        notBefore = 0L
        lastWarningAt = null
        sequence = 0L
        currentWarning = null
        breakGps()
    }

    private fun accept(fix: PaceFix?, now: Long, minimum: Double, maximum: Double) {
        if (fix == null || !fix.isUsable(now)) return breakGps()
        if (fix.elapsedMillis < notBefore || lastFix?.let { fix.elapsedMillis <= it.elapsedMillis } == true) return
        val previous = lastFix
        if (previous == null || fix.elapsedMillis - previous.elapsedMillis > MaxFixGapMillis) {
            breakGps()
            lastFix = fix
            anchor = fix
            return
        }
        val legSeconds = (fix.elapsedMillis - previous.elapsedMillis) / 1_000.0
        val leg = previous.distanceTo(fix)
        if (!leg.isFinite() || leg > MaxRunMetersPerSecond * legSeconds + previous.accuracyMeters + fix.accuracyMeters) {
            return breakGps()
        }
        lastFix = fix
        val origin = requireNotNull(anchor)
        val spanMillis = fix.elapsedMillis - origin.elapsedMillis
        val traveled = origin.distanceTo(fix)
        // A short chord counts only once it exceeds the uncertainty of both endpoints.
        val trusted = spanMillis in 1..SpeedWindowMillis &&
            traveled > origin.accuracyMeters + fix.accuracyMeters &&
            traveled / (spanMillis / 1_000.0) <= MaxRunMetersPerSecond
        if (trusted || spanMillis >= SpeedWindowMillis) anchor = fix
        val speed = fix.speedMetersPerSecond?.takeIf { it in 0.0..MaxRunMetersPerSecond }
            ?: (traveled / (spanMillis / 1_000.0)).takeIf { trusted }
        if (speed != null) {
            measure(speed, fix.elapsedMillis, minimum, maximum)
        } else if (measuredAt?.let { now - it <= MaxFixGapMillis } != true) {
            clearSpeed()
        }
    }

    private fun measure(speed: Double, at: Long, minimum: Double, maximum: Double) {
        val previousBand = band.takeIf { measuredAt?.let { at - it <= MaxFixGapMillis } == true }
        measuredAt = at
        // Inside the margin a band holds, so a pace on the edge does not flip it.
        val margin = minOf(minimum * 0.05, (maximum - minimum) / 3)
        val next = when {
            speed < minimum - margin -> PaceBand.TOO_SLOW
            speed > maximum + margin -> PaceBand.TOO_FAST
            previousBand == PaceBand.TOO_SLOW && speed < minimum + margin -> previousBand
            previousBand == PaceBand.TOO_FAST && speed > maximum - margin -> previousBand
            else -> PaceBand.IN_RANGE
        }
        if (candidateBand != next || previousBand == null) {
            candidateBand = next
            candidateSince = at
        }
        val held = at - candidateSince >= WarningHoldMillis
        if (held && next != PaceBand.IN_RANGE && lastWarningAt?.let { at - it >= WarningCooldownMillis } != false) {
            lastWarningAt = at
            sequence++
        }
        band = next
    }

    private fun breakGps() {
        lastFix = null
        anchor = null
        clearSpeed()
    }

    private fun clearSpeed() {
        measuredAt = null
        candidateBand = null
        band = null
    }

    private fun PaceFix.isUsable(now: Long): Boolean =
        elapsedMillis in (now - MaxFixGapMillis)..now &&
            latitude in -90.0..90.0 && longitude in -180.0..180.0 &&
            accuracyMeters > 0.0 && accuracyMeters <= MaxFixAccuracyMeters
}

private const val MaxSpeedAccuracyMetersPerSecond = 0.5f
private const val MaxRunMetersPerSecond = 15.0
private const val MaxFixGapMillis = 4_000L
private const val SpeedWindowMillis = 12_000L
private const val MaxFixAccuracyMeters = 12.0
private const val WarningHoldMillis = 4_000L
private const val WarningCooldownMillis = 20_000L
