package tech.mmarca.openvitals.features.activity

import androidx.health.connect.client.records.ExerciseSessionRecord

/**
 * Cross-country skiing as OpenWatch records it. Health Connect has no type of its own for it, so the
 * session is skiing (the type downhill uses too) and the session's notes begin with the style in plain
 * English ("Cross-country skiing, classic"), which is read back here. A downhill day has no such line.
 */
internal enum class CrossCountrySki(val note: String, val labelRes: Int) {
    CLASSIC("Cross-country skiing, classic", tech.mmarca.openvitals.R.string.exercise_type_cross_country_classic),
    SKATING("Cross-country skiing, skating", tech.mmarca.openvitals.R.string.exercise_type_cross_country_skating),
    ;

    companion object {
        /** The style [notes] name for a skiing session of [exerciseType]; null for downhill and every other session. */
        fun of(exerciseType: Int, notes: String?): CrossCountrySki? {
            if (exerciseType != ExerciseSessionRecord.EXERCISE_TYPE_SKIING || notes.isNullOrBlank()) return null
            return entries.firstOrNull { notes.contains(it.note) }
        }
    }
}
