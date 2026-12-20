package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.data.repository.IntervalPresetStore
import tech.mmarca.openvitals.util.FakeSharedPreferences
import tech.mmarca.openvitals.util.MainDispatcherRule

class IntervalPresetViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    private val prefs = FakeSharedPreferences()

    private fun model(): IntervalPresetViewModel {
        val context = mockk<Context>()
        every { context.getSharedPreferences(any(), any()) } returns prefs
        return IntervalPresetViewModel(IntervalPresetStore(context), main.dispatcherProvider)
    }

    @Test fun updateRenameCopyAndRemoveSurviveRestartWithoutChangingAnActiveGoal() {
        val custom = DoubleTabata.copy(workSeconds = 27, cooldown = 50, speak = true, vibrate = false)
        val active = custom.id
        val first = model()
        first.save(null, " Trial | one ", custom)
        val next = model()
        assertEquals(custom, next.presets.value?.get("Trial | one"))
        next.save("Trial | one", "Morning", custom.copy(sets = 3))
        next.save(null, "evening", StarterTabata)
        next.save("evening", "MORNING", ClassicTabata)
        assertEquals(mapOf("Morning" to custom.copy(sets = 3), "evening" to StarterTabata), model().presets.value)
        next.delete("Morning")
        assertEquals(mapOf("evening" to StarterTabata), model().presets.value)
        assertEquals(custom, RecordingGoal.fromId(active))
        assertFalse(canSavePreset(emptySet(), null, "   "))
        assertFalse(canSavePreset(emptySet(), null, "a\nb"))
    }
}
