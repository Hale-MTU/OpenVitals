package tech.mmarca.openvitals.data.repository

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.util.MainDispatcherRule

class LegacyDeviceDataCleanerTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val context: Context = mockk {
        every { deleteSharedPreferences(any()) } returns true
    }
    private val cleaner = LegacyDeviceDataCleaner(context, mainDispatcherRule.dispatcherProvider)

    @Test
    fun `deletes every preference file the removed device code used`() = runTest {
        cleaner.clean()

        LegacyDeviceDataCleaner.LegacyPrefsFiles.forEach { file ->
            verify(exactly = 1) { context.deleteSharedPreferences(file) }
        }
        verify(exactly = 0) { context.deleteSharedPreferences("openvitals_prefs") }
    }
}
