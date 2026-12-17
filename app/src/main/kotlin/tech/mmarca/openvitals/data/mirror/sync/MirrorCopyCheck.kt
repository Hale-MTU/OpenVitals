package tech.mmarca.openvitals.data.mirror.sync

import android.util.Log
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.time.TimeRangeFilter
import kotlinx.coroutines.CancellationException
import tech.mmarca.openvitals.data.mirror.codec.MirrorRecordType
import tech.mmarca.openvitals.data.mirror.db.MirrorMetaEntity
import tech.mmarca.openvitals.data.mirror.db.MirrorStateDao
import tech.mmarca.openvitals.healthconnect.HealthConnectRateLimitBackoff
import java.time.Instant

/** What one pull's share of the check did. [goesOn]: records were missing, and there is more to look through now. */
internal data class MirrorCheckResult(val found: Int = 0, val goesOn: Boolean = false)

/**
 * Looks in Health Connect for records the change log never named, once the copy is whole.
 *
 * Health Connect's own "Import data" and the restore on a new phone can write records without
 * logging a change, and tell no app. A copy that only follows the log would never hold them.
 *
 * So the history is read again behind the copy, newest first, and what the copy lacks is stored.
 * It only adds: a record the copy holds is the change log's to change or remove, and a read that
 * sees less (no history grant, a route held back) costs the copy nothing.
 *
 * A round starts daily with the newest window of every type. Once a month it goes on through the
 * whole history (a copy made whole counts as one, so a phone that already had the app starts
 * with one), [QuietBudget] windows a pull. One that finds a record missing goes on too, and at
 * the pace of the first copy, since an import brings many. An import usually holds recent days,
 * which the daily round sees; the monthly one is for one that does not, and costs as much as the
 * first copy, spread over many pulls.
 */
