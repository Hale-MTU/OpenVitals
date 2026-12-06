package tech.mmarca.openvitals.features.manualentry.hydration

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.data.local.OpenVitalsDatabase
import tech.mmarca.openvitals.data.local.beverage.BeverageStore
import tech.mmarca.openvitals.data.local.openOpenVitalsTestDatabase
import tech.mmarca.openvitals.data.repository.PreferencesRepository
import tech.mmarca.openvitals.data.repository.contract.HydrationRepository
import tech.mmarca.openvitals.util.FakeSharedPreferences
import tech.mmarca.openvitals.domain.insights.CaffeineHealthDrinkCatalog
import tech.mmarca.openvitals.domain.model.BeverageCategory
import tech.mmarca.healthcalculations.model.CaffeineSourceCategory
import tech.mmarca.openvitals.domain.model.CustomHydrationDrink
import tech.mmarca.openvitals.util.MainDispatcherRule

/** Exercises the real [BeverageStore]: the seeded drinks only exist because it seeds them on first read. */
@OptIn(ExperimentalCoroutinesApi::class)
class HydrationSeededCatalogTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var database: OpenVitalsDatabase
    private lateinit var store: BeverageStore

    @Before fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.e(any(), any<String>()) } returns 0
        val prefs = FakeSharedPreferences()
        val context = mockk<Context> {
            every {
                getSharedPreferences(PreferencesRepository.PREFS_FILE, Context.MODE_PRIVATE)
            } returns prefs as SharedPreferences
        }
        database = openOpenVitalsTestDatabase()
        store = BeverageStore(database.beverageDao(), PreferencesRepository(context), mainDispatcherRule.dispatcherProvider)
    }

    @After fun tearDown() {
        database.close()
        unmockkStatic(Log::class)
    }

    @Test fun `supplements and servingless items are excluded from the seed`() = runTest {
        val ids = store.beverages().map { it.id }.toSet()

        CaffeineHealthDrinkCatalog.items.forEach { item ->
            val seeded = ids.contains("caffeinehealth-${item.id}")
            val eligible = item.defaultServingMilliliters != null &&
                item.category != CaffeineSourceCategory.SUPPLEMENT
            assertEquals("${item.id} seeded=$seeded", eligible, seeded)
        }
    }

    @Test fun `a user drink is saved to the store and read back with the seed`() = runTest {
        store.save(
            CustomHydrationDrink(
                id = "mine",
                name = "My smoothie",
                volumeMilliliters = 400.0,
            ),
        )

        val drinks = store.beverages()
        val mine = drinks.single { it.id == "mine" }
        assertEquals("My smoothie", mine.name)
        assertFalse(mine.isPreloaded)
        // The seed is still there alongside it.
        assertTrue(drinks.any { it.name == "Drip coffee" })
    }

    @Test fun `deleting and recategorizing round-trip through the store`() = runTest {
        store.save(
            CustomHydrationDrink(
                id = "mine",
                name = "My smoothie",
                volumeMilliliters = 400.0,
            ),
        )

        store.moveToCategory("mine", BeverageCategory.OTHER)
        assertEquals(
            BeverageCategory.OTHER,
            store.beverages().single { it.id == "mine" }.category,
        )

        store.delete("mine")
        assertFalse(store.beverages().any { it.id == "mine" })
    }

    @Test fun `the entry view model surfaces the seeded catalog`() = runTest {
        val repository = mockk<HydrationRepository>(relaxed = true)
        every { repository.hydrationWritePermissions } returns setOf("write_hydration")
        every { repository.hydrationContainerVolumeMilliliters() } returns emptyMap()
        every { repository.lastCustomHydrationAmountMilliliters() } returns null
        every { repository.recentHydrationAmountsMilliliters() } returns emptyList()
        every { repository.hydrationDailyGoalLiters() } returns 2.0
        // The one call under test: the catalog comes off the real seeded store. Read here, as the
        // view model's own read would run on Room's thread, where advanceUntilIdle does not wait.
        val seeded = store.beverages()
        coEvery { repository.customHydrationDrinks() } returns seeded

        val viewModel = HydrationEntryViewModel(repository)
        advanceUntilIdle()

        val options = viewModel.uiState.value.customDrinkOptions
        // The catalog must reach the screen.
        assertTrue(options.isNotEmpty())
        assertTrue(options.any { it.name == "Drip coffee" })
    }
}
