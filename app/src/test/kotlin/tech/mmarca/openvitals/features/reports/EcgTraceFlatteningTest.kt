package tech.mmarca.openvitals.features.reports

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EcgTraceFlatteningTest {
    @Test
    fun `a drifting trace is flattened and its beats scaled to a typical height`() {
        // 500 Hz, 6 s: a rising drift of 4000 microvolts and a beat of 100 each second.
        val raw = ShortArray(3_000) { (it * 4_000 / 3_000 + if (it % 500 == 250) 100 else 0).toShort() }
        val flat = flattenedEcg(raw, 500)

        val middle = flat.drop(600).take(1_800)
        assertEquals(3_000, flat.size)
        assertTrue("the beats stand at the typical height", middle.max() in 1_000..1_400)
        assertTrue("the drift is gone", middle.filterIndexed { i, _ -> (i + 600) % 500 != 250 }.all { kotlin.math.abs(it.toInt()) < 250 })
    }

    @Test
    fun `missing samples stay missing and a flat trace stays flat`() {
        val raw = ShortArray(1_000) { if (it == 7) Short.MIN_VALUE else 300 }
        val flat = flattenedEcg(raw, 500)

        assertEquals(Short.MIN_VALUE, flat[7])
        assertTrue(flat.filterIndexed { i, _ -> i != 7 }.all { it == 0.toShort() })
    }

    @Test
    fun `seconds with no sample do not change the scale of the rest`() {
        // 500 Hz, 10 s, a beat of 100 each second; the same trace with six whole seconds missing.
        val whole = ShortArray(5_000) { (if (it % 500 == 250) 100 else 0).toShort() }
        val gappy = ShortArray(5_000) { if (it in 0 until 3_000) Short.MIN_VALUE else whole[it] }

        val a = flattenedEcg(whole, 500)
        val b = flattenedEcg(gappy, 500)

        assertTrue(kotlin.math.abs(a[3_250] - b[3_250]) <= 20)
        assertTrue(kotlin.math.abs(a[4_750] - b[4_750]) <= 20)
    }

    @Test
    fun `a trace with no sample at all stays missing`() {
        val flat = flattenedEcg(ShortArray(1_000) { Short.MIN_VALUE }, 500)

        assertTrue(flat.all { it == Short.MIN_VALUE })
    }

    @Test
    fun `an even count of seconds takes the mean of the two middle swings as the typical beat`() {
        // 500 Hz, 4 s: beats of 100, 100, 300 and 300. The typical beat is the median, 200, not the upper middle, 300.
        val raw = ShortArray(2_000) { i ->
            (if (i % 500 == 250) (if (i / 500 < 2) 100 else 300) else 0).toShort()
        }
        val flat = flattenedEcg(raw, 500)

        assertTrue(flat[1_750].toInt() in 1_650..2_050)
    }
}
