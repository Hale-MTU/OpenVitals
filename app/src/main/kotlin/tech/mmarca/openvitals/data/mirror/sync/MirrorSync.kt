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

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var running: Job? = null
    private val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Emits after a pull that brought records, totals or medical records the copy did not have. */
    val dataChanged: SharedFlow<Unit> = changes

    /** Starts pulling unless a run is already going. Returns at once. */
    @Synchronized
    fun pullSoon() {
        if (running?.isActive == true) return
        running = scope.launch {
            repeat(MaxPassesPerRun) {
                val result = pull()
                val more = result is MirrorPullResult.Pulled && !result.backfillComplete
                if (!more || !foregroundGate.isForeground) return@launch
            }
        }
    }

    /** One pull, waited for. The background worker's. */
    internal suspend fun pull(): MirrorPullResult {
        val result = engine.pull()
        when (result) {
            is MirrorPullResult.Pulled -> {
                // Counts only: what changed is the user's.
                Log.d(TAG, "Pulled: ${result.changesApplied} changes, ${result.windowsRead} history steps")
                if (result.changesApplied > 0 || result.windowsRead > 0) changes.tryEmit(Unit)
            }
            is MirrorPullResult.Skipped -> Log.d(TAG, "Pull skipped: ${result.reason}")
            is MirrorPullResult.Stopped -> Log.w(TAG, "Pull stopped, rate limited=${result.rateLimited}", result.cause)
        }
        return result
    }

    /** What the copy holds, for Settings. Counts only. */
    suspend fun status(): MirrorStatus = MirrorStatus(
        lastPullMillis = engine.lastPullMillis(),
        historyComplete = engine.historyComplete(),
        records = recordDao.count(),
        bytes = DatabaseFileSuffixes.sumOf { suffix ->
            context.getDatabasePath(HealthMirrorDatabase.FILE_NAME + suffix).takeIf { it.exists() }?.length() ?: 0L
        },
    )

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
)
