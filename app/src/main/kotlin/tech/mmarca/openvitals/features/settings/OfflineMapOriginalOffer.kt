package tech.mmarca.openvitals.features.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.ui.components.OpenVitalsTextButton

/**
 * After an import: the picked file is still there, so the map takes its space twice. Without
 * [onDelete] it can no longer be deleted here, and only what came of the last try is left to say.
 */
@Composable
internal fun OfflineMapOriginalOffer(deleteFailed: Boolean, onDelete: (() -> Unit)?) {
    Column {
        if (onDelete != null) {
            Text(
                text = stringResource(R.string.settings_offline_maps_original_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OpenVitalsTextButton(onClick = onDelete) {
                Text(stringResource(R.string.settings_offline_maps_original_delete))
            }
        }
        if (deleteFailed) {
            Text(
                text = stringResource(R.string.settings_offline_maps_original_failed),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}
