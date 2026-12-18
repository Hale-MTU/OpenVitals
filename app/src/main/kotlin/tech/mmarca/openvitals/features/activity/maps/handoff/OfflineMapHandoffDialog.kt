package tech.mmarca.openvitals.features.activity.maps.handoff

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.features.settings.formatOfflineMapSize

/** Asks before anything is imported: what the app offers, and whether OpenVitals can take it now. */
@Composable
internal fun OfflineMapHandoffDialog(
    request: OfflineMapHandoffRequest,
    onImport: () -> Unit,
    onDismiss: () -> Unit,
) {
    val canImport = !request.busy && !request.offer.isEmpty
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.offline_map_handoff_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    request.offer.isEmpty -> Text(stringResource(R.string.offline_map_handoff_nothing))
                    else -> OfferLines(request)
                }
                if (request.busy) {
                    Text(
                        stringResource(R.string.offline_map_handoff_busy),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            if (canImport) {
                TextButton(onClick = onImport) { Text(stringResource(R.string.offline_map_handoff_import)) }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(if (canImport) R.string.action_cancel else R.string.action_close))
            }
        },
    )
}

@Composable
private fun OfferLines(request: OfflineMapHandoffRequest) {
    val app = request.appLabel ?: stringResource(R.string.offline_map_handoff_unknown_app)
    Text(stringResource(R.string.offline_map_handoff_body, app))
    request.offer.map?.let { map ->
        Text(stringResource(R.string.offline_map_handoff_map, map.name, formatOfflineMapSize(map.sizeBytes.coerceAtLeast(0L))))
    }
    if (request.offer.tiles.isNotEmpty()) {
        Text(
            stringResource(
                R.string.offline_map_handoff_tiles,
                request.offer.tiles.size,
                formatOfflineMapSize(request.offer.tileBytes),
            ),
        )
    }
}
