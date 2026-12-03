package tech.mmarca.openvitals.data.repository

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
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

    private companion object {
        const val PREFS_FILE = "openvitals_medication_preferences"
        const val KEY_BETA_NOTICE_SEEN = "beta_notice_seen"
    }
}
