package tech.mmarca.openvitals.features.imports.csv

import java.util.Locale
import tech.mmarca.openvitals.core.privacy.PrivacyRedactor
import tech.mmarca.openvitals.data.repository.contract.FoodRepository
import tech.mmarca.openvitals.domain.model.CustomFood
import tech.mmarca.openvitals.domain.model.NutritionNutrient
import tech.mmarca.openvitals.features.manualentry.food.CustomFoodInput
import tech.mmarca.openvitals.features.manualentry.food.GramsPerOunce
import tech.mmarca.openvitals.features.manualentry.food.isValidFoodAmountGrams
import tech.mmarca.openvitals.features.manualentry.food.toCustomFood

/**
 * Saved foods in the CSV importer: a row is a food for the catalog of the Log
 * food screen, with no date and no Health Connect record. Pure, like the row
 * converter, except [CsvFoodWriter].
 */

/** The amount a row's nutrients are for when neither the row nor the user says: what labels print. */
const val CSV_DEFAULT_FOOD_AMOUNT_GRAMS = 100.0

private const val GramsPerKilogram = 1_000.0
private const val GramsPerPound = 453.59237

/** The units a food amount column can be written in. The first is the default. */
val CsvFoodAmountInterpretations: List<CsvValueInterpretation> =
    listOf(CsvDirectValue(CsvUnit.GRAMS), CsvDirectValue(CsvUnit.OUNCES))

/** The food amount's interpretation for a unit read off its header, or null. */
fun csvFoodAmountInterpretationForUnit(unit: CsvUnit): CsvValueInterpretation? =
    CsvDirectValue(unit).takeIf { it in CsvFoodAmountInterpretations }

/** Units a cell can state beside its number, in grams. The catalog holds grams only, so a millilitre counts as one. */
private val StatedFoodUnits: Map<String, Double> = buildMap {
    listOf("g", "gr", "gram", "grams", "г", "гр", "克", "ml", "мл").forEach { put(it, 1.0) }
    listOf("kg", "кг").forEach { put(it, GramsPerKilogram) }
    listOf("oz", "ounce", "ounces").forEach { put(it, GramsPerOunce) }
    listOf("lb", "lbs").forEach { put(it, GramsPerPound) }
}

/** One number, then at most one word. */
private val FoodAmountCellRegex = Regex("""^([\d.,\s\u00A0\u202F]+)(\p{L}*)\.?$""")

/**
 * A food amount cell in grams, or null when it cannot be told. A unit in the
 * cell wins over [columnUnit]. "1 cup" is null rather than one gram, and so is
 * "1 cup (240 g)": a wrong amount would scale every portion logged from it.
 */
internal fun parseCsvFoodAmountGrams(text: String, columnUnit: CsvUnit): Double? {
    val (number, statedUnit) = FoodAmountCellRegex.find(text.trim())?.destructured ?: return null
    val gramsPerUnit = when {
        statedUnit.isNotEmpty() -> StatedFoodUnits[statedUnit.lowercase(Locale.ROOT)]
        columnUnit == CsvUnit.OUNCES -> GramsPerOunce
        else -> 1.0
    } ?: return null
    return parseCsvNumber(number)?.let { it * gramsPerUnit }
}

/** Why a saved-foods mapping cannot run. A name and one nutrient are all it needs. */
internal fun validateCsvFoodMapping(mapping: CsvImportMapping): List<CsvMappingIssue> = buildList {
    when (mapping.columns.count { it.isFoodName }) {
        0 -> add(CsvMappingIssue.NO_FOOD_NAME_COLUMN)
        1 -> Unit
        else -> add(CsvMappingIssue.MULTIPLE_FOOD_NAME_COLUMNS)
    }
    val nutrients = mapping.nutrientColumns.map { it.nutrient }
    if (nutrients.isEmpty()) add(CsvMappingIssue.NO_NUTRIENT_COLUMNS)
    if (nutrients.size != nutrients.toSet().size || mapping.columns.count { it.isFoodAmount } > 1) {
        add(CsvMappingIssue.DUPLICATE_METRIC)
    }
    if (mapping.defaultFoodAmountGrams?.let(::isValidFoodAmountGrams) != true) {
        add(CsvMappingIssue.INVALID_DEFAULT_FOOD_AMOUNT)
    }
}

/**
 * Names one run's foods. The id comes from the food's name, so importing a
 * corrected file again updates the same foods. Two foods of one name that
 * differ, such as two brands, are its first and second; a repeated row is the
 * same food.
 */
