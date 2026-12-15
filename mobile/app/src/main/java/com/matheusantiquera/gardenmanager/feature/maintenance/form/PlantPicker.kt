package com.matheusantiquera.gardenmanager.feature.maintenance.form

import com.matheusantiquera.gardenmanager.core.network.ApiResult
import com.matheusantiquera.gardenmanager.core.network.toUiText
import com.matheusantiquera.gardenmanager.core.ui.UiText
import com.matheusantiquera.gardenmanager.data.maintenance.MaintenancePlant
import com.matheusantiquera.gardenmanager.data.plant.PlantRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Uma planta escolhida no formulário: o id e o nome de exibição. */
data class PickedPlant(val id: String, val name: String)

/** As plantas de um agendamento ou execução como escolhidas no formulário. */
fun List<MaintenancePlant>.toPicked(): List<PickedPlant> = map { PickedPlant(it.id, it.name) }

/**
 * Janela de escolha de plantas, aberta pelo "Adicionar plantas" dos formulários de manutenção. A marcação é
 * provisória: só vale para o formulário ao concluir.
 */
data class PlantPickerState(
    val query: String = "",
    /** Plantas ativas que atendem à busca, na ordem da API (nome de exibição). */
    val plants: List<PickedPlant> = emptyList(),
    /**
     * Marcadas na janela, na ordem em que foram marcadas. Pode ter plantas arquivadas que já estavam no item
     * editado: elas não aparecem na busca, mas continuam marcadas.
     */
    val selected: List<PickedPlant> = emptyList(),
    val isLoading: Boolean = true,
    val isLoadingMore: Boolean = false,
    val error: UiText? = null,
    val page: Int = 0,
    val hasMore: Boolean = false,
)

/**
 * Busca e marcação de plantas ativas para agendamentos e registros de manutenção. [state] é nulo com a janela
 * fechada; [onConfirm] recebe a marcação ao concluir.
 */
class PlantPicker(
    private val repository: PlantRepository,
    private val scope: CoroutineScope,
    private val onConfirm: (List<PickedPlant>) -> Unit,
) {
    private val _state = MutableStateFlow<PlantPickerState?>(null)
    val state: StateFlow<PlantPickerState?> = _state.asStateFlow()

    private var searchJob: Job? = null

    /** Abre a janela com as plantas já escolhidas no formulário marcadas. */
    fun open(current: List<PickedPlant>) {
        _state.value = PlantPickerState(selected = current)
        search(debounce = false)
    }

    fun onQueryChange(query: String) {
        _state.update { it?.copy(query = query) }
        search(debounce = true)
    }

    fun onToggle(plant: PickedPlant) = _state.update { state ->
        state ?: return@update null
        val selected = if (state.selected.any { it.id == plant.id }) {
            state.selected.filterNot { it.id == plant.id }
        } else {
            state.selected + plant
        }
        state.copy(selected = selected)
    }

    /** Próxima página da busca atual, ao chegar perto do fim da lista. */
    fun loadMore() {
        val state = _state.value ?: return
        if (state.isLoading || state.isLoadingMore || !state.hasMore) return
        _state.update { it?.copy(isLoadingMore = true) }
        searchJob = scope.launch { fetch(state.query, state.page + 1) }
    }

    fun retry() = search(debounce = false)

    fun confirm() {
        val state = _state.value ?: return
        close()
        onConfirm(state.selected)
    }

    fun close() {
        searchJob?.cancel()
        _state.value = null
    }

    /** Recomeça a busca da primeira página. Ao digitar, espera uma pausa para não buscar a cada letra. */
    private fun search(debounce: Boolean) {
        searchJob?.cancel()
        _state.update { it?.copy(isLoading = true, isLoadingMore = false, error = null) }
        val query = _state.value?.query ?: return
        searchJob = scope.launch {
            if (debounce) delay(SEARCH_DEBOUNCE_MILLIS)
            fetch(query, page = 1)
        }
    }

    private suspend fun fetch(query: String, page: Int) {
        val result = repository.list(query = query, environmentId = null, active = true, page = page)
        _state.update { state ->
            state ?: return@update null
            when (result) {
                is ApiResult.Success -> {
                    val found = result.value.plants.map { PickedPlant(it.id, it.displayName) }
                    state.copy(
                        plants = if (page == 1) found else state.plants + found,
                        page = page,
                        hasMore = result.value.hasMore,
                        isLoading = false,
                        isLoadingMore = false,
                    )
                }
                // Falha ao carregar mais mantém o que já estava; na primeira página, mostra o erro.
                is ApiResult.Failure -> if (page == 1) {
                    state.copy(isLoading = false, error = result.error.toUiText())
                } else {
                    state.copy(isLoadingMore = false)
                }
            }
        }
    }

    private companion object {
        const val SEARCH_DEBOUNCE_MILLIS = 300L
    }
}
