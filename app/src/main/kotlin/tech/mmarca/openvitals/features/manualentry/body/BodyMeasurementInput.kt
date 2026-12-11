package tech.mmarca.openvitals.features.manualentry.body

import androidx.compose.runtime.Immutable
import java.util.Locale
import tech.mmarca.openvitals.domain.model.BodyMeasurementType
import tech.mmarca.openvitals.domain.model.accepts
import tech.mmarca.openvitals.domain.preferences.UnitSystem

private const val PoundsPerKilogram = 2.2046226218
private const val CentimetersPerInch = 2.54

/** The values the body composition form offers, in the order a body analysis scale shows them. */
val BodyCompositionTypes: List<BodyMeasurementType> = listOf(
    BodyMeasurementType.WEIGHT,
    BodyMeasurementType.BODY_FAT,
    BodyMeasurementType.LEAN_MASS,
    BodyMeasurementType.BODY_WATER_MASS,
    BodyMeasurementType.BONE_MASS,
    BodyMeasurementType.BMR,
)

/**
 * How a percent-capable mass is typed in. Many scales show a share of body weight;
 * Health Connect keeps a mass.
 */
enum class BodyMassInput {
    PERCENT,
    MASS,
}

/** The masses a scale may show as a share of body weight, so the form offers both readings. */
val PercentCapableMassTypes: Set<BodyMeasurementType> = setOf(
    BodyMeasurementType.LEAN_MASS,
    BodyMeasurementType.BODY_WATER_MASS,
    BodyMeasurementType.BONE_MASS,
)

/**
 * The reading [type] opens in. Body water already opened as a percentage; lean and bone
 * mass keep opening as a mass, so a kilo typed there is still a kilo until switched.
 */
internal fun defaultMassInput(type: BodyMeasurementType): BodyMassInput =
    if (type == BodyMeasurementType.BODY_WATER_MASS) BodyMassInput.PERCENT else BodyMassInput.MASS

/**
 * Whether [type] is typed as a percentage on a form with [types]: the mass can be a share,
 * the weight it would be a share of is on the form, and its reading is [BodyMassInput.PERCENT].
 */
internal fun BodyMeasurementType.isPercentInput(
    types: List<BodyMeasurementType>,
    massInputModes: Map<BodyMeasurementType, BodyMassInput>,
): Boolean =
    this in PercentCapableMassTypes &&
        BodyMeasurementType.WEIGHT in types &&
        (massInputModes[this] ?: defaultMassInput(this)) == BodyMassInput.PERCENT

/** The canonical weight typed on the form, or null when it is blank, unparseable or out of range. */
internal fun usableWeightKg(
    inputs: Map<BodyMeasurementType, String>,
    units: BodyEntryUnits,
): Double? =
    inputs[BodyMeasurementType.WEIGHT]
        ?.let { canonicalBodyMeasurementValue(it, BodyMeasurementType.WEIGHT, units.mass) }
        ?.takeIf(BodyMeasurementType.WEIGHT::accepts)

/**
 * Whether a filled percent field still needs the weight: one is typed in percent and no usable
 * weight stands beside it. The needs-weight error and the Weight field's flag are kept (or
 * dropped) together by this one check.
 */
internal fun percentFieldsNeedWeight(
    types: List<BodyMeasurementType>,
    inputs: Map<BodyMeasurementType, String>,
    massInputModes: Map<BodyMeasurementType, BodyMassInput>,
    units: BodyEntryUnits,
): Boolean =
    types.any { it.isPercentInput(types, massInputModes) && inputs[it].orEmpty().isNotBlank() } &&
        usableWeightKg(inputs, units) == null

/** What switching a field's reading does to its typed text. */
internal sealed interface SwitchedMassInput {
    /** Switch, showing this text: the typed number converted, or the blank it already was. */
    data class Switched(val text: String) : SwitchedMassInput

    /** Hold the switch: converting needs the weight beside it, which is missing or unusable. */
    data object NeedsWeight : SwitchedMassInput

    /** Hold the switch: the typed number has no reading in the other unit (out of range, NaN…). */
    data object Unconvertible : SwitchedMassInput
}

