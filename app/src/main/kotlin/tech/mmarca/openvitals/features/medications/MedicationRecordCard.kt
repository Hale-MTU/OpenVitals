package tech.mmarca.openvitals.features.medications

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.domain.model.MedicalRecordRef
import tech.mmarca.openvitals.domain.usecase.MedicationRecordState
import tech.mmarca.openvitals.features.medical.MedicalAccessAction
import tech.mmarca.openvitals.features.medical.rememberMedicalAccessAction
import tech.mmarca.openvitals.healthconnect.openHealthConnectPermissionSettings
import tech.mmarca.openvitals.ui.components.DetailSectionCard
import tech.mmarca.openvitals.ui.components.InlineGrantPrompt
import tech.mmarca.openvitals.ui.components.OpenVitalsTextButton
import tech.mmarca.openvitals.ui.components.rememberHealthConnectPermissionLauncher

/**
 * Where the medication stands in medical records, and the way to put it there when it is not.
 * Nothing shows on a phone without medical records: the tracker does not need them.
 */
@Composable
internal fun MedicationRecordCard(
    record: MedicationRecordState,
    permissions: Set<String>,
    firstRequestDone: Boolean,
    onOpenRecord: (MedicalRecordRef) -> Unit,
    onOpenMedicalRecords: () -> Unit,
    onAccessRequested: () -> Unit,
    onLookAgain: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (record == MedicationRecordState.Unknown || record == MedicationRecordState.Unavailable) return
    val context = LocalContext.current
    val launcher = rememberHealthConnectPermissionLauncher(onResult = onLookAgain)
    val access = rememberMedicalAccessAction(
        missing = if (record == MedicationRecordState.NeedsWriteAccess) permissions else emptySet(),
        firstRequestDone = firstRequestDone,
    )
    // Back from Health Connect's settings, or from medical records with a first record added: the answer may have changed.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (record == MedicationRecordState.NeedsWriteAccess || record == MedicationRecordState.NeedsOwnerName) onLookAgain()
    }
    DetailSectionCard(title = stringResource(R.string.medical_records_title), modifier = modifier) {
        when (record) {
            is MedicationRecordState.Mirrored -> {
                Text(
                    text = stringResource(R.string.medications_record_mirrored),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OpenVitalsTextButton(onClick = { onOpenRecord(record.ref) }) { Text(stringResource(R.string.medications_record_open)) }
            }
            is MedicationRecordState.Linked -> {
                Text(
                    text = stringResource(R.string.medications_record_linked),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                record.ref?.let { ref -> OpenVitalsTextButton(onClick = { onOpenRecord(ref) }) { Text(stringResource(R.string.medications_record_open)) } }
            }
            MedicationRecordState.NeedsWriteAccess -> InlineGrantPrompt(
                message = stringResource(R.string.medications_record_needs_access),
                actionLabel = stringResource(
                    if (access == MedicalAccessAction.OpenSettings) R.string.medical_record_open_health_connect else R.string.action_grant,
                ),
                onGrant = {
                    when (access) {
                        is MedicalAccessAction.Ask -> {
                            launcher.launch(access.permissions)
                            onAccessRequested()
                        }
                        MedicalAccessAction.OpenSettings -> openHealthConnectPermissionSettings(context)
                        MedicalAccessAction.None -> onLookAgain()
                    }
                },
            )
            MedicationRecordState.NeedsOwnerName -> InlineGrantPrompt(
                message = stringResource(R.string.medications_record_needs_name),
                actionLabel = stringResource(R.string.medical_records_title),
                onGrant = onOpenMedicalRecords,
            )
            MedicationRecordState.Failed -> InlineGrantPrompt(
                message = stringResource(R.string.medications_record_failed),
                actionLabel = stringResource(R.string.medications_record_retry),
                onGrant = onLookAgain,
            )
            MedicationRecordState.Unknown, MedicationRecordState.Unavailable -> Unit
        }
    }
}
