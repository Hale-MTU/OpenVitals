package tech.mmarca.openvitals.data.repository

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Test
import tech.mmarca.openvitals.domain.medication.EmptyMedicineCatalog
import tech.mmarca.openvitals.domain.medication.MedicineList

/**
 * The lists that ship in the app are generated files. This reads each one as the app does, and
 * checks that it says where it came from, as its licence asks, and that it carries names and
 * nothing of the contacts the source spreadsheet holds beside them.
 */
class BundledMedicineListsTest {

    private val files = File("src/main/assets/medicines").listFiles { file -> file.extension == "tsv" }.orEmpty().sortedBy { it.name }

    @Test
    fun `every list names its source and the day its data is of, and reads into medicines`() {
        assertThat(files.map { it.nameWithoutExtension }).contains("ema")
        files.forEach { file ->
            val list = file.useLines { MedicineList.parse(it) }
            val source = list.sources.single()

            assertWithMessage(file.name).that(source.name).isNotEmpty()
            assertWithMessage(file.name).that(source.dataDate).matches("\\d{4}-\\d{2}-\\d{2}")
            assertWithMessage(file.name).that(source.licence).isNotEmpty()
            assertWithMessage(file.name).that(list.size).isGreaterThan(500)
        }
    }

    @Test
    fun `no list carries an email address, a web address, a column it does not name or a field the app does not know`() {
        files.forEach { file ->
            val columns = file.useLines { lines -> lines.first { it.startsWith("# columns:") } }.substringAfter(":").trim().split('\t')
            assertWithMessage(file.name).that(MedicineList.Columns).containsAtLeastElementsIn(columns)
            file.useLines { lines ->
                lines.filterNot { it.startsWith("#") }.forEach { line ->
                    // The shape of an address, not the sign alone: one product's name in the source has an "@" in it.
                    assertWithMessage(file.name).that(EmailShape.containsMatchIn(line)).isFalse()
                    assertWithMessage(file.name).that(line).doesNotContain("http")
                    assertWithMessage(file.name).that(line.split('\t').size).isAtMost(columns.size)
                }
            }
        }
    }

    private val EmailShape = Regex("""[\w.+-]+@[\w-]+\.[\w.-]+""")

    @Test
    fun `the EMA's list says a medicine once, with every country it is authorised in`() {
        val lines = File("src/main/assets/medicines/ema.tsv").readLines().filterNot { it.startsWith("#") }.map { it.split('\t') }

        assertThat(lines.map { it[0] to it[1] }).containsNoDuplicates()
        val countries = lines.flatMap { it[3].split(' ') }.toSet()
        assertThat(countries).containsAtLeast("eu", "es", "ee", "fr", "de", "xi")
        assertThat(countries.all { it.matches(Regex("[a-z]{2}")) }).isTrue()
    }

    @Test
    fun `a catalog with no lists offers nothing`() = runTest {
        assertThat(EmptyMedicineCatalog.suggest("ibu", "es")).isEmpty()
        assertThat(EmptyMedicineCatalog.sources()).isEmpty()
    }

    @Test
    fun `typing a substance finds its medicines, and a medicine of one country is found from another`() {
        val europe = File("src/main/assets/medicines/ema.tsv").useLines { MedicineList.parse(it) }

        val found = europe.suggest("ibuprof", country = "es")

        assertThat(found).hasSize(6)
        assertThat(found.all { "ibuprof" in MedicineList.normalized(it.name) || "ibuprof" in MedicineList.normalized(it.activeIngredient.orEmpty()) }).isTrue()
        assertThat(europe.suggest("nolotil", country = "se").map { it.name }).containsExactly("Nolotil")
    }
}
