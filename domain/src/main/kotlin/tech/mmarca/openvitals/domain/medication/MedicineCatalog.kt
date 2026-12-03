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

/** The registers of medicine names the app carries, by country. */
interface MedicineCatalog {
    /** The countries that have a list, as lowercase ISO codes. */
    suspend fun countries(): List<String>

    suspend fun source(country: String): MedicineCatalogSource?

    /** The medicines of [country] whose name or active substance matches what was typed, best first. */
    suspend fun suggest(country: String, query: String, limit: Int = DefaultLimit): List<MedicineSuggestion>

    companion object {
        const val DefaultLimit = 6
    }
}

/** A catalog with no lists: the editor then offers nothing, and typing works as before. */
object EmptyMedicineCatalog : MedicineCatalog {
    override suspend fun countries(): List<String> = emptyList()

    override suspend fun source(country: String): MedicineCatalogSource? = null

    override suspend fun suggest(country: String, query: String, limit: Int): List<MedicineSuggestion> = emptyList()
}

/**
 * One country's list, read from a catalog file. A file is lines of tab-separated fields (name,
 * substance, route, form, strength, ATC code, national code; trailing empty ones left off) under
 * `#` lines that say where it came from.
 */
class MedicineList private constructor(val source: MedicineCatalogSource, private val entries: List<Entry>) {
    val size: Int get() = entries.size

    /** This list with [other]'s medicines after its own, such as those authorised for the whole EU. */
    operator fun plus(other: MedicineList): MedicineList = MedicineList(source, entries + other.entries)

    /**
     * Names that start with what was typed come first, then names with a word that starts with it,
     * then medicines whose active substance starts with it, so typing a substance finds its brands.
     * Case and accents are ignored. Fewer than [MinimumQuery] letters match nothing.
     */
    fun suggest(query: String, limit: Int = MedicineCatalog.DefaultLimit): List<MedicineSuggestion> {
        val typed = normalized(query)
        if (typed.length < MinimumQuery || limit <= 0) return emptyList()
        val starts = mutableListOf<Entry>()
        val words = mutableListOf<Entry>()
        val substances = mutableListOf<Entry>()
        for (entry in entries) {
            when {
                entry.name.startsWith(typed) -> starts += entry
                " $typed" in entry.name -> words += entry
                entry.substance.startsWith(typed) || " $typed" in entry.substance -> substances += entry
            }
            if (starts.size >= limit) break
        }
        return (starts + words + substances).asSequence().map { it.suggestion }.distinct().take(limit).toList()
    }

    private class Entry(val suggestion: MedicineSuggestion) {
        val name: String = normalized(suggestion.name)
        val substance: String = normalized(suggestion.activeIngredient.orEmpty())
    }

    companion object {
        const val MinimumQuery = 2
        private val Marks = Regex("\\p{M}+")

        /** Lowercase, without accents, so "ibuprofeno" is found by "Ibuprofén". */
        fun normalized(text: String): String = Marks.replace(Normalizer.normalize(text.trim(), Normalizer.Form.NFD), "").lowercase()

        /** A line that has no name, such as an empty one, is left out. */
        fun parse(lines: Sequence<String>): MedicineList {
            val header = mutableMapOf<String, String>()
            val entries = mutableListOf<Entry>()
            lines.forEach { line ->
                if (line.startsWith("#")) {
                    val (key, value) = line.removePrefix("#").split(":", limit = 2).map { it.trim() }.let { it.first() to it.getOrElse(1) { "" } }
                    header[key] = value
                    return@forEach
                }
                val fields = line.split('\t')
                val name = fields[0].trim().takeIf { it.isNotEmpty() } ?: return@forEach
                fun field(index: Int): String? = fields.getOrNull(index)?.trim()?.takeIf { it.isNotEmpty() }
                entries += Entry(MedicineSuggestion(name, field(1), field(2), field(3), field(4), field(5), field(6)))
            }
            return MedicineList(MedicineCatalogSource(header["source"].orEmpty(), header["data"], header["licence"]), entries)
        }
    }
}
