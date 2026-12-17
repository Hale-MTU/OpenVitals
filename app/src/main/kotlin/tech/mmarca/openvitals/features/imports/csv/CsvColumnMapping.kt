package tech.mmarca.openvitals.features.imports.csv

import tech.mmarca.openvitals.domain.model.NutritionNutrient

/** What the user decided each column means, and whether that is usable. Pure values. */

/** Where the rows of a mapped file go. */
enum class CsvImportTarget {
    /** Each row is something measured, slept or eaten at a time: Health Connect records. */
    HEALTH_CONNECT,

    /** Each row is a food for the catalog of the Log food screen. No date, and nothing is logged. */
    SAVED_FOODS,
    ;

    /** The roles a column can have under this target. */
    val roles: Set<CsvColumnRole>
        get() = when (this) {
            HEALTH_CONNECT -> CsvColumnRole.entries.toSet() - CsvColumnRole.FOOD_AMOUNT
            SAVED_FOODS -> setOf(
                CsvColumnRole.IGNORE,
                CsvColumnRole.FOOD_NAME,
                CsvColumnRole.FOOD_AMOUNT,
                CsvColumnRole.NUTRIENT,
            )
        }
}

/** What a column is used for. */
enum class CsvColumnRole {
    /** Not imported. The default. */
    IGNORE,

    /** The measurement's date and time; for an interval metric, its start. */
    TIMESTAMP,

    /** Where an interval metric's span ends. Optional: a missing end means one minute. */
    END_TIMESTAMP,

    /** A body metric. */
    METRIC,

    /** One nutrient of the row's food. Every nutrient column of a row makes one nutrition record. */
    NUTRIENT,

    /** The name of the row's food. Optional; read only when nutrient columns are mapped. */
    FOOD_NAME,

    /** The amount the row's nutrients are for. Saved foods only; optional, a blank one takes the default. */
    FOOD_AMOUNT,

    /** One part of the row's blood pressure reading. A row's systolic and diastolic columns make one record. */
    BLOOD_PRESSURE,

    /** One part of the row's sleep session. A row's sleep columns make one record, starting at its date and time. */
    SLEEP,
}

/** One column's assignment. */
data class CsvColumnMapping(
    val columnIndex: Int,
    val role: CsvColumnRole = CsvColumnRole.IGNORE,
    /** Set only when [role] is [CsvColumnRole.METRIC]. */
    val metric: CsvImportMetric? = null,
    /** How this column's number becomes the canonical value. METRIC, NUTRIENT, FOOD_AMOUNT and a SLEEP duration only. */
    val interpretation: CsvValueInterpretation? = null,
    /** Set only when [role] is [CsvColumnRole.NUTRIENT]. */
    val nutrient: NutritionNutrient? = null,
    /** Set only when [role] is [CsvColumnRole.BLOOD_PRESSURE]. */
    val bloodPressurePart: CsvBloodPressurePart? = null,
    /** Set only when [role] is [CsvColumnRole.SLEEP]. */
    val sleepPart: CsvSleepPart? = null,
) {
    val isMetric: Boolean get() = role == CsvColumnRole.METRIC && metric != null

    val isNutrient: Boolean get() = role == CsvColumnRole.NUTRIENT && nutrient != null

    val isBloodPressure: Boolean get() = role == CsvColumnRole.BLOOD_PRESSURE && bloodPressurePart != null

    val isSleep: Boolean get() = role == CsvColumnRole.SLEEP && sleepPart != null

    val isTimestamp: Boolean get() = role == CsvColumnRole.TIMESTAMP

    val isEndTimestamp: Boolean get() = role == CsvColumnRole.END_TIMESTAMP

    val isFoodName: Boolean get() = role == CsvColumnRole.FOOD_NAME

    val isFoodAmount: Boolean get() = role == CsvColumnRole.FOOD_AMOUNT

    /** The interpretation to use, falling back to the metric's, nutrient's, food amount's or sleep duration's default. */
    val effectiveInterpretation: CsvValueInterpretation?
        get() {
            if (isNutrient) return interpretation ?: csvNutrientDefaultInterpretation(nutrient!!)
            if (isFoodAmount) return interpretation ?: CsvFoodAmountInterpretations.first()
            if (isSleep) return interpretation ?: csvSleepInterpretations(sleepPart!!)?.first()
            val selected = metric ?: return null
            return interpretation ?: CsvMetricCatalog[selected]?.defaultInterpretation
        }
}

