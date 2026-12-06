package tech.mmarca.openvitals.features.backup

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import tech.mmarca.openvitals.R

/**
 * Inert keep-alive foreground service while a backup is written, checked or restored. The work
 * runs in the ViewModel; this only keeps the process foregrounded, so switching to another app
 * does not let Android stop it half-way through a file. [start] is best-effort and never during
 * a recording; [stop] only stops this class.
 */
class BackupForegroundService : Service() {

    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.settings_backup_group_title),
            NotificationManager.IMPORTANCE_LOW,
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val task = intent?.getStringExtra(EXTRA_TASK)?.let { name -> BackupTask.entries.firstOrNull { it.name == name } }
        val started = runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(task), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        }
        if (started.isFailure) {
            Log.w(TAG, "startForeground failed: ${started.exceptionOrNull()?.javaClass?.simpleName}")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /** Android 15 gives a dataSync service six hours a day, then calls this. The work goes on without the slot. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    private fun buildNotification(task: BackupTask?): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_activity_recording)
            .setContentTitle(
                getString(
                    when (task) {
                        BackupTask.RESTORING -> R.string.backup_working_restore
                        BackupTask.CHECKING -> R.string.backup_working_check
                        else -> R.string.backup_working_export
                    },
                ),
            )
            .setContentText(getString(R.string.backup_keep_open))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

    companion object {
        private const val TAG = "Backup"
        private const val CHANNEL_ID = "openvitals_backup"
        private const val NOTIFICATION_ID = 2042
        private const val EXTRA_TASK = "task"

        /** Starts the service. False on any failure; the work then runs without it. */
        fun start(context: Context, task: BackupTask): Boolean = runCatching {
            context.startForegroundService(Intent(context, BackupForegroundService::class.java).putExtra(EXTRA_TASK, task.name))
            true
        }.getOrElse { error ->
            Log.w(TAG, "foreground service start failed: ${error.javaClass.simpleName}")
            false
        }

        /** Stops this service class only. Safe to call when it never started. */
        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, BackupForegroundService::class.java)) }
        }
    }
}
