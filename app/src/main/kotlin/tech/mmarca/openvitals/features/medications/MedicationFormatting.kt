package tech.mmarca.openvitals.features.medications

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Air
import androidx.compose.material.icons.outlined.Healing
import androidx.compose.material.icons.outlined.Medication
import androidx.compose.material.icons.outlined.Vaccines
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import java.text.NumberFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.domain.medication.DoseSlot
import tech.mmarca.openvitals.domain.medication.DoseStanding
import tech.mmarca.openvitals.domain.medication.DoseTime
import tech.mmarca.openvitals.domain.medication.MedicationForm
import tech.mmarca.openvitals.domain.medication.MedicationStrength
import tech.mmarca.openvitals.domain.medication.ScheduleRule
import tech.mmarca.openvitals.domain.medication.SupplyLeft
import tech.mmarca.openvitals.features.medical.timingPhrase

@get:StringRes
internal val MedicationForm.labelRes: Int
    get() = when (this) {
        MedicationForm.TABLET -> R.string.medications_form_tablet
        MedicationForm.CAPSULE -> R.string.medications_form_capsule
        MedicationForm.LIQUID -> R.string.medications_form_liquid
        MedicationForm.DROPS -> R.string.medications_form_drops
        MedicationForm.INHALER -> R.string.medications_form_inhaler
        MedicationForm.INJECTION -> R.string.medications_form_injection
        MedicationForm.PATCH -> R.string.medications_form_patch
        MedicationForm.CREAM -> R.string.medications_form_cream
        MedicationForm.GEL -> R.string.medications_form_gel
        MedicationForm.OINTMENT -> R.string.medications_form_ointment
        MedicationForm.LOTION -> R.string.medications_form_lotion
        MedicationForm.SPRAY -> R.string.medications_form_spray
        MedicationForm.POWDER -> R.string.medications_form_powder
        MedicationForm.SUPPOSITORY -> R.string.medications_form_suppository
        MedicationForm.FOAM -> R.string.medications_form_foam
        MedicationForm.DEVICE -> R.string.medications_form_device
        MedicationForm.OTHER -> R.string.medications_form_other
    }

/** A glyph for the kind of thing it is. Several forms share one: the name beside it says which. */
internal val MedicationForm.icon: ImageVector
    get() = when (this) {
        MedicationForm.LIQUID, MedicationForm.DROPS -> Icons.Outlined.WaterDrop
        MedicationForm.INHALER, MedicationForm.SPRAY -> Icons.Outlined.Air
        MedicationForm.INJECTION -> Icons.Outlined.Vaccines
        MedicationForm.PATCH, MedicationForm.CREAM, MedicationForm.GEL, MedicationForm.OINTMENT, MedicationForm.LOTION, MedicationForm.FOAM ->
            Icons.Outlined.Healing
        else -> Icons.Outlined.Medication
    }

@get:StringRes
internal val DoseStanding.labelRes: Int
    get() = when (this) {
        DoseStanding.TAKEN -> R.string.medications_taken
        DoseStanding.SKIPPED -> R.string.medications_skipped
        DoseStanding.NOT_LOGGED -> R.string.medications_not_logged
        DoseStanding.UPCOMING -> R.string.medications_upcoming
        DoseStanding.EARLY -> R.string.medications_before_added
    }

/** An amount in the locale's numbers, without a trailing zero: 2, or 0.5 with the locale's decimal mark. */
internal fun amountText(value: Double, locale: Locale): String =
    NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 3 }.format(value)

/** How many units a dose is, as a count: "2×". */
internal fun doseCountText(quantity: Double, locale: Locale): String = amountText(quantity, locale) + "×"

/** "500 mg", as the box prints it. */
internal fun strengthText(strength: MedicationStrength, locale: Locale): String =
    listOf(amountText(strength.value, locale), strength.unit).filter { it.isNotBlank() }.joinToString(" ")

/** The days in the order of the week, by the locale's short names. */
internal fun weekdayNames(days: Set<DayOfWeek>, locale: Locale): String =
    DayOfWeek.entries.filter { it in days }.joinToString(", ") { it.getDisplayName(TextStyle.SHORT_STANDALONE, locale) }

/** The times of day of a schedule, in the order of the day, in the locale's clock. */
internal fun timesText(times: List<DoseTime>, formatters: DateTimeFormatterProvider): String? =
    times.takeIf { it.isNotEmpty() }?.sortedBy { it.time }?.joinToString(", ") { formatters.shortTime().format(it.time) }

/**
 * A schedule in words: when the dose days are, then the times. Null for a medication with no
 * schedule in force. The page shows it, and the medication's record in medical records says it.
 */
internal fun scheduleWords(resources: Resources, schedule: ScheduleSummary, formatters: DateTimeFormatterProvider): String? {
    val locale = resources.configuration.locales[0]
    val days = when (val rule = schedule.rule) {
        null -> return null
        ScheduleRule.Daily -> resources.getString(R.string.medications_schedule_daily)
        is ScheduleRule.Weekdays -> weekdayNames(rule.days, locale)
        is ScheduleRule.EveryNDays -> resources.getQuantityString(R.plurals.medical_timing_every_days, rule.interval, rule.interval)
        is ScheduleRule.Cyclic -> resources.getString(R.string.medications_cycle_summary, rule.daysOn, rule.daysOff)
        ScheduleRule.AsNeeded -> return resources.getString(R.string.medical_timing_as_needed)
    }
    return timingPhrase(listOfNotNull(days, timesText(schedule.times, formatters)), locale)
}

@Composable
internal fun scheduleText(schedule: ScheduleSummary, formatters: DateTimeFormatterProvider): String? =
    scheduleWords(LocalResources.current, schedule, formatters)

/** "18 left", or when that is little, "3 left, time to buy more". The reminder says it as the screens do. */
internal fun supplyWords(resources: Resources, supply: SupplyLeft): String = resources.getString(
    if (supply.isLow) R.string.medications_supply_low else R.string.medications_supply_left,
    amountText(supply.units, resources.configuration.locales[0]),
)

/** When a dose is due, as briefly as it can be said: its time today, "tomorrow" and its time, else the day and the time. */
@Composable
internal fun nextDoseText(slot: DoseSlot, formatters: DateTimeFormatterProvider): String {
    val today = LocalDate.now()
    val time = formatters.shortTime().format(slot.time)
    return when (slot.date) {
        today -> time
        today.plusDays(1) -> stringResource(R.string.medications_next_tomorrow, time)
        else -> formatters.mediumDateTime().format(slot.at)
    }
}
