package tech.mmarca.openvitals.features.backup

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openvitals.features.devicesync.protocol.SyncItem
import tech.mmarca.openvitals.util.FakeSharedPreferences

/** Settings as backup items: every stored type survives, and what is this phone's state stays behind. */
class SettingsBackupStoreTest {

    private fun store(preferences: FakeSharedPreferences, name: String = "prefs") =
        SettingsBackupStore(listOf(SettingsBackupFile(name, preferences) { it != "phone_state" }))

    private suspend fun SettingsBackupStore.items(): List<SyncItem> =
        readItemChunks(SettingsBackupTypes.all, 100).toList().flatten()

    @Test
    fun `every stored type comes back as it was`() = runTest {
        val old = FakeSharedPreferences().apply {
            edit()
                .putBoolean("flag", true)
                .putInt("count", 7)
                .putLong("since", 1_700_000_000_000L)
                .putFloat("liters", 2.5f)
                .putString("theme", "DARK")
                .putStringSet("drinks", setOf("b", "a"))
                .commit()
        }
        val new = FakeSharedPreferences()
        val items = store(old).items()

        val landed = store(new).writeItems(items)

        assertEquals(items.map { it.key }.toSet(), landed)
        assertEquals(old.all, new.all)
    }

    @Test
    fun `a key that is this phone's state is neither read nor written`() = runTest {
        val old = FakeSharedPreferences().apply { edit().putBoolean("phone_state", true).putString("theme", "DARK").commit() }
        val items = store(old).items()
        assertEquals(1, items.size)

        // The same file read with nothing held back, as a backup from elsewhere might hold it.
        val all = SettingsBackupStore(listOf(SettingsBackupFile("prefs", old))).items()
        val new = FakeSharedPreferences()
        val target = store(new)
        val refused = all.filterNot(target::accepts)

        assertEquals(1, refused.size)
        target.writeItems(all)
        assertFalse(new.contains("phone_state"))
        assertEquals("DARK", new.getString("theme", null))
    }

    @Test
    fun `a setting with the same value has the same key and another value has another`() = runTest {
        val a = FakeSharedPreferences().apply { edit().putString("theme", "DARK").putInt("goal", 8000).commit() }
        val b = FakeSharedPreferences().apply { edit().putString("theme", "DARK").putInt("goal", 9000).commit() }

        val keysA = store(a).readKeys(SettingsBackupTypes.all).toList().toSet()
        val keysB = store(b).readKeys(SettingsBackupTypes.all).toList().toSet()

        assertEquals(1, (keysA intersect keysB).size)
    }

    @Test
    fun `a setting of a file this version does not have is refused`() = runTest {
        val items = store(FakeSharedPreferences().apply { edit().putInt("goal", 1).commit() }, name = "later_file").items()
        val new = FakeSharedPreferences()
        val target = store(new)

        assertFalse(target.accepts(items.single()))
        assertTrue(target.writeItems(items).isEmpty())
        assertTrue(new.all.isEmpty())
    }

    @Test
    fun `the app lock, notices and permission flags stay on the phone`() {
        listOf("app_lock_enabled", "onboarding_done", "accepted_privacy_policy_version", "acknowledged_feature_permissions_SLEEP")
            .forEach { assertFalse(it, carriesAppSetting(it)) }
        listOf("unit_system", "app_theme_mode", "dashboard_widget_order", "hydration_reminders_enabled")
            .forEach { assertTrue(it, carriesAppSetting(it)) }
        assertFalse(carriesCycleSetting("pill_enabled"))
        assertTrue(carriesCycleSetting("reminders_enabled"))
        assertFalse(carriesMedicationSetting("beta_notice_seen"))
    }
}