internal class MirrorCopyCheck(
    private val state: MirrorStateDao,
    private val source: MirrorSourceReader,
    private val nowMillis: () -> Long,
    private val fullBudget: Int,
) {
    /**
     * Takes this pull's share. A refusal ends it and leaves the place it had reached. [storeMissing]
     * stores those of the records read that the copy lacks, and says how many there were.
     */
    suspend fun run(
        readable: Set<MirrorRecordType>,
        storeMissing: suspend (MirrorRecordType, List<Record>) -> Int,
    ): MirrorCheckResult {
        var round = currentRound(readable)
        var found = 0
        var windows = 0
        while (windows < round.budget()) {
            val type = round.next(readable) ?: break
            if (HealthConnectRateLimitBackoff.remainingMillis(nowMillis()) > 0L) return MirrorCheckResult(found)
            val step = try {
                step(type, round.reach[type.code], storeMissing)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                if (HealthConnectRateLimitBackoff.isRateLimitFailure(failure)) return MirrorCheckResult(found)
                Log.w(TAG, "Check of ${type.name} left for the next round", failure)
                Step(missing = 0, reach = Done)
            }
            windows++
            found += step.missing
            // A round of the newest windows that finds something becomes a whole one.
            if (step.missing > 0 && round.mode == Mode.Newest) putMillis(MetaWholeStarted)
            round = Round(
                mode = if (step.missing > 0) Mode.Missing else round.mode,
                reach = round.reach + (type.code to step.reach),
            )
            save(round)
        }
        return MirrorCheckResult(found, goesOn = round.mode == Mode.Missing && round.next(readable) != null)
    }

    /**
     * The copy of [readable] was made whole just now: that is a whole round, today's included, and
     * the next one is a day off.
     */
    suspend fun copied(readable: Set<MirrorRecordType>) {
        putMillis(MetaStarted)
        putMillis(MetaWholeStarted)
        save(Round(Mode.Whole, readable.associate { it.code to Done }))
    }

    private fun Round.budget(): Int = if (mode == Mode.Missing) fullBudget else minOf(QuietBudget, fullBudget)

    /**
     * Reads one window of [type] back from [reach], the newest one when null. An empty window asks
     * for the newest record before it, so months with no records cost one call; none: all read.
     */
    private suspend fun step(
        type: MirrorRecordType,
        reach: Long?,
        storeMissing: suspend (MirrorRecordType, List<Record>) -> Int,
    ): Step {
        val from = (reach ?: nowMillis()) - type.backfillWindowDays * DayMillis
        val start = Instant.ofEpochMilli(from)
        // The newest window has no end: a plan can be in the future.
        val range = if (reach == null) {
            TimeRangeFilter.after(start)
        } else {
            TimeRangeFilter.between(start, Instant.ofEpochMilli(reach))
        }
        val read = source.read(type, range)
        if (read.isNotEmpty()) return Step(storeMissing(type, read), from)
        if (reach == null) return Step(missing = 0, reach = from)
        return Step(missing = 0, reach = source.newestBefore(type, from)?.plus(1) ?: Done)
    }

    /** The round under way, or a new one when its day has come. A round is finished first, however long it takes. */
    private suspend fun currentRound(readable: Set<MirrorRecordType>): Round {
        val held = state.meta(MetaRound)?.let(::decode)
        if (held != null && (held.next(readable) != null || !isDue(MetaStarted, DayMillis))) return held
        val whole = isDue(MetaWholeStarted, WholeEveryMillis)
        putMillis(MetaStarted)
        if (whole) putMillis(MetaWholeStarted)
        return Round(if (whole) Mode.Whole else Mode.Newest, reach = emptyMap()).also { save(it) }
    }

    /** True without a note under [key], or with one older than [everyMillis], or with one a clock set back left in the future. */
    private suspend fun isDue(key: String, everyMillis: Long): Boolean {
        val since = state.meta(key)?.toLongOrNull() ?: return true
        return nowMillis() - since !in 0 until everyMillis
    }

    private suspend fun putMillis(key: String) = state.putMeta(MirrorMetaEntity(key, nowMillis().toString()))

    private suspend fun save(round: Round) {
        val reach = round.reach.entries.joinToString(",") { "${it.key}:${it.value}" }
        state.putMeta(MirrorMetaEntity(MetaRound, "${round.mode.stored}|$reach"))
    }

    /** The round [save] wrote, or null when it cannot be read: a new one begins. */
    private fun decode(text: String): Round? {
        val mode = Mode.entries.firstOrNull { it.stored == text.substringBefore('|') } ?: return null
        val reach = text.substringAfter('|').split(',').mapNotNull { entry ->
            val code = entry.substringBefore(':').toIntOrNull() ?: return@mapNotNull null
            entry.substringAfter(':').toLongOrNull()?.let { code to it }
        }
        return Round(mode, reach.toMap())
    }

    /** [stored] is written to the database: a release build may rename the class. */
    private enum class Mode(val stored: String) {
        /** The newest window of every type. */
        Newest("newest"),

        /** The whole history, a little a pull. */
        Whole("whole"),

        /** The whole history at full pace: the copy was found to lack records. */
        Missing("missing"),
    }

    /** How far back each type was read, by its code: a moment, or [Done]. */
    private class Round(val mode: Mode, val reach: Map<Int, Long>) {
        /** The type with the most recent days still unread, or null when the round is over. */
        fun next(readable: Set<MirrorRecordType>): MirrorRecordType? {
            val sorted = readable.sortedBy { it.code }
            sorted.firstOrNull { it.code !in reach }?.let { return it }
            if (mode == Mode.Newest) return null
            return sorted.filter { reach[it.code] != Done }.maxByOrNull { reach.getValue(it.code) }
        }
    }

    private class Step(val missing: Int, val reach: Long)

    private companion object {
        const val TAG = "MirrorCopyCheck"

        /** Windows a pull reads while nothing is missing. */
        const val QuietBudget = 20
        const val Done = Long.MIN_VALUE
        const val DayMillis = 24L * 60 * 60 * 1000
        const val WholeEveryMillis = 30 * DayMillis

        const val MetaRound = "check_round"
        const val MetaStarted = "check_started_millis"
        const val MetaWholeStarted = "check_whole_started_millis"
    }
}
