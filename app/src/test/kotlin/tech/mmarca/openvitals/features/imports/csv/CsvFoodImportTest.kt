package tech.mmarca.openvitals.features.imports.csv

import io.mockk.mockk
import java.io.ByteArrayInputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openvitals.data.repository.contract.FoodRepository
import tech.mmarca.openvitals.domain.model.CustomFood
import tech.mmarca.openvitals.domain.model.NutritionNutrient

private fun nutrient(index: Int, nutrient: NutritionNutrient) =
    CsvColumnMapping(columnIndex = index, role = CsvColumnRole.NUTRIENT, nutrient = nutrient)

/** `Food,Amount,Energy (kcal),Sodium (mg)`: the shape of another app's food list. */
private val FoodListMapping = CsvImportMapping(
    columns = listOf(
        CsvColumnMapping(columnIndex = 0, role = CsvColumnRole.FOOD_NAME),
        CsvColumnMapping(columnIndex = 1, role = CsvColumnRole.FOOD_AMOUNT),
        nutrient(2, NutritionNutrient.ENERGY),
        nutrient(3, NutritionNutrient.SODIUM),
    ),
    target = CsvImportTarget.SAVED_FOODS,
)

private fun convert(
    vararg fields: String,
    mapping: CsvImportMapping = FoodListMapping,
    identities: CsvFoodIdentities = CsvFoodIdentities(),
): CsvRowConversion = convertCsvFoodRow(CsvRow(rowNumber = 2, fields = fields.toList()), mapping, identities)

/** The catalog in memory, by id, as Room keeps it. */
private class InMemoryFoods : FoodRepository {
    val foods = linkedMapOf<String, CustomFood>()
    var batches = 0

    override suspend fun customFoods(): List<CustomFood> = foods.values.toList()

    override suspend fun saveCustomFood(food: CustomFood) = error("an import saves in batches")

    override suspend fun importCustomFoods(foods: List<CustomFood>): Int {
        batches++
        return foods.count { this.foods.put(it.id, it) != null }
    }

    override suspend fun deleteCustomFood(foodId: String) = error("an import deletes nothing")
}

class CsvFoodImportTest {

    @Test
    fun `a row becomes a food with its name, amount and nutrients in stored units, and no record`() {
        val conversion = convert(" Oatmeal ", "40", "150", "120")

        val food = conversion.food!!
        assertEquals("Oatmeal", food.name)
        assertEquals(40.0, food.amountGrams, 0.0)
        assertEquals(setOf(NutritionNutrient.ENERGY, NutritionNutrient.SODIUM), food.nutrientValues.keys)
        assertEquals(150.0, food.nutrientValues.getValue(NutritionNutrient.ENERGY), 1e-9)
        assertEquals(0.12, food.nutrientValues.getValue(NutritionNutrient.SODIUM), 1e-12)
        assertTrue(conversion.records.isEmpty())
        assertTrue(conversion.diagnostics.isEmpty())
    }

    @Test
    fun `an amount reads in the column's unit unless the cell states its own`() {
        mapOf(
            "40" to 40.0,
            "40 g" to 40.0,
            "1,5" to 1.5,
            "1 250 g" to 1250.0,
            "0.25kg" to 250.0,
            "330 ml" to 330.0,
            "8 oz." to 226.796185,
        ).forEach { (cell, grams) ->
            assertEquals(cell, grams, parseCsvFoodAmountGrams(cell, CsvUnit.GRAMS)!!, 1e-9)
        }
        assertEquals(56.69904625, parseCsvFoodAmountGrams("2", CsvUnit.OUNCES)!!, 1e-9)
        assertEquals(40.0, parseCsvFoodAmountGrams("40 g", CsvUnit.OUNCES)!!, 1e-9)
    }

    @Test
    fun `a serving that is not a weight costs the food, it is never read as grams`() {
        listOf("1 cup", "1 cup (240 g)", "1/2", "medium").forEach { cell ->
            val conversion = convert("Rice", cell, "200", "")

            assertNull(cell, conversion.food)
            val diagnostic = conversion.diagnostics.single()
            assertEquals(CsvImportDiagnosticReason.FOOD_AMOUNT_NOT_A_WEIGHT, diagnostic.reason)
            assertEquals(1, diagnostic.columnIndex)
        }
        assertEquals(
            CsvImportDiagnosticReason.OUT_OF_RANGE,
            convert("Rice", "0", "200", "").diagnostics.single().reason,
        )
    }

