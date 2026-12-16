package tech.mmarca.openvitals.data.local.medication

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import tech.mmarca.openvitals.domain.medical.string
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
import tech.mmarca.openvitals.domain.medication.ReminderSlotState
import tech.mmarca.openvitals.domain.medication.ScheduleRule
import tech.mmarca.openvitals.domain.medication.ScheduleVersion
import tech.mmarca.openvitals.domain.model.NutritionNutrient

/** Local date-times are stored to the minute, always with both digits of each part, so they sort as text. */
private val MinuteStamp: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")
private val ClockTime: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

private const val KIND_DAILY = "DAILY"
private const val KIND_WEEKDAYS = "WEEKDAYS"
private const val KIND_EVERY_N_DAYS = "EVERY_N_DAYS"
private const val KIND_CYCLIC = "CYCLIC"
private const val KIND_AS_NEEDED = "AS_NEEDED"

internal fun Medication.toEntity(): MedicationEntity = MedicationEntity(
    id = id,
    name = name,
    nickname = nickname,
    form = form.name,
    strengthValue = strength?.value,
    strengthUnit = strength?.unit,
    activeIngredient = activeIngredient,
    codings = codings.toJson(),
    note = note,
    color = color,
    startDate = startDate.toString(),
    endDate = endDate?.toString(),
    archivedAtMillis = archivedAt?.toEpochMilli(),
    originSourceUri = origin?.sourceUri,
    originResourceType = origin?.resourceType,
    originResourceId = origin?.resourceId,
    createdAtMillis = createdAt.toEpochMilli(),
    updatedAtMillis = updatedAt.toEpochMilli(),
    deletedAtMillis = deletedAt?.toEpochMilli(),
    nutrients = nutrients.toNutrientJson().toString(),
    supplyCount = supply?.count,
    supplyCountedAtMillis = supply?.countedAt?.toEpochMilli(),
    supplyRemindAt = supply?.remindAt,
)

/** A form this build has no name for, such as one a newer version wrote on another phone, reads as other. */
internal fun MedicationEntity.toDomain(): Medication = Medication(
    id = id,
    name = name,
    startDate = LocalDate.parse(startDate),
    createdAt = Instant.ofEpochMilli(createdAtMillis),
    updatedAt = Instant.ofEpochMilli(updatedAtMillis),
    nickname = nickname,
    form = MedicationForm.entries.firstOrNull { it.name == form } ?: MedicationForm.OTHER,
    strength = strengthValue?.let { value -> MedicationStrength(value, strengthUnit.orEmpty()) },
    activeIngredient = activeIngredient,
    codings = codingsOf(codings),
    note = note,
    color = color,
    endDate = endDate?.let(LocalDate::parse),
    archivedAt = archivedAtMillis?.let(Instant::ofEpochMilli),
    origin = originSourceUri?.let { uri -> MedicationOrigin(uri, originResourceType.orEmpty(), originResourceId.orEmpty()) },
    deletedAt = deletedAtMillis?.let(Instant::ofEpochMilli),
    nutrients = (runCatching { Json.parseToJsonElement(nutrients) }.getOrNull() as? JsonObject).toNutrients(),
    supply = supplyCountedAtMillis?.let { at -> supplyCount?.let { MedicationSupply(it, Instant.ofEpochMilli(at), supplyRemindAt) } },
)

/**
 * The row that stands for a deleted medication: its id and the two times a sync compares, and
 * nothing that says what it was.
 */
internal fun Medication.tombstone(at: Instant): MedicationEntity = MedicationEntity(
    id = id,
    name = "",
    nickname = null,
    form = MedicationForm.OTHER.name,
    strengthValue = null,
    strengthUnit = null,
    activeIngredient = null,
    codings = "[]",
    note = "",
    color = null,
    startDate = startDate.toString(),
    endDate = null,
    archivedAtMillis = null,
    originSourceUri = null,
    originResourceType = null,
    originResourceId = null,
    createdAtMillis = createdAt.toEpochMilli(),
    updatedAtMillis = at.toEpochMilli(),
    deletedAtMillis = at.toEpochMilli(),
    nutrients = "{}",
)

internal fun MedicationPlan.scheduleEntities(): List<MedicationScheduleEntity> = versions.map { version ->
    val rule = version.rule
    MedicationScheduleEntity(
        medicationId = medication.id,
        effectiveFrom = version.effectiveFrom.stamp(),
        effectiveTo = version.effectiveTo?.stamp(),
        kind = when (rule) {
            ScheduleRule.Daily -> KIND_DAILY
            is ScheduleRule.Weekdays -> KIND_WEEKDAYS
            is ScheduleRule.EveryNDays -> KIND_EVERY_N_DAYS
            is ScheduleRule.Cyclic -> KIND_CYCLIC
            ScheduleRule.AsNeeded -> KIND_AS_NEEDED
        },
        daysOfWeek = (rule as? ScheduleRule.Weekdays)?.days.orEmpty().fold(0) { mask, day -> mask or (1 shl (day.value - 1)) },
        intervalDays = (rule as? ScheduleRule.EveryNDays)?.interval,
        cycleOnDays = (rule as? ScheduleRule.Cyclic)?.daysOn,
        cycleOffDays = (rule as? ScheduleRule.Cyclic)?.daysOff,
        anchorDate = ((rule as? ScheduleRule.EveryNDays)?.anchor ?: (rule as? ScheduleRule.Cyclic)?.anchor)?.toString(),
        defaultQuantity = version.asNeededQuantity,
    )
}

internal fun MedicationPlan.timeEntities(): List<MedicationScheduleTimeEntity> = versions.flatMap { version ->
    version.times.map { dose ->
        MedicationScheduleTimeEntity(medication.id, version.effectiveFrom.stamp(), dose.time.format(ClockTime), dose.quantity)
    }
}

