package tech.mmarca.openvitals.features.manualentry.activity.recording

import tech.mmarca.openvitals.data.repository.contract.RecordingPreferences
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingPreferences
import tech.mmarca.openvitals.features.manualentry.activity.ActivityEntryType
import tech.mmarca.openvitals.features.manualentry.activity.activityEntryTypeById
import tech.mmarca.openvitals.features.manualentry.activity.toActivityEntryType

internal fun RecordingPreferences?.recordingPreferencesFor(id: String?): ActivityRecordingPreferences {
    val general = this?.activityRecordingPreferences() ?: ActivityRecordingPreferences()
    return if (id == null) general else this?.recordingSampling(id)?.applyTo(general) ?: general
}

internal fun RecordingPreferences.smoothRecordingSpeed(id: String?): Boolean =
    id != null && recordingSampling(id).smoothSpeed

internal fun ActivityRecordingState.resolvedActivityType() =
    customSport?.toActivityEntryType() ?: activityEntryTypeById(activityTypeId)

internal fun ActivityEntryType.timedDashboardKey(): String = if (supportsGpsRoute) "timed_$id" else id
