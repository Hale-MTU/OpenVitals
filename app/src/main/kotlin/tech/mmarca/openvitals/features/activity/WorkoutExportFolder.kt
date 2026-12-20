package tech.mmarca.openvitals.features.activity

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import java.io.File
import java.io.IOException

internal fun workoutExportFolderPicker() = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
    putExtra(Intent.EXTRA_LOCAL_ONLY, true)
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
}

// EXTRA_LOCAL_ONLY is advisory. Accept only the system provider for device and SD card storage.
internal fun Uri.isLocalWorkoutExportTree() = scheme == ContentResolver.SCHEME_CONTENT &&
    authority == "com.android.externalstorage.documents" && DocumentsContract.isTreeUri(this)

internal fun ContentResolver.writeNewWorkoutFile(tree: Uri, type: String, name: String, file: File) {
    require(tree.isLocalWorkoutExportTree())
    val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    val target = DocumentsContract.createDocument(this, parent, type, name) ?: throw IOException()
    var ours = true
    try {
        val descriptor = openFileDescriptor(target, "rw") ?: throw IOException()
        ParcelFileDescriptor.AutoCloseOutputStream(descriptor).use { output ->
            // Never truncate or delete a file another writer has filled.
            ours = descriptor.statSize == 0L
            if (!ours) throw IOException()
            file.inputStream().use { it.copyTo(output) }
            output.fd.sync()
        }
    } catch (error: Exception) {
        if (ours) runCatching { DocumentsContract.deleteDocument(this, target) }
        throw error
    }
}
