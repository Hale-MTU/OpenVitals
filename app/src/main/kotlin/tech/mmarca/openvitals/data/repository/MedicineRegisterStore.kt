package tech.mmarca.openvitals.data.repository

import android.content.Context
import android.net.Uri
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tech.mmarca.openvitals.core.performance.DispatcherProvider
import tech.mmarca.openvitals.domain.medication.MedicineList
import tech.mmarca.openvitals.domain.medication.MedicineRegisterImport

/** A register the user imported: whose it is, who published it, the day its data is of, and how many medicines it has. */
data class ImportedRegisterInfo(val country: String, val source: String, val dataDate: String?, val medicines: Int)

data class MedicineRegistersState(
    val imported: List<ImportedRegisterInfo> = emptyList(),
    val reading: Boolean = false,
    /** The last file chosen was not a register this app reads. */
    val failed: Boolean = false,
)

/** The national registers the app may not carry, each imported by the user from the file its agency publishes. Spain's is the one there is. */
interface MedicineRegisters {
    val state: StateFlow<MedicineRegistersState>

    /** Reads the file at [uri], a content URI the user picked, and keeps it as that country's register. */
    fun import(uri: String)

    fun remove(country: String)
}

/**
 * Keeps an imported register as a catalog file under `filesDir/medicine_catalog`, in the format
 * the bundled lists have, so the same reader reads it. The agency's file is read once and not
 * kept. Reading it takes seconds, not minutes, so it runs in this object's own scope and needs
 * no foreground service: a user who leaves the screen still gets the register.
 */
@Singleton
class MedicineRegisterStore @Inject constructor(
    @param:ApplicationContext private val context: Context,
    dispatchers: DispatcherProvider,
) : MedicineRegisters {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private val folder = File(context.filesDir, Folder)
    private val changes = AtomicInteger()
    private val _state = MutableStateFlow(MedicineRegistersState())
    override val state: StateFlow<MedicineRegistersState> = _state.asStateFlow()

    init {
        scope.launch { _state.update { it.copy(imported = list()) } }
    }

    /** Rises with every import and removal, so a list read before one is known to be old. */
    val version: Int get() = changes.get()

    /** The imported registers as catalog files, named by country. */
    fun files(): List<File> = folder.listFiles { file -> file.isFile && file.name.endsWith(Extension) }.orEmpty().sortedBy { it.name }

    override fun import(uri: String) {
        if (_state.value.reading) return
        _state.update { it.copy(reading = true, failed = false) }
        scope.launch {
            val kept = try {
                val register = context.contentResolver.openInputStream(Uri.parse(uri))?.use { MedicineRegisterImport.read(it, LocalDate.now()) }
                if (register != null) {
                    folder.mkdirs()
                    // Written beside its place and moved into it, so a half-written register is never read.
                    val partial = File(folder, "${register.country}$Extension.part")
                    partial.bufferedWriter(Charsets.UTF_8).use(register::writeTo)
                    partial.renameTo(File(folder, "${register.country}$Extension"))
                } else {
                    false
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                Log.w(TAG, "a register file could not be read", failure)
                false
            }
            if (kept) changes.incrementAndGet()
            _state.update { MedicineRegistersState(imported = list(), failed = !kept) }
        }
    }

    override fun remove(country: String) {
        scope.launch {
            // Only a file this store wrote is ever named: a country code is letters.
            if (country.all { it in 'a'..'z' } && File(folder, "$country$Extension").delete()) changes.incrementAndGet()
            _state.update { it.copy(imported = list()) }
        }
    }

    private fun list(): List<ImportedRegisterInfo> = files().mapNotNull { file ->
        runCatching {
            val medicines = file.useLines(Charsets.UTF_8, MedicineList::parse)
            val source = medicines.sources.first()
            ImportedRegisterInfo(file.name.removeSuffix(Extension), source.name, source.dataDate, medicines.size)
        }.getOrNull()
    }

    private companion object {
        const val TAG = "MedicineRegisters"
        const val Folder = "medicine_catalog"
        const val Extension = ".tsv"
    }
}
