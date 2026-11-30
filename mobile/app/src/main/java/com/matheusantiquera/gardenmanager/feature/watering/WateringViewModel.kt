package com.matheusantiquera.gardenmanager.feature.watering

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.matheusantiquera.gardenmanager.R
import com.matheusantiquera.gardenmanager.core.network.ApiResult
import com.matheusantiquera.gardenmanager.core.network.toUiText
import com.matheusantiquera.gardenmanager.core.ui.UiText
import com.matheusantiquera.gardenmanager.core.ui.withMinimumDuration
import com.matheusantiquera.gardenmanager.data.watering.PlantWateringStatus
import com.matheusantiquera.gardenmanager.data.watering.Watering
import com.matheusantiquera.gardenmanager.data.watering.WateringRepository
import com.matheusantiquera.gardenmanager.feature.maintenance.form.MaintenanceFormValidator
import com.matheusantiquera.gardenmanager.feature.schedule.PagedList
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Abas da tela Regas: a situação de cada planta e as regas já feitas. */
enum class WateringTab { Plants, History }

sealed interface WateringStatusState {
    data object Loading : WateringStatusState

    data class Loaded(val items: List<PlantWateringStatus>) : WateringStatusState

    data class Failed(val message: UiText) : WateringStatusState
}

/**
 * Modo seleção da aba Plantas, para regar várias plantas de uma vez. [dialog] é a janela de data e hora,
 * aberta pela barra "Regar N plantas".
 */
data class WateringSelectionState(
    val active: Boolean = false,
    val selected: Set<String> = emptySet(),
    val dialog: WateringBatchDialogState? = null,
    /** Quantas regas o lote registrou, para a tela mostrar a mensagem uma vez. */
    val registeredCount: Int? = null,
)

/** Data e hora aplicadas a todas as plantas escolhidas. */
data class WateringBatchDialogState(
    val date: LocalDate,
    val time: LocalTime,
    val dateTimeError: UiText? = null,
    /** Falha ao salvar: o lote é tudo ou nada, então nada foi gravado e a janela continua aberta. */
    val error: UiText? = null,
    val isSaving: Boolean = false,
)

