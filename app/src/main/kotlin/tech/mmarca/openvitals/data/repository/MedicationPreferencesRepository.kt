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

    override var catalogCountry: String?
        get() = prefs.getString(KEY_CATALOG_COUNTRY, null)
        set(value) = prefs.edit { if (value == null) remove(KEY_CATALOG_COUNTRY) else putString(KEY_CATALOG_COUNTRY, value) }

    private companion object {
        const val PREFS_FILE = "openvitals_medication_preferences"
        const val KEY_CATALOG_COUNTRY = "catalog_country"
        const val KEY_BETA_NOTICE_SEEN = "beta_notice_seen"
        const val KEY_REMINDERS_ENABLED = "reminders_enabled"
        const val KEY_REMINDERS_SINCE = "reminders_since_millis"
        const val KEY_FOLLOW_UP_ENABLED = "follow_up_enabled"
        const val NOT_SET = Long.MIN_VALUE
    }
}
