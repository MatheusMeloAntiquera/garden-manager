package com.matheusantiquera.gardenmanager.feature.watering

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.res.stringResource
import com.matheusantiquera.gardenmanager.R
import com.matheusantiquera.gardenmanager.core.ui.ShowOneShotMessage
import com.matheusantiquera.gardenmanager.data.watering.Watering
import kotlinx.coroutines.launch

/** Como a edição de uma rega terminou. A tela para onde ela volta mostra a mensagem correspondente. */
enum class WateringResult { Updated, Deleted }

/** Chave do `savedStateHandle` da tela de destino onde a edição de rega deixa o [WateringResult]. */
const val WATERING_RESULT_KEY = "watering_result"

/** Mostra a mensagem do [result] no [snackbarHostState] e chama [onShown] para limpá-lo. */
@Composable
fun ShowWateringResult(result: WateringResult?, onShown: () -> Unit, snackbarHostState: SnackbarHostState) {
    val message = when (result) {
        WateringResult.Updated -> stringResource(R.string.watering_updated)
        WateringResult.Deleted -> stringResource(R.string.watering_deleted)
        null -> null
    }
    ShowOneShotMessage(message = message, onShown = onShown, snackbarHostState = snackbarHostState)
}

/**
 * Mostra "Rega registrada" com a ação Desfazer uma única vez para [registered] e chama [onShown] para limpá-lo.
 * Tocar em Desfazer chama [onUndo] com a rega registrada.
 */
@Composable
fun ShowWateringRegistered(
    registered: Watering?,
    onShown: () -> Unit,
    onUndo: (Watering) -> Unit,
    snackbarHostState: SnackbarHostState,
) {
    // A mensagem roda num escopo próprio: limpar a origem recompõe a tela e cancelaria o LaunchedEffect.
    val scope = rememberCoroutineScope()
    val message = stringResource(R.string.watering_registered)
    val undoLabel = stringResource(R.string.watering_undo)
    val currentOnUndo by rememberUpdatedState(onUndo)

    LaunchedEffect(registered) {
        val watering = registered ?: return@LaunchedEffect
        onShown()
        scope.launch {
            // Uma rega nova substitui a mensagem da anterior, em vez de entrar na fila.
            snackbarHostState.currentSnackbarData?.dismiss()
            val result = snackbarHostState.showSnackbar(message, actionLabel = undoLabel, duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) currentOnUndo(watering)
        }
    }
}
