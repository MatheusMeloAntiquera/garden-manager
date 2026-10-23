package com.matheusantiquera.gardenmanager.feature.watering.form

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.matheusantiquera.gardenmanager.R
import com.matheusantiquera.gardenmanager.core.designsystem.ConfirmDeleteDialog
import com.matheusantiquera.gardenmanager.core.designsystem.ProgressDialog
import com.matheusantiquera.gardenmanager.core.ui.asString
import com.matheusantiquera.gardenmanager.feature.maintenance.form.DateTimeFields
import com.matheusantiquera.gardenmanager.feature.maintenance.form.MaintenanceFormLayout
import com.matheusantiquera.gardenmanager.feature.maintenance.form.PlantHeader
import com.matheusantiquera.gardenmanager.feature.maintenance.formatPerformedAt
import com.matheusantiquera.gardenmanager.feature.watering.WateringResult

/**
 * Edição de uma rega: a planta fica fixa e só a data e a hora mudam (não podem estar no futuro). Excluir pede
 * confirmação. [onDone] é chamado depois de salvar ou excluir, com o resultado.
 */
@Composable
fun WateringFormScreen(
    onClose: () -> Unit,
    onDone: (WateringResult) -> Unit,
    viewModel: WateringFormViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is WateringFormEvent.Done -> onDone(event.result)
            }
        }
    }

    val busy = state.isSaving || state.isDeleting

    MaintenanceFormLayout(
        title = stringResource(R.string.watering_form_title),
        isLoading = state.isLoading,
        loadError = state.loadError,
        loadErrorTitle = stringResource(R.string.watering_form_load_error),
        isSaving = state.isSaving,
        onClose = onClose,
        onRetryLoad = viewModel::load,
        onSave = viewModel::onSave,
        error = state.error,
        footer = {
            TextButton(
                onClick = viewModel::onDeleteClick,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_delete),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.error,
                )
                Text(
                    text = stringResource(R.string.watering_delete),
                    modifier = Modifier.padding(start = 8.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
    ) {
        PlantHeader(name = state.plantName)

        DateTimeFields(
            date = state.date,
            time = state.time,
            onDateChange = viewModel::onDateChange,
            onTimeChange = viewModel::onTimeChange,
            dateLabel = stringResource(R.string.watering_form_date),
            timeLabel = stringResource(R.string.watering_form_time),
            enabled = !busy,
            errorText = state.dateTimeError?.asString(),
        )
    }

    when {
        // Ao confirmar, a confirmação dá lugar à janela "Excluindo…".
        state.isDeleting -> ProgressDialog(text = stringResource(R.string.watering_deleting))
        state.showDeleteConfirmation -> ConfirmDeleteDialog(
            title = stringResource(R.string.watering_delete_title),
            message = AnnotatedString.fromHtml(
                stringResource(
                    R.string.watering_delete_message,
                    state.plantName.escapeHtml(),
                    state.savedPerformedAt?.let(::formatPerformedAt).orEmpty(),
                ),
            ),
            onConfirm = viewModel::onDeleteConfirm,
            onDismiss = viewModel::onDeleteDismiss,
        )
    }
}

// O nome é digitado pelo usuário e vai dentro de HTML: escapa para não virar marcação.
private fun String.escapeHtml(): String = replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
