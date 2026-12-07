package tech.mmarca.openvitals.features.medical

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.reminders.hasNotificationPermission
import tech.mmarca.openvitals.domain.medical.FollowUpMonths
import tech.mmarca.openvitals.domain.medical.ReminderLeadUnit
import tech.mmarca.openvitals.domain.medical.VisitReminderLead
import tech.mmarca.openvitals.domain.medical.VisitRepeats
import tech.mmarca.openvitals.ui.components.InlineGrantPrompt
import tech.mmarca.openvitals.ui.components.OpenVitalsCard
import tech.mmarca.openvitals.ui.theme.Spacing

/**
 * What a planned visit adds to the form: when it follows another visit, how long after it; and
 * for every planned visit, how often it repeats and how long before it the reminder to book it
 * comes. [followUpFrom] is the day of the visit this one follows, or null when it follows none.
 */
@Composable
internal fun VisitFollowUpCard(
    date: LocalDate?,
    lead: VisitReminderLead?,
    repeatMonths: Int?,
    followUpFrom: LocalDate?,
    today: LocalDate,
    onDate: (LocalDate) -> Unit,
    onLead: (VisitReminderLead?) -> Unit,
    onRepeat: (Int?) -> Unit,
) {
    OpenVitalsCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            if (followUpFrom != null) {
                Text(text = stringResource(R.string.medical_followup_title), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    FollowUpMonths.forEach { months ->
                        val day = followUpFrom.plusMonths(months.toLong())
                        FilterChip(
                            selected = date == day,
                            onClick = { onDate(day) },
                            label = { Text(pluralStringResource(R.plurals.medical_followup_in_months, months, months)) },
                        )
                    }
                }
            }
            RepeatField(repeatMonths, onRepeat)
            ReminderLeadField(lead, onLead)
            val remindOn = date?.let { day -> lead?.takeIf { it.isValid }?.before(day) }
            if (remindOn != null) {
                ReminderNote(remindOn, today)
            }
        }
    }
}

/** How often the visit comes back. A repeat this build does not offer, from a sync, shows as its own chip. */
@Composable
private fun RepeatField(months: Int?, onRepeat: (Int?) -> Unit) {
    Text(text = stringResource(R.string.medical_repeat_title), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        FilterChip(
            selected = months == null,
            onClick = { onRepeat(null) },
            label = { Text(stringResource(R.string.medical_repeat_none)) },
        )
        (VisitRepeats.Presets + listOfNotNull(months?.takeIf { it !in VisitRepeats.Presets })).forEach { option ->
            FilterChip(
                selected = months == option,
                onClick = { onRepeat(option) },
                label = { Text(repeatText(option)) },
            )
        }
    }
    if (months != null) {
        Text(
            text = stringResource(R.string.medical_repeat_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ReminderLeadField(lead: VisitReminderLead?, onLead: (VisitReminderLead?) -> Unit) {
    // A stored lead that is not one of the offered ones opens as the custom one.
    var custom by rememberSaveable { mutableStateOf(lead != null && lead !in VisitReminderLead.Presets) }
    Text(text = stringResource(R.string.medical_followup_remind), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        FilterChip(
            selected = lead == null && !custom,
            onClick = {
                custom = false
                onLead(null)
            },
            label = { Text(stringResource(R.string.medical_followup_remind_none)) },
        )
        VisitReminderLead.Presets.forEach { preset ->
            FilterChip(
                selected = lead == preset && !custom,
                onClick = {
                    custom = false
                    onLead(preset)
                },
                label = { Text(leadText(preset)) },
            )
        }
        FilterChip(
            selected = custom,
            onClick = {
                custom = true
                onLead(VisitReminderLead(lead?.inDays() ?: 0, ReminderLeadUnit.DAYS))
            },
            label = { Text(stringResource(R.string.medical_followup_remind_custom)) },
        )
    }
    if (custom) {
        EntryTextField(
            label = stringResource(R.string.medical_followup_days_before),
            value = lead?.count?.takeIf { it > 0 }?.toString().orEmpty(),
            capitalization = KeyboardCapitalization.None,
            keyboardType = KeyboardType.Number,
            onValueChange = { typed ->
                val days = typed.filter(Char::isDigit).take(3).toIntOrNull() ?: 0
                onLead(VisitReminderLead(days, ReminderLeadUnit.DAYS))
            },
        )
    }
}

/** The day the reminder comes, and the way to let it show when notifications are not allowed. */
@Composable
private fun ReminderNote(remindOn: LocalDate, today: LocalDate) {
    val context = LocalContext.current
    var canNotify by remember { mutableStateOf(hasNotificationPermission(context)) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        canNotify = granted || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { canNotify = hasNotificationPermission(context) }
    val formatter = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM) }
    if (remindOn.isBefore(today)) {
        Text(
            text = stringResource(R.string.medical_followup_remind_past),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    Text(
        text = stringResource(R.string.medical_followup_remind_on, remindOn.format(formatter)),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (!canNotify && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        InlineGrantPrompt(
            message = stringResource(R.string.medical_followup_permission),
            actionLabel = stringResource(R.string.action_grant_permission),
            onGrant = { permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
        )
    }
}

/** "Every year", "Every 6 months", in the user's language. */
@Composable
internal fun repeatText(months: Int): String = when {
    months == MonthsInYear -> stringResource(R.string.medical_repeat_yearly)
    months % MonthsInYear == 0 -> pluralStringResource(R.plurals.medical_repeat_every_years, months / MonthsInYear, months / MonthsInYear)
    else -> pluralStringResource(R.plurals.medical_repeat_every_months, months, months)
}

private const val MonthsInYear = 12

/** "2 weeks before", in the user's language. */
@Composable
internal fun leadText(lead: VisitReminderLead): String = pluralStringResource(
    when (lead.unit) {
        ReminderLeadUnit.DAYS -> R.plurals.medical_followup_lead_days
        ReminderLeadUnit.WEEKS -> R.plurals.medical_followup_lead_weeks
        ReminderLeadUnit.MONTHS -> R.plurals.medical_followup_lead_months
    },
    lead.count,
    lead.count,
)

/** A lead as days, to start the custom field from the one chosen before it. A month counts as thirty. */
private fun VisitReminderLead.inDays(): Int = when (unit) {
    ReminderLeadUnit.DAYS -> count
    ReminderLeadUnit.WEEKS -> count * 7
    ReminderLeadUnit.MONTHS -> count * 30
}
