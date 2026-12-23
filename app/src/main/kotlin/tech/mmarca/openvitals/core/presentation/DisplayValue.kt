package tech.mmarca.openvitals.core.presentation

data class DisplayValue(
    val value: String,
    val unit: String,
) {
    val text: String get() = value.withUnit(unit)
}

/** U+2212, as wide as a plus. A hyphen is for words. */
const val MinusSign = "−"

/** "53–109 bpm": an en dash, and the unit once. */
fun rangeText(min: DisplayValue, max: DisplayValue): String =
    if (min.unit == max.unit) "${min.value}–${max.value}".withUnit(max.unit) else "${min.text} – ${max.text}"

/** A percent sign touches its number; every other unit stands apart from it. */
private fun String.withUnit(unit: String): String = when {
    unit.isBlank() -> this
    unit == "%" -> "$this%"
    else -> "$this $unit"
}
