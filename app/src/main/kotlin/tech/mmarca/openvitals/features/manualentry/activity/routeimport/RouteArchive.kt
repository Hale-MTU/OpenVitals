package tech.mmarca.openvitals.features.manualentry.activity.routeimport

import java.util.zip.ZipInputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

internal class RouteArchiveEntry(val name: String, val bytes: ByteArray)

private const val MaxZipEntries = 1_024
private const val MaxExpandedBytes = 48 * 1024 * 1024

/** Read in place, never unpack paths. Count ignored entries too: closeEntry inflates them. */
internal inline fun ByteArray.forEachRouteEntry(
    entryLimit: Int = MaxRouteFileBytes,
    sizeError: String = "Activity archive is too large.",
    maxEntries: Int = MaxZipEntries,
    maxExpanded: Int = MaxExpandedBytes,
    accept: (String) -> Boolean,
    consume: (RouteArchiveEntry) -> Unit,
) {
    var count = 0
    var remaining = maxExpanded
    ZipInputStream(inputStream()).use { input ->
        while (true) {
            val entry = input.nextEntry ?: break
            require(++count <= maxEntries) { "Too many archive entries." }
            val path = entry.name.replace('\\', '/')
            val name = path.substringAfterLast('/')
            val wanted = !entry.isDirectory && !path.startsWith('/') && ".." !in path.split('/') &&
                "__MACOSX" !in path.split('/') && !name.startsWith('.') && accept(name)
            val limit = if (wanted) minOf(remaining, entryLimit) else remaining
            require(entry.size <= limit) { sizeError }
            if (wanted) {
                val bytes = input.readBytesBounded(limit, sizeError)
                remaining -= bytes.size
                consume(RouteArchiveEntry(path, bytes))
            } else {
                val buffer = ByteArray(8192)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    remaining -= read
                    require(remaining >= 0) { "Activity archive is too large." }
                }
            }
        }
    }
}

internal fun ByteArray.workoutEntries(): Flow<RouteArchiveEntry> = flow {
    var found = false
    forEachRouteEntry(accept = { name -> RouteFolderScanner.WorkoutExtensions.any { name.endsWith(it, true) } }) {
        currentCoroutineContext().ensureActive()
        found = true
        emit(RouteArchiveEntry(it.name.substringAfterLast('/'), it.bytes))
    }
    require(found) { "No activity files in the archive." }
}
