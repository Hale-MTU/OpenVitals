package tech.mmarca.openvitals.features.activity.maps

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.system.Os
import androidx.work.WorkManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import java.io.FileNotFoundException
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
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
        mockkStatic(Os::class)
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
        path: String = "/storage/emulated/0/Download/estonia.map",
    ) {
        every { resolver.openFileDescriptor(uri, "r") } returns mockk(relaxed = true) { every { fd } returns 7 }
        every { Os.readlink("/proc/self/fd/7") } returns path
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
        for (path in listOf("/storage/emulated/0/Download/a.map", "/mnt/user/0/emulated/0/Download/a.map", "/data/media/0/Download/a.map")) {
            original(authority = Downloads, documentId = "msf:12", path = path)
            assertTrue(path, offered())
        }
    }

    @Test fun `a file Downloads lists from an SD card, or from nobody knows where, is not`() = runTest {
        for (path in listOf("/storage/1A2B-3C4D/Download/a.map", "/mnt/user/0/1A2B-3C4D/emulated/a.map", "/mnt/media_rw/1A2B-3C4D/a.map", "pipe:[12]")) {
            original(authority = Downloads, documentId = "msf:12", path = path)
            assertFalse(path, offered())
        }
        every { resolver.openFileDescriptor(uri, "r") } throws FileNotFoundException()
        assertFalse(offered())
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

    @Test fun `a file that changed after the offer, or is no longer ours to delete, is kept and says so`() = runTest {
        every { DocumentsContract.deleteDocument(resolver, uri) } returns true
        assertEquals(OfflineMapOriginalDeletion.DELETED, delete())

        original(size = 640)
        assertEquals(OfflineMapOriginalDeletion.KEPT, delete())
        original(writeGrant = PackageManager.PERMISSION_DENIED)
        assertEquals(OfflineMapOriginalDeletion.KEPT, delete())
        every { resolver.query(uri, any(), any(), any(), any()) } throws SecurityException()
        assertEquals(OfflineMapOriginalDeletion.KEPT, delete())
        verify(exactly = 1) { DocumentsContract.deleteDocument(any(), any()) }

        original()
        every { DocumentsContract.deleteDocument(resolver, uri) } throws IllegalStateException("Failed to delete")
        assertEquals(OfflineMapOriginalDeletion.KEPT, delete())
    }

    @Test fun `a file that is no longer at its address is gone, not kept`() = runTest {
        every { resolver.query(uri, any(), any(), any(), any()) } returns null
        assertEquals(OfflineMapOriginalDeletion.GONE, delete())
        every { resolver.query(uri, any(), any(), any(), any()) } returns mockk<Cursor>(relaxed = true) { every { moveToFirst() } returns false }
        assertEquals(OfflineMapOriginalDeletion.GONE, delete())
    }

    private suspend fun delete() = OfflineMapImportWorkController(context).deleteOriginal(result)

    private companion object {
        const val Downloads = "com.android.providers.downloads.documents"
    }
}