/** The complete decision: every column, plus how to read the timestamps and blood pressure words. */
data class CsvImportMapping(
    val columns: List<CsvColumnMapping>,
    val dateTime: CsvDateTimeSettings = CsvDateTimeSettings(),
    val bloodPressure: CsvBloodPressureSettings = CsvBloodPressureSettings(),
    val target: CsvImportTarget = CsvImportTarget.HEALTH_CONNECT,
    /** The amount of a saved food whose row states none. Null while the field holds no number. */
    val defaultFoodAmountGrams: Double? = CSV_DEFAULT_FOOD_AMOUNT_GRAMS,
) {
    /** Every column mapped to a metric, in column order. */
    val metricColumns: List<CsvColumnMapping> get() = columns.filter { it.isMetric }

    /** Every column mapped to a nutrient, in column order. */
    val nutrientColumns: List<CsvColumnMapping> get() = columns.filter { it.isNutrient }

    /** Every column mapped to a part of the blood pressure reading, in column order. */
    val bloodPressureColumns: List<CsvColumnMapping> get() = columns.filter { it.isBloodPressure }

    /** Every column mapped to a part of the sleep session, in column order. */
    val sleepColumns: List<CsvColumnMapping> get() = columns.filter { it.isSleep }

    /** Whether any column produces a record: a metric, a nutrient, a blood pressure part, or a sleep part. For saved foods, a nutrient. */
    val importsAnything: Boolean
        get() = metricColumns.isNotEmpty() || nutrientColumns.isNotEmpty() || bloodPressureColumns.isNotEmpty() ||
            sleepColumns.isNotEmpty()

    /** The most records one row can make: one per metric, one food, one blood pressure reading, one sleep session. */
    val recordsPerRow: Int
        get() = metricColumns.size +
            (if (nutrientColumns.isNotEmpty()) 1 else 0) +
            (if (bloodPressureColumns.isNotEmpty()) 1 else 0) +
            (if (sleepColumns.isNotEmpty()) 1 else 0)

    /** The column holding [part], or null when none does. */
    fun bloodPressureColumn(part: CsvBloodPressurePart): CsvColumnMapping? =
        bloodPressureColumns.firstOrNull { it.bloodPressurePart == part }

    /** The column holding [part], or null when none does. */
    fun sleepColumn(part: CsvSleepPart): CsvColumnMapping? =
        sleepColumns.firstOrNull { it.sleepPart == part }

    /** The single food-name column, or null when none or several are set. */
    val foodNameColumn: CsvColumnMapping?
        get() = columns.filter { it.isFoodName }.singleOrNull()

    /** The single food-amount column, or null when none or several are set. */
    val foodAmountColumn: CsvColumnMapping?
        get() = columns.filter { it.isFoodAmount }.singleOrNull()

    /** The single timestamp column, or null when none or several are set. */
    val timestampColumn: CsvColumnMapping?
        get() = columns.filter { it.isTimestamp }.singleOrNull()

    /** The single end-timestamp column, or null when none or several are set. */
    val endTimestampColumn: CsvColumnMapping?
        get() = columns.filter { it.isEndTimestamp }.singleOrNull()

    /** The column supplying body weight, which a mass-share derivation needs. */
    val weightColumn: CsvColumnMapping?
        get() = metricColumns.firstOrNull { it.metric == CsvImportMetric.WEIGHT }

    /** Whether any mapped metric derives its value from the row's weight. */
    val needsWeightColumn: Boolean
        get() = metricColumns.any { it.effectiveInterpretation?.needsRowWeight == true }

    /** The write permissions this mapping needs: only the metrics in use, nutrition, blood pressure and sleep. Saved foods need none. */
    val requiredWritePermissions: Set<String>
        get() = metricColumns.mapNotNullTo(mutableSetOf()) { column ->
            column.metric?.let { CsvMetricCatalog[it]?.writePermission }
        }.apply {
            if (nutrientColumns.isNotEmpty() && target == CsvImportTarget.HEALTH_CONNECT) add(CsvNutritionWritePermission)
            if (bloodPressureColumns.isNotEmpty()) add(CsvBloodPressureWritePermission)
            if (sleepColumns.isNotEmpty()) add(CsvSleepWritePermission)
        }

    /** Replaces the mapping for one column. */
    fun withColumn(column: CsvColumnMapping): CsvImportMapping = copy(
        columns = columns.map { existing ->
            if (existing.columnIndex == column.columnIndex) column else existing
        },
    )

    /**
     * The same columns under [target]. A role [target] does not have is dropped, and a column without
     * a role takes back the one [initial] guessed, so the date is found again on the way back.
     */
    fun withTarget(target: CsvImportTarget, initial: CsvImportMapping): CsvImportMapping = copy(
        target = target,
        columns = columns.map { column ->
            listOfNotNull(column, initial.columns.firstOrNull { it.columnIndex == column.columnIndex })
                .firstOrNull { it.role != CsvColumnRole.IGNORE && it.role in target.roles }
                ?: CsvColumnMapping(columnIndex = column.columnIndex)
        },
    )
}