class CsvFoodIdentities {
    private val contentsByName = mutableMapOf<String, MutableList<Pair<Double, Map<NutritionNutrient, Double>>>>()

    fun idFor(name: String, amountGrams: Double, nutrients: Map<NutritionNutrient, Double>): String {
        val key = name.trim().lowercase(Locale.ROOT)
        val known = contentsByName.getOrPut(key) { mutableListOf() }
        val content = amountGrams to nutrients
        val occurrence = known.indexOf(content).takeIf { it >= 0 } ?: known.size.also { known += content }
        return "csv_food_" + csvStableDigest(if (occurrence == 0) "food|$key" else "food|$key|$occurrence")
    }
}

/**
 * The food [row] describes. A row with no nutrient above zero makes none and
 * is not an error. A missing name or an unreadable amount costs the food; a
 * bad nutrient only that nutrient.
 */
internal fun convertCsvFoodRow(
    row: CsvRow,
    mapping: CsvImportMapping,
    identities: CsvFoodIdentities,
): CsvRowConversion {
    val nameColumn = mapping.foodNameColumn ?: return CsvRowConversion()
    if (!mapping.importsAnything) return CsvRowConversion()
    // The amount column is not counted: without its cell the food takes the default amount.
    csvTooFewFields(row, mapping.nutrientColumns + nameColumn)?.let { return it }

    val diagnostics = mutableListOf<CsvImportDiagnostic>()
    fun rejected(reason: CsvImportDiagnosticReason, columnIndex: Int?, detail: String? = null): CsvRowConversion {
        diagnostics += CsvImportDiagnostic(row.rowNumber, reason, columnIndex, detail)
        return CsvRowConversion(diagnostics = diagnostics)
    }

    val nutrients = readCsvNutrients(row, mapping.nutrientColumns, diagnostics)
    if (nutrients.isEmpty()) return CsvRowConversion(diagnostics = diagnostics)
    val name = row.cell(nameColumn.columnIndex)
        ?: return rejected(CsvImportDiagnosticReason.MISSING_FOOD_NAME, nameColumn.columnIndex)

    val amountColumn = mapping.foodAmountColumn
    val amountText = amountColumn?.let { row.cell(it.columnIndex) }
    val amountGrams = if (amountText == null) {
        mapping.defaultFoodAmountGrams
    } else {
        val unit = (amountColumn.effectiveInterpretation as? CsvDirectValue)?.unit ?: CsvUnit.GRAMS
        parseCsvFoodAmountGrams(amountText, unit) ?: return rejected(
            CsvImportDiagnosticReason.FOOD_AMOUNT_NOT_A_WEIGHT,
            amountColumn.columnIndex,
            PrivacyRedactor.shapeOf(amountText),
        )
    }
    if (amountGrams == null || !isValidFoodAmountGrams(amountGrams)) {
        return rejected(CsvImportDiagnosticReason.OUT_OF_RANGE, amountColumn?.columnIndex)
    }

    val food = CustomFoodInput(name = name, amountGrams = amountGrams, nutrientValues = nutrients)
        .toCustomFood(id = identities.idFor(name, amountGrams, nutrients))
    return CsvRowConversion(diagnostics = diagnostics, food = food)
}

/** The foods the sampled [rows] become, through the import path, for the confirm step. */
internal fun previewFoods(rows: List<List<String>>, mapping: CsvImportMapping): List<CustomFood> {
    val identities = CsvFoodIdentities()
    return rows.mapIndexedNotNull { index, fields ->
        // +2: 1-based, and past the header row.
        convertCsvFoodRow(CsvRow(rowNumber = index + 2, fields = fields), mapping, identities).food
    }
}

/** Saves the foods a run converts, in batches. Room, not Health Connect: no permission, no rate limit. */
internal class CsvFoodWriter(private val foodRepository: FoodRepository) {
    private val pending = mutableListOf<CustomFood>()

    /** A file that repeats a row would save the food twice and count it as replaced. */
    private val seenIds = mutableSetOf<String>()

    val isFull: Boolean get() = pending.size >= CSV_WRITE_BATCH_SIZE

    fun add(food: CustomFood) {
        if (seenIds.add(food.id)) pending += food
    }

    suspend fun flush(): FlushOutcome {
        if (pending.isEmpty()) return FlushOutcome()
        val batch = pending.toList()
        pending.clear()
        return FlushOutcome(written = batch.size, alreadyPresent = foodRepository.importCustomFoods(batch))
    }
}
