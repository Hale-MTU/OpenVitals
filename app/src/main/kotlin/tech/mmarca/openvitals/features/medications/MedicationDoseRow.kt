package tech.mmarca.openvitals.features.medications

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.domain.medication.DoseStanding
import tech.mmarca.openvitals.ui.theme.Spacing

/** What can be done to a dose from a row: the tap on its check, and the entries of its menu. */
@Immutable
internal data class DoseRowActions(
    val onTake: (MedicationDoseRow) -> Unit,
    val onSkip: (MedicationDoseRow) -> Unit,
    val onUndo: (MedicationDoseRow) -> Unit,
    /** Taken at another time or with another amount, or a taken one corrected. */
    val onLogOther: (MedicationDoseRow) -> Unit,
    /** Null where the row is already on the medication's own page. */
    val onOpenMedication: ((String) -> Unit)? = null,
)

/**
 * One dose: the medication, what stands for the dose, and a round check. An open dose is taken
 * with one tap on the check. A dose already said of keeps its check filled, or crossed when it
 * was skipped, and a tap on it opens the menu that changes it, as the ⋮ beside it does. [label]
 * replaces the medication's name, as on its own page, where the day is what tells doses apart.
 */
@Composable
internal fun MedicationDoseLine(
    dose: MedicationDoseRow,
    formatters: DateTimeFormatterProvider,
    actions: DoseRowActions,
    modifier: Modifier = Modifier,
    label: String? = null,
) {
    val locale = LocalConfiguration.current.locales[0]
    var menuOpen by remember { mutableStateOf(false) }
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (label == null) {
            Icon(imageVector = dose.form.icon, contentDescription = null, tint = medicationTint(dose.color))
        }
        Column(modifier = Modifier.weight(1f).then(if (label == null) Modifier.padding(start = Spacing.md) else Modifier)) {
            Text(
                text = label ?: listOfNotNull(dose.name, dose.strength?.let { strengthText(it, locale) }).joinToString(" · "),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = listOfNotNull(
                    dose.quantity?.let { doseCountText(it, locale) },
                    stringResource(dose.standing.labelRes),
                    // When it was taken: the group's own time is only when it was due, and a dose beside the schedule has no group.
                    (dose.takenTime ?: dose.time?.takeIf { !dose.scheduled })?.let { formatters.shortTime().format(it) },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = if (dose.standing == DoseStanding.NOT_LOGGED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        DoseCheck(dose = dose, onTake = { actions.onTake(dose) }, onOpenMenu = { menuOpen = true })
        Box {
            IconButton(onClick = { menuOpen = true }) {
                Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.medications_dose_more, dose.name))
            }
            DoseMenu(dose = dose, expanded = menuOpen, actions = actions, onDismiss = { menuOpen = false })
        }
    }
}

/** The round check: empty while nothing is said of the dose, filled once taken, crossed once skipped. */
@Composable
private fun DoseCheck(dose: MedicationDoseRow, onTake: () -> Unit, onOpenMenu: () -> Unit) {
    val standing = stringResource(dose.standing.labelRes)
    val (icon, tint) = when (dose.standing) {
        DoseStanding.TAKEN -> Icons.Filled.CheckCircle to MaterialTheme.colorScheme.primary
        DoseStanding.SKIPPED -> Icons.Outlined.Cancel to MaterialTheme.colorScheme.onSurfaceVariant
        else -> Icons.Outlined.RadioButtonUnchecked to MaterialTheme.colorScheme.primary
    }
    IconButton(
        onClick = if (dose.isOpen) onTake else onOpenMenu,
        modifier = Modifier.semantics { stateDescription = standing },
    ) {
        Icon(
            imageVector = icon,
            contentDescription = stringResource(if (dose.isOpen) R.string.medications_dose_take else R.string.medications_dose_change, dose.name),
            tint = tint,
        )
    }
}

@Composable
private fun DoseMenu(dose: MedicationDoseRow, expanded: Boolean, actions: DoseRowActions, onDismiss: () -> Unit) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        fun entry(labelRes: Int, action: () -> Unit) = Pair(labelRes, action)
        val entries = buildList {
            when {
                dose.isOpen -> {
                    add(entry(R.string.medications_log_other) { actions.onLogOther(dose) })
                    add(entry(R.string.medications_skip) { actions.onSkip(dose) })
                }
                dose.standing == DoseStanding.TAKEN -> {
                    add(entry(R.string.medications_change_dose) { actions.onLogOther(dose) })
                    add(entry(R.string.medications_undo) { actions.onUndo(dose) })
                }
                else -> {
                    add(entry(R.string.medications_log_other) { actions.onLogOther(dose) })
                    add(entry(R.string.medications_undo) { actions.onUndo(dose) })
                }
            }
            actions.onOpenMedication?.let { open -> add(entry(R.string.medications_open_medication) { open(dose.medicationId) }) }
        }
        entries.forEach { (labelRes, action) ->
            DropdownMenuItem(
                text = { Text(stringResource(labelRes)) },
                onClick = {
                    onDismiss()
                    action()
                },
            )
        }
    }
}
