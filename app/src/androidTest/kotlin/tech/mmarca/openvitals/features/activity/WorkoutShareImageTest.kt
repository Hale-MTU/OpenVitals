package tech.mmarca.openvitals.features.activity

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint

class WorkoutShareImageTest {
    @Test fun changingTheOptionsChangesThePixelsAndTheImageEncodesAsPng() {
        val route = listOf(
            ExerciseRoutePoint(Instant.EPOCH, 0.0, 0.0, null, null, null),
            ExerciseRoutePoint(Instant.EPOCH.plusSeconds(5), 1.0, 1.0, null, null, null),
        )
        val plain = renderWorkoutShareImage("Workout", "", emptyList(), dark = false)
        val withRoute = renderWorkoutShareImage("Workout", "", listOf(route), dark = false)
        val dark = renderWorkoutShareImage("Workout", "", listOf(route), dark = true)
        assertNotEquals(plain.getPixel(480, 470), withRoute.getPixel(480, 470))
        assertNotEquals(withRoute.getPixel(0, 0), dark.getPixel(0, 0))
        val output = ByteArrayOutputStream()
        assertTrue(withRoute.compress(Bitmap.CompressFormat.PNG, 100, output))
        val decoded = BitmapFactory.decodeByteArray(output.toByteArray(), 0, output.size())
        assertEquals(960, decoded.width)
        assertEquals(720, decoded.height)
    }
}
