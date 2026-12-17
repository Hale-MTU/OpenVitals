package tech.mmarca.openvitals.data.mirror.aggregate

import androidx.health.connect.client.aggregate.AggregateMetric
import tech.mmarca.openvitals.data.mirror.aggregate.StoredAggregateValues.Companion.encode
import tech.mmarca.openvitals.data.mirror.codec.MirrorRecordType
import tech.mmarca.openvitals.data.mirror.db.MirrorAggregateBucketEntity
import tech.mmarca.openvitals.data.mirror.db.MirrorAggregateDao
import tech.mmarca.openvitals.healthconnect.AggregateDurationBucket
import tech.mmarca.openvitals.healthconnect.AggregatePeriodBucket
import tech.mmarca.openvitals.healthconnect.AggregateValues
import tech.mmarca.openvitals.healthconnect.HealthAggregates
import tech.mmarca.openvitals.healthconnect.HealthRecordInternals
import tech.mmarca.openvitals.healthconnect.HeartRateDayMeans
import tech.mmarca.openvitals.healthconnect.partialCopyAllowed
import tech.mmarca.openvitals.healthconnect.requireHealthConnectAllowed
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Period
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Health Connect's aggregates, each bucket asked once and kept until a record behind it changes.
 *
 * A request is cut into the buckets Health Connect would answer with. The ones the copy holds,
 * fresh, are answered from it; the rest are asked of [source] as one contiguous request and kept.
 * So a year of daily steps is asked once, and after a new day of records only that day is asked
 * again. The values are Health Connect's own, priority, proration and basal baseline included.
 *
 * A bucket goes stale when a record of a type behind it changes in its span ([recordsChanged]), the
 * span a moved record had before included, or when it was asked while a change waited to be given to
 * Health Connect ([askedWhileWaiting]); one that was open when asked (today's, up to "now") also
 * when such a record comes after it.
 * Today's total calories go stale on every pull ([pulled]): Health Connect adds a basal part that
 * grows with the clock, with no record behind it. Any bucket goes stale once older than
 * [MaxAgeMillis]: a change of app priority in Health Connect rewrites totals without a change in
 * the log.
 *
 * A metric of a type the copy does not know, or a value it cannot keep, is passed to [source]
 * every time.
 *
 * Heart rate's statistics are not asked at all once [heartRate] holds the span: Health Connect
 * applies no app priority to them, so the copy's minutes give its numbers.
 */
internal class MirrorAggregates(
    private val source: HealthAggregates,
    private val dao: MirrorAggregateDao,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val heartRate: MirrorHeartRateMinutes? = null,
) : HealthAggregates, HeartRateDayMeans {

    override suspend fun heartRateDayMeans(startDate: LocalDate, endDate: LocalDate, zone: ZoneId): Map<LocalDate, Double>? {
        val minutes = heartRate ?: return null
        val from = startDate.atStartOfDay(zone).toInstant().toEpochMilli()
        val to = endDate.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return minutes.dayMeans(from, to) { millis -> Instant.ofEpochMilli(millis).atZone(zone).toLocalDate() }
    }

    override suspend fun aggregate(
        metrics: Set<AggregateMetric<*>>,
        start: Instant,
        end: Instant,
    ): AggregateValues {
        heartRateSpan(metrics, start, end)?.let { return it }
        val typeCodes = typeCodesOf(metrics)
        if (typeCodes == null) {
            requireHealthConnectAllowed()
            return source.aggregate(metrics, start, end)
        }
        val key = requestKey("span", metrics)
        val startMillis = start.toEpochMilli()
        val endMillis = end.toEpochMilli()
        val row = dao.buckets(key, startMillis, startMillis + 1).firstOrNull()
        if (row != null && row.usableFor(endMillis, last = true)) return row.values()
        // Health Connect cannot be asked: the last answer kept, stale or not, beats none.
        if (row != null && partialCopyAllowed()) return row.values()
        requireHealthConnectAllowed()
        val answer = source.aggregate(metrics, start, end)
        val kept = StoredAggregateValues.capture(metrics, answer) ?: return answer
        dao.put(listOf(row(key, startMillis, startMillis, endMillis, typeCodes, true, kept)))
        return answer
    }

    override suspend fun aggregateGroupByDuration(
        metrics: Set<AggregateMetric<*>>,
        start: Instant,
        end: Instant,
        slicer: Duration,
    ): List<AggregateDurationBucket> {
        heartRateBuckets(metrics, start, end, slicer)?.let { return it }
        val typeCodes = typeCodesOf(metrics)
        if (typeCodes == null || slicer.isZero || slicer.isNegative || !start.isBefore(end)) {
            requireHealthConnectAllowed()
            return source.aggregateGroupByDuration(metrics, start, end, slicer)
        }
        val key = requestKey("d${slicer.toMillis()}", metrics)
        val step = slicer.toMillis()
        val expected = generateSequence(start.toEpochMilli()) { it + step }
            .takeWhile { it < end.toEpochMilli() }
            .map { bucketStart -> bucketStart to minOf(bucketStart + step, end.toEpochMilli()) }
            .toList()
        val held = dao.buckets(key, expected.first().first, expected.last().first + 1).associateBy { it.bucketKey }
        val missing = expected.filterIndexed { index, (bucketStart, bucketEnd) ->
            held[bucketStart]?.usableFor(bucketEnd, last = index == expected.lastIndex) != true
        }
        val rows = if (missing.isEmpty() || partialCopyAllowed()) {
            // With Health Connect out of reach, the buckets kept answer, stale or not; the others are absent.
            held
        } else {
            val fetched = fetchDuration(key, typeCodes, metrics, missing.first().first, missing.last().second, slicer)
                ?: return source.aggregateGroupByDuration(metrics, start, end, slicer)
            held + fetched
        }
        return expected.mapNotNull { (bucketStart, bucketEnd) ->
            val row = rows[bucketStart]?.takeIf { it.returned } ?: return@mapNotNull null
            AggregateDurationBucket(Instant.ofEpochMilli(bucketStart), Instant.ofEpochMilli(bucketEnd), row.values())
        }
    }

    /** Asks [source] for `[fromMillis, toMillis)` and keeps every bucket, the ones it left out too. */
    private suspend fun fetchDuration(
        key: String,
        typeCodes: String,
        metrics: Set<AggregateMetric<*>>,
        fromMillis: Long,
        toMillis: Long,
        slicer: Duration,
    ): Map<Long, MirrorAggregateBucketEntity>? {
        requireHealthConnectAllowed()
        val answer = source.aggregateGroupByDuration(
            metrics,
            Instant.ofEpochMilli(fromMillis),
            Instant.ofEpochMilli(toMillis),
            slicer,
        )
        val step = slicer.toMillis()
        val byStart = answer.associateBy { it.startTime.toEpochMilli() }
        val rows = ArrayList<MirrorAggregateBucketEntity>()
        for (bucketStart in generateSequence(fromMillis) { it + step }.takeWhile { it < toMillis }) {
            val bucketEnd = minOf(bucketStart + step, toMillis)
            val returned = byStart[bucketStart]
            val kept = if (returned == null) {
                StoredAggregateValues.empty()
            } else {
                StoredAggregateValues.capture(metrics, returned.result) ?: return null
            }
            rows += row(key, bucketStart, bucketStart, bucketEnd, typeCodes, returned != null, kept)
        }
        dao.put(rows)
        return rows.associateBy { it.bucketKey }
    }

    override suspend fun aggregateGroupByPeriod(
        metrics: Set<AggregateMetric<*>>,
        start: LocalDateTime,
        end: LocalDateTime,
        slicer: Period,
    ): List<AggregatePeriodBucket> {
        val typeCodes = typeCodesOf(metrics)
        if (typeCodes == null || slicer.isZero || slicer.isNegative || !start.isBefore(end)) {
            requireHealthConnectAllowed()
            return source.aggregateGroupByPeriod(metrics, start, end, slicer)
        }
        val key = requestKey("p$slicer", metrics)
        val expected = generateSequence(start) { it.plus(slicer) }
            .takeWhile { it.isBefore(end) }
            .map { bucketStart -> bucketStart to minOf(bucketStart.plus(slicer), end) }
            .toList()
        val held = dao.buckets(key, localKey(expected.first().first), localKey(expected.last().first) + 1)
            .associateBy { it.bucketKey }
        val missing = expected.filterIndexed { index, (bucketStart, bucketEnd) ->
            // A period row keeps its end widened, as it was stored.
            held[localKey(bucketStart)]
                ?.usableFor(instantMillis(bucketEnd) + WidestOffsetMillis, last = index == expected.lastIndex) != true
        }
        val rows = if (missing.isEmpty() || partialCopyAllowed()) {
            held
        } else {
            val fetched = fetchPeriod(key, typeCodes, metrics, missing.first().first, missing.last().second, slicer)
                ?: return source.aggregateGroupByPeriod(metrics, start, end, slicer)
            held + fetched
        }
        return expected.mapNotNull { (bucketStart, bucketEnd) ->
            val row = rows[localKey(bucketStart)]?.takeIf { it.returned } ?: return@mapNotNull null
            AggregatePeriodBucket(bucketStart, bucketEnd, row.values())
        }
    }

    private suspend fun fetchPeriod(
        key: String,
        typeCodes: String,
        metrics: Set<AggregateMetric<*>>,
        from: LocalDateTime,
        to: LocalDateTime,
        slicer: Period,
    ): Map<Long, MirrorAggregateBucketEntity>? {
        requireHealthConnectAllowed()
        val answer = source.aggregateGroupByPeriod(metrics, from, to, slicer)
        val byStart = answer.associateBy { it.startTime }
        val rows = ArrayList<MirrorAggregateBucketEntity>()
        for (bucketStart in generateSequence(from) { it.plus(slicer) }.takeWhile { it.isBefore(to) }) {
            val bucketEnd = minOf(bucketStart.plus(slicer), to)
            val returned = byStart[bucketStart]
            val kept = if (returned == null) {
                StoredAggregateValues.empty()
            } else {
                StoredAggregateValues.capture(metrics, returned.result) ?: return null
            }
            // A local period is some instants or other depending on the zone: wide enough for any.
            rows += MirrorAggregateBucketEntity(
                requestKey = key,
                bucketKey = localKey(bucketStart),
                startMillis = instantMillis(bucketStart) - WidestOffsetMillis,
                endMillis = instantMillis(bucketEnd) + WidestOffsetMillis,
                typeCodes = typeCodes,
                returned = returned != null,
                valuesBlob = kept.encode(),
                origins = kept.originsText(),
                fetchedMillis = nowMillis(),
                stale = false,
            )
        }
        dao.put(rows)
        return rows.associateBy { it.bucketKey }
    }

    /** Heart rate's statistics over a span, from the copy's minutes; null when they cannot answer. */
    private suspend fun heartRateSpan(metrics: Set<AggregateMetric<*>>, start: Instant, end: Instant): AggregateValues? {
        val minutes = heartRate ?: return null
        if (metrics.isEmpty() || !MirrorHeartRateMinutes.Metrics.containsAll(metrics) || !start.isBefore(end)) return null
        val from = start.toEpochMilli()
        val to = end.toEpochMilli()
        if (!minutes.ready(from, to)) return null
        return minutes.span(from, to).values(metrics)
    }

    /** Heart rate's statistics in buckets of whole minutes, from the copy's minutes; null when they cannot answer. */
    private suspend fun heartRateBuckets(
        metrics: Set<AggregateMetric<*>>,
        start: Instant,
        end: Instant,
        slicer: Duration,
    ): List<AggregateDurationBucket>? {
        val minutes = heartRate ?: return null
        if (metrics.isEmpty() || !MirrorHeartRateMinutes.Metrics.containsAll(metrics) || !start.isBefore(end)) return null
        val from = start.toEpochMilli()
        val to = end.toEpochMilli()
        val step = slicer.toMillis()
        val whole = MirrorHeartRateMinutes.MinuteMillis
        if (step <= 0L || from % whole != 0L || step % whole != 0L) return null
        if (!minutes.ready(from, to)) return null
        return minutes.buckets(from, to, step).map { (bucketStart, tally) ->
            AggregateDurationBucket(
                Instant.ofEpochMilli(bucketStart),
                Instant.ofEpochMilli(minOf(bucketStart + step, to)),
                tally.values(metrics),
            )
        }
    }

    /**
     * A step of the history copied [type]'s records of `[fromMillis, toMillis)` at once, outside
     * [recordsChanged]: the totals were Health Connect's all along, the minutes are built.
     */
    suspend fun recordsCopied(type: MirrorRecordType, fromMillis: Long, toMillis: Long) {
        if (type == MirrorRecordType.HeartRate) heartRate?.changed(fromMillis, toMillis)
    }

    /** The copy no longer holds every record of [type] it held: other apps' left with a grant. */
    suspend fun typeForgotten(type: MirrorRecordType) {
        if (type == MirrorRecordType.HeartRate) heartRate?.forgetAll()
    }

    /** Builds up to [maxSteps] days of heart rate minutes that wait. True when none wait. */
    suspend fun buildHeartRate(maxSteps: Int): Boolean = heartRate?.build(maxSteps) ?: true

    /** Records of [type] in `[fromMillis, toMillis)` were written, changed or deleted. */
    suspend fun recordsChanged(type: MirrorRecordType, fromMillis: Long, toMillis: Long) {
        if (type == MirrorRecordType.HeartRate) heartRate?.changed(fromMillis, toMillis)
        // A reading at one moment still falls in the bucket around it.
        val end = maxOf(toMillis, fromMillis + 1)
        // A new weight or BMR moves the basal baseline of every later day's total calories.
        dao.markStale(type.code, fromMillis, if (type in BaselineInputs) Long.MAX_VALUE else end, OpenSlackMillis)
    }

    /**
     * A change or a deletion of a record of [type] waited for Health Connect since [sinceMillis],
     * and no longer does. A total asked in between counted the record as Health Connect had it, at
     * a time the copy no longer knows, so every total of the type asked since is asked again.
     */
    suspend fun askedWhileWaiting(type: MirrorRecordType, sinceMillis: Long) {
        dao.markFetchedSinceStale(type.code, sinceMillis)
    }

    /**
     * A pull has run. A record it brought marked its buckets already; what is left is today's
     * total calories, whose basal part grew since they were asked. Old buckets are let go.
     */
    suspend fun pulled() {
        dao.markOpenStale(OpenSlackMillis, MirrorRecordType.TotalCaloriesBurned.code)
        dao.deleteFetchedBefore(nowMillis() - ForgetAfterMillis)
    }

    /** Forgets every bucket, and every heart rate minute. The next read asks Health Connect again. */
    suspend fun clear() {
        dao.clear()
        heartRate?.forgetAll()
    }

    /**
     * True when this row answers a bucket ending at [endMillis]. An open bucket, fetched up to
     * "now", answers any later "now" for the last bucket of a request until it goes stale.
     */
    private fun MirrorAggregateBucketEntity.usableFor(endMillis: Long, last: Boolean): Boolean {
        if (stale || fetchedMillis < nowMillis() - MaxAgeMillis) return false
        if (this.endMillis == endMillis) return true
        val open = this.endMillis > fetchedMillis - OpenSlackMillis
        return last && open && endMillis >= this.endMillis
    }

    private fun MirrorAggregateBucketEntity.values(): AggregateValues =
        StoredAggregateValues.decode(valuesBlob, origins)

    private fun row(
        key: String,
        bucketKey: Long,
        startMillis: Long,
        endMillis: Long,
        typeCodes: String,
        returned: Boolean,
        values: StoredAggregateValues,
    ) = MirrorAggregateBucketEntity(
        requestKey = key,
        bucketKey = bucketKey,
        startMillis = startMillis,
        endMillis = endMillis,
        typeCodes = typeCodes,
        returned = returned,
        valuesBlob = values.encode(),
        origins = values.originsText(),
        fetchedMillis = nowMillis(),
        stale = false,
    )

    private fun localKey(time: LocalDateTime): Long = time.toEpochSecond(ZoneOffset.UTC)

    private fun instantMillis(time: LocalDateTime): Long = time.atZone(zone()).toInstant().toEpochMilli()

    companion object {
        /** A bucket that reached within this of the moment it was asked was still open. */
        const val OpenSlackMillis = 60_000L

        /** Asked again after this long whatever happened, for a priority change Health Connect logs nowhere. */
        const val MaxAgeMillis = 7L * 24 * 60 * 60 * 1000

        private const val ForgetAfterMillis = 60L * 24 * 60 * 60 * 1000
        private const val WidestOffsetMillis = 18L * 60 * 60 * 1000

        private val BaselineInputs = setOf(
            MirrorRecordType.BasalMetabolicRate,
            MirrorRecordType.Weight,
            MirrorRecordType.Height,
        )

        /**
         * The record types behind each of Health Connect's data type names, as they appear at the
         * head of `AggregateMetric.metricKey`. Total calories include the inputs of the basal
         * baseline Health Connect adds.
         */
        private val TypesByDataTypeName: Map<String, Set<MirrorRecordType>> = mapOf(
            "Steps" to setOf(MirrorRecordType.Steps),
            "Distance" to setOf(MirrorRecordType.Distance),
            "ActiveCaloriesBurned" to setOf(MirrorRecordType.ActiveCaloriesBurned),
            "TotalCaloriesBurned" to setOf(MirrorRecordType.TotalCaloriesBurned, MirrorRecordType.ActiveCaloriesBurned) +
                BaselineInputs,
            "FloorsClimbed" to setOf(MirrorRecordType.FloorsClimbed),
            "ElevationGained" to setOf(MirrorRecordType.ElevationGained),
            "WheelchairPushes" to setOf(MirrorRecordType.WheelchairPushes),
            "Hydration" to setOf(MirrorRecordType.Hydration),
            "Nutrition" to setOf(MirrorRecordType.Nutrition),
            "SleepSession" to setOf(MirrorRecordType.SleepSession),
            "HeartRateSeries" to setOf(MirrorRecordType.HeartRate),
            "RestingHeartRate" to setOf(MirrorRecordType.RestingHeartRate),
            "SpeedSeries" to setOf(MirrorRecordType.Speed),
            "PowerSeries" to setOf(MirrorRecordType.Power),
            "StepsCadenceSeries" to setOf(MirrorRecordType.StepsCadence),
            "CyclingPedalingCadenceSeries" to setOf(MirrorRecordType.CyclingPedalingCadence),
        )

        internal fun typesOf(metric: AggregateMetric<*>): Set<MirrorRecordType>? =
            TypesByDataTypeName[HealthRecordInternals.metricKey(metric).substringBefore('_')]

        /** `,1,4,` for the types behind [metrics], or null when one of them is unknown. */
        private fun typeCodesOf(metrics: Set<AggregateMetric<*>>): String? {
            if (metrics.isEmpty()) return null
            val codes = sortedSetOf<Int>()
            for (metric in metrics) codes += typesOf(metric)?.map { it.code } ?: return null
            return codes.joinToString(",", prefix = ",", postfix = ",")
        }

        private fun requestKey(slicer: String, metrics: Set<AggregateMetric<*>>): String =
            slicer + "|" + metrics.map { HealthRecordInternals.metricKey(it) }.sorted().joinToString(",")
    }
}
