package tech.mmarca.openvitals.data.mirror.sync

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import androidx.health.connect.client.records.Record
import tech.mmarca.openvitals.data.mirror.codec.MirrorRecordType
import kotlin.reflect.KClass
import tech.mmarca.openvitals.core.performance.AppForegroundGate
import tech.mmarca.openvitals.data.mirror.db.HealthMirrorDatabase
import tech.mmarca.openvitals.healthconnect.HealthConnectAccess
import tech.mmarca.openvitals.healthconnect.HealthConnectMedicalRecordsClient
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The one pull engine of the process, and when it runs.
 *
 * [pullSoon] is what the app asks for when it comes to the foreground: it returns at once, and
 * pulls in the background until the copy is level, a pass after a pass while the history is
 * still being copied and the app is in front. Two asks at once share one run. [dataChanged] says
 * when a pull brought something new, so a screen on display can read again.
 */
@Singleton
class MirrorSync @Inject internal constructor(
    database: HealthMirrorDatabase,
    access: HealthConnectAccess,
    mirrorAccess: HealthConnectMirrorAccess,
    private val foregroundGate: AppForegroundGate,
    @param:ApplicationContext private val context: Context,
) {
    private val recordDao = database.recordDao()

    private val engine = MirrorPullEngine(
        database = database,
        support = access.readerSupport,
        access = mirrorAccess,
        aggregates = access.mirrorAggregates,
        medical = MirrorMedicalPull(
            database = database,
            support = access.readerSupport,
            source = HealthConnectMedicalRecordsClient(access::source),
            access = mirrorAccess,
        ),
    )

    private val aggregates = access.mirrorAggregates
    private val outbox = access.outbox
    private val outboxDao = database.outboxDao()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var running: Job? = null
    private val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /**
     * Emits after a pull that brought records, totals or medical records the copy did not have, or
     * a push Health Connect took. A [pullSoon] run emits once, at its end, after the heart rate
     * minutes are built: each emit reloads whole screens, and a run is up to [MaxPassesPerRun] passes.
     */
    val dataChanged: SharedFlow<Unit> = changes

    /** Starts pulling unless a run is already going. Returns at once. */
    @Synchronized
    fun pullSoon() {
        if (running?.isActive == true) return
        running = scope.launch {
            // What waited for a grant or was refused is offered again once per visit.
            var changed = pushRounds(retryErrors = true)
            for (pass in 0 until MaxPassesPerRun) {
                val (result, passChanged) = pullOnce()
                changed = changed || passChanged
                val more = result is MirrorPullResult.Pulled && !result.backfillComplete
                if (!more || !foregroundGate.isForeground) break
            }
            // Heart rate by the minute, a step after a step while the app is in front.
            var rounds = 0
            var built = false
            while (!built && foregroundGate.isForeground) {
                built = aggregates.buildHeartRate(HeartRateStepsPerRound)
                rounds++
            }
            if (rounds > 1) Log.d(TAG, "Heart rate minutes: $rounds rounds, all built=$built")
            if (changed) changes.tryEmit(Unit)
        }
    }

    /**
     * Gives Health Connect what the app wrote and it has not taken, a push after a push until
     * nothing is left or Health Connect stops taking: an import can leave many thousands.
     */
    internal suspend fun push(retryErrors: Boolean = false) {
        if (pushRounds(retryErrors)) changes.tryEmit(Unit)
    }

    /** [push] without the emit. True when Health Connect took or deleted anything. */
    private suspend fun pushRounds(retryErrors: Boolean): Boolean {
        var written = 0
        var deleted = 0
        for (round in 0 until MaxPushRounds) {
            val result = outbox.push(retryErrors = retryErrors && round == 0)
            written += result.pushed
            deleted += result.deleted
            if (result.stopped || result.pushed + result.deleted == 0) break
        }
        if (written > 0 || deleted > 0) Log.d(TAG, "Pushed: $written written, $deleted deleted")
        return written > 0 || deleted > 0
    }

    /** One push and one pull, waited for. The background worker's. */
    internal suspend fun pull(): MirrorPullResult {
        val (result, changed) = pullOnce()
        if (changed) changes.tryEmit(Unit)
        return result
    }

    /** [pull] without the emit. The flag is true when the push or the pull changed anything. */
    private suspend fun pullOnce(): Pair<MirrorPullResult, Boolean> {
        val pushed = pushRounds(retryErrors = false)
        val result = engine.pull()
        if (result is MirrorPullResult.Pulled) aggregates.buildHeartRate(HeartRateStepsPerRound)
        when (result) {
            is MirrorPullResult.Pulled -> {
                // Counts only: what changed is the user's.
                Log.d(TAG, "Pulled: ${result.changesApplied} changes, ${result.windowsRead} history steps")
                result.medicalFailure?.let { Log.w(TAG, "Medical records not brought level", it) }
            }
            is MirrorPullResult.Skipped -> Log.d(TAG, "Pull skipped: ${result.reason}")
            is MirrorPullResult.Stopped -> Log.w(TAG, "Pull stopped, rate limited=${result.rateLimited}", result.cause)
        }
        val pulled = result is MirrorPullResult.Pulled && (result.changesApplied > 0 || result.windowsRead > 0)
        return result to (pushed || pulled)
    }

    /** True when the copy holds every readable type's whole history: a read of it never asks Health Connect. */
    suspend fun historyComplete(): Boolean = engine.historyComplete()

    /** What the copy holds, for Settings. Counts only. */
    suspend fun status(): MirrorStatus = MirrorStatus(
        lastPullMillis = engine.lastPullMillis(),
        historyComplete = engine.historyComplete(),
        records = recordDao.count(),
        waiting = outboxDao.pendingCount() + outboxDao.tombstoneCount(),
        refused = outboxDao.refusedCount(),
        typesWaitingForPermission = outboxDao.typesWaitingForPermission()
            .mapNotNull { MirrorRecordType.ofCode(it)?.recordClass }
            .toSet(),
        bytes = DatabaseFileSuffixes.sumOf { suffix ->
            context.getDatabasePath(HealthMirrorDatabase.FILE_NAME + suffix).takeIf { it.exists() }?.length() ?: 0L
        },
    )

    /** Gives up on what Health Connect refused to take: it leaves the copy. */
    suspend fun discardRefused() {
        outboxDao.discardRefused()
        changes.tryEmit(Unit)
    }

    /** Forgets the copy and fills it again from Health Connect. */
    suspend fun rebuild() {
        engine.reset()
        changes.tryEmit(Unit)
        pullSoon()
    }

    private companion object {
        const val TAG = "MirrorSync"

        /** At most this many passes on one foreground visit: a long history goes on at the next. */
        const val MaxPassesPerRun = 20

        /** Days of heart rate minutes built after a pull, and per round while the app is in front. */
        const val HeartRateStepsPerRound = 30

        /** At most this many pushes in a row; what is left goes at the next run. */
        const val MaxPushRounds = 100

        /** SQLite keeps a database in its main file and up to two beside it. */
        val DatabaseFileSuffixes = listOf("", "-wal", "-shm")
    }
}

/** The copy at a glance. */
data class MirrorStatus(
    val lastPullMillis: Long?,
    val historyComplete: Boolean,
    val records: Long,
    val bytes: Long,
    /** Records written or deleted in the app that Health Connect has not taken yet. */
    val waiting: Int = 0,
    /** Of those, the ones Health Connect refused to take. */
    val refused: Int = 0,
    /** The record types of the ones waiting for a write grant. */
    val typesWaitingForPermission: Set<KClass<out Record>> = emptySet(),
)
