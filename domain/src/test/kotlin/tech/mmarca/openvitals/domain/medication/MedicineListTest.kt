package tech.mmarca.openvitals.domain.medication

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** A register's list: what a file gives, and what is offered for what was typed. */
class MedicineListTest {

    private val list = MedicineList.parse(
        """
        # source: A register
        # licence: reuse allowed with the source named
        # data: 2026-11-05
        # columns: name	substance	route	form	strength	atc	code
        Dalsy	Ibuprofen	Oral Use
        Ibuprofeno Cinfa	Ibuprofen	Oral Use	Tablet	600 mg	M01AE01	664847
        Ibuprofén Kern	Ibuprofen	Oral Use
        Neobrufen	Ibuprofen	Oral Use
        Paracetamol Kern	Paracetamol	Oral Use
        Gelocatil Ibuprofeno	Ibuprofen
        Espidifen	Ibuprofen Arginine

        ${'\t'}A line with no name
        """.trimIndent().lineSequence(),
    )

    @Test
    fun `a file gives where it came from and every medicine with a name`() {
        assertThat(list.source).isEqualTo(MedicineCatalogSource("A register", "2026-11-05", "reuse allowed with the source named"))
        assertThat(list.size).isEqualTo(7)
        assertThat(list.suggest("ibuprofeno c").single()).isEqualTo(
            MedicineSuggestion("Ibuprofeno Cinfa", "Ibuprofen", "Oral Use", "Tablet", "600 mg", "M01AE01", "664847"),
        )
        assertThat(list.suggest("dalsy").single()).isEqualTo(MedicineSuggestion("Dalsy", "Ibuprofen", "Oral Use"))
    }

    @Test
    fun `names that start with what was typed come first, then a word in a name, then the active substance`() {
        assertThat(list.suggest("ibu", limit = 10).map { it.name })
            .containsExactly("Ibuprofeno Cinfa", "Ibuprofén Kern", "Gelocatil Ibuprofeno", "Dalsy", "Neobrufen", "Espidifen").inOrder()
        assertThat(list.suggest("kern").map { it.name }).containsExactly("Ibuprofén Kern", "Paracetamol Kern").inOrder()
    }

    @Test
    fun `case and accents do not matter, and fewer than two letters match nothing`() {
        assertThat(list.suggest("IBUPROFEN K").map { it.name }).containsExactly("Ibuprofén Kern")
        assertThat(list.suggest("ibuprofén").map { it.name }.take(2)).containsExactly("Ibuprofeno Cinfa", "Ibuprofén Kern").inOrder()
        assertThat(list.suggest("i")).isEmpty()
        assertThat(list.suggest("  ")).isEmpty()
        assertThat(list.suggest("zzz")).isEmpty()
    }

    @Test
    fun `no more is offered than asked for, and what starts with the letters wins the places`() {
        assertThat(list.suggest("ibu", limit = 2).map { it.name }).containsExactly("Ibuprofeno Cinfa", "Ibuprofén Kern").inOrder()
        assertThat(list.suggest("ibu", limit = 0)).isEmpty()
    }

    @Test
    fun `a second list adds its medicines after the first, under the first one's source`() {
        val euWide = MedicineList.parse(sequenceOf("# source: Another", "Ibuprofen Everywhere\tIbuprofen"))

        val both = list + euWide

        assertThat(both.source.name).isEqualTo("A register")
        assertThat(both.suggest("ibuprofen e").map { it.name }).containsExactly("Ibuprofen Everywhere")
        assertThat(both.size).isEqualTo(8)
    }
}
