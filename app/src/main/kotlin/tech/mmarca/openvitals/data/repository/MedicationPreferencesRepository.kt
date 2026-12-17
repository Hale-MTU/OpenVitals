package tech.mmarca.openvitals.data.repository

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openvitals.data.repository.contract.MedicationPreferences

/** In a preference file of its own: [PreferencesRepository] is at its size ceiling. */
@Singleton
class MedicationPreferencesRepository @Inject constructor(
    @ApplicationContext context: Context,
) : MedicationPreferences {
    private val prefs = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    override var betaNoticeSeen: Boolean
        get() = prefs.getBoolean(KEY_BETA_NOTICE_SEEN, false)
        set(value) = prefs.edit { putBoolean(KEY_BETA_NOTICE_SEEN, value) }

    override var remindersEnabled: Boolean
        get() = prefs.getBoolean(KEY_REMINDERS_ENABLED, false)
        set(value) = prefs.edit { putBoolean(KEY_REMINDERS_ENABLED, value) }

    override var remindersSince: Instant?
        get() = prefs.getLong(KEY_REMINDERS_SINCE, NOT_SET).takeIf { it != NOT_SET }?.let(Instant::ofEpochMilli)
        set(value) = prefs.edit { if (value == null) remove(KEY_REMINDERS_SINCE) else putLong(KEY_REMINDERS_SINCE, value.toEpochMilli()) }

    override var followUpEnabled: Boolean
        get() = prefs.getBoolean(KEY_FOLLOW_UP_ENABLED, true)
        set(value) = prefs.edit { putBoolean(KEY_FOLLOW_UP_ENABLED, value) }

    override var remindersOff: Set<String>
        get() = prefs.getStringSet(KEY_REMINDERS_OFF, null).orEmpty().toSet()
        set(value) = prefs.edit { putStringSet(KEY_REMINDERS_OFF, value) }

    /** Stored as `id@millis`: a medication's id is a UUID and never holds an @. */
    override var remindersBackOn: Map<String, Instant>
        get() = prefs.getStringSet(KEY_REMINDERS_BACK_ON, null).orEmpty().mapNotNull { entry ->
            val at = entry.lastIndexOf('@')
            entry.substring(at + 1).toLongOrNull()?.takeIf { at > 0 }?.let { entry.substring(0, at) to Instant.ofEpochMilli(it) }
        }.toMap()
        set(value) = prefs.edit { putStringSet(KEY_REMINDERS_BACK_ON, value.map { (id, at) -> "$id@${at.toEpochMilli()}" }.toSet()) }

    companion object {
        const val PREFS_FILE = "openvitals_medication_preferences"
        private const val KEY_BETA_NOTICE_SEEN = "beta_notice_seen"
        private const val KEY_REMINDERS_ENABLED = "reminders_enabled"
        private const val KEY_REMINDERS_SINCE = "reminders_since_millis"
        private const val KEY_FOLLOW_UP_ENABLED = "follow_up_enabled"
        private const val KEY_REMINDERS_OFF = "reminders_off_ids"
        private const val KEY_REMINDERS_BACK_ON = "reminders_back_on"
        private const val NOT_SET = Long.MIN_VALUE
    }
}
