package tech.mmarca.openvitals.features.devicesync.store

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import tech.mmarca.openvitals.data.local.medication.toNutrientJson
import tech.mmarca.openvitals.data.local.medication.toNutrients
import tech.mmarca.openvitals.domain.medication.DoseLog
import tech.mmarca.openvitals.domain.medication.DoseStatus
import tech.mmarca.openvitals.domain.medication.DoseTime
import tech.mmarca.openvitals.domain.medication.Medication
import tech.mmarca.openvitals.domain.medication.MedicationCoding
import tech.mmarca.openvitals.domain.medication.MedicationForm
import tech.mmarca.openvitals.domain.medication.MedicationOrigin
import tech.mmarca.openvitals.domain.medication.MedicationPlan
import tech.mmarca.openvitals.domain.medication.MedicationStrength
import tech.mmarca.openvitals.domain.medication.MedicationSupply
import tech.mmarca.openvitals.domain.medication.ScheduleRule
import tech.mmarca.openvitals.domain.medication.ScheduleVersion

/**
 * A medication with its whole schedule, and a dose log, as the bytes one phone sends another.
 *
 * A decoder returns null for what this build cannot read, and the item is then left alone. For a
 * medication that is all or nothing: one schedule version of a kind this build does not know, or
 * with a number no schedule may have, drops the whole medication. Saving the rest would erase
 * that version here, and the next sync would carry the loss back to the phone that has it.
 * A form this build does not know reads as [MedicationForm.OTHER], which decides nothing.
 * A nutrient it does not know is left out of what the medication holds.
 */
