package tech.mmarca.openvitals.features.backup

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.text.Normalizer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test
import tech.mmarca.openvitals.features.devicesync.protocol.SyncItem

/** The backup file: it opens with its password and whole, and with nothing else. */
class BackupContainerTest {

    private val manifest = BackupManifest(
        createdAtMillis = 1_780_000_000_000,
        appVersionName = "2.20.0",
        appVersionCode = 42,
        recordTypes = listOf("StepsRecord", "Medication"),
    )

    private fun item(key: String, type: String = "StepsRecord", payload: String = "payload-$key") =
        SyncItem(key = key, recordType = type, payload = payload.toByteArray(), originPackage = "com.example.tracker")

    private fun write(password: String = Password, batches: List<List<SyncItem>> = Batches): ByteArray {
        val out = ByteArrayOutputStream()
        val writer = BackupWriter(out, password, manifest, kdfRounds = TestRounds)
        batches.forEach(writer::writeBatch)
        writer.finish()
        return out.toByteArray()
    }

    private fun readAll(bytes: ByteArray, password: String = Password): List<SyncItem> {
        val reader = BackupReader.open(ByteArrayInputStream(bytes), password)
        val items = mutableListOf<SyncItem>()
        while (true) items += reader.nextBatch() ?: break
        return items
    }

    private fun failureOf(bytes: ByteArray, password: String = Password): BackupFailure? = try {
        readAll(bytes, password)
        null
    } catch (e: BackupFormatException) {
        e.failure
    }

    /** Where each chunk starts and ends in [bytes], after the preamble. */
    private fun chunkRanges(bytes: ByteArray): List<IntRange> {
        val headerLength = ((bytes[5].toInt() and 0xFF) shl 8) or (bytes[6].toInt() and 0xFF)
        var offset = 7 + headerLength
        val ranges = mutableListOf<IntRange>()
        while (offset < bytes.size) {
            val length = ((bytes[offset + 1].toInt() and 0xFF) shl 24) or ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
                ((bytes[offset + 3].toInt() and 0xFF) shl 8) or (bytes[offset + 4].toInt() and 0xFF)
            ranges += offset until offset + 5 + length
            offset += 5 + length
        }
        return ranges
    }

    @Test
    fun `what was written comes back, with the manifest and the counts`() {
        val reader = BackupReader.open(ByteArrayInputStream(write()), Password)
        assertEquals(manifest, reader.manifest)
        val items = mutableListOf<SyncItem>()
        while (true) items += reader.nextBatch() ?: break

        val expected = Batches.flatten()
        assertEquals(expected.map { it.key }, items.map { it.key })
        assertEquals(expected.map { it.recordType }, items.map { it.recordType })
        expected.zip(items).forEach { (want, got) -> assertArrayEquals(want.payload, got.payload) }
        assertEquals("com.example.tracker", items.first().originPackage)
        assertEquals(mapOf("StepsRecord" to 2, "Medication" to 1), reader.countsByType)
        assertNull(reader.nextBatch())
    }

    @Test
    fun `a backup with no records is still a whole backup`() {
        assertEquals(emptyList<SyncItem>(), readAll(write(batches = emptyList())))
    }

    @Test
    fun `a wrong password opens nothing`() {
        assertEquals(BackupFailure.WRONG_PASSWORD, failureOf(write(), "not the password"))
    }

    @Test
    fun `the same word in composed and decomposed form is the same password`() {
        val composed = Normalizer.normalize("pässwörd-señal", Normalizer.Form.NFC)
        val decomposed = Normalizer.normalize(composed, Normalizer.Form.NFD)
        assertFalse(composed == decomposed)
        assertEquals(Batches.flatten().size, readAll(write(password = composed), decomposed).size)
    }

    @Test
    fun `nothing a backup holds is readable in the file`() {
        val text = write().toString(Charsets.ISO_8859_1)
        for (secret in listOf("StepsRecord", "Medication", "payload", "com.example", "2.20.0", Password)) {
            assertFalse("$secret is in the clear", text.contains(secret))
        }
    }

    @Test
    fun `two backups of the same data share no key material`() {
        val first = write()
        val second = write()
        assertFalse(first.contentEquals(second))
        // The header differs (salt, nonce prefix), and so does every sealed chunk.
        assertFalse(first.copyOfRange(7, 90).contentEquals(second.copyOfRange(7, 90)))
    }

