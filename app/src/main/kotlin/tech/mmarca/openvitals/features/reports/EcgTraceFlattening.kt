package tech.mmarca.openvitals.features.reports

import kotlin.math.abs
import kotlin.math.roundToInt

/** A sample the watch did not get, as OpenLink hands the trace over. */
private const val MISSING = Short.MIN_VALUE
private const val BASELINE_SECONDS = 0.8f
private const val BEAT_MICROVOLTS = 1_200f

/**
 * [microvolts] for drawing: the slow drift of the electrodes' contact taken off (each sample less
 * the mean of the [BASELINE_SECONDS] around it) and the gain set so a typical beat, the median of
 * each second's largest swing, is [BEAT_MICROVOLTS] tall. The watch scales its trace by its 99.9th
 * percentile, which a drift or a start-up swing sets, and the beats then draw tiny on paper. The
 * height is therefore relative; missing samples stay missing.
 */
internal fun flattenedEcg(microvolts: ShortArray, sampleRateHz: Int): ShortArray {
    val n = microvolts.size
    if (n == 0 || sampleRateHz <= 0) return microvolts
    val sums = DoubleArray(n + 1)
    val counts = IntArray(n + 1)
    for (i in 0 until n) {
        val known = microvolts[i] != MISSING
        sums[i + 1] = sums[i] + if (known) microvolts[i].toDouble() else 0.0
        counts[i + 1] = counts[i] + if (known) 1 else 0
    }
    val half = maxOf(1, (BASELINE_SECONDS * sampleRateHz / 2).toInt())
    val flat = FloatArray(n) { i ->
        if (microvolts[i] == MISSING) return@FloatArray Float.NaN
        val from = maxOf(0, i - half)
        val to = minOf(n, i + half + 1)
        microvolts[i] - ((sums[to] - sums[from]) / (counts[to] - counts[from])).toFloat()
    }
    val swings = (0 until n step sampleRateHz).mapNotNull { from ->
        // A second with no sample at all says nothing about a beat's height: it is left out, not counted as flat.
        (from until minOf(from + sampleRateHz, n)).filter { !flat[it].isNaN() }.maxOfOrNull { abs(flat[it]) }
    }.sorted()
    // The median: for an even count of seconds the mean of the two middle swings.
    val beat = when {
        swings.isEmpty() -> 0f
        swings.size % 2 == 1 -> swings[swings.size / 2]
        else -> (swings[swings.size / 2 - 1] + swings[swings.size / 2]) / 2f
    }
    if (beat <= 0f) return ShortArray(n) { if (flat[it].isNaN()) MISSING else 0 }
    val gain = BEAT_MICROVOLTS / beat
    return ShortArray(n) { i ->
        if (flat[i].isNaN()) MISSING else (flat[i] * gain).roundToInt().coerceIn(-30_000, 30_000).toShort()
    }
}
