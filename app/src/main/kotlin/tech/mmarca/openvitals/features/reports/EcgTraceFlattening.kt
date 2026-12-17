package tech.mmarca.openvitals.features.reports

import kotlin.math.roundToInt
import tech.mmarca.healthcalculations.signal.EcgTrace

/** A sample the watch did not get, as OpenLink hands the trace over. */
private const val MISSING = Short.MIN_VALUE

/**
 * [microvolts] as OpenLink hands them over, made fit to draw by health-calculations'
 * [EcgTrace.flattened]: the drift taken off and a typical beat set to a fixed height, so the
 * height is relative. Missing samples stay missing.
 */
internal fun flattenedEcg(microvolts: ShortArray, sampleRateHz: Int): ShortArray {
    // A trace with no swing at all is drawn flat. EcgTrace scales the float error of such a trace to a
    // beat's height until Hale-MTU/health-calculations#20 lands; this guard goes with that pointer.
    val known = microvolts.filter { it != MISSING }
    if (known.distinct().size <= 1) return ShortArray(microvolts.size) { if (microvolts[it] == MISSING) MISSING else 0 }
    val millivolts = FloatArray(microvolts.size) { if (microvolts[it] == MISSING) Float.NaN else microvolts[it] / 1_000f }
    val flat = EcgTrace.flattened(millivolts, sampleRateHz)
    return ShortArray(flat.size) { i ->
        if (flat[i].isNaN()) MISSING else (flat[i] * 1_000f).roundToInt().coerceIn(-30_000, 30_000).toShort()
    }
}
