package tech.mmarca.openvitals.data.mirror.aggregate

import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tech.mmarca.openvitals.data.mirror.codec.MirrorRecordType
import tech.mmarca.openvitals.data.mirror.db.HealthMirrorDatabase
import tech.mmarca.openvitals.data.mirror.db.MirrorHeartRateDirtyEntity
import tech.mmarca.openvitals.data.mirror.db.MirrorHeartRateMinuteEntity
import tech.mmarca.openvitals.data.mirror.db.inTransaction
import tech.mmarca.openvitals.data.mirror.db.toRecord
import tech.mmarca.openvitals.healthconnect.AggregateValues
import tech.mmarca.openvitals.healthconnect.HealthRecordInternals

/**
 * Heart rate by the minute ([MirrorHeartRateMinuteEntity]), kept level with the heart rate records
 * of the copy, and the statistics Health Connect gives for heart rate, answered from it: the
 * average, lowest, highest and number of samples of a span or of buckets. Heart rate has no app
 * priority in Health Connect's aggregates (the samples of every app count), so these are its
 * numbers; the average is the samples' mean, cut to a whole bpm as Health Connect returns it.
 *
 * A change to the records marks its minutes ([changed], in the change's transaction); they are
 * built again from the records in steps of a day, newest first ([build]), or before a read that
 * needs a few of them ([ready]). A span still waiting, or not copied yet, is not answered here.
 *
 * Each UTC day's minutes are also kept added up ([MirrorHeartRateDayEntity]), rebuilt in the
 * transaction that rewrites any of its minutes, so [span] reads a long span's whole days from a
 * row each and only its edges from minutes: a year's highest is ~365 rows, not ~500,000.
 */
