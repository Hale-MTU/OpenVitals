package tech.mmarca.openvitals.domain.medication

import java.io.FilterInputStream
import java.io.InputStream
import java.io.Writer
import java.time.LocalDate
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler

/** One medicine of a register the user imported, in the fields a catalog file has. */
data class RegisterMedicine(
    val name: String,
    val substance: String = "",
    val route: String = "",
    val form: String = "",
    val strength: String = "",
    val atc: String = "",
    val code: String = "",
)

/**
 * A national register read from the file its agency publishes, for the app to keep as a catalog
 * file of its own. [source] is the mention the agency asks for and [dataDate] the day the data is
 * of, or the day it was read when the file does not say.
 */
data class ImportedRegister(val country: String, val source: String, val dataDate: LocalDate, val medicines: List<RegisterMedicine>) {
    /** The register as a catalog file: the same lines the bundled ones have, so one reader reads both. */
    fun writeTo(out: Writer) {
        out.write("# source: $source\n# data: $dataDate\n# columns: ${MedicineList.Columns.joinToString("\t")}\n")
        medicines.forEach { medicine ->
            val fields = listOf(medicine.name, medicine.substance, medicine.route, medicine.form, medicine.strength, medicine.atc, medicine.code, country)
            out.write(fields.joinToString("\t") { it.replace(Whitespace, " ").trim() } + "\n")
        }
    }

    private companion object {
        val Whitespace = Regex("\\s+")
    }
}

/**
 * The register a user imports, because its agency does not allow the app to carry a copy:
 * Spain's. A register with an open licence is bundled instead, built by
 * `scripts/medicine-catalog/build_national.py`.
 */
object MedicineRegisterImport {
    const val Spain = "es"

    /** What Spain's notice asks every use of the nomenclátor to say, with the date of the data. */
    const val SpanishSource = "Agencia Española de Medicamentos y Productos Sanitarios www.aemps.gob.es"

    /** A register needs this many medicines to be believed: a file with a handful is not one. */
    const val MinimumMedicines = 500

    /**
     * Reads [file] as Spain's `prescripcion.zip`. Null for a file that is not a zip, for a zip
     * that is not the register, and for a register with too few medicines to be one. [today]
     * dates a file that carries no date.
     */
    fun read(file: InputStream, today: LocalDate): ImportedRegister? {
        val input = file.buffered()
        input.mark(4)
        val head = ByteArray(2).also { input.read(it) }
        input.reset()
        if (head[0] != 'P'.code.toByte() || head[1] != 'K'.code.toByte()) return null
        return spain(input, today)?.takeIf { it.medicines.size >= MinimumMedicines }
    }

    /**
     * Spain's nomenclátor: one `prescription` per pack in `Prescripcion.xml`, with the substances
     * and the form as numbers that two dictionaries in the same zip put into words. The zip is
     * read once, in whatever order its files come, and the numbers are resolved at the end. A
     * medicine is written once, under its registration number, with the code of its first pack.
     * Only authorised medicines are kept. Names are kept as written.
     */
    fun spain(zip: InputStream, today: LocalDate): ImportedRegister? {
        val packs = SpanishPacks()
        val substances = HashMap<String, String>()
        val forms = HashMap<String, String>()
        ZipInputStream(zip).use { entries ->
            while (true) {
                val entry = entries.nextEntry ?: break
                val handler: DefaultHandler? = when (entry.name.substringAfterLast('/').lowercase()) {
                    "prescripcion.xml" -> packs
                    "diccionario_principios_activos.xml" -> Dictionary("principiosactivos", "nroprincipioactivo", "principioactivo", substances)
                    "diccionario_forma_farmaceutica.xml" -> Dictionary("formasfarmaceuticas", "codigoformafarmaceutica", "formafarmaceutica", forms)
                    else -> null
                }
                if (handler != null) parser().parse(Unclosed(entries), handler)
            }
        }
        if (packs.medicines.isEmpty()) return null
        val medicines = packs.medicines.values.map { pack ->
            RegisterMedicine(
                name = pack.name,
                substance = pack.substances.mapNotNull(substances::get).distinct().joinToString(", "),
                form = forms[pack.form].orEmpty(),
                strength = pack.strength,
                atc = pack.atc,
                code = pack.code,
            )
        }.sortedBy { it.name.lowercase() }
        val date = packs.date?.let { runCatching { LocalDate.parse(it.trim()) }.getOrNull() } ?: today
        return ImportedRegister(Spain, SpanishSource, date, medicines)
    }

