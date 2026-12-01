package com.matheusantiquera.gardenmanager.feature.maintenance.form

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.matheusantiquera.gardenmanager.R
import com.matheusantiquera.gardenmanager.core.network.ApiResult
import com.matheusantiquera.gardenmanager.core.network.toUiText
import com.matheusantiquera.gardenmanager.core.ui.UiText
import com.matheusantiquera.gardenmanager.core.ui.withMinimumDuration
import com.matheusantiquera.gardenmanager.data.maintenance.LogInput
import com.matheusantiquera.gardenmanager.data.maintenance.MaintenanceRepository
import com.matheusantiquera.gardenmanager.data.maintenance.MaintenanceType
import com.matheusantiquera.gardenmanager.data.plant.PlantRepository
import com.matheusantiquera.gardenmanager.feature.maintenance.MaintenanceResult
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LogFormUiState(
    /** Editando uma execução existente. */
    val isEditing: Boolean,
    /** Concluindo um agendamento: o tipo vem dele e fica fixo. */
    val isFromSchedule: Boolean,
    /** Ao editar, a execução nasceu de um agendamento (informativo, não muda). */
    val createdFromSchedule: Boolean = false,
    val isLoading: Boolean = true,
    val loadError: UiText? = null,
    /** Ao editar e ao concluir, a planta é fixa: o formulário só mostra o nome dela ([plantName]). */
    val plantName: String = "",
    /** Registro novo: as plantas escolhidas, que recebem uma execução cada. */
    val plants: List<PickedPlant> = emptyList(),
    val plantsError: UiText? = null,
    val types: List<MaintenanceType> = emptyList(),
    val typeId: String? = null,
    val date: LocalDate,
    val time: LocalTime,
    val name: String = "",
    val notes: String = "",
    val typeError: UiText? = null,
    val dateTimeError: UiText? = null,
    val nameError: UiText? = null,
    val notesError: UiText? = null,
    /** Erro geral ao salvar. */
    val error: UiText? = null,
    val isSaving: Boolean = false,
) {
    /** Registro novo: escolhe uma ou mais plantas. Editar e concluir mantêm a planta fixa. */
    val choosesPlants: Boolean get() = !isEditing && !isFromSchedule
}

