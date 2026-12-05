package tech.mmarca.openvitals.openwatch

import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tech.mmarca.openlink.OpenLinkElevationTile
import tech.mmarca.openvitals.core.geo.HgtResolution
import tech.mmarca.openvitals.core.geo.HgtTileKey
import tech.mmarca.openvitals.features.activity.elevation.ElevationTile
import tech.mmarca.openvitals.features.activity.elevation.ElevationTileLibraryState

/** Which tiles OpenWatch is offered: all of them while correction is on, none while it is off. */
@OptIn(ExperimentalCoroutinesApi::class)
class OpenWatchElevationTilesTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val library = MutableStateFlow(ElevationTileLibraryState())
    private val enabled = MutableStateFlow(true)
    private val shared = OpenWatchElevationTiles(library, enabled)

    private fun tile(longitude: Int, importedAt: Long = AT, file: File = File(temporaryFolder.root, "N45E00$longitude.hgt")) = ElevationTile(
        key = HgtTileKey(45, longitude),
        resolution = HgtResolution.THREE_ARC_SECOND,
        sizeBytes = SMALL,
        importedAtMillis = importedAt,
        path = file.absolutePath,
    )

    private fun link(longitude: Int, at: Long = AT) = OpenLinkElevationTile(45, longitude, SMALL, at)

    private fun TestScope.offers(): List<List<OpenLinkElevationTile>> {
        val offers = mutableListOf<List<OpenLinkElevationTile>>()
        backgroundScope.launch { shared.offers.collect { offers += it } }
        runCurrent()
        return offers
    }

    @Test
    fun `every imported tile is offered by its cell, size and import time`() = runTest {
        library.value = ElevationTileLibraryState(listOf(tile(7), tile(8)))

        assertEquals(listOf(listOf(link(7), link(8))), offers())
    }

    @Test
    fun `an import, a replacement and a deletion are each offered again`() = runTest {
        val offers = offers()
        assertEquals(listOf(emptyList<OpenLinkElevationTile>()), offers)

        library.value = ElevationTileLibraryState(listOf(tile(7)))
        runCurrent()
        library.value = ElevationTileLibraryState(listOf(tile(7, importedAt = AT + 60_000)))
        runCurrent()
        library.value = ElevationTileLibraryState()
        runCurrent()

        assertEquals(
            listOf(emptyList(), listOf(link(7)), listOf(link(7, at = AT + 60_000)), emptyList()),
            offers,
        )
    }

    @Test
    fun `with correction switched off no tile is offered, so OpenWatch drops its copy`() = runTest {
        library.value = ElevationTileLibraryState(listOf(tile(7)))
        val offers = offers()

        enabled.value = false
        runCurrent()
        enabled.value = true
        runCurrent()

        assertEquals(listOf(listOf(link(7)), emptyList(), listOf(link(7))), offers)
    }

    @Test
    fun `a tile is opened only while the library holds that very file`() {
        val file = temporaryFolder.newFile("N45E007.hgt")
        library.value = ElevationTileLibraryState(listOf(tile(7, file = file)))

        assertEquals(file, shared.fileOf(link(7)))
        // Replaced since it was offered, another cell, or deleted from disk.
        assertNull(shared.fileOf(link(7, at = AT + 60_000)))
        assertNull(shared.fileOf(link(8)))
        file.delete()
        assertNull(shared.fileOf(link(7)))
    }

    private companion object {
        const val AT = 1_800_000_000_000L
        val SMALL = HgtResolution.THREE_ARC_SECOND.byteSize
    }
}
