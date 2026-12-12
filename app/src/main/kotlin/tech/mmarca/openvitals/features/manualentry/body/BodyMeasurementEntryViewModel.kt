package tech.mmarca.openvitals.features.manualentry.body

import tech.mmarca.openvitals.R

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import tech.mmarca.openvitals.domain.model.BodyMeasurementType
import tech.mmarca.openvitals.domain.model.BodyMeasurementWriteRequest
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.core.presentation.toScreenError
import tech.mmarca.openvitals.data.repository.contract.BodyRepository
import tech.mmarca.openvitals.navigation.BODY_ENTRY_ID_ARG
import tech.mmarca.openvitals.navigation.BODY_MEASUREMENT_TYPE_ARG

enum class BodyMeasurementEntryError {
    NOTHING_TO_SAVE,
    INVALID_VALUE,
    PERCENT_NEEDS_WEIGHT,
    MISSING_WRITE_PERMISSION,
    WRITE_FAILED,
}

/**
 * One form for body values. Opened without a type it is a weigh-in: every value a body
 * analysis scale shows, saved together with one time. Opened for one type, or to edit
 * one record, it shows that value alone.
 */
@Immutable
data class BodyMeasurementEntryUiState(
    val types: List<BodyMeasurementType> = BodyCompositionTypes,
    val inputs: Map<BodyMeasurementType, String> = emptyMap(),
    /** The reading each percent-capable mass is typed in; absent types open in their default. */
    val massInputModes: Map<BodyMeasurementType, BodyMassInput> = emptyMap(),
    /** The fields the last save attempt rejected. */
    val invalidTypes: Set<BodyMeasurementType> = emptySet(),
    val writePermissions: Set<String> = emptySet(),
    val grantedTypes: Set<BodyMeasurementType> = emptySet(),
    val isCheckingPermission: Boolean = true,
    val isSavingEntry: Boolean = false,
    val editRecordId: String? = null,
    val entryTime: Instant? = null,
    val saveCompleted: Boolean = false,
    val entryError: BodyMeasurementEntryError? = null,
    val writeError: ScreenError? = null,
) {
    val isEditMode: Boolean
        get() = editRecordId != null

    val isComposition: Boolean
        get() = types.size > 1

    val filledTypes: List<BodyMeasurementType>
        get() = types.filter { inputs[it].orEmpty().isNotBlank() }

    /**
     * Whether [type] can be typed as a share of body weight. It needs the weight on the same
     * form; alone, even body water is just a mass.
     */
    fun offersPercent(type: BodyMeasurementType): Boolean =
        type in PercentCapableMassTypes && BodyMeasurementType.WEIGHT in types && type in types

    /** The reading [type] is typed in as; a mass alone, or one the form never switched. */
    fun massInputFor(type: BodyMeasurementType): BodyMassInput =
        if (offersPercent(type)) massInputModes[type] ?: defaultMassInput(type) else BodyMassInput.MASS

    /** Nothing on the form can be written, or a value already typed cannot. */
    val needsWritePermission: Boolean
        get() = !isCheckingPermission &&
            (types.none { it in grantedTypes } || filledTypes.any { it !in grantedTypes })

    val canSave: Boolean
        get() = !isSavingEntry && !isCheckingPermission &&
            filledTypes.isNotEmpty() && filledTypes.all { it in grantedTypes }
}

