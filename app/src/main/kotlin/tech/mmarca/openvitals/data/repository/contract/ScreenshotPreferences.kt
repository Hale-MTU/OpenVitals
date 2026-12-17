package tech.mmarca.openvitals.data.repository.contract

import kotlinx.coroutines.flow.StateFlow

/** Whether the user keeps the app's screens out of screenshots and screen recordings. */
interface ScreenshotPreferences {

    val blockScreenshotsFlow: StateFlow<Boolean>

    var blockScreenshots: Boolean
}
