package tech.mmarca.openvitals.core.presentation

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DisplayValueTest {

    @Test
    fun `a percent sign touches its number, a unit does not`() {
        assertThat(DisplayValue("27.4", "%").text).isEqualTo("27.4%")
        assertThat(DisplayValue("27.4", "kg").text).isEqualTo("27.4 kg")
        assertThat(DisplayValue("27.4", "").text).isEqualTo("27.4")
    }

    @Test
    fun `a range says its unit once`() {
        assertThat(rangeText(DisplayValue("53", "bpm"), DisplayValue("109", "bpm"))).isEqualTo("53–109 bpm")
        assertThat(rangeText(DisplayValue("94", "%"), DisplayValue("99", "%"))).isEqualTo("94–99%")
    }

    @Test
    fun `a range over two units says both`() {
        assertThat(rangeText(DisplayValue("900", "m"), DisplayValue("1.2", "km"))).isEqualTo("900 m – 1.2 km")
    }
}
