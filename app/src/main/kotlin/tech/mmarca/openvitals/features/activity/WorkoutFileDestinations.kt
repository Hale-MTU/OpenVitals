package tech.mmarca.openvitals.features.activity

import android.content.ClipData
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.UUID
import tech.mmarca.openvitals.core.export.stageExport

internal class CreateLocalWorkoutDocument(mimeType: String) : ActivityResultContracts.CreateDocument(mimeType) {
    override fun createIntent(context: Context, input: String): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

/** CreateDocument makes a new file. Refuse remote providers and never truncate an existing payload. */
internal fun ContentResolver.writeFreshWorkoutDocument(uri: Uri, write: (OutputStream) -> Unit) {
    if (!uri.isLocalWorkoutDocument()) throw IOException()
    val descriptor = openFileDescriptor(uri, "rw") ?: throw IOException()
    ParcelFileDescriptor.AutoCloseOutputStream(descriptor).use { output ->
        if (descriptor.statSize != 0L) throw IOException()
        write(output)
    }
}

/** A previous recipient must never be able to read a later file through its earlier URI. */
internal fun File.stageWorkoutShare(fileName: String, write: (OutputStream) -> Unit): File {
    val unique = "${fileName.substringBeforeLast('.')}-${UUID.randomUUID()}.${fileName.substringAfterLast('.')}"
    try {
        return stageExport(unique, write)
    } catch (error: Exception) {
        resolve(unique).delete()
        throw error
    }
}

internal fun Context.shareWorkoutFile(file: File, mimeType: String, chooserTitle: Int) {
    val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        clipData = ClipData.newUri(contentResolver, file.name, uri)
    }
    startActivity(Intent.createChooser(intent, getString(chooserTitle)))
}

internal fun Uri.isLocalWorkoutDocument(): Boolean =
    scheme == ContentResolver.SCHEME_CONTENT && authority in LocalDocumentAuthorities

private val LocalDocumentAuthorities = setOf("com.android.externalstorage.documents", "com.android.providers.downloads.documents")
