package tech.mmarca.openvitals.data.local.beverage

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.data.local.OpenVitalsDatabase
import tech.mmarca.openvitals.data.local.openOpenVitalsTestDatabase
import tech.mmarca.openvitals.data.repository.PreferencesRepository
import tech.mmarca.openvitals.util.FakeSharedPreferences
import tech.mmarca.openvitals.domain.model.BeverageCategory
import tech.mmarca.openvitals.domain.model.CustomHydrationDrink
import tech.mmarca.openvitals.domain.model.NutritionNutrient
import tech.mmarca.openvitals.util.MainDispatcherRule

/** Counts the seeding calls of the real DAO, so a test can tell how often the store seeded. */
private class CountingBeverageDao(private val real: BeverageDao) : BeverageDao by real {
    @Volatile
    var insertDefaultsCalls = 0

    override suspend fun insertDefaults(defaults: List<BeverageWithNutrients>) {
        insertDefaultsCalls++
        real.insertDefaults(defaults)
    }
}

/** The store over the app's database on a real SQLite and a [FakeSharedPreferences]-backed [PreferencesRepository]. */
class BeverageStoreTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var database: OpenVitalsDatabase
    private lateinit var dao: CountingBeverageDao
    private lateinit var prefs: FakeSharedPreferences
    private lateinit var preferencesRepository: PreferencesRepository
    private lateinit var store: BeverageStore

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.e(any(), any<String>()) } returns 0
        database = openOpenVitalsTestDatabase()
        dao = CountingBeverageDao(database.beverageDao())
        prefs = FakeSharedPreferences()
        val context = mockk<Context> {
            every {
                getSharedPreferences(PreferencesRepository.PREFS_FILE, Context.MODE_PRIVATE)
            } returns prefs as SharedPreferences
        }
        preferencesRepository = PreferencesRepository(context)
        store = BeverageStore(dao, preferencesRepository, mainDispatcherRule.dispatcherProvider)
    }

    @After
    fun tearDown() {
        database.close()
        unmockkStatic(Log::class)
    }

    @Test
    fun `beverages seeds preloaded defaults on first access`() = runTest {
        val beverages = store.beverages()

        assertEquals(BeverageWithNutrients.preloadedDefaults().size, beverages.size)
        assertEquals("openvitals-still-water", beverages[0].id)
        assertEquals("openvitals-gasified-water", beverages[1].id)
        // The migration flag is flipped once the store initializes.
        assertTrue(preferencesRepository.hasMigratedHydrationBeveragesToRoom())
    }

    @Test
    fun `concurrent first calls seed the defaults once`() = runTest {
        val reads = List(8) { async { store.beverages() } }.awaitAll()

        assertEquals(1, dao.insertDefaultsCalls)
        assertTrue(reads.all { it.size == BeverageWithNutrients.preloadedDefaults().size })
    }

    @Test
    fun `save inserts a new active drink with the next sort order`() = runTest {
        store.beverages() // force seeding
        val drink = CustomHydrationDrink(
            id = "my-smoothie",
            name = "Smoothie",
            volumeMilliliters = 350.0,
            hydrationMultiplier = 0.8,
            nutrientValues = mapOf(NutritionNutrient.ENERGY to 180.0),
            category = BeverageCategory.OTHER,
        )

        store.save(drink)
        val beverages = store.beverages()

        val saved = beverages.first { it.id == "my-smoothie" }
        assertEquals("Smoothie", saved.name)
        assertEquals(350.0, saved.volumeMilliliters, 0.001)
        assertEquals(0.8, saved.hydrationMultiplier, 0.001)
        assertEquals(BeverageCategory.OTHER, saved.category)
        assertEquals(180.0, saved.nutrientValues.getValue(NutritionNutrient.ENERGY), 0.001)
        // The next free sort order, i.e. after the whole preloaded catalog.
        assertEquals(BeverageWithNutrients.preloadedDefaults().size, dao.beverageById("my-smoothie")?.sortOrder)
    }

    @Test
    fun `delete soft-deletes and hides the drink from active listing`() = runTest {
        store.beverages()
        store.delete("openvitals-still-water")

        val beverages = store.beverages()
        assertNull(beverages.firstOrNull { it.id == "openvitals-still-water" })
        // Soft delete keeps the row, just flips is_deleted.
        val row = dao.beverageById("openvitals-still-water")
        assertNotNull(row)
        assertTrue(row!!.isDeleted)
    }

    @Test
    fun `moveToCategory updates the persisted category`() = runTest {
        store.beverages()
        store.moveToCategory("openvitals-still-water", BeverageCategory.TEA)

        assertEquals(BeverageCategory.TEA.name, dao.beverageById("openvitals-still-water")?.category)
    }

    @Test
    fun `reorder reindexes provided ids first, keeping the rest after`() = runTest {
        store.beverages()
        store.reorder(listOf("openvitals-gasified-water", "openvitals-still-water"))

        val beverages = store.beverages()
        assertEquals("openvitals-gasified-water", beverages[0].id)
        assertEquals("openvitals-still-water", beverages[1].id)
    }

    @Test
    fun `a drink keeps every nutrient it is saved with`() = runTest {
        val drink = CustomHydrationDrink(
            id = "vitamin-water",
            name = "Vitamin water",
            volumeMilliliters = 500.0,
            nutrientValues = NutritionNutrient.entries.mapIndexed { index, nutrient -> nutrient to (index + 1) * 0.25 }.toMap(),
            category = BeverageCategory.OTHER,
        )

        store.save(drink)

        assertEquals(drink, store.beverages().single { it.id == "vitamin-water" })
    }

    @Test
    fun `an edit that takes a nutrient out leaves no row of it behind`() = runTest {
        val drink = CustomHydrationDrink(
            id = "juice",
            name = "Juice",
            volumeMilliliters = 250.0,
            nutrientValues = mapOf(NutritionNutrient.VITAMIN_C to 0.05, NutritionNutrient.SUGAR to 20.0),
        )
        store.save(drink)

        store.save(drink.copy(nutrientValues = mapOf(NutritionNutrient.SUGAR to 18.0, NutritionNutrient.VITAMIN_E to 0.0)))

        assertEquals(
            mapOf(NutritionNutrient.SUGAR to 18.0),
            store.beverages().single { it.id == "juice" }.nutrientValues,
        )
    }

    @Test
    fun `seeding again leaves a preloaded drink as the user edited it`() = runTest {
        val espresso = store.beverages().first { NutritionNutrient.CAFFEINE in it.nutrientValues }
        store.save(espresso.copy(nutrientValues = emptyMap()))

        // A new process: the store seeds again over the same database.
        val restarted = BeverageStore(dao, preferencesRepository, mainDispatcherRule.dispatcherProvider)

        assertEquals(emptyMap<NutritionNutrient, Double>(), restarted.beverages().single { it.id == espresso.id }.nutrientValues)
    }
}
