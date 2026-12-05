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
        assertThat(list.sources).containsExactly(MedicineCatalogSource("A register", "2026-11-05", "reuse allowed with the source named"))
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
    fun `a second list adds its medicines after the first, and both sources are named once`() {
        val another = MedicineList.parse(sequenceOf("# source: Another", "Ibuprofen Everywhere\tIbuprofen"))

        val both = list + another + another

        assertThat(both.sources.map { it.name }).containsExactly("A register", "Another").inOrder()
        assertThat(both.suggest("ibuprofen e").map { it.name }).containsExactly("Ibuprofen Everywhere")
        assertThat(both.size).isEqualTo(9)
        assertThat((MedicineList.Empty + list).sources).isEqualTo(list.sources)
        // What is offered names only the register it came from.
        assertThat(both.sourcesOf(both.suggest("ibuprofen e")).map { it.name }).containsExactly("Another")
        assertThat(both.sourcesOf(both.suggest("dalsy") + both.suggest("ibuprofen e")).map { it.name }).containsExactly("A register", "Another").inOrder()
        assertThat(both.sourcesOf(emptyList())).isEmpty()
        assertThat(MedicineList.Empty.suggest("ibu")).isEmpty()
    }

    /** One list of every country, as the app ships it: the columns it names, and the countries each medicine is in. */
    private val europe = MedicineList.parse(
        """
        # source: Every country
        # columns: name	substance	route	countries	unknown
        Ibuprofen AL	Ibuprofen	Oral Use	de
        Ibuprofen Everywhere	Ibuprofen	Oral Use	eu
        Ibuprofen Teva	Ibuprofen	Oral Use	at de es	ignored
        Ibuprofeno Cinfa	Ibuprofen	Oral Use	es
        Ibuprofeno Farmoz	Ibuprofen	Oral Use	pt
        Nolotil	Metamizole Magnesium	Oral Use	es
        Nurofen	Ibuprofen	Oral Use	xi
        Spedifen	Ibuprofen Arginine	Oral Use	it
        """.trimIndent().lineSequence(),
    )

    @Test
    fun `a file's columns line says which field is which, and one it names that is unknown is skipped`() {
        assertThat(europe.suggest("nolotil").single()).isEqualTo(MedicineSuggestion("Nolotil", "Metamizole Magnesium", "Oral Use"))
    }

    @Test
    fun `a medicine is found whichever country has it`() {
        assertThat(europe.suggest("nolotil", country = "de").map { it.name }).containsExactly("Nolotil")
        assertThat(europe.suggest("ibuprofen", limit = 10).map { it.name })
            .containsExactly("Ibuprofen AL", "Ibuprofen Everywhere", "Ibuprofen Teva", "Ibuprofeno Cinfa", "Ibuprofeno Farmoz", "Nurofen", "Spedifen").inOrder()
    }

    @Test
    fun `the medicines of the phone's country and of the whole EU come first, then every other in the same order`() {
        // In Spain: the names it has, then the names it has not, then their substances.
        assertThat(europe.suggest("ibuprofen", country = "es", limit = 10).map { it.name })
            .containsExactly("Ibuprofen Everywhere", "Ibuprofen Teva", "Ibuprofeno Cinfa", "Ibuprofen AL", "Ibuprofeno Farmoz", "Nurofen", "Spedifen").inOrder()
        // A substance at home is offered before a name abroad.
        assertThat(europe.suggest("ibu", country = "IT", limit = 3).map { it.name }).containsExactly("Ibuprofen Everywhere", "Spedifen", "Ibuprofen AL").inOrder()
        assertThat(europe.suggest("ibuprofen", country = "es", limit = 2).map { it.name }).containsExactly("Ibuprofen Everywhere", "Ibuprofen Teva").inOrder()
    }

    @Test
    fun `a country whose own register was read is taken out, but not a medicine it shares with another`() {
        val rest = europe.without(setOf("es", "pt"))

        assertThat(rest.suggest("ibuprofen", limit = 10).map { it.name })
            .containsExactly("Ibuprofen AL", "Ibuprofen Everywhere", "Ibuprofen Teva", "Nurofen", "Spedifen").inOrder()
        assertThat(rest.suggest("nolotil")).isEmpty()
        assertThat(europe.without(emptySet()).size).isEqualTo(europe.size)
        // A list that names no country for its medicines loses none.
        assertThat(list.without(setOf("es")).size).isEqualTo(list.size)
    }

    @Test
    fun `a phone set to the United Kingdom means Northern Ireland's medicines, and a country with none of its own changes nothing`() {
        assertThat(europe.suggest("ibu", country = "gb", limit = 2).map { it.name }).containsExactly("Ibuprofen Everywhere", "Nurofen").inOrder()
        assertThat(europe.suggest("ibu", country = "us", limit = 10)).isEqualTo(europe.suggest("ibu", limit = 10))
        assertThat(europe.suggest("ibu", country = "", limit = 10)).isEqualTo(europe.suggest("ibu", limit = 10))
    }
}
