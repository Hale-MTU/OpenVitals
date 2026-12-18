package tech.mmarca.openvitals.features.activity.maps.handoff

import tech.mmarca.openvitals.core.geo.HgtTileKey
import tech.mmarca.openvitals.features.activity.maps.OfflineMapPackFormat

/** A file another app offered: its URI, and the name and size its provider gave. */
data class OfferedFile(val uri: String, val name: String, val sizeBytes: Long)

/**
 * What OpenVitals takes from an offer: one map pack, and elevation tiles, one per cell. Anything
 * else is left out, and so is a second map: the import runs one map at a time.
 */
data class OfflineMapHandoffOffer(val map: OfferedFile?, val tiles: List<OfferedFile>) {
    val isEmpty: Boolean get() = map == null && tiles.isEmpty()
    val tileBytes: Long get() = tiles.sumOf { it.sizeBytes.coerceAtLeast(0L) }

    companion object {
        fun from(files: List<OfferedFile>): OfflineMapHandoffOffer {
            val distinct = files.distinctBy { it.uri }
            val map = distinct.firstOrNull { OfflineMapPackFormat.fromFileName(it.name) != null }
            val tiles = distinct
                .filter { it != map && it.isTileFile() }
                .distinctBy { HgtTileKey.parse(it.name) }
            return OfflineMapHandoffOffer(map, tiles)
        }

        private fun OfferedFile.isTileFile(): Boolean =
            HgtTileKey.parse(name) != null &&
                TileExtensions.any { name.endsWith(it, ignoreCase = true) }

        private val TileExtensions = listOf(".hgt", ".hgt.zip", ".zip")
    }
}
