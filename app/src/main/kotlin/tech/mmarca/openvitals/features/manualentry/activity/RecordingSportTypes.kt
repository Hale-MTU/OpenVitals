package tech.mmarca.openvitals.features.manualentry.activity

import androidx.health.connect.client.records.ExerciseSessionRecord
import tech.mmarca.openvitals.data.repository.contract.RecordingPreferences
import tech.mmarca.openvitals.domain.preferences.RecordingSportSnapshot

internal val CustomSportBaseTypes: List<ActivityEntryType> = DefaultActivityEntryTypes
    .filter { it.supportsLiveRecording || it.exerciseType == ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT }

internal val OtherSportBaseType = CustomSportBaseTypes.last()

internal fun RecordingSportSnapshot.toActivityEntryType(): ActivityEntryType? {
    val base = CustomSportBaseTypes.firstOrNull { it.id == baseTypeId } ?: return null
    if (gpsForOther && base != OtherSportBaseType) return null
    val effectiveBase = if (base != OtherSportBaseType) base else base.copy(
        supportsGpsRoute = gpsForOther,
        supportsDistance = gpsForOther,
        supportsElevation = gpsForOther,
        recordingSensor = if (gpsForOther) ActivityRecordingSensor.GPS else ActivityRecordingSensor.BLE,
    )
    return effectiveBase.copy(id = id, defaultTitle = null, customSport = this)
}

internal fun RecordingPreferences?.selectableSportTypes(): List<ActivityEntryType> =
    this?.recordingSports().orEmpty().mapNotNull { it.toActivityEntryType() } + DefaultActivityEntryTypes

internal fun RecordingPreferences?.preferredRecordingEntryType(requireGps: Boolean, requireLive: Boolean): ActivityEntryType {
    val types = selectableSportTypes().filter { (!requireGps || it.supportsGpsRoute) && (!requireLive || it.supportsLiveRecording) }
    fun builtIn(exerciseType: Int?) = types.firstOrNull { it.customSport == null && it.exerciseType == exerciseType }
    return builtIn(this?.favoriteActivityExerciseType)
        ?: types.firstOrNull { it.id == this?.lastRecordingSportId }
        ?: builtIn(this?.lastActivityExerciseType)
        ?: types.first { it.customSport == null }
}
