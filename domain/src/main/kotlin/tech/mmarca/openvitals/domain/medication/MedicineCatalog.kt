package tech.mmarca.openvitals.domain.medication

import java.text.Normalizer

/**
 * A medicine as a public register lists it. Only [name] is always there: the EMA's list adds the
 * active substance and the route, a national register the form, the strength and its codes.
 * It is offered to save typing. Nothing is concluded from it.
 */
data class MedicineSuggestion(
    val name: String,
    val activeIngredient: String? = null,
    val route: String? = null,
    val form: String? = null,
    val strength: String? = null,
    val atcCode: String? = null,
    val nationalCode: String? = null,
)

/** Where a list came from, which its licence asks the app to say: who published it, and the day the data is of. */
data class MedicineCatalogSource(val name: String, val dataDate: String? = null, val licence: String? = null)

/**
 * The registers of medicine names the app carries, searched as one list: a medicine is found
 * whichever country's register has it, and nobody picks a register.
 */
interface MedicineCatalog {
    /** Who published [suggestions], for the screen that offers them to say: each register asks to be named with its names. */
    suspend fun sourcesOf(suggestions: List<MedicineSuggestion>): List<MedicineCatalogSource>

    /**
     * The medicines whose name or active substance matches what was typed, best first. Those
     * authorised in [country] (a lowercase ISO code, such as the phone's) come before the rest.
     */
    suspend fun suggest(query: String, country: String? = null, limit: Int = DefaultLimit): List<MedicineSuggestion>

    /** Lets go of what was read to answer. The next question reads it again. */
    fun release() = Unit

    companion object {
        const val DefaultLimit = 6
    }
}

/** A catalog with no lists: the editor then offers nothing, and typing works as before. */
object EmptyMedicineCatalog : MedicineCatalog {
    override suspend fun sourcesOf(suggestions: List<MedicineSuggestion>): List<MedicineCatalogSource> = emptyList()

    override suspend fun suggest(query: String, country: String?, limit: Int): List<MedicineSuggestion> = emptyList()
}

/**
 * The medicines of one or more catalog files. A file is lines of tab-separated fields under `#`
 * lines that say where it came from. Its `# columns:` line names the fields, of [Columns]; without
 * one they are [DefaultColumns]. Trailing empty fields are left off. `countries` holds the
 * lowercase codes of the countries a medicine is authorised in, with spaces between, and `eu` for
 * one authorised in the whole EU at once.
 */
class MedicineList private constructor(private val files: List<Pair<MedicineCatalogSource, List<Entry>>>) {
    private val entries: List<Entry> = files.flatMap { it.second }

    val sources: List<MedicineCatalogSource> get() = files.map { it.first }.distinct()

    val size: Int get() = entries.size

    /** The registers [suggestions] came from, in the order they were read. One offered by two registers names both. */
    fun sourcesOf(suggestions: List<MedicineSuggestion>): List<MedicineCatalogSource> {
        val asked = suggestions.toSet()
        if (asked.isEmpty()) return emptyList()
        return files.filter { (_, medicines) -> medicines.any { it.suggestion in asked } }.map { it.first }.distinct()
    }

    /** The countries any medicine here is listed for. A phone of another country has none of them nearby. */
    private val countries: Set<String> by lazy { entries.flatMapTo(HashSet()) { it.countries } }

    /**
     * This list without the medicines that are only in [countries]: those whose own register was
     * read too, which says them better. One also authorised elsewhere stays.
     */
    fun without(countries: Set<String>): MedicineList =
        if (countries.isEmpty()) this else MedicineList(files.map { (source, medicines) -> source to medicines.filterNot { it.countries.isNotEmpty() && countries.containsAll(it.countries) } })

    /** This list with [other]'s medicines after its own. */
    operator fun plus(other: MedicineList): MedicineList = when {
        entries.isEmpty() -> other
        other.entries.isEmpty() -> this
        else -> MedicineList(files + other.files)
    }

