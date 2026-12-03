package tech.mmarca.openvitals.features.medications

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Medication
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.DialogProperties
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.ui.components.OpenVitalsTextButton

/**
 * Shown on the first open of the medications screen: the feature is new, it gives no medical
 * advice, and Android can delay or drop a reminder.
 */
@Composable
internal fun MedicationBetaNotice(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        // A tap beside the dialog does not pass for having read it; Back still closes it.
        properties = DialogProperties(dismissOnClickOutside = false),
        icon = { Icon(Icons.Outlined.Medication, contentDescription = null) },
        title = { Text(stringResource(R.string.medications_title)) },
        text = { Text(stringResource(R.string.medications_beta_body)) },
        confirmButton = {
            OpenVitalsTextButton(onClick = onDismiss) { Text(stringResource(R.string.medical_beta_notice_accept)) }
        },
    )
}