/** Why a mapping cannot be imported yet. Each maps to one string resource. */
enum class CsvMappingIssue {
    /** Nothing says when the measurements happened. */
    NO_TIMESTAMP_COLUMN,

    /** More than one column claims to be the timestamp. */
    MULTIPLE_TIMESTAMP_COLUMNS,

    /** Nothing to import. */
    NO_METRIC_COLUMNS,

    /** Two columns map to the same metric, nutrient, blood pressure part or sleep part, so one would overwrite the other. */
    DUPLICATE_METRIC,

    /** More than one column claims to be the interval end. */
    MULTIPLE_END_TIMESTAMP_COLUMNS,

    /** More than one column claims to be the food name. */
    MULTIPLE_FOOD_NAME_COLUMNS,

    /** Saved foods: nothing names the foods. */
    NO_FOOD_NAME_COLUMN,

    /** Saved foods: a food needs a nutrient, or a portion of it would have nothing to log. */
    NO_NUTRIENT_COLUMNS,

    /** Saved foods: the default amount is blank, or not one a food can have. */
    INVALID_DEFAULT_FOOD_AMOUNT,

    /** A blood pressure column is mapped without both a systolic and a diastolic one. */
    BLOOD_PRESSURE_NEEDS_SYSTOLIC_AND_DIASTOLIC,

    /** A sleep column is mapped without a Woke up or a Time in bed one, so no session has an end. */
    SLEEP_NEEDS_END,

    /** Body fat is given as a mass but no weight column is mapped to divide by. */
    MASS_SHARE_NEEDS_WEIGHT_COLUMN,

    /** The chosen timestamp format parses none of the sampled rows. */
    TIMESTAMP_FORMAT_MATCHES_NO_SAMPLE_ROW,

    /** Day-first and month-first both fit; the user has to say which. */
    AMBIGUOUS_DAY_MONTH_ORDER,
}

