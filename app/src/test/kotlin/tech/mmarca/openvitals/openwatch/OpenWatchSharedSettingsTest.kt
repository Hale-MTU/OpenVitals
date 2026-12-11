package tech.mmarca.openvitals.openwatch

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openlink.OpenLinkSetting
import tech.mmarca.openlink.OpenLinkSettingKey
import tech.mmarca.openlink.OpenLinkSettingKeys
import tech.mmarca.openlink.OpenLinkSettings
import tech.mmarca.openvitals.data.repository.HydrationGoalStore
import tech.mmarca.openvitals.data.repository.WatchDrinkSizesStore
import tech.mmarca.openvitals.data.repository.contract.FakePreferences
import tech.mmarca.openvitals.data.repository.contract.WatchDrinkSizesPreferences
import tech.mmarca.openvitals.domain.preferences.UnitSystem
import tech.mmarca.openvitals.domain.preferences.UnitSystemPreference
import tech.mmarca.openvitals.features.hydration.reminders.FakeHydrationReminderSettings
import tech.mmarca.openvitals.util.FakeSharedPreferences

@OptIn(ExperimentalCoroutinesApi::class)
class OpenWatchSharedSettingsTest {

    private val linkPrefs = FakeSharedPreferences()
    private val goal = HydrationGoalStore(FakeSharedPreferences())
    private val units = FakePreferences(unitSystem = UnitSystem.METRIC)
    private val drinkSizes = WatchDrinkSizesStore(FakeSharedPreferences())
    private val reminders = FakeHydrationReminderSettings()
    private var now = 1_000_000L

    private fun goals() = OpenWatchSharedSettings(linkPrefs, goal, units, drinkSizes, reminders) { now }

    /** The settings of [key] that [goals] sends, as they go. */
    private fun TestScope.sent(goals: OpenWatchSharedSettings, key: OpenLinkSettingKey = WATER): List<OpenLinkSetting> {
        val sent = mutableListOf<OpenLinkSetting>()
        backgroundScope.launch { goals.offers.collect { offer -> offer.entries[key.name]?.let { sent += it } } }
        runCurrent()
        return sent
    }

    private fun fromOpenWatch(milliliters: Double?, at: Long) =
        OpenLinkSettings().with(WATER, listOfNotNull(milliliters), at)

    @Test
    fun `a goal the user chooses goes to OpenWatch in milliliters, the default never does`() = runTest {
        val sent = sent(goals())
        assertTrue(sent.isEmpty())

        goal.hydrationDailyGoalLiters = 2.5
        runCurrent()

        assertEquals(listOf(OpenLinkSetting(2_500.0, now)), sent)
    }

    @Test
    fun `a goal chosen before the link predates it, so a goal set in OpenWatch wins`() = runTest {
        goal.hydrationDailyGoalLiters = 3.0
        val goals = goals()
        val sent = sent(goals)
        assertEquals(listOf(OpenLinkSetting(3_000.0, 1)), sent)

        goals.onHostSettings(fromOpenWatch(2_200.0, at = 5))
        runCurrent()

        assertEquals(2.2, goal.hydrationDailyGoalLiters, 1e-6)
        assertEquals(1, reminders.appliedFromStore)
        // Its echo keeps OpenWatch's time: nothing new to win with.
        assertEquals(OpenLinkSetting(2_200.0, 5), sent.last())
    }

    @Test
    fun `an older goal from OpenWatch changes nothing`() = runTest {
        val goals = goals()
        sent(goals)
        goal.hydrationDailyGoalLiters = 2.5
        runCurrent()

        goals.onHostSettings(fromOpenWatch(1_800.0, at = now - 1))

        assertEquals(2.5, goal.hydrationDailyGoalLiters, 1e-6)
        assertEquals(0, reminders.appliedFromStore)
    }

    @Test
    fun `a goal cleared in OpenWatch brings back the default`() = runTest {
        goal.hydrationDailyGoalLiters = 3.0
        val goals = goals()
        sent(goals)

        goals.onHostSettings(fromOpenWatch(null, at = now))

        assertNull(goal.hydrationGoalChoiceLitersFlow.value)
        assertEquals(HydrationGoalStore.DEFAULT_LITERS, goal.hydrationDailyGoalLiters, 1e-9)
    }

    @Test
    fun `a small goal from OpenWatch is kept as sent, with no floor to raise it to`() = runTest {
        val goals = goals()
        val sent = sent(goals)

        goals.onHostSettings(fromOpenWatch(150.0, at = now + 10))
        runCurrent()

        assertEquals(0.15, goal.hydrationDailyGoalLiters, 1e-6)
        assertEquals(OpenLinkSetting(150.0, now + 10), sent.last())
    }

    @Test
    fun `a zero goal chosen here goes to OpenWatch as cleared, never as zero`() = runTest {
        val goals = goals()
        val sent = sent(goals)

        goal.hydrationDailyGoalLiters = 2.5
        runCurrent()
        goal.hydrationDailyGoalLiters = 0.0
        runCurrent()

        assertEquals(0.0, goal.hydrationDailyGoalLiters, 1e-9)
        assertEquals(0.0, goal.hydrationGoalChoiceLitersFlow.value!!, 1e-9)
        assertEquals(
            listOf(OpenLinkSetting(2_500.0, now), OpenLinkSetting(emptyList(), now + 1)),
            sent,
        )
    }

