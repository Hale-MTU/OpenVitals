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
import tech.mmarca.openvitals.data.repository.contract.ScreenshotPreferences

/** In the app's preferences file, so a backup carries it. Off until the user turns it on. */
@Singleton
class ScreenshotPreferencesStore internal constructor(
    private val prefs: SharedPreferences,
) : ScreenshotPreferences {

    @Inject
    constructor(@ApplicationContext context: Context) :
        this(context.getSharedPreferences(PreferencesRepository.PREFS_FILE, Context.MODE_PRIVATE))

    private val block = MutableStateFlow(prefs.getBoolean(KEY, false))

    override val blockScreenshotsFlow: StateFlow<Boolean> = block.asStateFlow()

    override var blockScreenshots: Boolean
        get() = block.value
        @Synchronized set(value) {
            prefs.edit { putBoolean(KEY, value) }
            block.value = value
        }

    private companion object {
        const val KEY = "block_screenshots"
    }
}