    @Test
    fun `a file that is not a backup is told apart from a damaged one`() {
        assertEquals(BackupFailure.NOT_A_BACKUP, failureOf(ByteArray(0)))
        assertEquals(BackupFailure.NOT_A_BACKUP, failureOf("{\"format\":1,\"entries\":[]}".toByteArray()))
        assertEquals(BackupFailure.NOT_A_BACKUP, failureOf("OVB".toByteArray()))
    }

    @Test
    fun `a later container version is refused as newer, not as damaged`() {
        val bytes = write().also { it[4] = (BackupFormat.ContainerVersion + 1).toByte() }
        assertEquals(BackupFailure.NEWER_VERSION, failureOf(bytes))
    }

    @Test
    fun `a changed header fails like a wrong password, before anything is read`() {
        val bytes = write()
        // Inside the header JSON: every chunk is bound to these bytes.
        val index = bytes.toString(Charsets.ISO_8859_1).indexOf("\"salt\":\"") + 9
        bytes[index] = if (bytes[index] == 'A'.code.toByte()) 'B'.code.toByte() else 'A'.code.toByte()
        assertEquals(BackupFailure.WRONG_PASSWORD, failureOf(bytes))
    }

    @Test
    fun `a file cut short anywhere is damaged`() {
        val bytes = write()
        val chunks = chunkRanges(bytes)
        // Without the closing chunk, mid-chunk, and mid chunk header.
        for (cut in listOf(chunks.last().first, chunks[1].first + 20, chunks[1].first + 2, chunks[0].last + 1)) {
            assertEquals("cut at $cut", BackupFailure.DAMAGED, failureOf(bytes.copyOf(cut)))
        }
    }

    @Test
    fun `a changed, moved or dropped chunk is damaged`() {
        val bytes = write()
        val chunks = chunkRanges(bytes)
        assertEquals(4, chunks.size) // manifest, two batches, end

        val flipped = bytes.copyOf().also { it[chunks[2].first + 10] = (it[chunks[2].first + 10] + 1).toByte() }
        assertEquals(BackupFailure.DAMAGED, failureOf(flipped))

        val head = bytes.copyOfRange(0, chunks[1].first)
        val swapped = head + bytes.copyOfRange(chunks[2].first, chunks[2].last + 1) +
            bytes.copyOfRange(chunks[1].first, chunks[1].last + 1) + bytes.copyOfRange(chunks[3].first, bytes.size)
        assertEquals(BackupFailure.DAMAGED, failureOf(swapped))

        val dropped = head + bytes.copyOfRange(chunks[2].first, bytes.size)
        assertEquals(BackupFailure.DAMAGED, failureOf(dropped))
    }

    @Test
    fun `bytes after the closing chunk are damage`() {
        assertEquals(BackupFailure.DAMAGED, failureOf(write() + byteArrayOf(0)))
    }

    @Test
    fun `a header asking for absurd key rounds is refused without doing them`() {
        val bytes = write()
        val text = bytes.toString(Charsets.ISO_8859_1)
        val patched = text.replace("\"rounds\":$TestRounds", "\"rounds\":999999999")
        // Same length, so the header length still holds.
        assertEquals(text.length, patched.length - (9 - "$TestRounds".length))
        val rebuilt = patched.toByteArray(Charsets.ISO_8859_1)
        val headerLength = (((bytes[5].toInt() and 0xFF) shl 8) or (bytes[6].toInt() and 0xFF)) + (9 - "$TestRounds".length)
        rebuilt[5] = (headerLength ushr 8).toByte()
        rebuilt[6] = headerLength.toByte()
        assertEquals(BackupFailure.DAMAGED, failureOf(rebuilt))
    }

    @Test
    fun `a writer that was closed takes no more`() {
        val writer = BackupWriter(ByteArrayOutputStream(), Password, manifest, kdfRounds = TestRounds)
        writer.finish()
        try {
            writer.writeBatch(listOf(item("late")))
            fail("wrote after finish")
        } catch (expected: IllegalStateException) {
            // The file is closed.
        }
    }

    private companion object {
        const val Password = "correct horse battery"

        /** The real count takes a second a file. The format is the same at any count. */
        const val TestRounds = 1_000
    }

    private val Batches: List<List<SyncItem>>
        get() = listOf(listOf(item("a"), item("b")), listOf(item("m", type = "Medication")))
}
