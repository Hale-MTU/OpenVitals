package tech.mmarca.openvitals.features.activity.maps

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.work.WorkManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Deleting a file cannot be undone, so it is offered only where that is safe and frees space. */
class OfflineMapOriginalTest {
    private val uri = mockk<Uri>()
    private val resolver = mockk<ContentResolver>()
    private val context = mockk<Context>()
    private val result = OfflineMapImportResult(mapId = "estonia-1", displayName = "estonia", sizeBytes = 512, source = "content://picked")

    @Before fun setUp() {
        mockkObject(WorkManager.Companion)
        every { WorkManager.getInstance(any()) } returns mockk(relaxed = true)
        mockkStatic(Uri::class)
        mockkStatic(DocumentsContract::class)
        every { Uri.parse("content://picked") } returns uri
        every { context.contentResolver } returns resolver
        original()
    }

    @After fun tearDown() = unmockkAll()

    private fun original(
        authority: String = "com.android.externalstorage.documents",
        writeGrant: Int = PackageManager.PERMISSION_GRANTED,
        flags: Int = Document.FLAG_SUPPORTS_DELETE,
        size: Long = 512,
        documentId: String = "primary:Download/estonia.map",
    ) {
        every { uri.authority } returns authority
        every { DocumentsContract.getDocumentId(uri) } returns documentId
        every { context.checkCallingOrSelfUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } returns writeGrant
        every { resolver.query(uri, any(), any(), any(), any()) } returns mockk<Cursor>(relaxed = true) {
            every { moveToFirst() } returns true
            every { getInt(0) } returns flags
            every { getLong(1) } returns size
        }
    }

    private suspend fun offered() = OfflineMapImportWorkController(context).hasOriginal(result)

    @Test fun `the picked file on the phone is offered`() = runTest {
        assertTrue(offered())
        original(authority = "com.android.providers.downloads.documents", documentId = "msf:12")
        assertTrue(offered())
    }

    @Test fun `a file in a cloud drive or on a USB stick is not`() = runTest {
        original(authority = "com.google.android.apps.docs.storage")
        assertFalse(offered())
        original(documentId = "1A2B-3C4D:estonia.map")
        assertFalse(offered())
    }

    @Test fun `nor one that changed since, or that may not be deleted, or is gone`() = runTest {
        original(size = 640)
        assertFalse(offered())
        original(flags = 0)
        assertFalse(offered())
        original(writeGrant = PackageManager.PERMISSION_DENIED)
        assertFalse(offered())
        original()
        every { resolver.query(uri, any(), any(), any(), any()) } throws IllegalArgumentException("Missing file")
        assertFalse(offered())
    }

    @Test fun `an import without a source, as a handed-over map's, has no original`() = runTest {
        assertFalse(OfflineMapImportWorkController(context).hasOriginal(result.copy(source = null)))
    }

    @Test fun `a file that changed after the offer is left alone`() = runTest {
        every { DocumentsContract.deleteDocument(resolver, uri) } returns true
        assertTrue(OfflineMapImportWorkController(context).deleteOriginal(result))

        original(size = 640)
        assertFalse(OfflineMapImportWorkController(context).deleteOriginal(result))
        verify(exactly = 1) { DocumentsContract.deleteDocument(any(), any()) }
    }
}
