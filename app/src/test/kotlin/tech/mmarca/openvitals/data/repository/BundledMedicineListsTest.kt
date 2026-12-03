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
        assertThat(files.map { it.nameWithoutExtension }).containsAtLeast("eu", "es", "ee", "fr", "de")
        files.forEach { file ->
            val list = file.useLines { MedicineList.parse(it) }

            assertWithMessage(file.name).that(list.source.name).isNotEmpty()
            assertWithMessage(file.name).that(list.source.dataDate).matches("\\d{4}-\\d{2}-\\d{2}")
            assertWithMessage(file.name).that(list.source.licence).isNotEmpty()
            assertWithMessage(file.name).that(list.size).isGreaterThan(500)
            assertWithMessage(file.name).that(file.nameWithoutExtension).matches("[a-z]{2}")
        }
    }

    @Test
    fun `no list carries an email address, a web address or more columns than a medicine has`() {
        files.forEach { file ->
            file.useLines { lines ->
                lines.filterNot { it.startsWith("#") }.forEach { line ->
                    // The shape of an address, not the sign alone: one product's name in the source has an "@" in it.
                    assertWithMessage(file.name).that(EmailShape.containsMatchIn(line)).isFalse()
                    assertWithMessage(file.name).that(line).doesNotContain("http")
                    assertWithMessage(file.name).that(line.split('\t').size).isAtMost(7)
                }
            }
        }
    }

    private val EmailShape = Regex("""[\w.+-]+@[\w-]+\.[\w.-]+""")

    @Test
    fun `a catalog with no lists offers nothing`() = runTest {
        assertThat(EmptyMedicineCatalog.countries()).isEmpty()
        assertThat(EmptyMedicineCatalog.suggest("es", "ibu")).isEmpty()
        assertThat(EmptyMedicineCatalog.source("es")).isNull()
    }

    @Test
    fun `typing a substance finds its medicines in a country's list`() {
        val spain = File("src/main/assets/medicines/es.tsv").useLines { MedicineList.parse(it) }

        val found = spain.suggest("ibuprof")

        assertThat(found).isNotEmpty()
        assertThat(found.all { "ibuprof" in MedicineList.normalized(it.name) || "ibuprof" in MedicineList.normalized(it.activeIngredient.orEmpty()) }).isTrue()
    }
}
