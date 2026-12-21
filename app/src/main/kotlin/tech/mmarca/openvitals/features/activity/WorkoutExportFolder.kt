package tech.mmarca.openvitals.features.activity

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import java.io.File
import java.io.IOException

/** Any folder the picker offers, as the single export and the backup take. */
internal fun workoutExportFolderPicker() = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)

internal fun ContentResolver.writeNewWorkoutFile(tree: Uri, type: String, name: String, file: File) {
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
