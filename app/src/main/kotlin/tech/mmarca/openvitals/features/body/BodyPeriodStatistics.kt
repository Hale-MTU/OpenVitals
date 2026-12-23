package tech.mmarca.openvitals.features.body

import java.time.Instant

/**
 * What a body metric's statistics say about a period. There are none without a reading: the
 * average of nothing is not a number, and a zero in its place reads as a measurement.
 */
internal data class BodyPeriodStatistics(
    val latest: Double,
    val average: Double,
    val lowest: Double,
    val highest: Double,
    val readings: Int,
)

/** The statistics of the period's [entries], or null when it has none. */
internal fun <T> bodyPeriodStatistics(
    entries: List<T>,
    time: (T) -> Instant,
    value: (T) -> Double,
): BodyPeriodStatistics? {
    if (entries.isEmpty()) return null
    val values = entries.map(value)
    return BodyPeriodStatistics(
        latest = value(entries.maxBy(time)),
        average = values.average(),
        lowest = values.min(),
        highest = values.max(),
        readings = values.size,
    )
}
