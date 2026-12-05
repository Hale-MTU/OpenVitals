package tech.mmarca.openvitals.domain.medical

import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Writes how a medication is taken as FHIR R4 `Dosage`, over what the record already holds. A
 * form owns the first dosage's text, dose, frequency, days, times, as-needed mark and route, and
 * a period's two ends. Everything else a record carries there stays as it was: a second dosage,
 * a site, a rate, a patient instruction, a coding beside a text the user left alone.
 */
internal object ManualDosageWriter {
    private val FhirTime = DateTimeFormatter.ofPattern("HH:mm:ss")
    private val RepeatFields = listOf("frequency", "period", "periodUnit", "dayOfWeek", "timeOfDay")

    /** The dosage list: [stored] with its first entry saying [text] and [dosage]. Null when nothing is left to say. */
    fun dosages(stored: JsonElement?, text: String?, dosage: ManualDosage): JsonArray? {
        val entries = (stored as? JsonArray).orEmpty()
        val first = entries.firstOrNull() as? JsonObject
        val fields = LinkedHashMap<String, JsonElement>(first.orEmpty())
        fields.set("text", text?.let(::JsonPrimitive))
        fields.set("timing", timing(first?.obj("timing"), dosage))
        // FHIR allows one of the two: a reason the record gives for "as needed" already says it.
        fields.remove("asNeededBoolean")
        if (!dosage.asNeeded) {
            fields.remove("asNeededCodeableConcept")
        } else if ("asNeededCodeableConcept" !in fields) {
            fields["asNeededBoolean"] = JsonPrimitive(true)
        }
        fields.set("route", concept(first?.obj("route"), dosage.route))
        fields.set("doseAndRate", doseAndRate(first?.get("doseAndRate"), dosage))
        val merged = listOfNotNull(JsonObject(fields).takeIf { it.isNotEmpty() }) + entries.drop(1)
        return merged.takeIf { it.isNotEmpty() }?.let(::JsonArray)
    }

    /** [stored] with [start] and [end] as its two ends. A time of day the record gave an unchanged day is kept. */
    fun period(stored: JsonObject?, start: String?, end: String?): JsonObject? {
        val fields = LinkedHashMap<String, JsonElement>(stored.orEmpty())
        fields.set("start", sameDay(stored?.string("start"), start))
        fields.set("end", sameDay(stored?.string("end"), end))
        return JsonObject(fields).takeIf { it.isNotEmpty() }
    }

    /** The list of concepts: [stored] with its first entry saying [text]. Null when nothing is left. */
    fun concepts(stored: JsonElement?, text: String): JsonArray? {
        val entries = (stored as? JsonArray).orEmpty()
        val merged = listOfNotNull(concept(entries.firstOrNull() as? JsonObject, text)) + entries.drop(1)
        return merged.takeIf { it.isNotEmpty() }?.let(::JsonArray)
    }

    /** [stored] while it still reads as [text], so its codings stay; else the text alone. */
    private fun concept(stored: JsonObject?, text: String): JsonObject? {
        val words = text.trim().takeIf { it.isNotEmpty() } ?: return null
        return stored?.takeIf { it.codeableLabel() == words } ?: buildJsonObject { put("text", words) }
    }

    /** The frequency travels with its period and unit: FHIR refuses a period without a unit. */
    private fun timing(stored: JsonObject?, dosage: ManualDosage): JsonObject? {
        val repeat = LinkedHashMap<String, JsonElement>(stored?.obj("repeat").orEmpty())
        RepeatFields.forEach(repeat::remove)
        val length = dosage.periodLength
        dosage.frequencyCount?.takeIf { length != null }?.let { count ->
            repeat["frequency"] = JsonPrimitive(count)
            repeat["period"] = JsonPrimitive(length)
            repeat["periodUnit"] = JsonPrimitive(dosage.periodUnit)
        }
        dosage.daysOfWeek.takeIf { it.isNotEmpty() }?.let { days -> repeat["dayOfWeek"] = JsonArray(days.map(::JsonPrimitive)) }
        dosage.timesOfDay.takeIf { it.isNotEmpty() }?.let { times ->
            repeat["timeOfDay"] = JsonArray(times.map { JsonPrimitive(it.format(FhirTime)) })
        }
        val fields = LinkedHashMap<String, JsonElement>(stored.orEmpty())
        fields.set("repeat", JsonObject(repeat).takeIf { it.isNotEmpty() })
        return JsonObject(fields).takeIf { it.isNotEmpty() }
    }

    /**
     * The first dose is the amount typed, in its unit. A stored quantity keeps its code while the
     * unit reads the same. A dose the record gives as a range stays when no amount is typed.
     */
    private fun doseAndRate(stored: JsonElement?, dosage: ManualDosage): JsonArray? {
        val entries = (stored as? JsonArray).orEmpty()
        val first = entries.firstOrNull() as? JsonObject
        val fields = LinkedHashMap<String, JsonElement>(first.orEmpty())
        val amount = dosage.dose.toDecimalOrNull()
        val unit = dosage.doseUnit.trim().takeIf { it.isNotEmpty() }
        if (amount == null) {
            fields.remove("doseQuantity")
        } else {
            val kept = first?.obj("doseQuantity")?.takeIf { (it.string("unit") ?: it.string("code")) == unit }
            val quantity = LinkedHashMap<String, JsonElement>(kept.orEmpty())
            quantity["value"] = JsonPrimitive(amount)
            if (kept == null) unit?.let { quantity["unit"] = JsonPrimitive(it) }
            fields.remove("doseRange")
            fields["doseQuantity"] = JsonObject(quantity)
        }
        val merged = listOfNotNull(JsonObject(fields).takeIf { it.isNotEmpty() }) + entries.drop(1)
        return merged.takeIf { it.isNotEmpty() }?.let(::JsonArray)
    }

    private fun sameDay(stored: String?, day: String?): JsonElement? =
        day?.let { JsonPrimitive(stored?.takeIf { it.take(day.length) == day } ?: day) }

    private fun MutableMap<String, JsonElement>.set(key: String, value: JsonElement?) {
        if (value == null) remove(key) else put(key, value)
    }
}