/**
 * Switching [type]'s reading to [newMode]. The typed number is converted between a share and a
 * mass of the weight beside it, never reinterpreted as-is and never silently erased: when the
 * conversion cannot be made, the switch is held ([SwitchedMassInput.NeedsWeight] or
 * [SwitchedMassInput.Unconvertible]) so the mode and the text stay as they are.
 */
internal fun switchedMassInput(
    type: BodyMeasurementType,
    newMode: BodyMassInput,
    types: List<BodyMeasurementType>,
    inputs: Map<BodyMeasurementType, String>,
    massInputModes: Map<BodyMeasurementType, BodyMassInput>,
    units: BodyEntryUnits,
): SwitchedMassInput {
    val text = inputs[type].orEmpty()
    if (text.isBlank()) return SwitchedMassInput.Switched(text)
    val currentMode = if (type.isPercentInput(types, massInputModes)) BodyMassInput.PERCENT else BodyMassInput.MASS
    if (newMode == currentMode) return SwitchedMassInput.Switched(text)
    // "NaN" parses as a Double; pasted text like that holds the switch instead of formatting out.
    val value = text.toDecimalOrNull()?.takeIf(Double::isFinite) ?: return SwitchedMassInput.Unconvertible
    val weightKg = usableWeightKg(inputs, units) ?: return SwitchedMassInput.NeedsWeight
    return if (newMode == BodyMassInput.PERCENT) {
        val massKg = canonicalBodyMeasurementValue(text, type, units.mass)
            ?: return SwitchedMassInput.Unconvertible
        val percent = massKg / weightKg * 100.0
        if (percent > 0.0 && percent <= 100.0) {
            SwitchedMassInput.Switched(percent.formatBodyInput())
        } else {
            SwitchedMassInput.Unconvertible
        }
    } else {
        if (value > 0.0 && value <= 100.0) {
            SwitchedMassInput.Switched((weightKg * value / 100.0).toBodyMeasurementInput(type, units.mass))
        } else {
            SwitchedMassInput.Unconvertible
        }
    }
}

private fun Double.formatBodyInput(): String =
    "%.2f"
        .format(Locale.US, this)
        .trimEnd('0')
        .trimEnd('.')

/** The unit systems the form reads and shows values in. Every mass follows the weight setting. */
@Immutable
data class BodyEntryUnits(
    val mass: UnitSystem = UnitSystem.METRIC,
    val height: UnitSystem = UnitSystem.METRIC,
) {
    fun systemFor(type: BodyMeasurementType): UnitSystem =
        if (type == BodyMeasurementType.HEIGHT) height else mass
}

/** What a filled form saves, in the form's order, or why it cannot. */
internal sealed interface BodyEntryValues {
    data class Valid(val values: Map<BodyMeasurementType, Double>) : BodyEntryValues

    data class Invalid(
        val error: BodyMeasurementEntryError,
        val types: Set<BodyMeasurementType>,
    ) : BodyEntryValues
}

/**
 * The canonical values of the filled fields among [types]. Blank fields are skipped. A mass
 * typed as a percentage becomes a mass of the weight typed beside it, never of an older weight.
 * [massInputModes] chooses the reading per type; a type absent from it opens in [defaultMassInput].
 */
