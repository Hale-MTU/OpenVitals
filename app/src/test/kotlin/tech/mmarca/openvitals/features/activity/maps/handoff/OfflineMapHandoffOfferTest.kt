package tech.mmarca.openvitals.features.activity.maps.handoff

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineMapHandoffOfferTest {
    private fun file(name: String, size: Long = 10L) = OfferedFile("content://bridge.maps/maps/$name", name, size)

    @Test
    fun `an offer takes the map and its elevation tiles`() {
        val offer = OfflineMapHandoffOffer.from(
            listOf(file("andorra.map", 2_553_519), file("N42E001.hgt.zip", 1_900_000), file("N42E002.hgt.zip", 1_100_000)),
        )

        assertEquals("andorra.map", offer.map?.name)
        assertEquals(listOf("N42E001.hgt.zip", "N42E002.hgt.zip"), offer.tiles.map { it.name })
        assertEquals(3_000_000L, offer.tileBytes)
    }

    @Test
    fun `files that are neither a map nor a tile are left out, and so is a second map`() {
        val offer = OfflineMapHandoffOffer.from(
            listOf(file("notes.txt"), file("spain.pmtiles"), file("andorra.map"), file("N45E007.gpx")),
        )

        assertEquals("spain.pmtiles", offer.map?.name)
        assertTrue(offer.tiles.isEmpty())
    }

    @Test
    fun `one tile per cell, and the same file once`() {
        val offer = OfflineMapHandoffOffer.from(
            listOf(file("N45E007.hgt"), file("N45E007.hgt.zip"), file("N45E007.hgt")),
        )

        assertEquals(listOf("N45E007.hgt"), offer.tiles.map { it.name })
    }

    @Test
    fun `an offer of nothing importable is empty`() {
        assertTrue(OfflineMapHandoffOffer.from(listOf(file("readme.md"))).isEmpty)
        assertTrue(OfflineMapHandoffOffer.from(emptyList()).isEmpty)
    }
}
