package tech.mmarca.openvitals.features.activity

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.data.repository.ActivityMarkerPhotoFiles
import tech.mmarca.openvitals.ui.theme.Radii

@Composable
internal fun MarkerPhotoPreview(photoId: String) = key(photoId) {
    val context = LocalContext.current
    val photo by produceState<MarkerPhotoPreviewState>(MarkerPhotoPreviewState.Loading, photoId) {
        value = withContext(Dispatchers.IO) {
            ActivityMarkerPhotoFiles(context).preview(photoId)?.asImageBitmap()?.let { MarkerPhotoPreviewState.Ready(it) }
                ?: MarkerPhotoPreviewState.Missing
        }
    }
    when (val state = photo) {
        MarkerPhotoPreviewState.Loading -> Unit
        MarkerPhotoPreviewState.Missing -> Text(
            stringResource(R.string.activity_marker_photo_missing),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        is MarkerPhotoPreviewState.Ready -> Image(
            bitmap = state.bitmap,
            contentDescription = stringResource(R.string.activity_marker_photo_title),
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth().heightIn(max = 224.dp).clip(RoundedCornerShape(Radii.sm)),
        )
    }
}

private sealed interface MarkerPhotoPreviewState {
    data object Loading : MarkerPhotoPreviewState
    data object Missing : MarkerPhotoPreviewState
    data class Ready(val bitmap: ImageBitmap) : MarkerPhotoPreviewState
}
