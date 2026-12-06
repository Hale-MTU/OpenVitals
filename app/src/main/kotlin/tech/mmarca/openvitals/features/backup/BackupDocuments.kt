package tech.mmarca.openvitals.features.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream
import javax.inject.Inject

/** The files the user picked in the system picker. Wherever that is: the phone, a card, a USB drive. */
open class BackupDocuments @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    /** Opens [uri] to be written from its start. */
    open fun write(uri: Uri): OutputStream =
        context.contentResolver.openOutputStream(uri, "wt") ?: throw FileNotFoundException()

    open fun read(uri: Uri): InputStream =
        context.contentResolver.openInputStream(uri) ?: throw FileNotFoundException()

    /** Removes a file an export did not finish, so half a backup is not left looking like one. Best effort. */
    open fun discard(uri: Uri) {
        runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
    }
}
