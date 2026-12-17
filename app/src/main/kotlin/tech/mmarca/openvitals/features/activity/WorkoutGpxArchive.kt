package tech.mmarca.openvitals.features.activity

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import tech.mmarca.openvitals.features.manualentry.activity.routeimport.MaxRouteFileBytes

internal const val MaxWorkoutZipEntries = 512
internal const val MaxWorkoutZipBytes = 128L * 1024 * 1024
private const val MaxWorkoutZipFileBytes = MaxWorkoutZipBytes + 4 * 1024 * 1024
private const val MaxWorkoutZipDirectoryBytes = 2 * 1024 * 1024

internal fun InputStream.copyWorkoutZipTo(file: File) {
    file.outputStream().use { copyWorkoutBytes(it, MaxWorkoutZipFileBytes) }
}

/** Validate every entry before importing anything; names never become extraction paths. */
internal fun File.stageWorkoutGpxEntries(directory: File): List<Pair<String, File>> {
    val count = checkedWorkoutZipEntryCount()
    return ZipFile(this).use { zip ->
        require(zip.size() == count)
        zip.stageWorkoutGpxEntries(directory)
    }
}

private fun ZipFile.stageWorkoutGpxEntries(directory: File): List<Pair<String, File>> {
    val names = mutableSetOf<String>()
    var remaining = MaxWorkoutZipBytes
    return entries().asSequence().mapNotNull { entry ->
        val name = entry.name.trimEnd('/')
        require('\\' !in name && ':' !in name && name.split('/').none { it.isEmpty() || it == "." || it == ".." })
        require(names.add(name))
        require(entry.size in 0L..remaining)
        val isGpx = !entry.isDirectory && name.endsWith(".gpx", ignoreCase = true)
        val file = if (isGpx) File.createTempFile("workout-", ".gpx", directory) else null
        val crc = CRC32()
        val count = getInputStream(entry).use { input ->
            val limit = if (isGpx) minOf(remaining, MaxRouteFileBytes.toLong()) else remaining
            if (file == null) input.copyWorkoutBytes(null, limit, crc)
            else file.outputStream().use { input.copyWorkoutBytes(it, limit, crc) }
        }
        require(count == entry.size && crc.value == entry.crc)
        remaining -= count
        file?.let { name.substringAfterLast('/') to it }
    }.toList().also { require(it.isNotEmpty()) }
}

/** Bound the central-directory allocation before ZipFile opens an untrusted archive. */
private fun File.checkedWorkoutZipEntryCount(): Int = RandomAccessFile(this, "r").use { file ->
    val length = file.length()
    require(length in 22L..MaxWorkoutZipFileBytes)
    val tail = ByteArray(minOf(length, 65_557L).toInt()) // Fixed EOCD plus the largest ZIP comment.
    val from = length - tail.size
    file.seek(from)
    file.readFully(tail)
    val bytes = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN)
    fun word(at: Int) = bytes.getShort(at).toInt() and 0xffff
    val end = (tail.size - 22 downTo 0).firstOrNull { at ->
        bytes.getInt(at) == 0x06054b50 && at + 22 + word(at + 20) == tail.size
    } ?: throw IOException("Workout ZIP has no central directory.")
    val count = word(end + 10)
    val directorySize = bytes.getInt(end + 12)
    val directoryOffset = bytes.getInt(end + 16)
    require(word(end + 4) == 0 && word(end + 6) == 0 && word(end + 8) == count)
    require(count in 1..MaxWorkoutZipEntries && directorySize in 1..MaxWorkoutZipDirectoryBytes)
    require(directoryOffset >= 0 && directoryOffset.toLong() + directorySize == from + end)
    count
}

internal class WorkoutGpxZip(private val zip: ZipOutputStream) {
    private var entries = 0
    private var expanded = 0L

    fun write(name: String, payload: File) {
        val size = payload.length()
        require(entries < MaxWorkoutZipEntries && size in 1L..MaxRouteFileBytes.toLong() && expanded + size <= MaxWorkoutZipBytes)
        zip.putNextEntry(ZipEntry(name).apply { time = 946684800000L }) // Never store the workout's date in ZIP metadata.
        payload.inputStream().use { it.copyWorkoutBytes(zip, size) }
        zip.closeEntry()
        entries++
        expanded += size
    }
}

private fun InputStream.copyWorkoutBytes(output: OutputStream?, limit: Long, crc: CRC32? = null): Long {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var count = 0L
    while (true) {
        val read = read(buffer)
        if (read == -1) return count
        count += read
        if (count > limit) throw IOException("Workout ZIP size limit exceeded.")
        crc?.update(buffer, 0, read)
        output?.write(buffer, 0, read)
    }
}