/** Checks [mapping] against [sample] rows, returning every reason it cannot run. */
fun validateCsvMapping(
    mapping: CsvImportMapping,
    sample: List<List<String>>,
): List<CsvMappingIssue> {
    if (mapping.target == CsvImportTarget.SAVED_FOODS) return validateCsvFoodMapping(mapping)

    val issues = mutableListOf<CsvMappingIssue>()

    val timestamps = mapping.columns.filter { it.isTimestamp }
    if (timestamps.isEmpty()) {
        issues += CsvMappingIssue.NO_TIMESTAMP_COLUMN
    } else if (timestamps.size > 1) {
        issues += CsvMappingIssue.MULTIPLE_TIMESTAMP_COLUMNS
    }

    if (!mapping.importsAnything) {
        issues += CsvMappingIssue.NO_METRIC_COLUMNS
    }

    val metrics = mapping.metricColumns.map { it.metric }
    val nutrients = mapping.nutrientColumns.map { it.nutrient }
    val bloodPressureParts = mapping.bloodPressureColumns.map { it.bloodPressurePart }
    val sleepParts = mapping.sleepColumns.map { it.sleepPart }
    if (metrics.size != metrics.toSet().size ||
        nutrients.size != nutrients.toSet().size ||
        bloodPressureParts.size != bloodPressureParts.toSet().size ||
        sleepParts.size != sleepParts.toSet().size
    ) {
        issues += CsvMappingIssue.DUPLICATE_METRIC
    }

    if (bloodPressureParts.isNotEmpty() &&
        !bloodPressureParts.containsAll(listOf(CsvBloodPressurePart.SYSTOLIC, CsvBloodPressurePart.DIASTOLIC))
    ) {
        issues += CsvMappingIssue.BLOOD_PRESSURE_NEEDS_SYSTOLIC_AND_DIASTOLIC
    }

    if (sleepParts.isNotEmpty() && sleepParts.none { it?.isSpan == true }) {
        issues += CsvMappingIssue.SLEEP_NEEDS_END
    }

    if (mapping.columns.count { it.isFoodName } > 1) {
        issues += CsvMappingIssue.MULTIPLE_FOOD_NAME_COLUMNS
    }

    // Asked of the interpretation, not the metric: only a mass needs a weight column.
    if (mapping.needsWeightColumn && mapping.weightColumn == null) {
        issues += CsvMappingIssue.MASS_SHARE_NEEDS_WEIGHT_COLUMN
    }

    // No issue for an interval metric without an end column: one-minute spans.
    val endTimestamps = mapping.columns.filter { it.isEndTimestamp }
    if (endTimestamps.size > 1) {
        issues += CsvMappingIssue.MULTIPLE_END_TIMESTAMP_COLUMNS
    }

    if (timestamps.size == 1 && sample.isNotEmpty()) {
        val index = timestamps.single().columnIndex
        val values = sample.mapNotNull { row ->
            row.getOrNull(index)?.trim()?.takeIf { it.isNotEmpty() }
        }
        if (values.isNotEmpty()) {
            val parsed = values.count {
                parseCsvWallClock(it, mapping.dateTime.format, mapping.dateTime.customPattern) != null
            }
            if (parsed == 0) {
                issues += CsvMappingIssue.TIMESTAMP_FORMAT_MATCHES_NO_SAMPLE_ROW
            } else if (mapping.dateTime.format == CsvDateTimeFormat.AUTO &&
                detectCsvDateTimeFormat(values).ambiguousDayMonth
            ) {
                // Only while the format is AUTO; a chosen order answers the question.
                issues += CsvMappingIssue.AMBIGUOUS_DAY_MONTH_ORDER
            }
        }
    }

    // The end and Woke up columns use the same settings; the day/month question is asked once.
    val endColumns = listOfNotNull(
        endTimestamps.singleOrNull(),
        mapping.sleepColumns.singleOrNull { it.sleepPart == CsvSleepPart.WOKE_UP },
    )
    if (sample.isNotEmpty() && endColumns.any { column -> sampleMatchesNoRow(column.columnIndex, mapping, sample) } &&
        CsvMappingIssue.TIMESTAMP_FORMAT_MATCHES_NO_SAMPLE_ROW !in issues
    ) {
        issues += CsvMappingIssue.TIMESTAMP_FORMAT_MATCHES_NO_SAMPLE_ROW
    }

    return issues
}

/** Whether column [index] holds something in [sample] and the chosen format reads none of it as a date. */
private fun sampleMatchesNoRow(index: Int, mapping: CsvImportMapping, sample: List<List<String>>): Boolean {
    val values = sample.mapNotNull { row ->
        row.getOrNull(index)?.trim()?.takeIf { it.isNotEmpty() }
    }
    return values.isNotEmpty() &&
        values.none { parseCsvWallClock(it, mapping.dateTime.format, mapping.dateTime.customPattern) != null }
}

/**
 * A starting mapping: everything ignored except the first column that
 * parses as a date. Metrics are never guessed from header text.
 */
fun initialCsvMapping(
    headerRow: List<String>,
    sample: List<List<String>>,
): CsvImportMapping {
    var timestampIndex = -1
    for (index in headerRow.indices) {
        val values = sample.mapNotNull { row ->
            row.getOrNull(index)?.trim()?.takeIf { it.isNotEmpty() }
        }
        if (values.isEmpty()) continue
        val detection = detectCsvDateTimeFormat(values)
        if (detection.matchedRows == detection.totalRows) {
            timestampIndex = index
            break
        }
    }

    return CsvImportMapping(
        columns = headerRow.indices.map { index ->
            CsvColumnMapping(
                columnIndex = index,
                role = if (index == timestampIndex) CsvColumnRole.TIMESTAMP else CsvColumnRole.IGNORE,
            )
        },
    )
}
