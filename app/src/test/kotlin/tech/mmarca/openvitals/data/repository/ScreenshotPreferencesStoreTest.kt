package tech.mmarca.openvitals.data.repository

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openvitals.util.FakeSharedPreferences

class ScreenshotPreferencesStoreTest {

    @Test
    fun `screenshots are allowed until blocked, and the choice survives a restart`() {
        val prefs = FakeSharedPreferences()
        val store = ScreenshotPreferencesStore(prefs)
        assertFalse(store.blockScreenshotsFlow.value)

        store.blockScreenshots = true

        assertTrue(store.blockScreenshotsFlow.value)
        assertTrue(ScreenshotPreferencesStore(prefs).blockScreenshots)
    }
}