    @Test
    fun `a zero goal chosen first is sent as cleared stamped now, and an older goal from OpenWatch does not overwrite it`() = runTest {
        val goals = goals()
        val sent = sent(goals)
        assertTrue(sent.isEmpty())

        goal.hydrationDailyGoalLiters = 0.0
        runCurrent()

        assertEquals(0.0, goal.hydrationDailyGoalLiters, 1e-9)
        assertEquals(0.0, goal.hydrationGoalChoiceLitersFlow.value!!, 1e-9)
        assertEquals(listOf(OpenLinkSetting(emptyList(), now)), sent)

        goals.onHostSettings(fromOpenWatch(2_000.0, at = now - 1))
        runCurrent()

        assertEquals(0.0, goal.hydrationDailyGoalLiters, 1e-9)
        assertEquals(0.0, goal.hydrationGoalChoiceLitersFlow.value!!, 1e-9)

        // Re-offered after a restart as it stands, at the time it was chosen, not restamped.
        now += 60_000
        val sentAfterRestart = sent(goals())
        assertEquals(listOf(OpenLinkSetting(emptyList(), now - 60_000)), sentAfterRestart)
    }

    // Direct call bypassing valid(): goal.water_ml takes 100-10000 ml, so this never arrives this way.
    @Test
    fun `a negative goal delivered directly, bypassing valid(), lands on the app's zero floor`() = runTest {
        val goals = goals()
        val sent = sent(goals)

        goals.onHostSettings(fromOpenWatch(-500.0, at = now + 10))
        runCurrent()

        assertEquals(0.0, goal.hydrationDailyGoalLiters, 1e-9)
        assertEquals(OpenLinkSetting(emptyList(), now + 11), sent.last())
    }

    // Direct call bypassing valid(): goal.water_ml takes 100-10000 ml, so this never arrives this way.
    @Test
    fun `a zero goal delivered directly, unreachable via valid(), is accepted here and never sent back as zero`() = runTest {
        val goals = goals()
        val sent = sent(goals)

        goals.onHostSettings(fromOpenWatch(0.0, at = now + 10))
        runCurrent()

        assertEquals(0.0, goal.hydrationDailyGoalLiters, 1e-9)
        assertEquals(0.0, goal.hydrationGoalChoiceLitersFlow.value!!, 1e-9)
        assertEquals(OpenLinkSetting(emptyList(), now + 11), sent.last())
    }

    @Test
    fun `the goal's time outlives a restart`() = runTest {
        val sentBefore = sent(goals())
        goal.hydrationDailyGoalLiters = 2.5
        runCurrent()
        val chosenAt = sentBefore.last().updatedAtMillis
        now += 60_000

        val restarted = goals()
        val sent = sent(restarted)
        restarted.onHostSettings(fromOpenWatch(1_800.0, at = chosenAt))

        assertEquals(listOf(OpenLinkSetting(2_500.0, chosenAt)), sent)
        assertEquals(2.5, goal.hydrationDailyGoalLiters, 1e-6)
    }

    @Test
    fun `the units go to OpenWatch as they are chosen, and the first choice wins as of now`() = runTest {
        val sent = sent(goals(), UNITS)

        units.unitSystemPreferenceFlow.value = UnitSystemPreference.IMPERIAL
        runCurrent()

        assertEquals(
            listOf(
                OpenLinkSetting(OpenLinkSettingKeys.UNITS_METRIC, now),
                OpenLinkSetting(OpenLinkSettingKeys.UNITS_IMPERIAL, now + 1),
            ),
            sent,
        )
    }

    @Test
    fun `units OpenWatch holds are never taken`() = runTest {
        val goals = goals()
        sent(goals, UNITS)

        goals.onHostSettings(OpenLinkSettings().with(UNITS, listOf(OpenLinkSettingKeys.UNITS_IMPERIAL), now + 10))

        assertEquals(UnitSystemPreference.METRIC, units.unitSystemPreferenceFlow.value)
    }

    @Test
    fun `the watch's quick drink sizes go to OpenWatch once chosen, and clearing them goes too`() = runTest {
        val sent = sent(goals(), QUICK_SIZES)
        assertTrue("none chosen: nothing crosses", sent.isEmpty())

        drinkSizes.setWatchDrinkSizesMilliliters(listOf(300, 500, 300))
        runCurrent()
        drinkSizes.setWatchDrinkSizesMilliliters(null)
        runCurrent()

        assertEquals(
            listOf(OpenLinkSetting(listOf(300.0, 500.0, 300.0), now), OpenLinkSetting(emptyList(), now + 1)),
            sent,
        )
    }

    @Test
    fun `sizes chosen before the link win as of now, and are offered again after a restart`() = runTest {
        drinkSizes.setWatchDrinkSizesMilliliters(listOf(250, 330, 500))
        val first = sent(goals(), QUICK_SIZES)
        now += 60_000

        val again = sent(goals(), QUICK_SIZES)

        assertEquals(listOf(OpenLinkSetting(listOf(250.0, 330.0, 500.0), now - 60_000)), first)
        assertEquals(first, again)
    }

    @Test
    fun `every size the store takes fits OpenLink's key, and no other`() {
        val range = WatchDrinkSizesPreferences.MIN_MILLILITERS..WatchDrinkSizesPreferences.MAX_MILLILITERS
        for (size in listOf(range.first - 1, range.first, range.last, range.last + 1)) {
            val sizes = List(WatchDrinkSizesPreferences.COUNT) { size }
            assertEquals(QUICK_SIZES.accepts(sizes.map(Int::toDouble)), WatchDrinkSizesPreferences.accepts(sizes))
        }
        assertEquals(QUICK_SIZES.count, WatchDrinkSizesPreferences.COUNT)
    }

    private companion object {
        val WATER = OpenLinkSettingKeys.GOAL_WATER_ML
        val UNITS = OpenLinkSettingKeys.UNITS_SYSTEM
        val QUICK_SIZES = OpenLinkSettingKeys.WATER_QUICK_SIZES_ML
    }
}
