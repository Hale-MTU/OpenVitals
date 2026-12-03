package tech.mmarca.openvitals.features.medical

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.domain.medical.SummaryValue

/**
 * How often a medication is taken, in words: "2 times every day", "Every 8 hours", "Mon, Thu",
 * "08:00, 20:30", "As needed", joined where the record says several. Once in a period is said by
 * the period alone.
 */
@Composable
internal fun timingText(timing: SummaryValue.Timing, formatters: DateTimeFormatterProvider): String {
    val every = timing.period?.let { period -> everyText(timing.periodUnit, period) }
    val times = timing.frequency?.takeIf { it > 1 }?.let { pluralStringResource(R.plurals.medical_timing_times, it, it) }
    val frequency = when {
        every == null -> null
        times == null -> every
        else -> stringResource(R.string.medical_timing_frequency, times, every)
    }
    val locale = LocalConfiguration.current.locales[0]
    return timingPhrase(
        parts = listOfNotNull(
            frequency,
            dayNames(timing.daysOfWeek, locale),
            clockTimes(timing.timesOfDay, formatters.shortTime()),
            stringResource(R.string.medical_timing_as_needed).takeIf { timing.asNeeded },
        ),
        locale = locale,
    )
}

/** A period of one is "every day"; a longer one counts its units. Null for a unit there are no words for. */
@Composable
private fun everyText(unit: String?, period: Int): String? = when (unit) {
    "h" -> if (period == 1) stringResource(R.string.medical_timing_every_hour) else pluralStringResource(R.plurals.medical_timing_every_hours, period, period)
    "d" -> if (period == 1) stringResource(R.string.medical_timing_every_day) else pluralStringResource(R.plurals.medical_timing_every_days, period, period)
    "wk" -> if (period == 1) stringResource(R.string.medical_timing_every_week) else pluralStringResource(R.plurals.medical_timing_every_weeks, period, period)
    "mo" -> if (period == 1) stringResource(R.string.medical_timing_every_month) else pluralStringResource(R.plurals.medical_timing_every_months, period, period)
    else -> null
}

/** FHIR's day codes as the locale's short day names. A code FHIR does not have shows as written. */
internal fun dayNames(codes: List<String>, locale: Locale): String? =
    codes.takeIf { it.isNotEmpty() }?.joinToString(", ") { code ->
        FhirDays[code]?.getDisplayName(TextStyle.SHORT_STANDALONE, locale) ?: code
    }

/** FHIR times of day in the locale's clock. One that does not parse shows as written. */
internal fun clockTimes(times: List<String>, formatter: DateTimeFormatter): String? =
    times.takeIf { it.isNotEmpty() }?.joinToString(", ") { time ->
        runCatching { formatter.format(LocalTime.parse(time)) }.getOrDefault(time)
    }

/** The parts in one line, starting with a capital as a value on its own row does. */
internal fun timingPhrase(parts: List<String>, locale: Locale): String =
    parts.joinToString(" · ").replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }

private val FhirDays = mapOf(
    "mon" to DayOfWeek.MONDAY,
    "tue" to DayOfWeek.TUESDAY,
    "wed" to DayOfWeek.WEDNESDAY,
    "thu" to DayOfWeek.THURSDAY,
    "fri" to DayOfWeek.FRIDAY,
    "sat" to DayOfWeek.SATURDAY,
    "sun" to DayOfWeek.SUNDAY,
)
