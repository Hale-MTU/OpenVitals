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
import kotlinx.coroutines.withContext
import tech.mmarca.openvitals.data.repository.preserveWorkoutExtras
import androidx.health.connect.client.records.Record
import tech.mmarca.openvitals.data.mirror.codec.MirrorRecordType
import kotlin.reflect.KClass
import tech.mmarca.openvitals.core.performance.AppForegroundGate
import tech.mmarca.openvitals.core.performance.HealthDataChangeTime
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
    private val changeTime: HealthDataChangeTime,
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

    /** Emits after a pull that brought records, totals or medical records the copy did not have. */
    val dataChanged: SharedFlow<Unit> = changes

    /** The copy changed: what was computed from it before is out of date, and a screen on display reads again. */
    private fun changed() {
        changeTime.mark()
        changes.tryEmit(Unit)
    }

    /** Starts pulling unless a run is already going. Returns at once. */
    @Synchronized
    fun pullSoon() {
        if (running?.isActive == true) return
        running = scope.launch {
            // What waited for a grant or was refused is offered again once per visit.
            push(retryErrors = true)
            for (pass in 0 until MaxPassesPerRun) {
                val result = pull()
                val more = result is MirrorPullResult.Pulled && (!result.backfillComplete || result.checkGoesOn)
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
        }
    }

    /**
     * Gives Health Connect what the app wrote and it has not taken, a push after a push until
     * nothing is left or Health Connect stops taking: an import can leave many thousands.
     */
    internal suspend fun push(retryErrors: Boolean = false) {
        var written = 0
        var deleted = 0
        for (round in 0 until MaxPushRounds) {
            val result = outbox.push(retryErrors = retryErrors && round == 0)
            written += result.pushed
            deleted += result.deleted
            if (result.stopped || result.pushed + result.deleted == 0) break
        }
        if (written > 0 || deleted > 0) {
            Log.d(TAG, "Pushed: $written written, $deleted deleted")
            changed()
        }
    }

    /**
     * Gives Health Connect what waits. False when some of workout [id] waits even then: the totals
     * are asked of Health Connect, which would leave that part out.
     */
    internal suspend fun pushWorkout(id: String): Boolean {
        push()
        return !outboxDao.isWaiting(id, WorkoutTypes.map { it.code })
    }

    /**
     * The totals over workout [id] were asked in the background, where Health Connect leaves other
     * apps' data out: the next read asks again. Kept, the workout's own screen showed them for days.
     */
    internal suspend fun forgetWorkoutTotals(id: String) {
        val workout = recordDao.keyByAnyId(id) ?: return
        WorkoutTypes.forEach { aggregates.recordsChanged(it, workout.startMillis, workout.endMillis) }
    }

    /** One push and one pull, waited for. The background worker's. */
    internal suspend fun pull(): MirrorPullResult {
        push()
        val result = engine.pull()
        if (result is MirrorPullResult.Pulled) aggregates.buildHeartRate(HeartRateStepsPerRound)
        when (result) {
            is MirrorPullResult.Pulled -> {
                // Counts only: what changed is the user's.
                Log.d(
                    TAG,
                    "Pulled: ${result.changesApplied} changes, ${result.windowsRead} history steps, " +
                        "${result.routesRead} routes, ${result.recordsFound} records the log never named",
                )
                result.medicalFailure?.let { Log.w(TAG, "Medical records not brought level", it) }
                val brought = result.changesApplied + result.windowsRead + result.routesRead + result.recordsFound
                if (brought > 0) changed()
            }
            is MirrorPullResult.Skipped -> Log.d(TAG, "Pull skipped: ${result.reason}")
            is MirrorPullResult.Stopped -> Log.w(TAG, "Pull stopped, rate limited=${result.rateLimited}", result.cause)
        }
        return result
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
        changed()
    }

    /** Forgets the copy and fills it again from Health Connect. */
    suspend fun rebuild() {
        withContext(Dispatchers.IO) {
            engine.reset { context.preserveWorkoutExtras(recordDao) }
        }
        changed()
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

        /** What a workout is saved as. */
        val WorkoutTypes = listOf(
            MirrorRecordType.ExerciseSession, MirrorRecordType.Steps, MirrorRecordType.Distance,
            MirrorRecordType.ActiveCaloriesBurned, MirrorRecordType.TotalCaloriesBurned, MirrorRecordType.FloorsClimbed,
            MirrorRecordType.ElevationGained, MirrorRecordType.WheelchairPushes, MirrorRecordType.Speed,
            MirrorRecordType.StepsCadence, MirrorRecordType.CyclingPedalingCadence, MirrorRecordType.Power,
            MirrorRecordType.HeartRate,
        )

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
