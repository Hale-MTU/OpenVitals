package tech.mmarca.openvitals.data.repository

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import tech.mmarca.openvitals.data.repository.contract.WatchDrinkSizesPreferences

/**
 * The watch's quick drink sizes, in the app's preferences file. Sizes the user never chose are no
 * entry, so [watchDrinkSizesMillilitersFlow] is null and nothing is shared with OpenWatch.
 */
@Singleton
class WatchDrinkSizesStore internal constructor(private val prefs: SharedPreferences) : WatchDrinkSizesPreferences {

    @Inject
    constructor(@ApplicationContext context: Context) :
        this(context.getSharedPreferences(PreferencesRepository.PREFS_FILE, Context.MODE_PRIVATE))

    private val choice = MutableStateFlow(read())

    override val watchDrinkSizesMillilitersFlow: StateFlow<List<Int>?> = choice.asStateFlow()

    @Synchronized
    override fun setWatchDrinkSizesMilliliters(sizes: List<Int>?): Boolean {
        if (sizes != null && !WatchDrinkSizesPreferences.accepts(sizes)) return false
        prefs.edit { if (sizes == null) remove(KEY) else putString(KEY, sizes.joinToString(SEPARATOR)) }
        choice.value = sizes
        return true
    }

    /** What is stored, or null for no entry and for one that is not three sizes in range. */
    private fun read(): List<Int>? =
        prefs.getString(KEY, null)
            ?.split(SEPARATOR)
            ?.map { it.toIntOrNull() ?: return null }
            ?.takeIf { WatchDrinkSizesPreferences.accepts(it) }

    private companion object {
        const val KEY = "watch_drink_sizes_ml"
        const val SEPARATOR = ","
    }
}
