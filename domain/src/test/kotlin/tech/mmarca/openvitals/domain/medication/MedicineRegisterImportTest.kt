package tech.mmarca.openvitals.domain.medication

import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.StringWriter
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Test

/**
 * The two registers a user imports, read from files of their shape. Every name here is made up:
 * Spain's register may not be passed on, so none of it is in the tests either.
 */
class MedicineRegisterImportTest {
    private val today = LocalDate.of(2026, 12, 5)

    private fun pack(code: Int, medicine: Int, name: String, status: Int = 1, extra: String = "") = """
        <prescription>
          <cod_nacion>$code</cod_nacion><nro_definitivo>$medicine</nro_definitivo>
          <des_nomco>$name</des_nomco><des_prese>$name, 30 comprimidos</des_prese>
          <des_dosific>600 mg</des_dosific><cod_sitreg>$status</cod_sitreg>
          <formasfarmaceuticas>
            <cod_forfar>40</cod_forfar>
            <composicion_pa><cod_principio_activo>7</cod_principio_activo><orden_colacion>1</orden_colacion></composicion_pa>
            <composicion_pa><cod_principio_activo>9</cod_principio_activo></composicion_pa>
            <viasadministracion><cod_via_admin>48</cod_via_admin></viasadministracion>
          </formasfarmaceuticas>
          <atc><cod_atc>M01AE01</cod_atc><duplicidades><atc><cod_atc>X99XX99</cod_atc></atc></duplicidades></atc>
          $extra
        </prescription>
    """.trimIndent()