@HiltViewModel
class LogFormViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val plantRepository: PlantRepository,
    private val maintenanceRepository: MaintenanceRepository,
    private val clock: Clock,
) : ViewModel() {

    /** Planta de onde o formulário foi aberto: fixa ao editar e ao concluir; no registro novo, já vem marcada. */
    private val plantId: String? = savedStateHandle[ARG_PLANT_ID]
    private val logId: String? = savedStateHandle[ARG_ID]
    private val scheduleId: String? = savedStateHandle[ARG_SCHEDULE_ID]

    init {
        require(plantId != null || (logId == null && scheduleId == null)) { "LogFormRoute de edição ou conclusão sem plantId" }
    }

    private val _uiState = MutableStateFlow(
        now().let {
            LogFormUiState(isEditing = logId != null, isFromSchedule = scheduleId != null, date = it.toLocalDate(), time = it.toLocalTime())
        },
    )
    val uiState: StateFlow<LogFormUiState> = _uiState.asStateFlow()

    private val _events = Channel<MaintenanceFormEvent>(Channel.BUFFERED)
    val events: Flow<MaintenanceFormEvent> = _events.receiveAsFlow()

    /** "Adicionar plantas": a marcação da janela substitui as plantas escolhidas. */
    val picker = PlantPicker(plantRepository, viewModelScope) { picked ->
        _uiState.update { it.copy(plants = picked, plantsError = null, error = null) }
    }

    init {
        load()
    }

    /** O instante atual sem segundos: a API recusa data no futuro e o relógio dela pode estar um pouco atrás. */
    private fun now(): LocalDateTime = LocalDateTime.now(clock).truncatedTo(ChronoUnit.MINUTES)

    fun load() {
        _uiState.update { it.copy(isLoading = true, loadError = null) }
        viewModelScope.launch {
            val types = async { maintenanceRepository.types() }
            val plant = plantId?.let { id -> async { plantRepository.get(id) } }
            val schedule = scheduleId?.let { id -> async { maintenanceRepository.getSchedule(id) } }
            val log = logId?.let { id -> async { maintenanceRepository.getLog(id) } }

            val typesResult = types.await()
            val plantResult = plant?.await()
            val scheduleResult = schedule?.await()
            val logResult = log?.await()

            val failure = listOfNotNull(typesResult, plantResult, scheduleResult, logResult)
                .filterIsInstance<ApiResult.Failure>().firstOrNull()
            if (failure != null) {
                _uiState.update { it.copy(isLoading = false, loadError = failure.error.toUiText()) }
                return@launch
            }

            val loadedSchedule = (scheduleResult as? ApiResult.Success)?.value
            val loadedLog = (logResult as? ApiResult.Success)?.value
            val loadedPlant = (plantResult as? ApiResult.Success)?.value
            _uiState.update { state ->
                val loaded = state.copy(
                    isLoading = false,
                    plantName = loadedPlant?.displayName.orEmpty(),
                    // Registro novo aberto de uma planta: ela já vem escolhida (uma recarga mantém a escolha).
                    plants = if (state.choosesPlants && state.plants.isEmpty() && loadedPlant != null) {
                        listOf(PickedPlant(loadedPlant.id, loadedPlant.displayName))
                    } else {
                        state.plants
                    },
                    types = (typesResult as ApiResult.Success).value,
                )
                when {
                    // Concluir: tipo, nome e observações do agendamento; data e hora são agora.
                    loadedSchedule != null -> loaded.copy(
                        typeId = loadedSchedule.typeId,
                        name = loadedSchedule.name.orEmpty(),
                        notes = loadedSchedule.notes.orEmpty(),
                    )
                    loadedLog != null -> loaded.copy(
                        typeId = loadedLog.typeId,
                        date = loadedLog.performedAt.toLocalDate(),
                        time = loadedLog.performedAt.toLocalTime(),
                        name = loadedLog.name.orEmpty(),
                        notes = loadedLog.notes.orEmpty(),
                        createdFromSchedule = loadedLog.fromSchedule,
                    )
                    else -> loaded
                }
            }
        }
    }

    fun onAddPlants() {
        val current = _uiState.value
        if (!current.choosesPlants || current.isSaving || current.isLoading) return
        picker.open(current.plants)
    }

    fun onRemovePlant(plantId: String) = _uiState.update { state ->
        if (state.isSaving) state else state.copy(plants = state.plants.filterNot { it.id == plantId }, error = null)
    }

    fun onTypeChange(typeId: String) = _uiState.update { it.copy(typeId = typeId, typeError = null, error = null) }

    fun onDateChange(date: LocalDate) = _uiState.update { it.copy(date = date, dateTimeError = null, error = null) }

    fun onTimeChange(time: LocalTime) = _uiState.update { it.copy(time = time, dateTimeError = null, error = null) }

    fun onNameChange(value: String) = _uiState.update { it.copy(name = value, nameError = null, error = null) }

    fun onNotesChange(value: String) = _uiState.update { it.copy(notes = value, notesError = null, error = null) }

    fun onSave() {
        val current = _uiState.value
        if (current.isSaving || current.isLoading) return

        val typeId = current.typeId
        val performedAt = current.date.atTime(current.time)
        val typeError = if (typeId == null) UiText.Resource(R.string.validation_maintenance_type_required) else null
        val dateTimeError = if (MaintenanceFormValidator.isInFuture(performedAt, now())) {
            UiText.Resource(R.string.validation_maintenance_performed_in_future)
        } else {
            null
        }
        val nameError = if (MaintenanceFormValidator.isNameTooLong(current.name)) UiText.Resource(R.string.validation_maintenance_name_too_long) else null
        val notesError = if (MaintenanceFormValidator.isNotesTooLong(current.notes)) UiText.Resource(R.string.validation_notes_too_long) else null
        // Registro novo: as plantas escolhidas; editar e concluir: a planta fixa da rota.
        val plantIds = if (current.choosesPlants) current.plants.map { it.id } else listOfNotNull(plantId)
        val plantsError = if (plantIds.isEmpty()) UiText.Resource(R.string.validation_maintenance_plants_required) else null
        if (typeId == null || dateTimeError != null || nameError != null || notesError != null || plantsError != null) {
            _uiState.update {
                it.copy(typeError = typeError, dateTimeError = dateTimeError, nameError = nameError, notesError = notesError, plantsError = plantsError)
            }
            return
        }

        val input = LogInput(
            plantId = plantIds.first(),
            typeId = typeId,
            performedAt = performedAt,
            name = MaintenanceFormValidator.normalize(current.name),
            notes = MaintenanceFormValidator.normalize(current.notes),
            scheduleId = scheduleId,
        )
        _uiState.update { it.copy(isSaving = true, error = null) }
        viewModelScope.launch {
            // Uma planta segue pelo registro de sempre; várias vão de uma vez, tudo ou nada.
            val (result, done) = withMinimumDuration {
                when {
                    logId != null -> maintenanceRepository.updateLog(logId, input) to MaintenanceResult.LogUpdated
                    plantIds.size == 1 -> maintenanceRepository.createLog(input) to MaintenanceResult.LogCreated
                    else -> maintenanceRepository.createLogs(plantIds, input) to MaintenanceResult.LogsCreated
                }
            }
            when (result) {
                is ApiResult.Success -> {
                    _uiState.update { it.copy(isSaving = false) }
                    _events.send(MaintenanceFormEvent.Done(done))
                }
                is ApiResult.Failure -> _uiState.update { it.copy(isSaving = false, error = result.error.toUiText()) }
            }
        }
    }

    companion object {
        /** Nomes dos argumentos em [com.matheusantiquera.gardenmanager.navigation.LogFormRoute]. */
        const val ARG_PLANT_ID = "plantId"
        const val ARG_ID = "id"
        const val ARG_SCHEDULE_ID = "scheduleId"
    }
}
