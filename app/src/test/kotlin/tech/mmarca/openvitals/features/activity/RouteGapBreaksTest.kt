package tech.mmarca.openvitals.features.activity

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint

class RouteGapBreaksTest {

    // 0.0005° of latitude is about 55 m; 0.0035° about 390 m.
    private val route = listOf(59.0000, 59.0005, 59.0040, 59.0045).mapIndexed { index, latitude ->
        ExerciseRoutePoint(
            time = Instant.parse("2026-05-26T08:30:00Z").plusSeconds(60L * index),
            latitude = latitude,
            longitude = 24.0,
            altitudeMeters = null,
            horizontalAccuracyMeters = null,
            verticalAccuracyMeters = null,
        )
    }

    @Test fun `a jump past the gap setting starts a new stretch, as the recorder drew it`() {
        assertEquals(listOf(2), route.routeGapBreakIndexes(routeGapMeters = 200))
        assertEquals(emptyList<Int>(), route.routeGapBreakIndexes(routeGapMeters = 500))
    }

    @Test fun `the gap setting off draws one line`() {
        assertEquals(emptyList<Int>(), route.routeGapBreakIndexes(routeGapMeters = null))
    }
}
