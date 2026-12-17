package tech.mmarca.openvitals.features.backup

import android.content.Context
import android.content.Intent
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import tech.mmarca.openvitals.data.repository.CsvImportPreferencesRepository
import tech.mmarca.openvitals.data.repository.CyclePreferencesRepository
import tech.mmarca.openvitals.data.repository.DashboardWidgetSizePreferencesRepository
import tech.mmarca.openvitals.data.repository.MedicationPreferencesRepository
import tech.mmarca.openvitals.data.repository.PreferencesRepository
import tech.mmarca.openvitals.data.repository.SessionDistancePreferencesRepository
import tech.mmarca.openvitals.features.cycle.reminders.CycleReminderController
import tech.mmarca.openvitals.features.hydration.reminders.HydrationReminderController
import tech.mmarca.openvitals.features.medications.reminders.MedicationReminderController
import tech.mmarca.openvitals.features.mindfulness.reminders.MindfulnessReminderController

/**
 * Which settings a backup holds, and what a restore of them needs afterwards.
 *
 * A backup carries the user's choices: units, theme, goals, the dashboard's layout, reminders,
 * the profiles the estimates read. It leaves out what describes this phone and not the user:
 * the app lock, notices seen, permissions asked for, migrations run, paired watches and
 * sensors, placed home-screen widgets and what is shared with other apps.
 */
open class BackupSettings @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val hydrationReminders: HydrationReminderController,
    private val mindfulnessReminders: MindfulnessReminderController,
    private val cycleReminders: CycleReminderController,
    private val medicationReminders: MedicationReminderController,
) {
    open fun store(): SettingsBackupStore = SettingsBackupStore(
        listOf(
            file(PreferencesRepository.PREFS_FILE, ::carriesAppSetting),
            file(DashboardWidgetSizePreferencesRepository.PREFS_FILE),
            file(SessionDistancePreferencesRepository.PREFS_FILE),
            file(CsvImportPreferencesRepository.PREFS_FILE),
            file(MedicationPreferencesRepository.PREFS_FILE, ::carriesMedicationSetting),
            file(CyclePreferencesRepository.PREFS_FILE, ::carriesCycleSetting),
        ),
    )

    /** Settings were just restored: the reminders plan their alarms again from what is stored now. */
    open fun onRestored() {
        hydrationReminders.restoreSchedule()
        mindfulnessReminders.restoreSchedule()
        cycleReminders.restoreSchedule()
        medicationReminders.restoreSchedule()
    }

    /** Starts the app again, so every screen reads the restored settings. */
    open fun restartApp() {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)?.component ?: return
        context.startActivity(Intent.makeRestartActivityTask(launch))
        Runtime.getRuntime().exit(0)
    }

    private fun file(name: String, carries: (String) -> Boolean = { true }) =
        SettingsBackupFile(name, context.getSharedPreferences(name, Context.MODE_PRIVATE), carries)
}

private val appStateKeys = setOf(
    "onboarding_done",
    "openwatch_move_notice_seen",
    "last_prompted_permission_set_version",
    "health_connect_permission_cancel_count",
    "accepted_privacy_policy_version",
    "privacy_policy_accepted_at",
    // The lock belongs to the phone it was set on: restored, it could shut the user out of another.
    "app_lock_enabled",
    // Consent to what another app may ask of the recorder, and to what the lock screen shows.
    "recording_local_control",
    "recording_lock_screen_status",
    // Each follows a permission held on this phone.
    "mindfulness_opt_in",
    "health_connect_mindfulness_enabled",
    "body_energy_permission_signature",
    "body_energy_chain_seed_mirror",
    "step_distance_purge_pending",
    "bmr_estimate_purge_pending",
    // Drinks moved to the catalog, which a backup carries as data.
    "hydration_beverages_room_migrated",
    "custom_hydration_drinks",
    "custom_hydration_drink_order",
)

/** Whether [key] of the main settings file is the user's choice and not this phone's state. */
internal fun carriesAppSetting(key: String): Boolean =
    key !in appStateKeys && !key.startsWith("acknowledged_feature_permissions_")

internal fun carriesMedicationSetting(key: String): Boolean = key != "beta_notice_seen"

/** The reminders only: the tracking profile and the pill plan travel with the cycle journal. */
internal fun carriesCycleSetting(key: String): Boolean =
    key != "tracking_contexts" && key != "age_band" && !key.startsWith("hormonal_") && !key.startsWith("pill_")
