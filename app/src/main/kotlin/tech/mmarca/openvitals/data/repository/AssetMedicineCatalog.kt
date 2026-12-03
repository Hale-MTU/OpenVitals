package tech.mmarca.openvitals.data.repository

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.withContext
import tech.mmarca.openvitals.core.performance.DispatcherProvider
import tech.mmarca.openvitals.domain.medication.MedicineCatalog
import tech.mmarca.openvitals.domain.medication.MedicineCatalogSource
import tech.mmarca.openvitals.domain.medication.MedicineList
import tech.mmarca.openvitals.domain.medication.MedicineSuggestion

/**
 * The medicine lists that ship in the app, under `assets/medicines`, built by
 * `scripts/medicine-catalog`. The app has no network, so a list is as new as the release that
 * carries it. A country's list is read when it is first asked for and kept while the app lives;
 * the medicines authorised for the whole EU are offered in every country.
 */
@Singleton
class AssetMedicineCatalog @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val dispatchers: DispatcherProvider,
) : MedicineCatalog {
    private val lists = ConcurrentHashMap<String, MedicineList>()

    override suspend fun countries(): List<String> = withContext(dispatchers.io) {
        context.assets.list(Folder).orEmpty().filter { it.endsWith(Extension) }.map { it.removeSuffix(Extension) }.filter { it != EuWide }.sorted()
    }

    override suspend fun source(country: String): MedicineCatalogSource? = list(country)?.source

    override suspend fun suggest(country: String, query: String, limit: Int): List<MedicineSuggestion> =
        withContext(dispatchers.default) { list(country)?.suggest(query, limit).orEmpty() }

    private suspend fun list(country: String): MedicineList? = lists[country] ?: withContext(dispatchers.io) {
        val national = read(country) ?: return@withContext null
        val merged = read(EuWide)?.let { national + it } ?: national
        lists.putIfAbsent(country, merged) ?: merged
    }

    /** Null for a country with no list. Only a name made of letters is ever opened, so nothing typed can name a path. */
    private fun read(country: String): MedicineList? {
        if (!country.all { it in 'a'..'z' }) return null
        return runCatching {
            context.assets.open("$Folder/$country$Extension").bufferedReader().useLines { MedicineList.parse(it) }
        }.getOrNull()
    }

    private companion object {
        const val Folder = "medicines"
        const val Extension = ".tsv"
        const val EuWide = "eu"
    }
}
