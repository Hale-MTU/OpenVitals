package tech.mmarca.openvitals.data.repository.contract

import tech.mmarca.openvitals.domain.preferences.ActivityRecordingPreferences
import tech.mmarca.openvitals.domain.preferences.RecordingSportSnapshot
import tech.mmarca.openvitals.domain.preferences.RecordingSamplingOverrides

/** What the workout form remembers: how to record, and which type to open on. */
interface RecordingPreferences {

    fun activityRecordingPreferences(): ActivityRecordingPreferences

    fun recordingSports(): List<RecordingSportSnapshot> = emptyList()
    fun recordingSampling(id: String): RecordingSamplingOverrides = RecordingSamplingOverrides()
    var lastRecordingSportId: String?
        get() = null
        set(@Suppress("UNUSED_PARAMETER") value) = Unit

    /** Stores the preferences after normalizing them. */
    fun setActivityRecordingPreferences(preferences: ActivityRecordingPreferences)

    /** The type of the last workout entered; the form opens on it. */
    var lastActivityExerciseType: Int?

    /** The type the user pinned; it wins over the last one. */
    var favoriteActivityExerciseType: Int?
}
