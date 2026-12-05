package tech.mmarca.openvitals.data.mirror.codec

import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Mass

// A meal has 42 nutrients and most meals carry a handful. One bit says which are there, then
// only those are written: masses in grams, the two energies in calories.

/**
 * The nutrients in stored order. A nutrient's place is its bit, so a new one goes at the end and
 * none is ever moved.
 */
private fun NutritionRecord.nutrientValues(): Array<Double?> = arrayOf(
    biotin?.inGrams,
    caffeine?.inGrams,
    calcium?.inGrams,
    energy?.inCalories,
    energyFromFat?.inCalories,
    chloride?.inGrams,
    cholesterol?.inGrams,
    chromium?.inGrams,
    copper?.inGrams,
    dietaryFiber?.inGrams,
    folate?.inGrams,
    folicAcid?.inGrams,
    iodine?.inGrams,
    iron?.inGrams,
    magnesium?.inGrams,
    manganese?.inGrams,
    molybdenum?.inGrams,
    monounsaturatedFat?.inGrams,
    niacin?.inGrams,
    pantothenicAcid?.inGrams,
    phosphorus?.inGrams,
    polyunsaturatedFat?.inGrams,
    potassium?.inGrams,
    protein?.inGrams,
    riboflavin?.inGrams,
    saturatedFat?.inGrams,
    selenium?.inGrams,
    sodium?.inGrams,
    sugar?.inGrams,
    thiamin?.inGrams,
    totalCarbohydrate?.inGrams,
    totalFat?.inGrams,
    transFat?.inGrams,
    unsaturatedFat?.inGrams,
    vitaminA?.inGrams,
    vitaminB12?.inGrams,
    vitaminB6?.inGrams,
    vitaminC?.inGrams,
    vitaminD?.inGrams,
    vitaminE?.inGrams,
    vitaminK?.inGrams,
    zinc?.inGrams,
)

internal const val NutrientCount = 42

internal fun BinaryWriter.nutrition(record: NutritionRecord) {
    nullableString(record.name)
    int(record.mealType)
    val values = record.nutrientValues()
    check(values.size == NutrientCount) { "nutrient list is ${values.size} long" }
    var present = 0L
    values.forEachIndexed { index, value -> if (value != null) present = present or (1L shl index) }
    unsigned(present)
    values.forEach { value -> if (value != null) double(value) }
}

internal fun BinaryReader.nutritionRecord(frame: RecordFrame): NutritionRecord {
    val name = nullableString()
    val mealType = int()
    val present = unsigned()
    val values = Array(NutrientCount) { index -> if (present and (1L shl index) != 0L) double() else null }
    fun mass(index: Int): Mass? = values[index]?.let(Mass::grams)
    fun energy(index: Int): Energy? = values[index]?.let(Energy::calories)
    return NutritionRecord(
        startTime = frame.start,
        startZoneOffset = frame.startOffset,
        endTime = frame.end,
        endZoneOffset = frame.endOffset,
        metadata = frame.metadata,
        biotin = mass(0),
        caffeine = mass(1),
        calcium = mass(2),
        energy = energy(3),
        energyFromFat = energy(4),
        chloride = mass(5),
        cholesterol = mass(6),
        chromium = mass(7),
        copper = mass(8),
        dietaryFiber = mass(9),
        folate = mass(10),
        folicAcid = mass(11),
        iodine = mass(12),
        iron = mass(13),
        magnesium = mass(14),
        manganese = mass(15),
        molybdenum = mass(16),
        monounsaturatedFat = mass(17),
        niacin = mass(18),
        pantothenicAcid = mass(19),
        phosphorus = mass(20),
        polyunsaturatedFat = mass(21),
        potassium = mass(22),
        protein = mass(23),
        riboflavin = mass(24),
        saturatedFat = mass(25),
        selenium = mass(26),
        sodium = mass(27),
        sugar = mass(28),
        thiamin = mass(29),
        totalCarbohydrate = mass(30),
        totalFat = mass(31),
        transFat = mass(32),
        unsaturatedFat = mass(33),
        vitaminA = mass(34),
        vitaminB12 = mass(35),
        vitaminB6 = mass(36),
        vitaminC = mass(37),
        vitaminD = mass(38),
        vitaminE = mass(39),
        vitaminK = mass(40),
        zinc = mass(41),
        name = name,
        mealType = mealType,
    )
}
