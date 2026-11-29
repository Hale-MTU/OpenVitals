package tech.mmarca.openvitals.features.manualentry.activity.routeimport

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import io.mockk.every
import io.mockk.mockk
import java.io.FileNotFoundException
import java.io.InputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The wellness HRV fallback runs after a bulk import already failed on the file, outside that
 * failure's handling: a throw here crashed the import (Play Console, IllegalArgumentException from
 * readBytesBounded). Each file it cannot read holds no readings instead.
 */
class RouteFileImporterWellnessHrvTest {
    private val resolver = mockk<ContentResolver>()
    private val context = mockk<Context> { every { contentResolver } returns resolver }
    private val uri = mockk<Uri>()
    private val importer = RouteFileImporter(context, mockk(relaxed = true))

    @Test fun `a file over the size cap holds no readings`() = runTest {
        every { resolver.openInputStream(uri) } answers { EndlessZeros() }

        assertEquals(emptyList<FitHrvReading>(), importer.importFitWellnessHrv(uri))
    }

    @Test fun `a file moved or no longer readable holds no readings`() = runTest {
        every { resolver.openInputStream(uri) } throws FileNotFoundException("gone")
        assertEquals(emptyList<FitHrvReading>(), importer.importFitWellnessHrv(uri))

        every { resolver.openInputStream(uri) } throws SecurityException("grant revoked")
        assertEquals(emptyList<FitHrvReading>(), importer.importFitWellnessHrv(uri))
    }

    /** Past any cap without holding the bytes up front. */
    private class EndlessZeros : InputStream() {
        override fun read(): Int = 0

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            b.fill(0, off, off + len)
            return len
        }
    }
}