    /**
     * Names that start with what was typed come first, then names with a word that starts with it,
     * then medicines whose active substance starts with it, so typing a substance finds its brands.
     * With a [country], its medicines and those of the whole EU fill the places in that order
     * before any other country's does: a name is found wherever it is sold, and the six offered
     * are first the ones a pharmacy nearby would have. Case and accents are ignored. Fewer than
     * [MinimumQuery] letters match nothing.
     */
    fun suggest(query: String, country: String? = null, limit: Int = MedicineCatalog.DefaultLimit): List<MedicineSuggestion> {
        val typed = normalized(query)
        if (typed.length < MinimumQuery || limit <= 0) return emptyList()
        val word = " $typed"
        // Northern Ireland's medicines are listed under a code of their own; a phone set to the United Kingdom means them.
        val home = country?.lowercase()?.let { if (it == "gb") NorthernIreland else it }?.takeIf { it in countries }
        val found = List(Kinds * 2) { mutableListOf<Entry>() }
        for (entry in entries) {
            val kind = when {
                entry.name.startsWith(typed) -> 0
                word in entry.name -> 1
                entry.substance.startsWith(typed) || word in entry.substance -> 2
                else -> continue
            }
            val near = home == null || home in entry.countries || EuWide in entry.countries
            found[if (near) kind else Kinds + kind] += entry
            if (found[0].size >= limit) break
        }
        return found.asSequence().flatten().map { it.suggestion }.distinct().take(limit).toList()
    }

    private class Entry(val suggestion: MedicineSuggestion, val name: String, val substance: String, val countries: Set<String>)

    companion object {
        const val MinimumQuery = 2
        val Empty = MedicineList(emptyList())

        /** The fields a file may have. One it names that is not among these is skipped. */
        val Columns = listOf("name", "substance", "route", "form", "strength", "atc", "code", "countries")
        val DefaultColumns = Columns - "countries"
        private const val EuWide = "eu"
        private const val NorthernIreland = "xi"
        private const val Kinds = 3
        private val Marks = Regex("\\p{M}+")

        /** Lowercase, without accents, so "ibuprofeno" is found by "Ibuprofén". */
        fun normalized(text: String): String = Marks.replace(Normalizer.normalize(text.trim(), Normalizer.Form.NFD), "").lowercase()

        /**
         * A line that has no name, such as an empty one, is left out. A substance, a route and a
         * set of countries are each on thousands of lines, so each is kept once.
         */
        fun parse(lines: Sequence<String>): MedicineList {
            val header = mutableMapOf<String, String>()
            val entries = mutableListOf<Entry>()
            val texts = HashMap<String, String>()
            val keys = HashMap<String, String>()
            val places = HashMap<String, Set<String>>()
            var columns: Map<String, Int>? = null
            lines.forEach { line ->
                if (line.startsWith("#")) {
                    val (key, value) = line.removePrefix("#").split(":", limit = 2).map { it.trim() }.let { it.first() to it.getOrElse(1) { "" } }
                    header[key] = value
                    return@forEach
                }
                val at = columns ?: (header["columns"]?.split('\t')?.map { it.trim() } ?: DefaultColumns)
                    .withIndex().associate { it.value to it.index }.also { columns = it }
                val fields = line.split('\t')
                fun field(column: String): String? = at[column]?.let(fields::getOrNull)?.trim()?.takeIf { it.isNotEmpty() }
                fun shared(column: String): String? = field(column)?.let { texts.getOrPut(it) { it } }
                val name = field("name") ?: return@forEach
                val substance = shared("substance")
                entries += Entry(
                    MedicineSuggestion(name, substance, shared("route"), field("form"), field("strength"), field("atc"), field("code")),
                    normalized(name),
                    substance?.let { keys.getOrPut(it) { normalized(it) } }.orEmpty(),
                    field("countries")?.let { places.getOrPut(it) { it.split(' ').filter(String::isNotEmpty).toSet() } }.orEmpty(),
                )
            }
            val source = MedicineCatalogSource(header["source"].orEmpty(), header["data"], header["licence"])
            return MedicineList(listOf(source to entries))
        }
    }
}
