package tech.mmarca.openvitals.features.medications

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import tech.mmarca.openvitals.ui.theme.LayoutMetrics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.flow.StateFlow
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.data.repository.MedicineRegisters
import tech.mmarca.openvitals.data.repository.MedicineRegistersState
import tech.mmarca.openvitals.ui.components.DetailSectionCard
import tech.mmarca.openvitals.ui.components.OpenVitalsOutlinedButton
import tech.mmarca.openvitals.ui.components.OpenVitalsTextButton

/** The registers a user imported, and the way to import or remove one. The reading itself is the store's, and outlives the screen. */
@HiltViewModel
class MedicineRegistersViewModel @Inject constructor(private val registers: MedicineRegisters) : ViewModel() {
    val uiState: StateFlow<MedicineRegistersState> = registers.state

    fun import(uri: String) = registers.import(uri)

    fun remove(country: String) = registers.remove(country)
}

/**
 * Where medicine names come from, and the register the app may not carry. Spain's agency
 * publishes its own for anyone to download but not to pass on, so the user downloads the file
 * and gives it to the app. The system's file picker opens it; no storage
 * permission is asked for.
 */
@Composable
internal fun MedicineRegistersCard(state: MedicineRegistersState, onImport: (String) -> Unit, onRemove: (String) -> Unit, modifier: Modifier = Modifier) {
    val locale = LocalConfiguration.current.locales[0]
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { onImport(it.toString()) } }
    DetailSectionCard(title = stringResource(R.string.medications_registers_title), modifier = modifier.fillMaxWidth()) {
        Text(text = stringResource(R.string.medications_registers_body), style = MaterialTheme.typography.bodyMedium)
        state.imported.forEach { register ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.medications_registers_imported, registerCountryName(register.country, locale), register.dataDate.orEmpty()),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                OpenVitalsTextButton(onClick = { onRemove(register.country) }) { Text(stringResource(R.string.action_remove)) }
            }
        }
        if (state.failed) {
            Text(
                text = stringResource(R.string.medications_registers_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        // A zip is offered under several types, and some file apps give none: any file may be picked, and what it is decides.
        OpenVitalsOutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !state.reading, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(if (state.reading) R.string.medications_registers_reading else R.string.medications_registers_import))
        }
    }
}

/** The country a register is of, in the reader's language. */
internal fun registerCountryName(code: String, locale: Locale): String =
    Locale.Builder().setRegion(code.uppercase()).build().getDisplayCountry(locale).ifBlank { code.uppercase() }

/** Settings → Data import → Medicine names: where the names offered come from, and the register to import. */
@Composable
fun MedicineNamesScreen(viewModel: MedicineRegistersViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LazyColumn(contentPadding = PaddingValues(LayoutMetrics.screenGutter)) {
        item { MedicineRegistersCard(state, viewModel::import, viewModel::remove) }
    }
}
