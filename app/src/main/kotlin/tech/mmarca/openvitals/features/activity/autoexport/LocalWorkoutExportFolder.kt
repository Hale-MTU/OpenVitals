package tech.mmarca.openvitals.features.activity.autoexport

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.webkit.MimeTypeMap
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import kotlinx.coroutines.sync.Mutex

internal fun workoutExportFolderPicker(): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
    putExtra(Intent.EXTRA_LOCAL_ONLY, true)
    addFlags(LocalTreeGrants.Flags or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
}

// Android grants are UID-wide, not reference counted. Serialize changes to the export folder's grant.
internal object LocalTreeGrants {
    const val Flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    val changes = Mutex()

    fun releaseIfUnused(context: Context, uri: Uri) {
        // An unreadable journal cannot prove the grant is unused.
        runCatching {
            if (!context.workoutExportJournal().read().usesFolder(uri.toString())) {
                context.contentResolver.releasePersistableUriPermission(uri, Flags)
            }
        }
    }
}

// EXTRA_LOCAL_ONLY is advisory; other providers can still offer remote folders.
internal fun Uri.isLocalWorkoutExportTree(): Boolean = scheme == ContentResolver.SCHEME_CONTENT &&
    authority == "com.android.externalstorage.documents" && DocumentsContract.isTreeUri(this)

internal fun String.workoutExportFolderName(): String {
    val id = DocumentsContract.getTreeDocumentId(Uri.parse(this))
    return id.substringAfter(':').trimEnd('/').substringAfterLast('/').ifEmpty { id.substringBefore(':') }
}

internal class LocalWorkoutExportFolder(
    private val resolver: ContentResolver,
    private val tree: Uri,
) : WorkoutExportFolder {
    private val treeId = DocumentsContract.getTreeDocumentId(tree)
    private val parent = documentUri(treeId)

    fun checkAccess(requirePersisted: Boolean = true) {
        if (requirePersisted && !resolver.persistedUriPermissions.any { it.uri == tree && it.isReadPermission && it.isWritePermission }) {
            throw WorkoutExportFolderUnavailable()
        }
        val columns = arrayOf(Document.COLUMN_MIME_TYPE, Document.COLUMN_FLAGS)
        resolver.query(parent, columns, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && cursor.getString(0) == Document.MIME_TYPE_DIR &&
                (cursor.getInt(1) and Document.FLAG_DIR_SUPPORTS_CREATE) != 0
            ) return
        }
        throw WorkoutExportFolderUnavailable()
    }

    override fun find(name: String): String? {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, treeId)
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        var found: String? = null
        resolver.query(children, columns, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val displayName = cursor.getString(1)
                if (!name.equals(displayName, ignoreCase = true)) continue
                if (found != null || displayName != name || cursor.getString(2) == Document.MIME_TYPE_DIR) {
                    throw WorkoutExportConflict()
                }
                found = cursor.getString(0) ?: throw WorkoutExportConflict()
            }
            return found
        }
        throw WorkoutExportFolderUnavailable()
    }

    override fun createFinal(name: String): String {
        val mimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.'))
            ?: "application/octet-stream"
        // The system storage provider creates this exclusively; a rename can replace a racing file.
        val created = DocumentsContract.createDocument(resolver, parent, mimeType, name) ?: throw IOException()
        if (created.scheme != parent.scheme || created.authority != parent.authority) throw WorkoutExportConflict()
        return DocumentsContract.getDocumentId(created)
    }

    override fun writeFreshFinal(id: String, payload: File) {
        val descriptor = resolver.openFileDescriptor(documentUri(id), "rw") ?: throw IOException()
        ParcelFileDescriptor.AutoCloseOutputStream(descriptor).use { destination ->
            if (descriptor.statSize != 0L) throw WorkoutExportConflict()
            payload.inputStream().use { it.copyTo(destination) }
        }
    }

    override fun matches(id: String, payload: File): Boolean {
        val input = resolver.openInputStream(documentUri(id)) ?: throw IOException()
        return input.use { remote ->
            val document = DataInputStream(remote)
            val expected = ByteArray(DEFAULT_BUFFER_SIZE)
            val actual = ByteArray(DEFAULT_BUFFER_SIZE)
            payload.inputStream().use { local ->
                while (true) {
                    val count = local.read(expected)
                    if (count == -1) break
                    try {
                        document.readFully(actual, 0, count)
                    } catch (_: EOFException) {
                        return false
                    }
                    if ((0 until count).any { actual[it] != expected[it] }) return false
                }
            }
            document.read() == -1
        }
    }

    private fun documentUri(id: String): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
}
