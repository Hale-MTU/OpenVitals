package tech.mmarca.openvitals.features.settings

import androidx.annotation.StringRes
import tech.mmarca.openvitals.R

enum class SettingsSection(
    @param:StringRes val titleRes: Int,
    @param:StringRes val summaryRes: Int,
) {
    DISPLAY(
        titleRes = R.string.settings_display_group_title,
        summaryRes = R.string.settings_display_group_summary,
    ),
    ACTIVITIES(
        titleRes = R.string.settings_activities_group_title,
        summaryRes = R.string.settings_activities_group_summary,
    ),
    SENSORS(
        titleRes = R.string.settings_sensors_group_title,
        summaryRes = R.string.settings_sensors_group_body,
    ),

    NUTRITION(
        titleRes = R.string.settings_nutrition_group_title,
        summaryRes = R.string.settings_nutrition_group_body,
    ),
    BODY_PROFILE(
        titleRes = R.string.settings_body_profile_group_title,
        summaryRes = R.string.settings_body_profile_group_body,
    ),
    VITALS(
        titleRes = R.string.settings_vitals_group_title,
        summaryRes = R.string.settings_vitals_group_body,
    ),
    RECOVERY(
        titleRes = R.string.settings_recovery_group_title,
        summaryRes = R.string.settings_recovery_group_body,
    ),
    CYCLE(
        titleRes = R.string.settings_cycle_group_title,
        summaryRes = R.string.settings_cycle_group_body,
    ),
    /** Opens the medications screen, where the reminder switches are. */
    MEDICATIONS(
        titleRes = R.string.medications_title,
        summaryRes = R.string.settings_medications_group_body,
    ),
    DATA_IMPORT(
        titleRes = R.string.settings_data_transfer_group_title,
        summaryRes = R.string.settings_data_transfer_group_body,
    ),
    OPENWATCH(
        titleRes = R.string.settings_openwatch_group_title,
        summaryRes = R.string.settings_openwatch_group_body,
    ),
    DEVICE_SYNC(
        titleRes = R.string.settings_device_sync_group_title,
        summaryRes = R.string.settings_device_sync_group_body,
    ),
    /** Opens the backup screen: one encrypted file out, one back in. */
    BACKUP(
        titleRes = R.string.settings_backup_group_title,
        summaryRes = R.string.settings_backup_group_body,
    ),

    DATA_SHARING(
        titleRes = R.string.settings_data_sharing_group_title,
        summaryRes = R.string.settings_data_sharing_group_body,
    ),
    HEALTH_CONNECT(
        titleRes = R.string.settings_health_connect_group_title,
        summaryRes = R.string.settings_health_connect_group_body,
    ),
    DEBUG_DIAGNOSTICS(
        titleRes = R.string.settings_debug_diagnostics_group_title,
        summaryRes = R.string.settings_debug_diagnostics_group_body,
    ),
}
