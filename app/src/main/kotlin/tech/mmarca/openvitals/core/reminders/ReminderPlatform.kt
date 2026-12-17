package tech.mmarca.openvitals.core.reminders

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * The broadcasts after which every reminder plans its alarms again: a restart and an app update
 * drop them, and a change of zone or clock moves the moment a time on the clock comes.
 */
val RestorableScheduleActions: Set<String> = setOf(
    Intent.ACTION_BOOT_COMPLETED,
    Intent.ACTION_MY_PACKAGE_REPLACED,
    Intent.ACTION_TIMEZONE_CHANGED,
    Intent.ACTION_TIME_CHANGED,
)

/** Whether a notification can be posted. Before Android 13 there was no permission to refuse. */
fun hasNotificationPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

/** The kinds of reminder the app has, each a section of the Reminders settings screen. */
enum class ReminderKind { MEDICATIONS, HYDRATION, MINDFULNESS, CYCLE, VISITS }

/** The system's page for the app's notifications, where a refused permission can still be given. */
fun openAppNotificationSettings(context: Context) {
    startSettingsPage(context, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
}

/**
 * The system's page for one notification channel, where its sound is chosen and it may be let
 * through Do Not Disturb.
 */
fun openNotificationChannelSettings(context: Context, channelId: String) {
    startSettingsPage(
        context,
        Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .putExtra(Settings.EXTRA_CHANNEL_ID, channelId),
    )
}

/** A phone without the page does nothing. */
private fun startSettingsPage(context: Context, intent: Intent) {
    try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
    }
}