internal fun bodyEntryValues(
    types: List<BodyMeasurementType>,
    inputs: Map<BodyMeasurementType, String>,
    massInputModes: Map<BodyMeasurementType, BodyMassInput>,
    units: BodyEntryUnits,
): BodyEntryValues {
    val filled = types.filter { inputs[it].orEmpty().isNotBlank() }
    if (filled.isEmpty()) {
        return BodyEntryValues.Invalid(BodyMeasurementEntryError.NOTHING_TO_SAVE, emptySet())
    }
    val percentTypes = filled.filter { it.isPercentInput(types, massInputModes) }
    val values = linkedMapOf<BodyMeasurementType, Double>()
    val invalid = mutableSetOf<BodyMeasurementType>()
    filled.forEach { type ->
        val input = inputs.getValue(type)
        val value = if (type in percentTypes) {
            input.toDecimalOrNull()?.takeIf { it > 0.0 && it <= 100.0 }
        } else {
            canonicalBodyMeasurementValue(input, type, units.systemFor(type))?.takeIf(type::accepts)
        }
        if (value == null) invalid += type else values[type] = value
    }
    if (invalid.isNotEmpty()) {
        return BodyEntryValues.Invalid(BodyMeasurementEntryError.INVALID_VALUE, invalid)
    }
    val weightKg = values[BodyMeasurementType.WEIGHT]
    if (percentTypes.isNotEmpty()) {
        val percentWeightKg = weightKg
            ?: return BodyEntryValues.Invalid(
                BodyMeasurementEntryError.PERCENT_NEEDS_WEIGHT,
                setOf(BodyMeasurementType.WEIGHT),
            )
        val convertedInvalid = mutableSetOf<BodyMeasurementType>()
        percentTypes.forEach { type ->
            val converted = percentWeightKg * values.getValue(type) / 100.0
            // The share and the weight are each in range, so this holds today; check anyway so
            // a future per-type bound flags the field here instead of failing the write.
            if (type.accepts(converted)) values[type] = converted else convertedInvalid += type
        }
        if (convertedInvalid.isNotEmpty()) {
            return BodyEntryValues.Invalid(BodyMeasurementEntryError.INVALID_VALUE, convertedInvalid)
        }
    }
    // A mass typed above the weight beside it has no reading as a share of that weight: the
    // switch refuses it (over 100%), so Save flags the same fields the same way instead of
    // writing it silently. Both values are canonical kilograms, so imperial compares like
    // with like; with no weight typed there is nothing to compare against.
    if (weightKg != null) {
        val aboveWeight = filled.filter {
            it in PercentCapableMassTypes && it !in percentTypes && values.getValue(it) > weightKg
        }
        if (aboveWeight.isNotEmpty()) {
            return BodyEntryValues.Invalid(BodyMeasurementEntryError.INVALID_VALUE, aboveWeight.toSet())
        }
    }
    return BodyEntryValues.Valid(values)
}

internal fun canonicalBodyMeasurementValue(
    input: String,
    type: BodyMeasurementType,
    unitSystem: UnitSystem,
): Double? {
    val value = input.toDecimalOrNull() ?: return null
    return when (type) {
        BodyMeasurementType.HEIGHT -> if (unitSystem == UnitSystem.IMPERIAL) value * CentimetersPerInch else value
        BodyMeasurementType.BODY_FAT,
        BodyMeasurementType.BMR,
        -> value
        BodyMeasurementType.WEIGHT,
        BodyMeasurementType.LEAN_MASS,
        BodyMeasurementType.BODY_WATER_MASS,
        BodyMeasurementType.BONE_MASS,
        -> if (unitSystem == UnitSystem.IMPERIAL) value / PoundsPerKilogram else value
    }
}

/** A stored value as the form shows it for editing. */
internal fun Double.toBodyMeasurementInput(type: BodyMeasurementType, unitSystem: UnitSystem): String {
    val displayValue = when (type) {
        BodyMeasurementType.HEIGHT -> if (unitSystem == UnitSystem.IMPERIAL) this / CentimetersPerInch else this
        BodyMeasurementType.BODY_FAT,
        BodyMeasurementType.BMR,
        -> this
        BodyMeasurementType.WEIGHT,
        BodyMeasurementType.LEAN_MASS,
        BodyMeasurementType.BODY_WATER_MASS,
        BodyMeasurementType.BONE_MASS,
        -> if (unitSystem == UnitSystem.IMPERIAL) this * PoundsPerKilogram else this
    }
    return displayValue.formatBodyInput()
}

internal fun BodyMeasurementType.inputUnitLabel(unitSystem: UnitSystem): String = when (this) {
    BodyMeasurementType.HEIGHT -> if (unitSystem == UnitSystem.IMPERIAL) "in" else "cm"
    BodyMeasurementType.BODY_FAT -> "%"
    BodyMeasurementType.BMR -> "kcal"
    BodyMeasurementType.WEIGHT,
    BodyMeasurementType.LEAN_MASS,
    BodyMeasurementType.BODY_WATER_MASS,
    BodyMeasurementType.BONE_MASS,
    -> if (unitSystem == UnitSystem.IMPERIAL) "lb" else "kg"
}

private fun String.toDecimalOrNull(): Double? = trim().replace(',', '.').toDoubleOrNull()
