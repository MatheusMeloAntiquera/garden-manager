package com.matheusantiquera.gardenmanager.feature.maintenance.form

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.matheusantiquera.gardenmanager.R
import com.matheusantiquera.gardenmanager.core.network.ApiResult
import com.matheusantiquera.gardenmanager.core.network.toUiText
import com.matheusantiquera.gardenmanager.core.ui.UiText
import com.matheusantiquera.gardenmanager.core.ui.withMinimumDuration
import com.matheusantiquera.gardenmanager.data.maintenance.MaintenanceRepository
import com.matheusantiquera.gardenmanager.data.maintenance.MaintenanceType
import com.matheusantiquera.gardenmanager.data.maintenance.ScheduleInput
import com.matheusantiquera.gardenmanager.data.plant.PlantRepository
import com.matheusantiquera.gardenmanager.feature.maintenance.MaintenanceResult
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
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

data class ScheduleFormUiState(
    /** Editando um agendamento existente; falso ao criar um novo. */
    val isEditing: Boolean,
    /** Carregando os tipos e a planta de onde foi aberto ou, ao editar, o agendamento. */
    val isLoading: Boolean = true,
    val loadError: UiText? = null,
    /** As plantas do agendamento: ao criar, começa com a planta de onde foi aberto; ao editar, com as dele. */
    val plants: List<PickedPlant> = emptyList(),
    val plantsError: UiText? = null,
    val types: List<MaintenanceType> = emptyList(),
    val typeId: String? = null,
    val date: LocalDate,
    val time: LocalTime,
    val name: String = "",
    val notes: String = "",
    val typeError: UiText? = null,
    val nameError: UiText? = null,
    val notesError: UiText? = null,
    /** Erro geral ao salvar. */
    val error: UiText? = null,
    val isSaving: Boolean = false,
)

sealed interface MaintenanceFormEvent {
    /** O formulário terminou: a tela fecha e a de destino mostra a mensagem do [result]. */
    data class Done(val result: MaintenanceResult) : MaintenanceFormEvent
}

