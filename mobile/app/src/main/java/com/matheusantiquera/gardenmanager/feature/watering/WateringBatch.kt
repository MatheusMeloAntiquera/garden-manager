package com.matheusantiquera.gardenmanager.feature.watering

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.matheusantiquera.gardenmanager.R
import com.matheusantiquera.gardenmanager.core.designsystem.PrimaryButton
import com.matheusantiquera.gardenmanager.core.ui.ShowOneShotMessage
import com.matheusantiquera.gardenmanager.core.ui.asString
import com.matheusantiquera.gardenmanager.feature.maintenance.form.DateTimeFields
import java.time.LocalDate
import java.time.LocalTime

/**
 * Cabeçalho da aba Regas no modo seleção, no lugar do título e das abas: fechar (sai do modo), quantas plantas
 * estão marcadas e "Selecionar todas" (ou "Desmarcar todas", com todas marcadas).
 */
@Composable
internal fun SelectionHeader(
    selectedCount: Int,
    allSelected: Boolean,
    onCancel: () -> Unit,
    onSelectAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onCancel) {
            Icon(
                painter = painterResource(R.drawable.ic_close),
                contentDescription = stringResource(R.string.watering_select_cancel),
                tint = MaterialTheme.colorScheme.onBackground,
            )
        }
        Text(
            text = pluralStringResource(R.plurals.watering_selected_count, selectedCount, selectedCount),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.weight(1f).padding(start = 4.dp),
        )
        TextButton(onClick = onSelectAll) {
            Text(
                text = stringResource(if (allSelected) R.string.watering_unselect_all else R.string.watering_select_all),
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

/** Barra fixa do modo seleção: "Regar N plantas", desabilitada enquanto nenhuma planta estiver marcada. */
@Composable
internal fun SelectionBottomBar(selectedCount: Int, onWater: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(
                modifier = Modifier.navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (selectedCount == 0) {
                    Text(
                        text = stringResource(R.string.watering_batch_select_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                PrimaryButton(
                    text = pluralStringResource(R.plurals.watering_batch_action, selectedCount, selectedCount),
                    onClick = onWater,
                    enabled = selectedCount > 0,
                )
            }
        }
    }
}

/**
 * Janela "Regar N plantas": data e hora (não podem estar no futuro) aplicadas a todas as plantas marcadas.
 * Enquanto salva, não fecha e o botão mostra o carregamento.
 */
@Composable
internal fun BatchWateringDialog(
    count: Int,
    state: WateringBatchDialogState,
    onDateChange: (LocalDate) -> Unit,
    onTimeChange: (LocalTime) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!state.isSaving) onDismiss() },
        containerColor = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.extraLarge,
        icon = { WaterIcon() },
        title = { Text(text = pluralStringResource(R.plurals.watering_batch_action, count, count)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(
                    text = stringResource(R.string.watering_batch_message),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                DateTimeFields(
                    date = state.date,
                    time = state.time,
                    onDateChange = onDateChange,
                    onTimeChange = onTimeChange,
                    dateLabel = stringResource(R.string.watering_form_date),
                    timeLabel = stringResource(R.string.watering_form_time),
                    enabled = !state.isSaving,
                    errorText = state.dateTimeError?.asString(),
                )
                state.error?.let {
                    Text(text = it.asString(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(onClick = onConfirm, enabled = !state.isSaving) {
                if (state.isSaving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                } else {
                    Text(text = stringResource(R.string.watering_batch_confirm))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !state.isSaving) {
                Text(text = stringResource(R.string.action_cancel))
            }
        },
    )
}

/** Mostra "N regas registradas" uma única vez, sem Desfazer, e chama [onShown] para limpar a contagem. */
@Composable
internal fun ShowBatchRegistered(count: Int?, onShown: () -> Unit, snackbarHostState: SnackbarHostState) {
    val message = count?.let { pluralStringResource(R.plurals.watering_batch_registered, it, it) }
    ShowOneShotMessage(message = message, onShown = onShown, snackbarHostState = snackbarHostState)
}