    @Test
    fun `a row that states no amount takes the default one`() {
        val mapping = FoodListMapping.copy(defaultFoodAmountGrams = 30.0)

        assertEquals(30.0, convert("Rice", "", "200", "", mapping = mapping).food!!.amountGrams, 0.0)

        val withoutColumn = mapping.withColumn(CsvColumnMapping(columnIndex = 1))
        assertEquals(30.0, convert("Rice", "55", "200", "", mapping = withoutColumn).food!!.amountGrams, 0.0)
    }

    @Test
    fun `a nameless row is rejected, a row without nutrients is nothing to import`() {
        assertEquals(
            CsvImportDiagnosticReason.MISSING_FOOD_NAME,
            convert("", "40", "150", "").diagnostics.single().reason,
        )

        val water = convert("Water", "250", "0", "")
        assertNull(water.food)
        assertTrue(water.diagnostics.isEmpty())
    }

    @Test
    fun `a bad nutrient costs only itself`() {
        val conversion = convert("Soup", "300", "180", "lots")

        assertEquals(setOf(NutritionNutrient.ENERGY), conversion.food!!.nutrientValues.keys)
        assertEquals(CsvImportDiagnosticReason.UNPARSABLE_NUMBER, conversion.diagnostics.single().reason)
    }

    @Test
    fun `a corrected food keeps its id, and two that share a name get one each`() {
        val first = convert("Bread", "40", "100", "").food!!
        val corrected = convert("bread", "45", "110", "").food!!
        assertEquals(first.id, corrected.id)

        val identities = CsvFoodIdentities()
        val white = convert("Bread", "40", "100", "", identities = identities).food!!
        val rye = convert("Bread", "40", "90", "", identities = identities).food!!
        val whiteAgain = convert("Bread", "40", "100", "", identities = identities).food!!
        assertNotEquals(white.id, rye.id)
        assertEquals(white.id, whiteAgain.id)
    }

    @Test
    fun `saved foods need a name and a nutrient, not a date`() {
        assertTrue(validateCsvMapping(FoodListMapping, emptyList()).isEmpty())
        assertTrue(FoodListMapping.requiredWritePermissions.isEmpty())

        val nothingMapped = FoodListMapping.copy(columns = List(4) { CsvColumnMapping(columnIndex = it) })
        assertEquals(
            listOf(CsvMappingIssue.NO_FOOD_NAME_COLUMN, CsvMappingIssue.NO_NUTRIENT_COLUMNS),
            validateCsvMapping(nothingMapped, emptyList()),
        )
        listOf(null, 0.0, 10_001.0).forEach { grams ->
            assertEquals(
                listOf(CsvMappingIssue.INVALID_DEFAULT_FOOD_AMOUNT),
                validateCsvMapping(FoodListMapping.copy(defaultFoodAmountGrams = grams), emptyList()),
            )
        }
    }

    @Test
    fun `a run saves every batch to the catalog, and a second run updates the same foods`() = runTest {
        val catalog = InMemoryFoods()
        val rows = CSV_WRITE_BATCH_SIZE + 5
        val csv = buildString {
            append("Food,Amount,Energy,Sodium\n")
            repeat(rows) { append("Food $it,40 g,${100 + it},5\n") }
            // The same food listed twice is one food.
            append("Food 0,40 g,100,5\n")
        }

        val first = run(csv, catalog)
        assertEquals(CsvImportOutcome.COMPLETED, first.outcome)
        assertEquals(rows, catalog.foods.size)
        assertEquals(2, catalog.batches)
        assertEquals(rows, first.progress.written)
        assertEquals(0, first.progress.alreadyPresent)
        assertEquals(rows + 1, first.progress.rowsImported)

        val second = run(csv, catalog)
        assertEquals(rows, catalog.foods.size)
        assertEquals(rows, second.progress.alreadyPresent)
    }

    /** Health Connect and the activity repository are strict mocks: a call to either fails the run. */
    private suspend fun run(csv: String, catalog: FoodRepository): CsvImportResult =
        CsvImportService(mockk(), mockk(), mockk(), catalog).run(
            source = CsvInputSource { ByteArrayInputStream(csv.toByteArray()) },
            totalBytes = csv.length.toLong(),
            dialect = CsvDialect(fieldDelimiter = ",", eol = "\n"),
            plan = CsvImportPlan.Columns(FoodListMapping),
        )
}