    /** A parser that reads the file and nothing it points at: no outside entity is fetched or opened. */
    private fun parser() = SAXParserFactory.newInstance().apply {
        isNamespaceAware = false
        listOf(
            "http://xml.org/sax/features/external-general-entities",
            "http://xml.org/sax/features/external-parameter-entities",
            "http://apache.org/xml/features/nonvalidating/load-external-dtd",
        ).forEach { feature -> runCatching { setFeature(feature, false) } }
    }.newSAXParser()

    /** One file of the zip, for a parser that closes what it reads: the zip stays open for the next file. */
    private class Unclosed(input: InputStream) : FilterInputStream(input) {
        override fun close() = Unit
    }

    private class SpanishPack(var name: String = "", var strength: String = "", var form: String = "", var atc: String = "", var code: String = "", var medicine: String = "", var status: String = "") {
        val substances = mutableListOf<String>()
    }

    /** The packs of `Prescripcion.xml`, kept one a medicine. Only the elements named here are read. */
    private class SpanishPacks : DefaultHandler() {
        val medicines = LinkedHashMap<String, SpanishPack>()
        var date: String? = null
        private val path = ArrayList<String>()
        private val text = StringBuilder()
        private var pack: SpanishPack? = null

        override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes?) {
            path += qName
            text.setLength(0)
            if (qName == "prescription") pack = SpanishPack()
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            // Only a leaf this reads is worth keeping: the file is two hundred megabytes of others.
            if (text.length < MaxField) text.append(ch, start, length)
        }

        override fun endElement(uri: String?, localName: String?, qName: String) {
            val value = text.toString().trim()
            val parent = path.getOrNull(path.size - 2)
            val current = pack
            when {
                qName == "listprescriptiondate" -> date = value
                current == null -> Unit
                qName == "prescription" -> {
                    if (current.status == Authorised && current.name.isNotEmpty()) medicines.getOrPut(current.medicine.ifEmpty { current.code }) { current }
                    pack = null
                }
                parent == "prescription" -> when (qName) {
                    "cod_nacion" -> current.code = value
                    "nro_definitivo" -> current.medicine = value
                    "des_nomco" -> current.name = value
                    "des_dosific" -> current.strength = value
                    "cod_sitreg" -> current.status = value
                }
                parent == "formasfarmaceuticas" && qName == "cod_forfar" -> current.form = value
                parent == "composicion_pa" && qName == "cod_principio_activo" -> current.substances += value
                parent == "atc" && qName == "cod_atc" && path.getOrNull(path.size - 3) == "prescription" -> current.atc = value
            }
            path.removeAt(path.size - 1)
            text.setLength(0)
        }

        private companion object {
            const val Authorised = "1"
            const val MaxField = 2_000
        }
    }

    /** A dictionary file: records named [record], each with a [key] and the [word] it stands for. */
    private class Dictionary(private val record: String, private val key: String, private val word: String, private val into: MutableMap<String, String>) : DefaultHandler() {
        private val text = StringBuilder()
        private var readKey = ""
        private var readWord = ""
        private var depth = 0
        private var recordDepth = -1

        override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes?) {
            depth++
            text.setLength(0)
            if (qName == record && recordDepth < 0) {
                recordDepth = depth
                readKey = ""
                readWord = ""
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            text.append(ch, start, length)
        }

        override fun endElement(uri: String?, localName: String?, qName: String) {
            if (recordDepth >= 0 && depth == recordDepth + 1) {
                if (qName == key) readKey = text.toString().trim()
                if (qName == word) readWord = text.toString().trim()
            }
            if (depth == recordDepth) {
                if (readKey.isNotEmpty() && readWord.isNotEmpty()) into[readKey] = readWord
                recordDepth = -1
            }
            depth--
            text.setLength(0)
        }
    }
}
