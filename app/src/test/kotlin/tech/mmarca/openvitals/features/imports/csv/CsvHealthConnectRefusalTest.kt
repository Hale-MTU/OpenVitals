package tech.mmarca.openvitals.features.imports.csv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A record Health Connect's validation refuses costs that record (Play Console: the WeightRecord
 * constructor threw "Record time must not be in the future" while the confirm step drew its
 * preview). The platform check itself only runs on a device, so the guard is driven directly.
 */
class CsvHealthConnectRefusalTest {
    private val row = CsvRow(rowNumber = 7, fields = listOf("2999-01-01", "80"))

    @Test fun `a refused record is dropped and named against its row and column`() {
        val diagnostics = mutableListOf<CsvImportDiagnostic>()

        val record = refusedByHealthConnectOrRecord<CsvConvertedRecord>(row, columnIndex = 1, diagnostics) {
            throw IllegalArgumentException("Record time must not be in the future")
        }

        assertNull(record)
        assertEquals(
            listOf(CsvImportDiagnostic(rowNumber = 7, reason = CsvImportDiagnosticReason.WRITE_FAILED, columnIndex = 1)),
            diagnostics,
        )
    }

    @Test fun `a record Health Connect takes passes through untouched`() {
        val diagnostics = mutableListOf<CsvImportDiagnostic>()

        val value = refusedByHealthConnectOrRecord(row, columnIndex = 1, diagnostics) { "built" }

        assertEquals("built", value)
        assertTrue(diagnostics.isEmpty())
    }
}