internal object MedicationSyncCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(plan: MedicationPlan): ByteArray = buildJsonObject {
        val medication = plan.medication
        put("id", medication.id)
        put("name", medication.name)
        medication.nickname?.let { put("nickname", it) }
        put("form", medication.form.name)
        medication.strength?.let {
            put("strengthValue", it.value)
            put("strengthUnit", it.unit)
        }
        medication.activeIngredient?.let { put("ingredient", it) }
        put(
            "codings",
            buildJsonArray {
                medication.codings.forEach { coding ->
                    add(
                        buildJsonObject {
                            coding.system?.let { put("system", it) }
                            put("code", coding.code)
                            coding.display?.let { put("display", it) }
                        },
                    )
                }
            },
        )
        put("note", medication.note)
        put(NutrientsKey, medication.nutrients.toNutrientJson())
        put(
            SupplyKey,
            buildJsonObject {
                medication.supply?.let { supply ->
                    put("count", supply.count)
                    put("countedAt", supply.countedAt.toEpochMilli())
                    supply.remindAt?.let { put("remindAt", it) }
                }
            },
        )
        medication.color?.let { put("color", it) }
        put("start", medication.startDate.toString())
        medication.endDate?.let { put("end", it.toString()) }
        medication.archivedAt?.let { put("archivedAt", it.toEpochMilli()) }
        medication.origin?.let { origin ->
            put(
                "origin",
                buildJsonObject {
                    put("uri", origin.sourceUri)
                    put("type", origin.resourceType)
                    put("id", origin.resourceId)
                },
            )
        }
        put("createdAt", medication.createdAt.toEpochMilli())
        put("updatedAt", medication.updatedAt.toEpochMilli())
        medication.deletedAt?.let { put("deletedAt", it.toEpochMilli()) }
        put("versions", buildJsonArray { plan.versions.forEach { add(buildJsonObject { version(it) }) } })
    }.toString().toByteArray(Charsets.UTF_8)

    private fun JsonObjectBuilder.version(version: ScheduleVersion) {
        put("from", version.effectiveFrom.toString())
        version.effectiveTo?.let { put("to", it.toString()) }
        when (val rule = version.rule) {
            ScheduleRule.Daily -> put("kind", Daily)
            is ScheduleRule.Weekdays -> {
                put("kind", Weekdays)
                put("days", buildJsonArray { rule.days.sorted().forEach { add(it.value) } })
            }
            is ScheduleRule.EveryNDays -> {
                put("kind", EveryNDays)
                put("interval", rule.interval)
                put("anchor", rule.anchor.toString())
            }
            is ScheduleRule.Cyclic -> {
                put("kind", Cyclic)
                put("on", rule.daysOn)
                put("off", rule.daysOff)
                put("anchor", rule.anchor.toString())
            }
            ScheduleRule.AsNeeded -> put("kind", AsNeeded)
        }
        version.asNeededQuantity?.let { put("quantity", it) }
        put(
            "times",
            buildJsonArray {
                version.times.forEach { dose ->
                    add(
                        buildJsonObject {
                            put("time", dose.time.toString())
                            put("quantity", dose.quantity)
                        },
                    )
                }
            },
        )
    }

    fun decodePlan(payload: ByteArray): MedicationPlan? = runCatching {
        val root = json.parseToJsonElement(payload.toString(Charsets.UTF_8)).jsonObject
        val strengthValue = root.double("strengthValue")
        val strengthUnit = root.text("strengthUnit")
        val origin = (root["origin"] as? JsonObject)?.let { MedicationOrigin(it.text("uri")!!, it.text("type")!!, it.text("id")!!) }
        val medication = Medication(
            id = root.text("id")!!.also { require(it.isNotBlank()) },
            name = root.text("name")!!,
            startDate = LocalDate.parse(root.text("start")!!),
            createdAt = Instant.ofEpochMilli(root.long("createdAt")!!),
            updatedAt = Instant.ofEpochMilli(root.long("updatedAt")!!),
            nickname = root.text("nickname"),
            form = MedicationForm.entries.firstOrNull { it.name == root.text("form") } ?: MedicationForm.OTHER,
            strength = if (strengthValue != null && strengthUnit != null) MedicationStrength(strengthValue, strengthUnit) else null,
            activeIngredient = root.text("ingredient"),
            codings = (root["codings"] as? JsonArray).orEmpty().map { it.jsonObject }.map { MedicationCoding(it.text("system"), it.text("code")!!, it.text("display")) },
            note = root.text("note").orEmpty(),
            color = root.text("color"),
            endDate = root.text("end")?.let(LocalDate::parse),
            archivedAt = root.long("archivedAt")?.let(Instant::ofEpochMilli),
            origin = origin,
            deletedAt = root.long("deletedAt")?.let(Instant::ofEpochMilli),
            nutrients = (root[NutrientsKey] as? JsonObject).toNutrients(),
            supply = (root[SupplyKey] as? JsonObject)?.let(::supply),
        )
        // Every version or none: see the class comment.
        val versions = (root["versions"] as? JsonArray).orEmpty().map { version(it.jsonObject) ?: return null }
        MedicationPlan(medication, versions.sortedBy { it.effectiveFrom })
    }.getOrNull()

    /** An empty object is a medication nobody keeps count of. A number no supply may have reads as that too. */
    private fun supply(node: JsonObject): MedicationSupply? {
        val count = node.double("count")?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
        val countedAt = node.long("countedAt") ?: return null
        return MedicationSupply(count, Instant.ofEpochMilli(countedAt), node.double("remindAt")?.takeIf { it.isFinite() && it >= 0.0 })
    }

    /**
     * Whether [payload] says what the medication holds. A build from before nutrients sends no
     * such field, and an edit made there must not empty them here.
     */
    fun carriesNutrients(payload: ByteArray): Boolean = carries(payload, NutrientsKey)

    /** The same for what is left of it at home, which a build from before it does not send. */
    fun carriesSupply(payload: ByteArray): Boolean = carries(payload, SupplyKey)

    private fun carries(payload: ByteArray, key: String): Boolean = runCatching {
        key in json.parseToJsonElement(payload.toString(Charsets.UTF_8)).jsonObject
    }.getOrDefault(false)

    private fun version(node: JsonObject): ScheduleVersion? {
        val anchor = node.text("anchor")?.let(LocalDate::parse)
        val rule = when (node.text("kind")) {
            Daily -> ScheduleRule.Daily
            Weekdays -> ScheduleRule.Weekdays(node["days"]!!.jsonArray.map { DayOfWeek.of(it.jsonPrimitive.intOrNull!!) }.toSet())
            EveryNDays -> ScheduleRule.EveryNDays(node.int("interval")!!.also { require(it in ScheduleRule.IntervalRange) }, anchor!!)
            Cyclic -> ScheduleRule.Cyclic(
                node.int("on")!!.also { require(it in ScheduleRule.CycleDaysRange) },
                node.int("off")!!.also { require(it in ScheduleRule.CycleDaysRange) },
                anchor!!,
            )
            AsNeeded -> ScheduleRule.AsNeeded
            else -> return null
        }
        return ScheduleVersion(
            effectiveFrom = LocalDateTime.parse(node.text("from")!!),
            rule = rule,
            times = (node["times"] as? JsonArray).orEmpty().map { it.jsonObject }
                .map { DoseTime(LocalTime.parse(it.text("time")!!), it.double("quantity")!!.amount()) }.sortedBy { it.time },
            effectiveTo = node.text("to")?.let(LocalDateTime::parse),
            asNeededQuantity = node.double("quantity")?.amount(),
        )
    }

    fun encode(dose: DoseLog): ByteArray = buildJsonObject {
        put("medication", dose.medicationId)
        put("slot", dose.slot)
        put("date", dose.date.toString())
        put("status", dose.status.name)
        put("updatedAt", dose.updatedAt.toEpochMilli())
        dose.quantity?.let { put("quantity", it) }
        dose.takenAt?.let { put("takenAt", it.toEpochMilli()) }
        dose.zoneOffsetSeconds?.let { put("offset", it) }
    }.toString().toByteArray(Charsets.UTF_8)

    /** Null too for a status this build does not know: what was said of the dose cannot be guessed. */
    fun decodeDose(payload: ByteArray): DoseLog? = runCatching {
        val root = json.parseToJsonElement(payload.toString(Charsets.UTF_8)).jsonObject
        DoseLog(
            medicationId = root.text("medication")!!.also { require(it.isNotBlank()) },
            slot = root.text("slot")!!.also { require(it.isNotBlank()) },
            date = LocalDate.parse(root.text("date")!!),
            status = DoseStatus.entries.first { it.name == root.text("status") },
            updatedAt = Instant.ofEpochMilli(root.long("updatedAt")!!),
            quantity = root.double("quantity")?.amount(),
            takenAt = root.long("takenAt")?.let(Instant::ofEpochMilli),
            zoneOffsetSeconds = root.int("offset")?.also { require(it in -MaxOffsetSeconds..MaxOffsetSeconds) },
        )
    }.getOrNull()

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull

    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.double(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull

    private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()

    /** An amount is a number above zero; anything else is not a dose. */
    private fun Double.amount(): Double = also { require(it.isFinite() && it > 0.0) }

    private const val NutrientsKey = "nutrients"
    private const val SupplyKey = "supply"
    private const val Daily = "DAILY"
    private const val Weekdays = "WEEKDAYS"
    private const val EveryNDays = "EVERY_N_DAYS"
    private const val Cyclic = "CYCLIC"
    private const val AsNeeded = "AS_NEEDED"

    /** The widest offset a clock has from UTC, eighteen hours. */
    private const val MaxOffsetSeconds = 18 * 60 * 60
}