@HiltViewModel
class ScheduleFormViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val plantRepository: PlantRepository,
    private val maintenanceRepository: MaintenanceRepository,
    clock: Clock,
) : ViewModel() {

    private val scheduleId: String? = savedStateHandle[ARG_ID]

    /** Agendamento novo aberto de uma planta: ela já vem marcada. Ao editar, valem as plantas do agendamento. */
    private val plantId: String? = savedStateHandle.get<String>(ARG_PLANT_ID)?.takeIf { scheduleId == null }

    private val _uiState = MutableStateFlow(
        MaintenanceFormValidator.defaultDueAt(LocalDate.now(clock)).let {
            ScheduleFormUiState(isEditing = scheduleId != null, date = it.toLocalDate(), time = it.toLocalTime())
        },
    )
    val uiState: StateFlow<ScheduleFormUiState> = _uiState.asStateFlow()

    private val _events = Channel<MaintenanceFormEvent>(Channel.BUFFERED)
    val events: Flow<MaintenanceFormEvent> = _events.receiveAsFlow()

    /** "Adicionar plantas": a marcação da janela substitui as plantas escolhidas. A janela só lista plantas ativas. */
    val picker = PlantPicker(plantRepository, viewModelScope) { picked ->
        _uiState.update { it.copy(plants = picked, plantsError = null, error = null) }
    }

    init {
        load()
    }

    fun load() {
        _uiState.update { it.copy(isLoading = true, loadError = null) }
        viewModelScope.launch {
            val types = async { maintenanceRepository.types() }
            val plant = plantId?.let { id -> async { plantRepository.get(id) } }
            val schedule = scheduleId?.let { id -> async { maintenanceRepository.getSchedule(id) } }

            val typesResult = types.await()
            val plantResult = plant?.await()
            val scheduleResult = schedule?.await()

            val failure = listOfNotNull(typesResult, plantResult, scheduleResult).filterIsInstance<ApiResult.Failure>().firstOrNull()
            if (failure != null) {
                _uiState.update { it.copy(isLoading = false, loadError = failure.error.toUiText()) }
                return@launch
            }

            val loadedSchedule = (scheduleResult as? ApiResult.Success)?.value
            val loadedPlant = (plantResult as? ApiResult.Success)?.value
            val initialPlants = loadedSchedule?.plants?.toPicked()
                ?: listOfNotNull(loadedPlant?.let { PickedPlant(it.id, it.displayName) })
            _uiState.update { state ->
                val loaded = state.copy(
                    isLoading = false,
                    // Uma recarga mantém a escolha já feita.
                    plants = state.plants.ifEmpty { initialPlants },
                    types = (typesResult as ApiResult.Success).value,
                )
                if (loadedSchedule == null) {
                    loaded
                } else {
                    loaded.copy(
                        typeId = loadedSchedule.typeId,
                        date = loadedSchedule.dueAt.toLocalDate(),
                        time = loadedSchedule.dueAt.toLocalTime(),
                        name = loadedSchedule.name.orEmpty(),
                        notes = loadedSchedule.notes.orEmpty(),
                    )
                }
            }
        }
    }

    fun onAddPlants() {
        val current = _uiState.value
        if (current.isSaving || current.isLoading) return
        picker.open(current.plants)
    }

    fun onRemovePlant(plantId: String) = _uiState.update { state ->
        if (state.isSaving) state else state.copy(plants = state.plants.filterNot { it.id == plantId }, error = null)
    }

    fun onTypeChange(typeId: String) = _uiState.update { it.copy(typeId = typeId, typeError = null, error = null) }

    fun onDateChange(date: LocalDate) = _uiState.update { it.copy(date = date, error = null) }

    fun onTimeChange(time: LocalTime) = _uiState.update { it.copy(time = time, error = null) }

    fun onNameChange(value: String) = _uiState.update { it.copy(name = value, nameError = null, error = null) }

    fun onNotesChange(value: String) = _uiState.update { it.copy(notes = value, notesError = null, error = null) }

    fun onSave() {
        val current = _uiState.value
        if (current.isSaving || current.isLoading) return

        val typeId = current.typeId
        val typeError = if (typeId == null) UiText.Resource(R.string.validation_maintenance_type_required) else null
        val nameError = if (MaintenanceFormValidator.isNameTooLong(current.name)) UiText.Resource(R.string.validation_maintenance_name_too_long) else null
        val notesError = if (MaintenanceFormValidator.isNotesTooLong(current.notes)) UiText.Resource(R.string.validation_notes_too_long) else null
        val plantIds = current.plants.map { it.id }
        val plantsError = if (plantIds.isEmpty()) UiText.Resource(R.string.validation_maintenance_plants_required) else null
        if (typeId == null || nameError != null || notesError != null || plantsError != null) {
            _uiState.update { it.copy(typeError = typeError, nameError = nameError, notesError = notesError, plantsError = plantsError) }
            return
        }

        val input = ScheduleInput(
            plantIds = plantIds,
            typeId = typeId,
            dueAt = current.date.atTime(current.time),
            name = MaintenanceFormValidator.normalize(current.name),
            notes = MaintenanceFormValidator.normalize(current.notes),
        )
        _uiState.update { it.copy(isSaving = true, error = null) }
        viewModelScope.launch {
            val result = withMinimumDuration {
                if (scheduleId == null) maintenanceRepository.createSchedule(input) else maintenanceRepository.updateSchedule(scheduleId, input)
            }
            when (result) {
                is ApiResult.Success -> {
                    _uiState.update { it.copy(isSaving = false) }
                    _events.send(
                        MaintenanceFormEvent.Done(if (scheduleId == null) MaintenanceResult.ScheduleCreated else MaintenanceResult.ScheduleUpdated),
                    )
                }
                is ApiResult.Failure -> _uiState.update { it.copy(isSaving = false, error = result.error.toUiText()) }
            }
        }
    }

    companion object {
        /** Nomes dos argumentos em [com.matheusantiquera.gardenmanager.navigation.ScheduleFormRoute]. */
        const val ARG_PLANT_ID = "plantId"
        const val ARG_ID = "id"
    }
}
