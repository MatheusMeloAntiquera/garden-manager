package com.matheusantiquera.gardenmanager.feature.watering

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.matheusantiquera.gardenmanager.core.network.ApiResult
import com.matheusantiquera.gardenmanager.core.network.toUiText
import com.matheusantiquera.gardenmanager.core.ui.UiText
import com.matheusantiquera.gardenmanager.data.watering.PlantWateringStatus
import com.matheusantiquera.gardenmanager.data.watering.Watering
import com.matheusantiquera.gardenmanager.data.watering.WateringRepository
import com.matheusantiquera.gardenmanager.feature.schedule.PagedList
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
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

@HiltViewModel
class WateringViewModel @Inject constructor(
    private val repository: WateringRepository,
    clock: Clock,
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

    private var statusJob: Job? = null

    /**
     * Carrega (ou recarrega) a aba atual. A tela chama ao voltar a ficar visível, por exemplo depois de
     * editar uma rega; com a lista já na tela, a recarga é silenciosa e uma falha mantém o que já estava.
     */
    fun load() = reload(_tab.value)

    fun onTabSelected(tab: WateringTab) {
        if (tab == _tab.value) return
        _tab.value = tab
        reload(tab)
    }

    /** Próxima página do histórico; a aba Plantas não é paginada. */
    fun loadMore() {
        if (_tab.value == WateringTab.History) history.loadMore()
    }

    fun onWater(plantId: String) = actions.water(plantId)

    fun onUndo(watering: Watering) = actions.undo(watering)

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
        }
    }
}