    private fun spanishZip(prescriptions: String, date: String? = "2026-12-01"): ByteArray {
        val files = linkedMapOf(
            // The medicines come before the dictionaries that put their numbers into words.
            "Prescripcion.xml" to """<?xml version="1.0" encoding="utf-8"?><aemps_prescripcion xmlns="http://schemas.aemps.es/prescripcion/aemps_prescripcion">""" +
                "<header>${date?.let { "<listprescriptiondate>$it</listprescriptiondate>" }.orEmpty()}</header>$prescriptions</aemps_prescripcion>",
            "DICCIONARIO_PRINCIPIOS_ACTIVOS.xml" to """<aemps_prescripcion_principios_activos xmlns="http://schemas.aemps.es/prescripcion/aemps_prescripcion_principios_activos">""" +
                "<principiosactivos><nroprincipioactivo>7</nroprincipioactivo><codigoprincipioactivo>70A</codigoprincipioactivo><principioactivo>INVENTINA</principioactivo></principiosactivos>" +
                "<principiosactivos><nroprincipioactivo>9</nroprincipioactivo><codigoprincipioactivo>90A</codigoprincipioactivo><principioactivo>FICTICIO SODICO</principioactivo></principiosactivos>" +
                "</aemps_prescripcion_principios_activos>",
            "DICCIONARIO_FORMA_FARMACEUTICA.xml" to "<forms><formasfarmaceuticas><codigoformafarmaceutica>40</codigoformafarmaceutica>" +
                "<formafarmaceutica>COMPRIMIDO</formafarmaceutica><codigoformafarmaceuticasimplificada>10</codigoformafarmaceuticasimplificada></formasfarmaceuticas></forms>",
            "DICCIONARIO_ATC.xml" to "<atcs><atc><nroatc>1</nroatc><codigoatc>M01AE01</codigoatc><descatc>M01AE01 - nothing read here</descatc></atc></atcs>",
        )
        return ByteArrayOutputStream().also { bytes ->
            ZipOutputStream(bytes).use { zip ->
                files.forEach { (name, text) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(("\uFEFF" + text).toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }
            }
        }.toByteArray()
    }

    @Test
    fun `Spain's zip gives a medicine once, with its substances and form in words, its strength, its ATC code and its first pack's code`() {
        val zip = spanishZip(
            pack(600001, 100, "INVENTADO 600 mg COMPRIMIDOS EFG") +
                pack(600002, 100, "INVENTADO 600 mg COMPRIMIDOS EFG") +
                pack(600003, 200, "RETIRADO 600 mg COMPRIMIDOS", status = 3) +
                pack(600004, 300, "Otro Nombre 600 mg", extra = "<notaseguridad><des_nomco>not the name</des_nomco></notaseguridad>"),
        )

        val register = MedicineRegisterImport.spain(ByteArrayInputStream(zip), today)!!

        assertThat(listOf(register.country, register.source, register.dataDate))
            .containsExactly("es", "Agencia Española de Medicamentos y Productos Sanitarios www.aemps.gob.es", LocalDate.of(2026, 12, 1)).inOrder()
        assertThat(register.medicines).containsExactly(
            RegisterMedicine("INVENTADO 600 mg COMPRIMIDOS EFG", "INVENTINA, FICTICIO SODICO", "", "COMPRIMIDO", "600 mg", "M01AE01", "600001"),
            RegisterMedicine("Otro Nombre 600 mg", "INVENTINA, FICTICIO SODICO", "", "COMPRIMIDO", "600 mg", "M01AE01", "600004"),
        ).inOrder()
    }

    @Test
    fun `a zip without a date is dated the day it was read, and one that is not the register is nothing`() {
        val undated = MedicineRegisterImport.spain(ByteArrayInputStream(spanishZip(pack(1, 1, "UNO"), date = null)), today)
        val other = ByteArrayOutputStream().also { bytes -> ZipOutputStream(bytes).use { it.putNextEntry(ZipEntry("notes.txt")); it.write(1) } }.toByteArray()

        assertThat(undated?.dataDate).isEqualTo(today)
        assertThat(MedicineRegisterImport.spain(ByteArrayInputStream(other), today)).isNull()
        // Too few medicines to be a register, by the way a file is told apart.
        assertThat(MedicineRegisterImport.read(ByteArrayInputStream(spanishZip(pack(1, 1, "UNO"))), today)).isNull()
    }

    private val estonianHeader = "\uFEFFNimetus;ATC kood;Toimeaine nimetus;Toimeaine kuuluvus;Toimeaine tugevus;Pakendi suurused;Ravimvorm;Retseptinõude liik;" +
        "Müügiloa hoidja või tootja nimi;Müügiloa number;Müügiloa kehtivuse lõpu kuupäev;Soodustused;Ravimiinfo;Ravimikaart;Ohutusmeede;Manustamisviis;" +
        "Päritolumaa;Täiendav järelvalve;Loomaliik;Tingimused ja piirangud"

    private fun estonianLine(name: String, ends: String = "01.01.2050", card: Int = 1, strength: String = "10mg") =
        "$name;N06AB10;leiutatud+väljamõeldud;;$strength;28TK;tablett;R;Hoidja OÜ;123;$ends;;;$card;;suukaudne;;Ei;;;"

    @Test
    fun `Estonia's file gives a medicine once for a name, a strength and a form, and leaves out one whose authorisation has ended`() {
        val csv = listOf(
            estonianHeader,
            estonianLine("VÄLJAMÕELDIS \"FIRMA\" 10MG", card = 40581),
            estonianLine("VÄLJAMÕELDIS \"FIRMA\" 10MG", card = 40582),
            estonianLine("VÄLJAMÕELDIS \"FIRMA\" 10MG", card = 40583, strength = "20mg"),
            estonianLine("LÕPPENUD", ends = "04.12.2026"),
            estonianLine("TÄNA LÕPPEV", ends = "05.12.2026", card = 7),
            "",
        ).joinToString("\r\n")

        val register = MedicineRegisterImport.estonia(ByteArrayInputStream(csv.toByteArray(Charsets.UTF_8)), today)!!

        assertThat(listOf(register.country, register.dataDate)).containsExactly("ee", today).inOrder()
        assertThat(register.medicines).containsExactly(
            RegisterMedicine("TÄNA LÕPPEV", "leiutatud, väljamõeldud", "suukaudne", "tablett", "10mg", "N06AB10", "7"),
            RegisterMedicine("VÄLJAMÕELDIS \"FIRMA\" 10MG", "leiutatud, väljamõeldud", "suukaudne", "tablett", "10mg", "N06AB10", "40581"),
            RegisterMedicine("VÄLJAMÕELDIS \"FIRMA\" 10MG", "leiutatud, väljamõeldud", "suukaudne", "tablett", "20mg", "N06AB10", "40583"),
        ).inOrder()
        assertThat(MedicineRegisterImport.estonia(ByteArrayInputStream("Name;Code\r\nA;B".toByteArray()), today)).isNull()
    }

    @Test
    fun `a file is told apart by what it is, and what was read is a catalog file the app's reader reads`() {
        val csv = (listOf(estonianHeader) + (1..MedicineRegisterImport.MinimumMedicines).map { estonianLine("RAVIM $it", card = it) }).joinToString("\r\n")
        val zip = spanishZip((1..MedicineRegisterImport.MinimumMedicines).joinToString("") { pack(it, it, "MEDICINA $it") })

        val estonia = MedicineRegisterImport.read(ByteArrayInputStream(csv.toByteArray(Charsets.UTF_8)), today)!!
        val spain = MedicineRegisterImport.read(ByteArrayInputStream(zip), today)!!
        val file = StringWriter().also(spain::writeTo).toString()
        val list = MedicineList.parse(file.lineSequence())

        assertThat(listOf(estonia.country, spain.country)).containsExactly("ee", "es").inOrder()
        assertThat(MedicineRegisterImport.read(ByteArrayInputStream("neither".toByteArray()), today)).isNull()
        assertThat(list.size).isEqualTo(MedicineRegisterImport.MinimumMedicines)
        assertThat(list.sources.single()).isEqualTo(MedicineCatalogSource(MedicineRegisterImport.SpanishSource, "2026-12-01", null))
        assertThat(list.suggest("medicina 37").first())
            .isEqualTo(MedicineSuggestion("MEDICINA 37", "INVENTINA, FICTICIO SODICO", null, "COMPRIMIDO", "600 mg", "M01AE01", "37"))
        // Its medicines are Spain's: a phone set to another country still finds them, after its own.
        assertThat(list.suggest("medicina 37", country = "es")).isEqualTo(list.suggest("medicina 37", country = "de"))
    }
}