internal class MirrorHeartRateMinutes(
    private val database: HealthMirrorDatabase,
    /** True when every heart rate record starting at or after the moment is in the copy. */
    private val coveredFrom: suspend (Long) -> Boolean,
    private val stepMillis: Long = DayMillis,
) {
    private val dao = database.heartRateDao()
    private val records = database.recordDao()
    private val building = Mutex()

    /** Heart rate records in `[fromMillis, toMillis)` were written, changed or deleted. */
    suspend fun changed(fromMillis: Long, toMillis: Long) {
        dao.markDirty(MirrorHeartRateDirtyEntity(fromMillis = floorMinute(fromMillis), toMillis = ceilMinute(maxOf(toMillis, fromMillis + 1))))
    }

    /** Every minute is to be built again: the copy was reset, or other apps' records left it. */
    suspend fun forgetAll() {
        database.inTransaction {
            dao.clearMinutes()
            dao.clearDays()
            dao.clearDirty()
            dao.markDirty(MirrorHeartRateDirtyEntity(fromMillis = Long.MIN_VALUE, toMillis = Long.MAX_VALUE))
        }
    }

    /** Builds up to [maxSteps] steps of what waits, newest first. True when nothing waits. */
    suspend fun build(maxSteps: Int): Boolean {
        repeat(maxSteps) {
            val more = building.withLock {
                val span = dao.latestDirty() ?: return@withLock false
                step(span)
                true
            }
            if (!more) return true
        }
        return dao.dirtyCount() == 0L
    }

    /**
     * True when the minutes of `[fromMillis, toMillis)` can be trusted: the records are copied that
     * far back, and nothing waits there, once what waits is built if it is a few days at most.
     */
    suspend fun ready(fromMillis: Long, toMillis: Long): Boolean {
        if (!coveredFrom(fromMillis - MaxRecordMillis)) return false
        val lo = floorMinute(fromMillis)
        val hi = ceilMinute(toMillis)
        if (dao.dirtyOverlapping(lo, hi).isEmpty()) return true
        building.withLock {
            val waiting = dao.dirtyOverlapping(lo, hi)
            val reach = reach()
            if (waiting.any { span -> reach != null && span.clamped(reach).let { it.last - it.first > InlineMaxMillis } }) {
                return false
            }
            for (span in waiting) {
                var current: MirrorHeartRateDirtyEntity? = span
                while (current != null) current = step(current)
            }
        }
        return dao.dirtyOverlapping(lo, hi).isEmpty()
    }

    /** The samples of `[fromMillis, toMillis)`, whatever its edges: whole minutes from SQL, the rest from records. */
    suspend fun span(fromMillis: Long, toMillis: Long): Tally {
        val wholeFrom = ceilMinute(fromMillis)
        val wholeTo = floorMinute(toMillis)
        if (wholeFrom >= wholeTo) return samples(fromMillis, toMillis)
        val tally = Tally()
        val dayFrom = ceilDay(wholeFrom)
        val dayTo = floorDay(wholeTo)
        if (dayFrom < dayTo) {
            dao.daySpan(dayFrom, dayTo).forEach { tally.add(it.count, it.sum, it.min, it.max, it.origins) }
            minuteSpan(wholeFrom, dayFrom, tally)
            minuteSpan(dayTo, wholeTo, tally)
        } else {
            minuteSpan(wholeFrom, wholeTo, tally)
        }
        if (fromMillis < wholeFrom) tally.add(samples(fromMillis, wholeFrom))
        if (wholeTo < toMillis) tally.add(samples(wholeTo, toMillis))
        return tally
    }

    /** The minutes of `[fromMillis, toMillis)`, whole minutes, added to [tally]. */
    private suspend fun minuteSpan(fromMillis: Long, toMillis: Long, tally: Tally) {
        if (fromMillis >= toMillis) return
        dao.buckets(fromMillis, toMillis, toMillis - fromMillis).forEach { tally.add(it.count, it.sum, it.min, it.max, it.origins) }
    }

    /** The days touching `[fromMillis, toMillis)` added up again from their minutes. Run in the minutes' transaction. */
    private suspend fun refreshDays(fromMillis: Long, toMillis: Long) {
        val from = floorDay(fromMillis)
        val to = ceilDay(toMillis)
        dao.deleteDays(from, to)
        dao.insertDaysFromMinutes(from, to)
    }

    /**
     * `[fromMillis, toMillis)` in buckets of [stepMillis] from [fromMillis], which must both be whole
     * minutes; a last minute cut short by [toMillis] is read from records. A bucket without samples
     * is absent.
     */
    suspend fun buckets(fromMillis: Long, toMillis: Long, stepMillis: Long): Map<Long, Tally> {
        require(fromMillis % MinuteMillis == 0L && stepMillis % MinuteMillis == 0L) { "not whole minutes" }
        val wholeTo = floorMinute(toMillis)
        val out = LinkedHashMap<Long, Tally>()
        if (wholeTo > fromMillis) {
            for (bucket in dao.buckets(fromMillis, wholeTo, stepMillis)) {
                out.getOrPut(fromMillis + bucket.bucket * stepMillis) { Tally() }
                    .add(bucket.count, bucket.sum, bucket.min, bucket.max, bucket.origins)
            }
        }
        if (wholeTo < toMillis && wholeTo >= fromMillis) {
            val tail = samples(wholeTo, toMillis)
            if (tail.count > 0) {
                val bucketStart = fromMillis + (wholeTo - fromMillis) / stepMillis * stepMillis
                out.getOrPut(bucketStart) { Tally() }.add(tail)
            }
        }
        return out.toSortedMap()
    }

    /**
     * Each local day's mean of its minutes' means (all apps' samples of a minute together) in
     * `[fromMillis, toMillis)`, a day being [dateOf] a quarter hour's start: every zone's offset is
     * a whole number of quarter hours. Null when the minutes there cannot be trusted yet.
     */
    suspend fun dayMeans(fromMillis: Long, toMillis: Long, dateOf: (Long) -> java.time.LocalDate): Map<java.time.LocalDate, Double>? {
        if (!ready(fromMillis, toMillis)) return null
        val days = HashMap<java.time.LocalDate, DoubleArray>()
        for (quarter in dao.quarterMeans(fromMillis, toMillis)) {
            val day = days.getOrPut(dateOf(quarter.quarter * QuarterMillis)) { DoubleArray(2) }
            day[0] += quarter.sumOfMeans
            day[1] += quarter.minutes.toDouble()
        }
        return days.mapValues { (_, day) -> day[0] / day[1] }
    }

    /**
     * One step of [span]: the newest day of it built from the records. Returns what is left of the
     * span, or null when it is done. Run under [building].
     */
    private suspend fun step(span: MirrorHeartRateDirtyEntity): MirrorHeartRateDirtyEntity? {
        // Outside the records' reach a minute has no samples: it only needs emptying.
        val clamped = reach()?.let { span.clamped(it) }
        val lo = clamped?.first ?: span.toMillis
        val hi = clamped?.last ?: span.fromMillis
        if (hi <= lo) {
            database.inTransaction {
                dao.deleteMinutes(span.fromMillis, span.toMillis)
                refreshDays(span.fromMillis, span.toMillis)
                dao.deleteDirty(span.id)
            }
            return null
        }
        val from = maxOf(lo, floorMinute(hi - stepMillis))
        val built = minutes(from, hi)
        database.inTransaction {
            // A change made while this read the records left a span of its own: it is built again.
            dao.deleteMinutes(from, span.toMillis)
            if (built.isNotEmpty()) dao.putMinutes(built)
            refreshDays(from, span.toMillis)
            if (from <= lo) {
                dao.deleteMinutes(span.fromMillis, lo)
                refreshDays(span.fromMillis, lo)
                dao.deleteDirty(span.id)
            } else {
                dao.shortenDirty(span.id, from)
            }
        }
        return if (from <= lo) null else MirrorHeartRateDirtyEntity(span.id, span.fromMillis, from)
    }

    /** The minutes any heart rate sample can fall in: from the first record's start to the last one's end. */
    private suspend fun reach(): LongRange? {
        val earliest = records.earliestStart(HeartRateCode) ?: return null
        val latest = records.latestStart(HeartRateCode) ?: return null
        val end = records.latestEndSince(HeartRateCode, latest - MaxRecordMillis) ?: latest
        // A sample may sit on its record's end: the minute holding that instant is in reach.
        return floorMinute(earliest)..ceilMinute(maxOf(end, latest) + 1)
    }

    /** The part of this span inside [reach], as `first..last` bounds; empty when `last <= first`. */
    private fun MirrorHeartRateDirtyEntity.clamped(reach: LongRange): LongRange =
        maxOf(fromMillis, reach.first)..minOf(toMillis, reach.last)

    /** The minutes of `[fromMillis, toMillis)` as the records give them. */
    private suspend fun minutes(fromMillis: Long, toMillis: Long): List<MirrorHeartRateMinuteEntity> {
        val byMinute = HashMap<Pair<Long, String>, LongArray>()
        forEachSample(fromMillis, toMillis) { time, bpm, origin ->
            val acc = byMinute.getOrPut(floorMinute(time) to origin) { longArrayOf(0, 0, Long.MAX_VALUE, Long.MIN_VALUE) }
            acc[0] += 1
            acc[1] += bpm
            if (bpm < acc[2]) acc[2] = bpm
            if (bpm > acc[3]) acc[3] = bpm
        }
        return byMinute.map { (key, acc) ->
            MirrorHeartRateMinuteEntity(key.first, key.second, acc[0], acc[1], acc[2], acc[3])
        }
    }

    /** The samples of `[fromMillis, toMillis)` added up, read from the records. */
    private suspend fun samples(fromMillis: Long, toMillis: Long): Tally {
        val tally = Tally()
        forEachSample(fromMillis, toMillis) { _, bpm, origin -> tally.add(1, bpm, bpm, bpm, origin) }
        return tally
    }

    private suspend fun forEachSample(fromMillis: Long, toMillis: Long, sample: (Long, Long, String) -> Unit) {
        var afterMillis = Long.MIN_VALUE
        var afterRowId = 0L
        while (true) {
            val rows = records.overlappingAscending(
                HeartRateCode, fromMillis - MaxRecordMillis, fromMillis, toMillis, afterMillis, afterRowId, PageSize,
            )
            for (row in rows) {
                val record = row.toRecord() as HeartRateRecord
                for (each in record.samples) {
                    val time = each.time.toEpochMilli()
                    if (time in fromMillis until toMillis) sample(time, each.beatsPerMinute, row.originPackage)
                }
            }
            if (rows.size < PageSize) return
            afterMillis = rows.last().startMillis
            afterRowId = rows.last().rowId
        }
    }

    /** Samples added up: their count, sum, lowest, highest and the apps that wrote them. */
    class Tally {
        var count = 0L
            private set
        var sum = 0L
            private set
        var min = Long.MAX_VALUE
            private set
        var max = Long.MIN_VALUE
            private set
        val origins = sortedSetOf<String>()

        fun add(count: Long, sum: Long, min: Long, max: Long, origins: String) {
            if (count == 0L) return
            this.count += count
            this.sum += sum
            if (min < this.min) this.min = min
            if (max > this.max) this.max = max
            origins.split(',').filterTo(this.origins) { it.isNotEmpty() }
        }

        fun add(other: Tally) {
            if (other.count == 0L) return
            add(other.count, other.sum, other.min, other.max, "")
            origins += other.origins
        }

        /** Health Connect's heart rate metrics, as far as [metrics] asks for them; empty with no samples. */
        fun values(metrics: Set<AggregateMetric<*>>): AggregateValues {
            if (count == 0L) return StoredAggregateValues.empty()
            val values = HashMap<String, Any>()
            for (metric in metrics) {
                val value: Long = when (metric) {
                    HeartRateRecord.BPM_AVG -> sum / count
                    HeartRateRecord.BPM_MIN -> min
                    HeartRateRecord.BPM_MAX -> max
                    HeartRateRecord.MEASUREMENTS_COUNT -> count
                    else -> continue
                }
                values[HealthRecordInternals.metricKey(metric)] = value
            }
            return StoredAggregateValues(values, origins.map(::DataOrigin).toSet())
        }
    }

    companion object {
        /** The metrics answered here. */
        val Metrics: Set<AggregateMetric<*>> = setOf(
            HeartRateRecord.BPM_AVG,
            HeartRateRecord.BPM_MIN,
            HeartRateRecord.BPM_MAX,
            HeartRateRecord.MEASUREMENTS_COUNT,
        )

        /** The longest heart rate record looked for, as the series readers assume (one of 17.5 hours was seen). */
        const val MaxRecordMillis = 30L * 60 * 60 * 1000

        const val MinuteMillis = 60_000L
        private const val QuarterMillis = 15 * MinuteMillis
        private const val DayMillis = 24L * 60 * 60 * 1000

        /** Waiting minutes a read builds itself first; more is left to [build] and asked as before. */
        private const val InlineMaxMillis = 2 * DayMillis

        private const val PageSize = 500
        private val HeartRateCode = MirrorRecordType.HeartRate.code

        fun floorMinute(millis: Long): Long = Math.floorDiv(millis, MinuteMillis) * MinuteMillis

        fun ceilMinute(millis: Long): Long = -Math.floorDiv(-millis, MinuteMillis) * MinuteMillis

        /** The UTC day holding [millis]; the day rows' key. [Long.MIN_VALUE] where that overflows. */
        private fun floorDay(millis: Long): Long =
            if (millis < Long.MIN_VALUE + DayMillis) Long.MIN_VALUE else Math.floorDiv(millis, DayMillis) * DayMillis

        /** The first UTC day starting at or after [millis]; [Long.MAX_VALUE] where that overflows. */
        private fun ceilDay(millis: Long): Long =
            if (millis > Long.MAX_VALUE - DayMillis) Long.MAX_VALUE else -Math.floorDiv(-millis, DayMillis) * DayMillis
    }
}
