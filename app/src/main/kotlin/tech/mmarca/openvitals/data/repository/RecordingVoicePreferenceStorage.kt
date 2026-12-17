package tech.mmarca.openvitals.data.repository

import android.content.SharedPreferences
import androidx.core.content.edit
import tech.mmarca.openvitals.domain.preferences.RecordingPaceBounds
import tech.mmarca.openvitals.domain.preferences.RecordingVoiceField
import tech.mmarca.openvitals.domain.preferences.RecordingVoicePreferences
import tech.mmarca.openvitals.domain.preferences.UnitSystem

// Output consent and personal metrics belong to this phone, not to restored settings.
internal const val RecordingVoicePrefsFile = "recording_voice"
internal const val RecordingVoiceDisconnectKey = "silenced_recording_start"
internal const val RecordingVoiceFieldsKey = "fields"
internal const val RecordingVoiceRateKey = "rate_percent"

internal fun SharedPreferences.readRecordingVoicePreferences(): RecordingVoicePreferences {
    val fields = getStringSet(RecordingVoiceFieldsKey, null)
    val paceUnit = getString("pace_unit", null)?.let { name -> UnitSystem.entries.firstOrNull { it.name == name } }
    return RecordingVoicePreferences(
        systemOutputAllowed = getBoolean("system_output_allowed", false),
        ratePercent = getInt(RecordingVoiceRateKey, 100),
        fields = fields?.let { names -> RecordingVoiceField.entries.filter { it.name in names }.toSet() }
            ?: RecordingVoicePreferences.DefaultFields,
        freeRunPace = paceUnit?.let { RecordingPaceBounds.create(getInt("pace_fast", 0), getInt("pace_slow", 0), it) },
    ).normalized()
}

internal fun SharedPreferences.writeRecordingVoicePreferences(value: RecordingVoicePreferences) = synchronized(this) {
    edit {
        val pace = value.freeRunPace
        putBoolean("system_output_allowed", value.systemOutputAllowed)
        putInt(RecordingVoiceRateKey, value.normalized().ratePercent)
        putStringSet(RecordingVoiceFieldsKey, value.fields.map { it.name }.toSet())
        putString("pace_unit", pace?.unit?.name)
        putInt("pace_fast", pace?.fastSeconds ?: 0)
        putInt("pace_slow", pace?.slowSeconds ?: 0)
    }
}
