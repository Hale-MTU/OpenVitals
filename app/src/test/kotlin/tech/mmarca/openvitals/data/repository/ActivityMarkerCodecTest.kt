package tech.mmarca.openvitals.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ActivityMarkerCodecTest {
    @Test fun `legacy active and saved rows keep marker identity and text`() {
        val marker = LegacyRow.decodeActivityMarkers().single()

        assertEquals("marker-id", marker.id)
        assertEquals("Lookout", marker.name)
        assertEquals("Note", marker.note)
        assertNull(marker.photoId)
        assertEquals(listOf(marker), listOf(marker).encodeActivityMarkers().decodeActivityMarkers())
    }

    @Test fun `only opaque photo identifiers survive marker persistence`() {
        val marker = LegacyRow.decodeActivityMarkers().single()
        val linked = marker.copy(photoId = "ca9b03e3-8d9a-48c5-b49a-60ce75988447")
        assertEquals(linked, listOf(linked).encodeActivityMarkers().decodeActivityMarkers().single())
        listOf("../private.jpg", "content://private/file", "/data/marker.jpg").forEach { unsafe ->
            assertEquals(marker, "$LegacyRow,$unsafe".decodeActivityMarkers().single())
            assertEquals(marker, listOf(marker.copy(photoId = unsafe)).encodeActivityMarkers().decodeActivityMarkers().single())
        }
    }

    @Test fun `trim verifies legacy and photo rows without silently dropping malformed attachments`() {
        val marker = LegacyRow.decodeActivityMarkers().single()
        val linked = marker.copy(photoId = "ca9b03e3-8d9a-48c5-b49a-60ce75988447")
        assertEquals(listOf(marker), LegacyRow.decodeActivityMarkersOrNull())
        assertEquals(listOf(linked), listOf(linked).encodeActivityMarkers().decodeActivityMarkersOrNull())
        assertNull("$LegacyRow,content://private/file".decodeActivityMarkersOrNull())
        assertNull("$LegacyRow\n$LegacyRow".decodeActivityMarkersOrNull())
    }
}

private const val LegacyRow = "marker-id,1779784200000,59.0,24.0,13.0,TG9va291dA,Tm90ZQ,Z2VuZXJpYw"
