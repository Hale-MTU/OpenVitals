package tech.mmarca.openvitals.data.mirror.sync

import android.content.Context
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps the copy level while the app is not open: a plain periodic `CoroutineWorker`, never
 * expedited or foreground, posting nothing. The pull itself reads nothing without the
 * background-read grant, since Health Connect would then show it this app's records only.
 * Always succeeds: a refused pull keeps what it saved, and the next run goes on.
 */
class MirrorSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        EntryPointAccessors.fromApplication(applicationContext, MirrorSyncEntryPoint::class.java)
            .mirrorSync()
            .pull()
        return Result.success()
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface MirrorSyncEntryPoint {
    fun mirrorSync(): MirrorSync
}

/**
 * When the copy is pulled: each time the app comes to the foreground, and hourly by
 * [MirrorSyncWorker] while the battery is not low.
 */
@Singleton
class MirrorSyncTriggers @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val mirrorSync: MirrorSync,
) : DefaultLifecycleObserver {

    override fun onStart(owner: LifecycleOwner) {
        mirrorSync.pullSoon()
    }

    /** Keeps one periodic pull scheduled; an existing one is left as it is. */
    fun schedule() {
        runCatching {
            val request = PeriodicWorkRequestBuilder<MirrorSyncWorker>(IntervalMinutes, TimeUnit.MINUTES)
                // Battery only: Health Connect is local, and the app has no internet permission.
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(WorkName, ExistingPeriodicWorkPolicy.KEEP, request)
        }.onFailure { Log.w("MirrorSync", "Could not schedule the periodic pull", it) }
    }

    companion object {
        const val WorkName = "health-mirror-sync"
        private const val IntervalMinutes = 60L
    }
}
