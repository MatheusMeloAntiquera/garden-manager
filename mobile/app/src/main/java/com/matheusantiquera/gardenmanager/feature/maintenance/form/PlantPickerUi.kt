package com.matheusantiquera.gardenmanager.feature.maintenance.form

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.matheusantiquera.gardenmanager.R
import com.matheusantiquera.gardenmanager.core.designsystem.LoadErrorState
import com.matheusantiquera.gardenmanager.core.designsystem.PrimaryButton
import com.matheusantiquera.gardenmanager.core.designsystem.SearchField
import com.matheusantiquera.gardenmanager.core.ui.asString
import com.matheusantiquera.gardenmanager.feature.watering.SelectCheck

/** Quantas plantas antes do fim da lista a próxima página começa a carregar. */
private const val PICKER_LOAD_MORE_THRESHOLD = 5

/**
 * Campo "Plantas" dos formulários de manutenção: as escolhidas como chips removíveis e o botão "Adicionar plantas", que abre
 * a janela de escolha.
 */
@Composable
internal fun PlantsField(
    plants: List<PickedPlant>,
    onAdd: () -> Unit,
    onRemove: (String) -> Unit,
    enabled: Boolean,
    errorText: String?,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.maintenance_form_plants),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (plants.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                plants.forEach { plant ->
                    InputChip(
                        selected = false,
                        onClick = { onRemove(plant.id) },
                        enabled = enabled,
                        label = { Text(text = plant.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        trailingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_close),
                                contentDescription = stringResource(R.string.maintenance_form_plant_remove, plant.name),
                                modifier = Modifier.size(InputChipDefaults.IconSize),
                            )
                        },
                        shape = MaterialTheme.shapes.small,
                    )
                }
            }
        }
        OutlinedButton(
            onClick = onAdd,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            border = BorderStroke(1.dp, if (errorText != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline),
        ) {
            Icon(painter = painterResource(R.drawable.ic_add), contentDescription = null, modifier = Modifier.size(18.dp))
            Text(
                text = stringResource(R.string.maintenance_form_plants_add),
                modifier = Modifier.padding(start = 8.dp),
                style = MaterialTheme.typography.labelLarge,
            )
        }
        if (errorText != null) {
            Text(text = errorText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

/** Janela "Escolher plantas": busca nas plantas ativas, caixas de seleção e "Concluir". */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlantPickerSheet(
    state: PlantPickerState,
    onQueryChange: (String) -> Unit,
    onToggle: (PickedPlant) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val listState = rememberLazyListState()
    val nearEnd by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            info.totalItemsCount > 0 && last >= info.totalItemsCount - PICKER_LOAD_MORE_THRESHOLD
        }
    }
    LaunchedEffect(nearEnd, state.plants.size) { if (nearEnd) onLoadMore() }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 20.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.plant_picker_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onDismiss) { Text(text = stringResource(R.string.action_cancel)) }
            }
            SearchField(
                value = state.query,
                onValueChange = onQueryChange,
                placeholder = stringResource(R.string.plant_picker_search),
                label = stringResource(R.string.plant_picker_search),
            )

            Box(modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 420.dp)) {
                when {
                    state.isLoading -> CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                    state.error != null -> LoadErrorState(
                        title = stringResource(R.string.plant_picker_load_error),
                        message = state.error.asString(),
                        onRetry = onRetry,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    state.plants.isEmpty() -> Text(
                        text = stringResource(R.string.plant_picker_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.Center),
                    )
                    else -> LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(state.plants.size, key = { state.plants[it].id }) { index ->
                            val plant = state.plants[index]
                            PickerRow(
                                plant = plant,
                                checked = state.selected.any { it.id == plant.id },
                                onToggle = { onToggle(plant) },
                            )
                        }
                        if (state.isLoadingMore) {
                            item(key = "loading-more") {
                                Box(modifier = Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                                }
                            }
                        }
                    }
                }
            }

            PrimaryButton(
                text = if (state.selected.isEmpty()) {
                    stringResource(R.string.plant_picker_confirm_none)
                } else {
                    pluralStringResource(R.plurals.plant_picker_confirm, state.selected.size, state.selected.size)
                },
                onClick = onConfirm,
                modifier = Modifier.padding(bottom = 16.dp),
            )
        }
    }
}

/** Planta da janela: o nome e a caixa de seleção; o toque na linha marca ou desmarca. */
@Composable
private fun PickerRow(plant: PickedPlant, checked: Boolean, onToggle: () -> Unit) {
    Surface(
        onClick = onToggle,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = if (checked) 2.dp else 1.dp,
            color = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = plant.name,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            SelectCheck(
                checked = checked,
                onClick = onToggle,
                contentDescription = stringResource(R.string.plant_picker_select_named, plant.name),
                checkedColor = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