@HiltViewModel
class BodyMeasurementEntryViewModel @Inject constructor(
    private val repository: BodyRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val editRecordId: String? = savedStateHandle[BODY_ENTRY_ID_ARG]

    private val _uiState = MutableStateFlow(
        BodyMeasurementEntryUiState(
            types = savedStateHandle.get<String>(BODY_MEASUREMENT_TYPE_ARG)
                ?.let { name -> BodyMeasurementType.entries.firstOrNull { it.name == name } }
                ?.let(::listOf)
                ?: BodyCompositionTypes,
            editRecordId = editRecordId,
        )
    )
    val uiState: StateFlow<BodyMeasurementEntryUiState> = _uiState.asStateFlow()

    private var editEntryRequested = false

    /** The units the screen last showed, so switching a reading can convert with them. */
    private var entryUnits = BodyEntryUnits()

    fun start(units: BodyEntryUnits = BodyEntryUnits()) {
        entryUnits = units
        refreshPermission()
        if (editRecordId != null && !editEntryRequested) {
            editEntryRequested = true
            loadEditEntry(editRecordId, units)
        }
    }

    fun refreshPermission() {
        val types = _uiState.value.types
        viewModelScope.launch {
            val current = _uiState.value
            // A needs-weight explanation outlives a permission re-check: dropping it while the
            // Weight flag stays would leave the red field with no sentence.
            val keepNeedsWeight = current.entryError == BodyMeasurementEntryError.PERCENT_NEEDS_WEIGHT &&
                percentFieldsNeedWeight(current.types, current.inputs, current.massInputModes, entryUnits)
            _uiState.value = current.copy(
                isCheckingPermission = true,
                entryError = if (keepNeedsWeight) BodyMeasurementEntryError.PERCENT_NEEDS_WEIGHT else null,
                writeError = null,
            )
            runCatching {
                types.filterTo(mutableSetOf()) { repository.hasBodyWritePermission(it) }
            }.onSuccess { grantedTypes ->
                _uiState.value = _uiState.value.copy(
                    isCheckingPermission = false,
                    writePermissions = types.writePermissions(),
                    grantedTypes = grantedTypes,
                )
            }.onFailure { error ->
                _uiState.value = _uiState.value.copy(
                    isCheckingPermission = false,
                    writePermissions = types.writePermissions(),
                    grantedTypes = emptySet(),
                    entryError = BodyMeasurementEntryError.WRITE_FAILED,
                    writeError = error.toScreenError(),
                )
            }
        }
    }

    /**
     * Edits [type]'s text. A needs-weight explanation stays exactly as long as a filled percent
     * field still needs the weight — editing the percent text away (or typing a usable weight)
     * clears the banner and the Weight flag together; editing anything else keeps both.
     */
    fun updateInput(type: BodyMeasurementType, text: String) {
        val current = _uiState.value
        val newInputs = current.inputs + (type to text)
        val wasNeedsWeight = current.entryError == BodyMeasurementEntryError.PERCENT_NEEDS_WEIGHT
        val stillNeedsWeight = wasNeedsWeight &&
            percentFieldsNeedWeight(current.types, newInputs, current.massInputModes, entryUnits)
        val newInvalid = when {
            stillNeedsWeight -> current.invalidTypes - type + BodyMeasurementType.WEIGHT
            wasNeedsWeight -> current.invalidTypes - type - BodyMeasurementType.WEIGHT
            else -> current.invalidTypes - type
        }
        _uiState.value = current.copy(
            inputs = newInputs,
            invalidTypes = newInvalid,
            saveCompleted = false,
            writeError = null,
            entryError = if (stillNeedsWeight) BodyMeasurementEntryError.PERCENT_NEEDS_WEIGHT else null,
        )
    }

    /**
     * Switches [type]'s reading, converting the typed number between a share and a mass of the
     * weight on the form — never silently reinterpreting or erasing it. When the conversion
     * cannot be made, the switch is held instead: without a usable weight the needs-weight
     * banner explains (mode and text untouched), and a number with no reading in the other
     * unit flags its own field. Clearing the last percent field also clears a weight flagged
     * for it by a failed save; while another percent field still needs that weight, the
     * explanation (and the flag) stays.
     */
    fun setMassInputMode(type: BodyMeasurementType, mode: BodyMassInput) {
        val current = _uiState.value
        _uiState.value = when (
            val result = switchedMassInput(type, mode, current.types, current.inputs, current.massInputModes, entryUnits)
        ) {
            is SwitchedMassInput.Switched -> {
                val newModes = current.massInputModes + (type to mode)
                val newInputs = current.inputs + (type to result.text)
                val wasNeedsWeight = current.entryError == BodyMeasurementEntryError.PERCENT_NEEDS_WEIGHT
                val stillNeedsWeight = wasNeedsWeight &&
                    percentFieldsNeedWeight(current.types, newInputs, newModes, entryUnits)
                current.copy(
                    massInputModes = newModes,
                    inputs = newInputs,
                    invalidTypes = if (wasNeedsWeight && !stillNeedsWeight) {
                        current.invalidTypes - type - BodyMeasurementType.WEIGHT
                    } else {
                        current.invalidTypes - type
                    },
                    saveCompleted = false,
                    writeError = null,
                    entryError = if (stillNeedsWeight) BodyMeasurementEntryError.PERCENT_NEEDS_WEIGHT else null,
                )
            }
            SwitchedMassInput.NeedsWeight -> current.copy(
                saveCompleted = false,
                writeError = null,
                entryError = BodyMeasurementEntryError.PERCENT_NEEDS_WEIGHT,
                invalidTypes = current.invalidTypes + BodyMeasurementType.WEIGHT,
            )
            SwitchedMassInput.Unconvertible -> current.copy(
                saveCompleted = false,
                writeError = null,
                entryError = BodyMeasurementEntryError.INVALID_VALUE,
                invalidTypes = current.invalidTypes + type,
            )
        }
    }

    fun updateEntryTime(time: Instant) = update { copy(entryTime = time.coerceAtMost(Instant.now())) }

    fun save(units: BodyEntryUnits = BodyEntryUnits()) {
        entryUnits = units
        val current = _uiState.value
        val values = when (
            val result = bodyEntryValues(current.types, current.inputs, current.massInputModes, units)
        ) {
            is BodyEntryValues.Invalid -> {
                _uiState.value = current.copy(
                    invalidTypes = result.types,
                    entryError = result.error,
                    writeError = null,
                )
                return
            }
            is BodyEntryValues.Valid -> result.values
        }
        if (values.keys.any { it !in current.grantedTypes }) {
            _uiState.value = current.copy(
                entryError = BodyMeasurementEntryError.MISSING_WRITE_PERMISSION,
                writeError = null,
            )
            return
        }
        val time = current.entryTime?.coerceAtMost(Instant.now()) ?: Instant.now()
        val requests = values.map { (type, value) -> BodyMeasurementWriteRequest(type = type, time = time, value = value) }

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isSavingEntry = true,
                entryError = null,
                writeError = null,
            )
            runCatching {
                if (current.editRecordId == null) {
                    repository.writeBodyMeasurementEntries(requests)
                } else {
                    repository.updateBodyMeasurementEntry(current.editRecordId, requests.single())
                }
            }.onSuccess {
                _uiState.value = _uiState.value.copy(
                    inputs = if (_uiState.value.isEditMode) _uiState.value.inputs else emptyMap(),
                    // A fresh weigh-in opens in the default readings again.
                    massInputModes = if (_uiState.value.isEditMode) _uiState.value.massInputModes else emptyMap(),
                    isSavingEntry = false,
                    saveCompleted = true,
                )
            }.onFailure { error ->
                _uiState.value = _uiState.value.copy(
                    isSavingEntry = false,
                    entryError = BodyMeasurementEntryError.WRITE_FAILED,
                    writeError = error.toScreenError(),
                )
            }
        }
    }

    fun onSaveCompletedHandled() {
        _uiState.value = _uiState.value.copy(saveCompleted = false)
    }

    private fun loadEditEntry(recordId: String, units: BodyEntryUnits) {
        val type = _uiState.value.types.single()
        viewModelScope.launch {
            runCatching {
                repository.loadBodyMeasurementEntry(type, recordId)
            }.onSuccess { entry ->
                if (entry == null || !entry.isOwnEntry) {
                    _uiState.value = _uiState.value.copy(
                        entryError = BodyMeasurementEntryError.WRITE_FAILED,
                        writeError = ScreenError.Text(R.string.screen_error_entry_not_editable),
                    )
                    return@onSuccess
                }
                _uiState.value = _uiState.value.copy(
                    inputs = mapOf(type to entry.value.toBodyMeasurementInput(type, units.systemFor(type))),
                    entryTime = entry.time.coerceAtMost(Instant.now()),
                    entryError = null,
                    writeError = null,
                )
            }.onFailure { error ->
                _uiState.value = _uiState.value.copy(
                    entryError = BodyMeasurementEntryError.WRITE_FAILED,
                    writeError = error.toScreenError(),
                )
            }
        }
    }

    private fun List<BodyMeasurementType>.writePermissions(): Set<String> =
        flatMapTo(linkedSetOf()) { repository.bodyWritePermissions(it) }

    private inline fun update(transform: BodyMeasurementEntryUiState.() -> BodyMeasurementEntryUiState) {
        _uiState.value = _uiState.value.transform().copy(saveCompleted = false, entryError = null, writeError = null)
    }
}
