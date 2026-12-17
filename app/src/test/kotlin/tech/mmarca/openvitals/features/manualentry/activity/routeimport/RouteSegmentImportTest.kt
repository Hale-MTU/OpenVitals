package tech.mmarca.openvitals.features.manualentry.activity.routeimport

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openvitals.core.geo.RouteGap

class RouteSegmentImportTest {
    private val start = Instant.parse("2026-05-26T08:30:00Z")

    @Test fun `empty legs do not shift a boundary and singletons do not imply a pause or distance`() {
        for (parse in listOf(::gpx, ::kml)) {
            val route = parse(listOf(emptyList(), listOf(0), emptyList(), listOf(60), emptyList()))
            assertEquals(listOf(start, start.plusSeconds(60)), route.points.map { it.time })
            assertEquals(listOf(RouteGap(start, start.plusSeconds(60))), route.routeGaps)
            assertTrue(route.pauseIntervals.isEmpty())
            assertEquals(0.0, route.distanceMeters, 0.0)
            assertEquals(0.0, route.elevationGainedMeters, 0.0)
        }
    }

    @Test fun `touching overlapping and non-monotonic legs are not sorted into a different route`() {
        for (parse in listOf(::gpx, ::kml)) {
            for (legs in listOf(
                listOf(listOf(0, 60), listOf(60, 120)),
                listOf(listOf(0, 60), listOf(30, 120)),
                listOf(listOf(60, 0), listOf(120, 180)),
                listOf(listOf(120, 180), listOf(0, 60)),
            )) {
                assertThrows(IllegalArgumentException::class.java) { parse(legs) }
            }
        }
    }

    @Test fun `a missing KML time or empty coordinate does not align with a different slot`() {
        val xml = """
            <kml xmlns="http://www.opengis.net/kml/2.2" xmlns:gx="http://www.google.com/kml/ext/2.2">
              <Placemark><gx:MultiTrack>
                <gx:Track>
                  <when/><when>$start</when>
                  <gx:coord>0 45 10</gx:coord><gx:coord>0 10 10</gx:coord>
                </gx:Track>
                <gx:Track>
                  <when>${start.plusSeconds(30)}</when><when>${start.plusSeconds(60)}</when>
                  <gx:coord/><gx:coord>0 20 10</gx:coord>
                </gx:Track>
              </gx:MultiTrack></Placemark>
            </kml>
        """.trimIndent()
        val route = RouteFileParser.parseFile(xml.toByteArray(), "legs.kml")
        assertEquals(listOf(10.0, 20.0), route.points.map { it.latitude })
        assertEquals(listOf(RouteGap(start, start.plusSeconds(60))), route.routeGaps)
    }

    private fun gpx(legs: List<List<Int>>) = RouteFileParser.parse(buildString {
        append("<gpx><trk>")
        legs.forEach { leg ->
            append("<trkseg>")
            leg.forEach { offset ->
                append("""<trkpt lat="${offset / 1000.0}" lon="0"><ele>$offset</ele>""")
                append("<time>${start.plusSeconds(offset.toLong())}</time></trkpt>")
            }
            append("</trkseg>")
        }
        append("</trk></gpx>")
    })

    private fun kml(legs: List<List<Int>>) = RouteFileParser.parseFile(buildString {
        append("""<kml xmlns:gx="http://www.google.com/kml/ext/2.2"><Placemark><gx:MultiTrack>""")
        legs.forEach { leg ->
            append("<gx:Track>")
            leg.forEach { append("<when>${start.plusSeconds(it.toLong())}</when>") }
            leg.forEach { append("<gx:coord>0 ${it / 1000.0} $it</gx:coord>") }
            append("</gx:Track>")
        }
        append("</gx:MultiTrack></Placemark></kml>")
    }.toByteArray(), "legs.kml")
}
