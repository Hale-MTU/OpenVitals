package tech.mmarca.openvitals.data.repository

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** The existing settings backup carries this string set. Only the timer id goes on a recording. */
@Singleton
internal class IntervalPresetStore @Inject constructor(@param:ApplicationContext context: Context) {
    private val preferences = context.getSharedPreferences(PreferencesRepository.PREFS_FILE, Context.MODE_PRIVATE)

    // The timer id contains only numbers, colons and the kind. The name may contain a separator.
    fun read(): Map<String, String> = preferences.getStringSet(Key, null).orEmpty().mapNotNull { row ->
        val name = row.substringAfter('|', "")
        if (name.isBlank() || name.length > MaxNameLength || name.any { it.isISOControl() }) null
        else name to row.substringBefore('|')
    }.toMap()

    fun write(timers: Map<String, String>) {
        val entries = timers.map { (name, id) -> "$id|$name" }.toSet()
        preferences.edit().putStringSet(Key, entries).apply()
    }

    companion object {
        const val MaxNameLength = 48
        private const val Key = "recording_interval_presets"
    }
}