/**
 * A medication with its schedule versions, oldest first, each with its times in the order of the
 * day. A version of a kind this build does not know, or one missing what its kind needs, is left
 * out: nothing is guessed about when a dose is due.
 */
internal fun planOf(
    medication: MedicationEntity,
    schedules: List<MedicationScheduleEntity>,
    times: List<MedicationScheduleTimeEntity>,
): MedicationPlan {
    val timesByVersion = times.groupBy { it.effectiveFrom }
    val versions = schedules.sortedBy { it.effectiveFrom }.mapNotNull { schedule ->
        val rule = schedule.rule() ?: return@mapNotNull null
        ScheduleVersion(
            effectiveFrom = LocalDateTime.parse(schedule.effectiveFrom),
            rule = rule,
            times = timesByVersion[schedule.effectiveFrom].orEmpty().map { DoseTime(LocalTime.parse(it.time), it.quantity) }.sortedBy { it.time },
            effectiveTo = schedule.effectiveTo?.let(LocalDateTime::parse),
            asNeededQuantity = schedule.defaultQuantity,
        )
    }
    return MedicationPlan(medication.toDomain(), versions)
}

private fun MedicationScheduleEntity.rule(): ScheduleRule? {
    val anchor = anchorDate?.let(LocalDate::parse)
    return when (kind) {
        KIND_DAILY -> ScheduleRule.Daily
        KIND_WEEKDAYS -> ScheduleRule.Weekdays(DayOfWeek.entries.filter { daysOfWeek and (1 shl (it.value - 1)) != 0 }.toSet())
        KIND_EVERY_N_DAYS -> if (intervalDays != null && anchor != null) ScheduleRule.EveryNDays(intervalDays, anchor) else null
        KIND_CYCLIC -> if (cycleOnDays != null && cycleOffDays != null && anchor != null) ScheduleRule.Cyclic(cycleOnDays, cycleOffDays, anchor) else null
        KIND_AS_NEEDED -> ScheduleRule.AsNeeded
        else -> null
    }
}

internal fun DoseLog.toEntity(): MedicationDoseEntity = MedicationDoseEntity(
    medicationId = medicationId,
    slot = slot,
    date = date.toString(),
    status = status.name,
    quantity = quantity,
    takenAtMillis = takenAt?.toEpochMilli(),
    zoneOffsetSeconds = zoneOffsetSeconds,
    updatedAtMillis = updatedAt.toEpochMilli(),
)

/** A status this build does not know says nothing it can show, so the row reads as none. */
internal fun MedicationDoseEntity.toDomain(): DoseLog? {
    val known = DoseStatus.entries.firstOrNull { it.name == status } ?: return null
    return DoseLog(
        medicationId = medicationId,
        slot = slot,
        date = LocalDate.parse(date),
        status = known,
        updatedAt = Instant.ofEpochMilli(updatedAtMillis),
        quantity = quantity,
        takenAt = takenAtMillis?.let(Instant::ofEpochMilli),
        zoneOffsetSeconds = zoneOffsetSeconds,
    )
}

internal fun ReminderSlotState.toEntity(): MedicationReminderSlotEntity = MedicationReminderSlotEntity(
    medicationId = medicationId,
    slot = slot,
    dueAtMillis = dueAt.toEpochMilli(),
    notifiedAtMillis = notifiedAt?.toEpochMilli(),
    followUpAtMillis = followUpAt?.toEpochMilli(),
    snoozedUntilMillis = snoozedUntil?.toEpochMilli(),
)

internal fun MedicationReminderSlotEntity.toDomain(): ReminderSlotState = ReminderSlotState(
    medicationId = medicationId,
    slot = slot,
    dueAt = Instant.ofEpochMilli(dueAtMillis),
    notifiedAt = notifiedAtMillis?.let(Instant::ofEpochMilli),
    followUpAt = followUpAtMillis?.let(Instant::ofEpochMilli),
    snoozedUntil = snoozedUntilMillis?.let(Instant::ofEpochMilli),
)

private fun LocalDateTime.stamp(): String = truncatedTo(ChronoUnit.MINUTES).format(MinuteStamp)

private fun List<MedicationCoding>.toJson(): String = buildJsonArray {
    forEach { coding ->
        add(
            buildJsonObject {
                coding.system?.let { put("system", it) }
                put("code", coding.code)
                coding.display?.let { put("display", it) }
            },
        )
    }
}.toString()

/** Codes are carried, not relied on: a value that does not parse reads as none. */
private fun codingsOf(json: String): List<MedicationCoding> =
    (runCatching { Json.parseToJsonElement(json) }.getOrNull() as? JsonArray).orEmpty().mapNotNull { element ->
        val coding = element as? JsonObject ?: return@mapNotNull null
        coding.string("code")?.let { MedicationCoding(coding.string("system"), it, coding.string("display")) }
    }

/** What one unit holds, by nutrient name: the shape Room stores and a sync sends. */
internal fun Map<NutritionNutrient, Double>.toNutrientJson(): JsonObject =
    buildJsonObject { entries.sortedBy { it.key.ordinal }.forEach { (nutrient, value) -> put(nutrient.name, value) } }

/** A nutrient this build has no name for, or an amount that is not above zero, is left out; the rest is kept. */
internal fun JsonObject?.toNutrients(): Map<NutritionNutrient, Double> =
    this.orEmpty().mapNotNull { (name, value) ->
        val nutrient = NutritionNutrient.entries.firstOrNull { it.name == name } ?: return@mapNotNull null
        val amount = (value as? JsonPrimitive)?.doubleOrNull?.takeIf { it > 0.0 && it.isFinite() } ?: return@mapNotNull null
        nutrient to amount
    }.toMap()
