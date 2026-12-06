package tech.mmarca.openvitals.features.backup

import tech.mmarca.openvitals.features.devicesync.DeviceSyncCategory
import tech.mmarca.openvitals.features.devicesync.store.FileSyncTypes

/** Where the backup screen is. */
enum class BackupStep {
    HOME,

    /** Export: the password, twice, and whether files go in. */
    EXPORT_PASSWORD,

    /** Restore: the password of the file just picked. */
    RESTORE_PASSWORD,
    WORKING,

    /** Restore: what the opened file holds, before anything is written. */
    RESTORE_PREVIEW,
    EXPORT_DONE,
    RESTORE_DONE,
}

/** What the working step is doing. */
enum class BackupTask { EXPORTING, CHECKING, RESTORING }

/** A failure, shown as one sentence. */
enum class BackupError {
    WRITE_FAILED,
    READ_FAILED,
    NOT_A_BACKUP,
    NEWER_VERSION,
    WRONG_PASSWORD,
    DAMAGED,

    /** An activity recording holds the foreground slot. Nothing started. */
    RECORDING_ACTIVE,

    /** The file was good and the restore still stopped part-way. What was written stays. */
    RESTORE_STOPPED,
}

/**
 * One row of a backup's content or of a restore's outcome. [category] is null for the settings
 * and for record types this version does not know: a backup from a later one.
 */
data class BackupCategoryRow(
    val category: DeviceSyncCategory?,
    /** The row of the app's settings, which is no sync category. */
    val isSettings: Boolean = false,
    /** In the file. */
    val count: Int,
    /** Of [count], what this phone cannot take: no Health Connect access, or an unknown type. */
    val skipped: Int = 0,
    val added: Int = 0,
    val alreadyHere: Int = 0,
    val notRestored: Int = 0,
)

/** An opened backup, shown before the restore. */
data class BackupPreview(
    val createdAtMillis: Long,
    val appVersionName: String,
    val rows: List<BackupCategoryRow>,
) {
    val hasSettings: Boolean get() = rows.any { it.isSettings }
    val hasData: Boolean get() = rows.any { !it.isSettings }
}

data class BackupUiState(
    val step: BackupStep = BackupStep.HOME,
    val task: BackupTask? = null,
    /** Things written or read so far, for the working step. */
    val processed: Int = 0,
    /** What can be read and so backed up. Null until Health Connect answered. */
    val exportableTypes: Set<String>? = null,
    /** What can also be written and so restored. */
    val availableTypes: Set<String>? = null,
    /** Some Health Connect types are asked for and not granted, so they stay out of a backup or a restore. */
    val accessMissing: Boolean = false,
    val heldFileBytes: Long = 0L,
    /** Export: health data goes in. */
    val includeData: Boolean = true,
    /** Export: the app's settings go in. */
    val includeSettings: Boolean = true,
    val includeFiles: Boolean = false,
    /** Restore: the file's health data is taken. */
    val restoreData: Boolean = true,
    /** Restore: the file's settings are taken. */
    val restoreSettings: Boolean = true,
    val overwriteExisting: Boolean = false,
    val preview: BackupPreview? = null,
    /** After an export: what went in. After a restore: what happened to it. */
    val rows: List<BackupCategoryRow> = emptyList(),
    /** The backup's medical records name someone else, so none was restored. */
    val medicalHeldBack: Boolean = false,
    /** Settings were restored. They show once the app has started again. */
    val settingsRestored: Boolean = false,
    val error: BackupError? = null,
)

/** Record-type counts folded into the categories the user knows, in the picker's order. Empty ones are left out. */
internal fun backupCategoryRows(
    countsByType: Map<String, Int>,
    availableTypes: Set<String>,
    tallies: Map<String, BackupTypeTally> = emptyMap(),
): List<BackupCategoryRow> {
    val known = DeviceSyncCategory.entries.flatMap { it.types }.toSet() + SettingsBackupTypes.all
    fun row(category: DeviceSyncCategory?, types: Collection<String>, isSettings: Boolean = false): BackupCategoryRow? {
        val mine = types.filter { it != FileSyncTypes.INVENTORY }
        val count = mine.sumOf { countsByType[it] ?: 0 }
        if (count == 0) return null
        return BackupCategoryRow(
            category = category,
            isSettings = isSettings,
            count = count,
            skipped = mine.filter { it !in availableTypes }.sumOf { countsByType[it] ?: 0 },
            added = mine.sumOf { tallies[it]?.added ?: 0 },
            alreadyHere = mine.sumOf { tallies[it]?.alreadyHere ?: 0 },
            notRestored = mine.sumOf { tallies[it]?.notRestored ?: 0 },
        )
    }
    return DeviceSyncCategory.entries.mapNotNull { row(it, it.types) } +
        listOfNotNull(row(null, SettingsBackupTypes.all, isSettings = true), row(null, countsByType.keys - known))
}
