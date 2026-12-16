package tech.mmarca.openvitals.features.medications.reminders

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.os.bundleOf
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Duration
import java.time.Instant
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openvitals.MainActivity
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.core.reminders.hasNotificationPermission
import tech.mmarca.openvitals.domain.medication.ReminderDose
import tech.mmarca.openvitals.domain.medication.ReminderPrompt
import tech.mmarca.openvitals.features.medications.doseCountText
import tech.mmarca.openvitals.features.medications.supplyWords
import tech.mmarca.openvitals.navigation.EXTRA_OPENVITALS_ROUTE
import tech.mmarca.openvitals.navigation.Screen

/**
 * Posts one notification per time of day that has doses due, tagged with that time's slot. Its
 * buttons name the slot and the medications shown, so a tap logs those doses for that day and
 * time whenever it comes, and never a medication added since. The lock screen shows that a
 * reminder is there and when it was for, and no medication's name.
 */
@Singleton
class MedicationReminderNotificationService @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    private val manager: NotificationManager
        get() = context.getSystemService(NotificationManager::class.java)

    init {
        createNotificationChannel()
    }

    /** With [alert] it makes itself heard; without, it replaces what is shown and stays quiet. */
    @SuppressLint("MissingPermission")
    fun show(prompt: ReminderPrompt, alert: Boolean, now: Instant) {
        if (!hasNotificationPermission(context)) return
        manager.notify(prompt.slot.key, NotificationId, build(prompt, alert, now))
    }

    /**
     * The slots whose notification is on screen now, each with the [ReminderPrompt.contentKey] it was
     * posted with. One the user swiped away is not among them.
     */
    fun shownSlots(): Map<String, Int> =
        manager.activeNotifications.filter { it.id == NotificationId && it.tag != null }
            .associate { it.tag to it.notification.extras.getInt(ExtraContentKey) }

    fun cancelAllExcept(keep: Set<String>) {
        (shownSlots().keys - keep).forEach { manager.cancel(it, NotificationId) }
    }

    private fun build(prompt: ReminderPrompt, alert: Boolean, now: Instant): Notification {
        val locale = Locale.getDefault()
        val time = DateTimeFormatterProvider().shortTime().format(prompt.slot.time)
        val scheduled = context.getString(R.string.medication_reminder_scheduled_for, time)
        val single = prompt.doses.size == 1
        val left = prompt.doses.map { dose -> dose.supply?.let { supplyWords(context.resources, it) } }
        // One medication has its line to itself, and what is left of it goes below; of several, each line says its own.
        val lines = prompt.doses.mapIndexed { index, dose ->
            listOfNotNull(dose.name, doseCountText(dose.quantity, locale), left[index].takeIf { !single }).joinToString(" · ")
        }
        val public = NotificationCompat.Builder(context, ChannelId)
            .setSmallIcon(R.drawable.ic_stat_medication_reminder)
            .setContentTitle(context.getString(R.string.medication_reminder_public_title))
            .setContentText(scheduled)
            .build()
        // A collapsed notification cuts a long line short, so when little is left that is said first.
        val text = when {
            !single -> lines.joinToString(", ")
            prompt.doses.single().supply?.isLow == true -> "${left.single()} · $scheduled"
            else -> listOfNotNull(scheduled, left.single()).joinToString(" · ")
        }
        val ids = prompt.doses.map(ReminderDose::medicationId)
        return NotificationCompat.Builder(context, ChannelId)
            .setSmallIcon(R.drawable.ic_stat_medication_reminder)
            .setContentTitle(if (single) lines.single() else context.getString(R.string.medication_reminder_title_many))
            .setContentText(text)
            .setSubText(scheduled.takeIf { !single })
            .setStyle(
                if (single) NotificationCompat.BigTextStyle().bigText(text) else NotificationCompat.InboxStyle().also { style -> lines.forEach(style::addLine) },
            )
            .setContentIntent(openMedicationsPendingIntent())
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setSilent(!alert)
            .addExtras(bundleOf(ExtraContentKey to prompt.contentKey))
            // A prompt nobody answered does not stay for ever: after this the dose shows in the app as not logged.
            .setTimeoutAfter(Duration.between(now, prompt.visibleUntil).toMillis().coerceAtLeast(MinimumTimeoutMillis))
            .setWhen(now.toEpochMilli())
            .addAction(0, context.getString(if (single) R.string.medications_taken else R.string.medication_reminder_all_taken), action(MedicationReminderReceiver.ActionTaken, RequestTaken, prompt.slot.key, ids))
            .addAction(0, context.getString(if (single) R.string.medications_skip else R.string.medication_reminder_skip_all), action(MedicationReminderReceiver.ActionSkipped, RequestSkipped, prompt.slot.key, ids))
            .addAction(0, context.getString(R.string.medication_reminder_snooze), action(MedicationReminderReceiver.ActionSnooze, RequestSnooze, prompt.slot.key, ids))
            .build()
    }

    /** The slot is in the data, so each slot's buttons are their own PendingIntent and one does not overwrite another's. */
    private fun action(action: String, request: Int, slot: String, medicationIds: List<String>): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            request,
            Intent(context, MedicationReminderReceiver::class.java)
                .setAction(action)
                .setData(Uri.parse("openvitals-medication://due/$slot"))
                .putExtra(MedicationReminderReceiver.ExtraSlot, slot)
                .putStringArrayListExtra(MedicationReminderReceiver.ExtraMedicationIds, ArrayList(medicationIds)),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun openMedicationsPendingIntent(): PendingIntent =
        PendingIntent.getActivity(
            context,
            RequestOpenApp,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_OPENVITALS_ROUTE, Screen.Medications.route)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            ChannelId,
            context.getString(R.string.medication_reminder_channel),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = context.getString(R.string.medication_reminder_channel_desc)
            enableVibration(true)
            setShowBadge(true)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        manager.createNotificationChannel(channel)
    }

    internal companion object {
        const val ChannelId = "medication_reminders"
        const val NotificationId = 4130
        const val RequestOpenApp = 4132
        const val RequestTaken = 4133
        const val RequestSkipped = 4134
        const val RequestSnooze = 4135
        const val ExtraContentKey = "tech.mmarca.openvitals.extra.MEDICATION_CONTENT_KEY"
        const val MinimumTimeoutMillis = 60_000L
    }
}