@HiltViewModel
class WateringViewModel @Inject constructor(
    private val repository: WateringRepository,
    private val clock: Clock,
) : ViewModel() {

    private val _tab = MutableStateFlow(WateringTab.Plants)
    val tab: StateFlow<WateringTab> = _tab.asStateFlow()

    private val _status = MutableStateFlow<WateringStatusState>(WateringStatusState.Loading)
    val status: StateFlow<WateringStatusState> = _status.asStateFlow()

    val history = PagedList<Watering>(viewModelScope) { repository.history(it) }

    /** Regar e desfazer mudam as duas abas: as duas são recarregadas. */
    val actions = WateringActions(repository, viewModelScope, clock, onChanged = {
        reloadStatus()
        history.reload(showLoading = false)
    })

    private val _selection = MutableStateFlow(WateringSelectionState())
    val selection: StateFlow<WateringSelectionState> = _selection.asStateFlow()

    private var statusJob: Job? = null

    /**
     * Carrega (ou recarrega) a aba atual. A tela chama ao voltar a ficar visível, por exemplo depois de
     * editar uma rega; com a lista já na tela, a recarga é silenciosa e uma falha mantém o que já estava.
     */
    fun load() = reload(_tab.value)

    fun onTabSelected(tab: WateringTab) {
        // No modo seleção as abas ficam travadas na de Plantas.
        if (tab == _tab.value || _selection.value.active) return
        _tab.value = tab
        reload(tab)
    }

    /** Próxima página do histórico; a aba Plantas não é paginada. */
    fun loadMore() {
        if (_tab.value == WateringTab.History) history.loadMore()
    }

    fun onWater(plantId: String) = actions.water(plantId)

    fun onUndo(watering: Watering) = actions.undo(watering)

    /** Entra no modo seleção, só com a lista de plantas na tela e não vazia. */
    fun onSelectStart() {
        val loaded = _status.value as? WateringStatusState.Loaded ?: return
        if (_tab.value != WateringTab.Plants || loaded.items.isEmpty()) return
        _selection.update { it.copy(active = true, selected = emptySet()) }
    }

    fun onToggle(plantId: String) = _selection.update {
        if (!it.active || it.dialog != null) it
        else it.copy(selected = if (plantId in it.selected) it.selected - plantId else it.selected + plantId)
    }

    /** Marca todas; com todas já marcadas, desmarca. */
    fun onSelectAll() {
        val ids = (_status.value as? WateringStatusState.Loaded)?.items?.map { it.plantId }?.toSet() ?: return
        _selection.update {
            if (!it.active || it.dialog != null) it else it.copy(selected = if (it.selected == ids) emptySet() else ids)
        }
    }

    fun onSelectCancel() = _selection.update { if (it.dialog?.isSaving == true) it else it.copy(active = false, selected = emptySet(), dialog = null) }

    /** Abre a janela de data e hora, começando em agora. */
    fun onBatchClick() {
        val now = now()
        _selection.update {
            if (!it.active || it.selected.isEmpty() || it.dialog != null) it
            else it.copy(dialog = WateringBatchDialogState(date = now.toLocalDate(), time = now.toLocalTime()))
        }
    }

    fun onBatchDateChange(date: LocalDate) = updateDialog { it.copy(date = date, dateTimeError = null, error = null) }

    fun onBatchTimeChange(time: LocalTime) = updateDialog { it.copy(time = time, dateTimeError = null, error = null) }

    fun onBatchDismiss() = _selection.update { if (it.dialog?.isSaving == true) it else it.copy(dialog = null) }

    /** Registra a rega de todas as plantas escolhidas na data e hora da janela. */
    fun onBatchConfirm() {
        val current = _selection.value
        val dialog = current.dialog ?: return
        if (dialog.isSaving || current.selected.isEmpty()) return

        val performedAt = dialog.date.atTime(dialog.time)
        if (MaintenanceFormValidator.isInFuture(performedAt, now())) {
            updateDialog { it.copy(dateTimeError = UiText.Resource(R.string.validation_maintenance_performed_in_future)) }
            return
        }

        // A ordem da lista na tela: a API devolve as regas na ordem enviada.
        val order = (_status.value as? WateringStatusState.Loaded)?.items?.map { it.plantId }.orEmpty()
        val plantIds = order.filter { it in current.selected }

        updateDialog { it.copy(isSaving = true, error = null) }
        viewModelScope.launch {
            when (val result = withMinimumDuration { repository.createBatch(plantIds, performedAt) }) {
                is ApiResult.Success -> {
                    _selection.value = WateringSelectionState(registeredCount = result.value.size)
                    reloadStatus()
                    history.reload(showLoading = false)
                }
                is ApiResult.Failure -> updateDialog { it.copy(isSaving = false, error = result.error.toUiText()) }
            }
        }
    }

    fun clearBatchRegistered() = _selection.update { it.copy(registeredCount = null) }

    private fun updateDialog(transform: (WateringBatchDialogState) -> WateringBatchDialogState) =
        _selection.update { state -> state.dialog?.let { state.copy(dialog = transform(it)) } ?: state }

    /** O instante atual sem segundos, como no registro rápido. */
    private fun now(): LocalDateTime = LocalDateTime.now(clock).truncatedTo(ChronoUnit.MINUTES)

    private fun reload(tab: WateringTab) = when (tab) {
        WateringTab.Plants -> reloadStatus()
        WateringTab.History -> history.reload(showLoading = false)
    }

    private fun reloadStatus() {
        statusJob?.cancel()
        if (_status.value !is WateringStatusState.Loaded) _status.value = WateringStatusState.Loading

        statusJob = viewModelScope.launch {
            val result = repository.status()
            _status.update { current ->
                when (result) {
                    is ApiResult.Success -> WateringStatusState.Loaded(result.value)
                    is ApiResult.Failure -> current as? WateringStatusState.Loaded ?: WateringStatusState.Failed(result.error.toUiText())
                }
            }
            (_status.value as? WateringStatusState.Loaded)?.let(::pruneSelection)
        }
    }

    /** Tira da seleção as plantas que saíram da lista (arquivadas ou excluídas em outra tela). */
    private fun pruneSelection(loaded: WateringStatusState.Loaded) {
        val ids = loaded.items.map { it.plantId }.toSet()
        _selection.update { it.copy(selected = it.selected intersect ids) }
    }
}
