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
 * carries it. Every file there is read into one list, the first time a name is asked for.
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
) : MedicineCatalog {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private val lock = Any()
    private var reading: Deferred<MedicineList>? = null

    override suspend fun sources(): List<MedicineCatalogSource> = list().sources

    override suspend fun suggest(query: String, country: String?, limit: Int): List<MedicineSuggestion> {
        // Nothing is read for a query too short to match.
        if (query.trim().length < MedicineList.MinimumQuery) return emptyList()
        val list = list()
        return withContext(dispatchers.default) { list.suggest(query, country, limit) }
    }

    override fun release() {
        synchronized(lock) { reading = null }
    }

    private suspend fun list(): MedicineList = synchronized(lock) { reading ?: scope.async { read() }.also { reading = it } }.await()

    /** A file that cannot be read is left out: the names of the others are still offered. */
    private fun read(): MedicineList =
        context.assets.list(Folder).orEmpty().filter { it.endsWith(Extension) }.sorted()
            .mapNotNull { file -> runCatching { context.assets.open("$Folder/$file").bufferedReader().useLines(MedicineList::parse) }.getOrNull() }
            .fold(MedicineList.Empty, MedicineList::plus)

    private companion object {
        const val Folder = "medicines"
        const val Extension = ".tsv"
    }
}
