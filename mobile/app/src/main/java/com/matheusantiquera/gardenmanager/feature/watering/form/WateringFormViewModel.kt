package com.matheusantiquera.gardenmanager.feature.watering.form

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.matheusantiquera.gardenmanager.R
import com.matheusantiquera.gardenmanager.core.network.ApiResult
import com.matheusantiquera.gardenmanager.core.network.toUiText
import com.matheusantiquera.gardenmanager.core.ui.UiText
import com.matheusantiquera.gardenmanager.core.ui.withMinimumDuration
import com.matheusantiquera.gardenmanager.data.watering.WateringRepository
import com.matheusantiquera.gardenmanager.feature.maintenance.form.MaintenanceFormValidator
import com.matheusantiquera.gardenmanager.feature.watering.WateringResult
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class WateringFormUiState(
    val isLoading: Boolean = true,
    val loadError: UiText? = null,
    /** A planta de uma rega é fixa: o formulário só mostra o nome. */
    val plantName: String = "",
    val date: LocalDate,
    val time: LocalTime,
    /** Data e hora salvas, para a confirmação de exclusão citar a rega como ela está na lista. */
    val savedPerformedAt: LocalDateTime? = null,
    val dateTimeError: UiText? = null,
    /** Erro geral ao salvar ou excluir. */
    val error: UiText? = null,
    val isSaving: Boolean = false,
    val showDeleteConfirmation: Boolean = false,
    val isDeleting: Boolean = false,
)

sealed interface WateringFormEvent {
    /** A edição terminou: a tela fecha e a de destino mostra a mensagem do [result]. */
    data class Done(val result: WateringResult) : WateringFormEvent
}

/** Edição de uma rega: só a data e a hora mudam. Também exclui a rega, depois de confirmar. */
@HiltViewModel
class WateringFormViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: WateringRepository,
    private val clock: Clock,
) : ViewModel() {

    private val wateringId: String = checkNotNull(savedStateHandle[ARG_ID]) { "WateringFormRoute sem id" }

    private val _uiState = MutableStateFlow(now().let { WateringFormUiState(date = it.toLocalDate(), time = it.toLocalTime()) })
    val uiState: StateFlow<WateringFormUiState> = _uiState.asStateFlow()

    private val _events = Channel<WateringFormEvent>(Channel.BUFFERED)
    val events: Flow<WateringFormEvent> = _events.receiveAsFlow()

    init {
        load()
    }

    /** O instante atual sem segundos, como no registro de manutenção. */
    private fun now(): LocalDateTime = LocalDateTime.now(clock).truncatedTo(ChronoUnit.MINUTES)

    fun load() {
        _uiState.update { it.copy(isLoading = true, loadError = null) }
        viewModelScope.launch {
            when (val result = repository.get(wateringId)) {
                is ApiResult.Success -> _uiState.update {
                    val watering = result.value
                    it.copy(
                        isLoading = false,
                        plantName = watering.plantName,
                        date = watering.performedAt.toLocalDate(),
                        time = watering.performedAt.toLocalTime(),
                        savedPerformedAt = watering.performedAt,
                    )
                }
                is ApiResult.Failure -> _uiState.update { it.copy(isLoading = false, loadError = result.error.toUiText()) }
            }
        }
    }

    fun onDateChange(date: LocalDate) = _uiState.update { it.copy(date = date, dateTimeError = null, error = null) }

    fun onTimeChange(time: LocalTime) = _uiState.update { it.copy(time = time, dateTimeError = null, error = null) }

    fun onSave() {
        val current = _uiState.value
        if (current.isSaving || current.isLoading || current.isDeleting) return

        val performedAt = current.date.atTime(current.time)
        if (MaintenanceFormValidator.isInFuture(performedAt, now())) {
            _uiState.update { it.copy(dateTimeError = UiText.Resource(R.string.validation_maintenance_performed_in_future)) }
            return
        }

        _uiState.update { it.copy(isSaving = true, error = null) }
        viewModelScope.launch {
            when (val result = withMinimumDuration { repository.update(wateringId, performedAt) }) {
                is ApiResult.Success -> {
                    _uiState.update { it.copy(isSaving = false) }
                    _events.send(WateringFormEvent.Done(WateringResult.Updated))
                }
                is ApiResult.Failure -> _uiState.update { it.copy(isSaving = false, error = result.error.toUiText()) }
            }
        }
    }

    fun onDeleteClick() {
        val current = _uiState.value
        if (current.isSaving || current.isLoading || current.isDeleting) return
        _uiState.update { it.copy(showDeleteConfirmation = true, error = null) }
    }

    fun onDeleteDismiss() {
        if (_uiState.value.isDeleting) return
        _uiState.update { it.copy(showDeleteConfirmation = false) }
    }

    fun onDeleteConfirm() {
        if (_uiState.value.isDeleting) return
        _uiState.update { it.copy(isDeleting = true) }
        viewModelScope.launch {
            when (val result = withMinimumDuration { repository.delete(wateringId) }) {
                is ApiResult.Success -> {
                    _uiState.update { it.copy(isDeleting = false, showDeleteConfirmation = false) }
                    _events.send(WateringFormEvent.Done(WateringResult.Deleted))
                }
                is ApiResult.Failure -> _uiState.update {
                    it.copy(isDeleting = false, showDeleteConfirmation = false, error = result.error.toUiText())
                }
            }
        }
    }

    companion object {
        /** Nome do argumento em [com.matheusantiquera.gardenmanager.navigation.WateringFormRoute]. */
        const val ARG_ID = "id"
    }
}
