package tech.mmarca.openvitals.features.manualentry.activity

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import tech.mmarca.openvitals.data.repository.ActivityMarkerPhotoFiles

internal object TakeMarkerPhoto : ActivityResultContracts.TakePicture() {
    override fun createIntent(context: Context, input: Uri): Intent = super.createIntent(context, input).apply {
        clipData = ClipData.newRawUri("", input)
        addFlags(CameraUriFlags)
    }
}

internal suspend fun Context.createMarkerPhotoCapture(id: String): Unit = withContext(Dispatchers.IO) {
    val file = requireNotNull(ActivityMarkerPhotoFiles(this@createMarkerPhotoCapture).captureFile(id))
    file.parentFile?.mkdirs()
    check(file.createNewFile()) { "Unable to create camera target." }
}

internal fun Context.markerPhotoCaptureUri(id: String): Uri = FileProvider.getUriForFile(
    this, "$packageName.fileprovider", requireNotNull(ActivityMarkerPhotoFiles(this).captureFile(id)),
)

internal fun Context.openMarkerPhotoCapture(id: String): InputStream =
    requireNotNull(ActivityMarkerPhotoFiles(this).captureFile(id)).inputStream()

internal suspend fun Context.deleteMarkerPhotoCapture(id: String) {
    withContext(NonCancellable + Dispatchers.IO) {
        val file = ActivityMarkerPhotoFiles(this@deleteMarkerPhotoCapture).captureFile(id) ?: return@withContext
        runCatching { revokeUriPermission(markerPhotoCaptureUri(id), CameraUriFlags) }
        file.delete()
    }
}

private val CameraUriFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
