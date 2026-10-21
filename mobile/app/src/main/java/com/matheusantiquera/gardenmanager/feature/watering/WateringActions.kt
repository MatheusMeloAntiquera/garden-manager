package com.matheusantiquera.gardenmanager.feature.watering

import com.matheusantiquera.gardenmanager.core.network.ApiResult
import com.matheusantiquera.gardenmanager.core.network.toUiText
import com.matheusantiquera.gardenmanager.core.ui.UiText
import com.matheusantiquera.gardenmanager.data.watering.Watering
import com.matheusantiquera.gardenmanager.data.watering.WateringRepository
import java.time.Clock
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class WateringActionsState(
    /** Plantas com uma rega sendo registrada: o botão delas fica em carregamento. */
    val watering: Set<String> = emptySet(),
    /** Rega recém-registrada, para a tela mostrar "Rega registrada" com Desfazer uma vez. */
    val registered: Watering? = null,
    /** Falha ao regar ou desfazer, mostrada uma vez pela tela. */
    val error: UiText? = null,
)

/**
 * Registro rápido de rega, compartilhado pela aba Regas e pelo detalhe da planta: um toque registra a rega
 * agora e a tela oferece Desfazer, que exclui a rega criada. Depois de regar ou desfazer, chama [onChanged]
 * para quem usa recarregar.
 */
class WateringActions(
    private val repository: WateringRepository,
    private val scope: CoroutineScope,
    private val clock: Clock,
    private val onChanged: () -> Unit,
) {
    private val _state = MutableStateFlow(WateringActionsState())
    val state: StateFlow<WateringActionsState> = _state.asStateFlow()

    /** Registra a rega de [plantId] agora. Um segundo toque enquanto a primeira não termina é ignorado. */
    fun water(plantId: String) {
        if (plantId in _state.value.watering) return
        _state.update { it.copy(watering = it.watering + plantId) }

        scope.launch {
            val result = repository.create(plantId, now())
            _state.update { state ->
                val done = state.copy(watering = state.watering - plantId)
                when (result) {
                    is ApiResult.Success -> done.copy(registered = result.value)
                    is ApiResult.Failure -> done.copy(error = result.error.toUiText())
                }
            }
            if (result is ApiResult.Success) onChanged()
        }
    }

    /** Desfazer da mensagem: exclui a rega que acabou de ser registrada. */
    fun undo(watering: Watering) {
        scope.launch {
            when (val result = repository.delete(watering.id)) {
                is ApiResult.Success -> onChanged()
                is ApiResult.Failure -> _state.update { it.copy(error = result.error.toUiText()) }
            }
        }
    }

    fun clearRegistered() = _state.update { it.copy(registered = null) }

    fun clearError() = _state.update { it.copy(error = null) }

    /** O instante atual sem segundos: a API recusa data no futuro e o relógio dela pode estar um pouco atrás. */
    private fun now(): LocalDateTime = LocalDateTime.now(clock).truncatedTo(ChronoUnit.MINUTES)
}
