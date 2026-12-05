package tech.mmarca.openvitals.healthconnect

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.aggregate.AggregationResult
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.request.AggregateGroupByDurationRequest
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Period
import java.time.ZoneId

/**
 * What an aggregate answered for one span: a value for each metric that had data, and the apps
 * whose records are behind it. The app's own shape of the library's `AggregationResult`, which
 * nothing outside the library can build.
 */
internal interface AggregateValues {
    operator fun <T : Any> get(metric: AggregateMetric<T>): T?

    /** Empty when no record contributed, even where Health Connect still reports a value. */
    val dataOrigins: Set<DataOrigin>
}

/** One bucket of a fixed length. */
internal class AggregateDurationBucket(
    val startTime: Instant,
    val endTime: Instant,
    val result: AggregateValues,
)

/** One bucket of a calendar period, in local time. */
internal class AggregatePeriodBucket(
    val startTime: LocalDateTime,
    val endTime: LocalDateTime,
    val result: AggregateValues,
)

/**
 * The aggregates the readers ask for. The readers do not call the client's aggregate methods:
 * they ask here, so the answer can come from Health Connect or from totals kept locally without
 * a reader knowing which.
 */
internal interface HealthAggregates {
    /** One value per metric over `[start, end)`. */
    suspend fun aggregate(
        metrics: Set<AggregateMetric<*>>,
        start: Instant,
        end: Instant,
    ): AggregateValues

    /** `[start, end)` cut into buckets of [slicer], in order. A bucket without data may be absent. */
    suspend fun aggregateGroupByDuration(
        metrics: Set<AggregateMetric<*>>,
        start: Instant,
        end: Instant,
        slicer: Duration,
    ): List<AggregateDurationBucket>

    /** `[start, end)` in local time, cut into buckets of [slicer], in order. */
    suspend fun aggregateGroupByPeriod(
        metrics: Set<AggregateMetric<*>>,
        start: LocalDateTime,
        end: LocalDateTime,
        slicer: Period,
    ): List<AggregatePeriodBucket>
}

/**
 * Aggregates that can also give each local day's time-weighted heart rate: the mean of its minutes'
 * means, the number the day view shows. Health Connect has no such aggregate; the local copy's
 * heart rate minutes hold it.
 */
internal interface HeartRateDayMeans {
    /** Each day of `[startDate, endDate]` that has samples, or null when this range cannot be answered. */
    suspend fun heartRateDayMeans(startDate: LocalDate, endDate: LocalDate, zone: ZoneId): Map<LocalDate, Double>?
}

/** Health Connect's own aggregates, asked on every call. */
internal class HealthConnectAggregates(
    private val client: () -> HealthConnectClient,
) : HealthAggregates {

    override suspend fun aggregate(
        metrics: Set<AggregateMetric<*>>,
        start: Instant,
        end: Instant,
    ): AggregateValues =
        client().aggregate(
            AggregateRequest(
                metrics = metrics,
                timeRangeFilter = TimeRangeFilter.between(start, end),
            ),
        ).asAggregateValues()

    override suspend fun aggregateGroupByDuration(
        metrics: Set<AggregateMetric<*>>,
        start: Instant,
        end: Instant,
        slicer: Duration,
    ): List<AggregateDurationBucket> =
        client().aggregateGroupByDuration(
            AggregateGroupByDurationRequest(
                metrics = metrics,
                timeRangeFilter = TimeRangeFilter.between(start, end),
                timeRangeSlicer = slicer,
            ),
        ).map { bucket ->
            AggregateDurationBucket(bucket.startTime, bucket.endTime, bucket.result.asAggregateValues())
        }

    override suspend fun aggregateGroupByPeriod(
        metrics: Set<AggregateMetric<*>>,
        start: LocalDateTime,
        end: LocalDateTime,
        slicer: Period,
    ): List<AggregatePeriodBucket> =
        client().aggregateGroupByPeriod(
            AggregateGroupByPeriodRequest(
                metrics = metrics,
                timeRangeFilter = TimeRangeFilter.between(start, end),
                timeRangeSlicer = slicer,
            ),
        ).map { bucket ->
            AggregatePeriodBucket(bucket.startTime, bucket.endTime, bucket.result.asAggregateValues())
        }
}

private fun AggregationResult.asAggregateValues(): AggregateValues = LibraryAggregateValues(this)

private class LibraryAggregateValues(private val result: AggregationResult) : AggregateValues {
    override fun <T : Any> get(metric: AggregateMetric<T>): T? = result[metric]

    override val dataOrigins: Set<DataOrigin>
        get() = result.dataOrigins
}
