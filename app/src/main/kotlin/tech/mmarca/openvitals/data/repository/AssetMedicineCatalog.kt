package tech.mmarca.openvitals.data.repository

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import tech.mmarca.openvitals.core.performance.DispatcherProvider
import tech.mmarca.openvitals.domain.medication.MedicineCatalog
import tech.mmarca.openvitals.domain.medication.MedicineCatalogSource
import tech.mmarca.openvitals.domain.medication.MedicineList
import tech.mmarca.openvitals.domain.medication.MedicineSuggestion

/**
 * The medicine lists that ship in the app, under `assets/medicines`, built by
 * `scripts/medicine-catalog`. The app has no network, so a list is as new as the release that
 * carries it. Every file there is read into one list, the first time a name is asked for: the
 * registers the user imported, the national registers that may be bundled, then the EMA's list for
 * every country that has none of those.
 *
 * The list is close to a hundred thousand medicines and some tens of megabytes once read, so it
 * is held only while a screen offers names from it: that screen calls [release] when it closes.
 * It is read in a scope of its own, since the question that started the reading is dropped at the
 * next letter typed and the reading should not start over with it.
 */
@Singleton
class AssetMedicineCatalog @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val dispatchers: DispatcherProvider,
    private val registers: MedicineRegisterStore,
) : MedicineCatalog {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private val lock = Any()
    private var reading: Deferred<MedicineList>? = null
    private var readAtVersion = -1

    override suspend fun sourcesOf(suggestions: List<MedicineSuggestion>): List<MedicineCatalogSource> {
        if (suggestions.isEmpty()) return emptyList()
        val list = list()
        return withContext(dispatchers.default) { list.sourcesOf(suggestions) }
    }

    override suspend fun suggest(query: String, country: String?, limit: Int): List<MedicineSuggestion> {
        // Nothing is read for a query too short to match.
        if (query.trim().length < MedicineList.MinimumQuery) return emptyList()
        val list = list()
        return withContext(dispatchers.default) { list.suggest(query, country, limit) }
    }

    override fun release() {
        synchronized(lock) { reading = null }
    }

    /** A list read before a register was imported or removed is read again. */
    private suspend fun list(): MedicineList = synchronized(lock) {
        val version = registers.version
        reading?.takeIf { readAtVersion == version } ?: scope.async { read() }.also {
            reading = it
            readAtVersion = version
        }
    }.await()

    /** A file that cannot be read is left out: the names of the others are still offered. */
    private fun read(): MedicineList {
        val imported = registers.files().mapNotNull { file ->
            runCatching { file.name.removeSuffix(Extension) to file.useLines(Charsets.UTF_8, MedicineList::parse) }.getOrNull()
        }
        val countries = imported.map { it.first }.toSet()
        // A country's own register before the EMA's list: it says the form and the strength, so its names are offered first.
        val bundled = context.assets.list(Folder).orEmpty().filter { it.endsWith(Extension) }.sortedWith(compareBy({ it == EmaList }, { it }))
            .mapNotNull { file ->
                runCatching { context.assets.open("$Folder/$file").bufferedReader().useLines(MedicineList::parse) }.getOrNull()
                    // The EMA's medicines of a country whose register the user imported are in that register.
                    ?.let { list -> if (file == EmaList) list.without(countries) else list }
            }
        return (imported.map { it.second } + bundled).fold(MedicineList.Empty, MedicineList::plus)
    }

    private companion object {
        const val Folder = "medicines"
        const val Extension = ".tsv"
        const val EmaList = "ema.tsv"
    }
}
