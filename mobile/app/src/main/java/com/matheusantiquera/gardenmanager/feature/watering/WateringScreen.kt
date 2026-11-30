package com.matheusantiquera.gardenmanager.feature.watering

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.matheusantiquera.gardenmanager.R
import com.matheusantiquera.gardenmanager.core.designsystem.EmptyState
import com.matheusantiquera.gardenmanager.core.designsystem.GardenTheme
import com.matheusantiquera.gardenmanager.core.designsystem.LoadErrorState
import com.matheusantiquera.gardenmanager.core.designsystem.LoadingState
import com.matheusantiquera.gardenmanager.core.designsystem.PillTabs
import com.matheusantiquera.gardenmanager.core.ui.ShowOneShotMessage
import com.matheusantiquera.gardenmanager.core.ui.asString
import com.matheusantiquera.gardenmanager.data.watering.PlantWateringStatus
import com.matheusantiquera.gardenmanager.data.watering.Watering
import com.matheusantiquera.gardenmanager.feature.maintenance.formatPerformedAt
import com.matheusantiquera.gardenmanager.feature.schedule.PagedState
import java.time.LocalDateTime

/** Quantos itens antes do fim da lista a próxima página começa a carregar. */
private const val LOAD_MORE_THRESHOLD = 5

/**
 * Aba Regas. Na aba interna Plantas, o botão de cada planta registra a rega agora e a mensagem oferece
 * Desfazer; no Histórico, tocar numa rega abre a edição ([onWateringClick]). [result] é o que a edição deixou
 * ao voltar; a tela mostra a mensagem e chama [onResultShown] para limpá-lo.
 */
@Composable
fun WateringScreen(
    result: WateringResult?,
    onResultShown: () -> Unit,
    onWateringClick: (Watering) -> Unit,
    viewModel: WateringViewModel = hiltViewModel(),
) {
    val tab by viewModel.tab.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val history by viewModel.history.state.collectAsStateWithLifecycle()
    val actions by viewModel.actions.state.collectAsStateWithLifecycle()
    val selection by viewModel.selection.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    // Recarrega sempre que a tela volta a aparecer (ao abrir, ao voltar da edição ou de outra aba).
    LifecycleResumeEffect(viewModel) {
        viewModel.load()
        onPauseOrDispose {}
    }

    ShowWateringResult(result = result, onShown = onResultShown, snackbarHostState = snackbarHostState)
    ShowWateringRegistered(
        registered = actions.registered,
        onShown = viewModel.actions::clearRegistered,
        onUndo = viewModel::onUndo,
        snackbarHostState = snackbarHostState,
    )
    ShowOneShotMessage(message = actions.error?.asString(), onShown = viewModel.actions::clearError, snackbarHostState = snackbarHostState)
    ShowBatchRegistered(count = selection.registeredCount, onShown = viewModel::clearBatchRegistered, snackbarHostState = snackbarHostState)

    // O voltar do sistema sai do modo seleção antes de sair da aba.
    BackHandler(enabled = selection.active, onBack = viewModel::onSelectCancel)

    WateringContent(
        tab = tab,
        status = status,
        history = history,
        wateringPlantIds = actions.watering,
        snackbarHostState = snackbarHostState,
        onTabSelected = viewModel::onTabSelected,
        onLoadMore = viewModel::loadMore,
        onRetry = viewModel::load,
        onWater = viewModel::onWater,
        onWateringClick = onWateringClick,
        selection = selection,
        onSelectStart = viewModel::onSelectStart,
        onToggle = viewModel::onToggle,
        onSelectAll = viewModel::onSelectAll,
        onSelectCancel = viewModel::onSelectCancel,
        onBatchClick = viewModel::onBatchClick,
    )

    selection.dialog?.let { dialog ->
        BatchWateringDialog(
            count = selection.selected.size,
            state = dialog,
            onDateChange = viewModel::onBatchDateChange,
            onTimeChange = viewModel::onBatchTimeChange,
            onConfirm = viewModel::onBatchConfirm,
            onDismiss = viewModel::onBatchDismiss,
        )
    }
}

@Composable
internal fun WateringContent(
    tab: WateringTab,
    status: WateringStatusState,
    history: PagedState<Watering>,
    wateringPlantIds: Set<String>,
    snackbarHostState: SnackbarHostState,
    onTabSelected: (WateringTab) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onWater: (String) -> Unit,
    onWateringClick: (Watering) -> Unit,
    selection: WateringSelectionState = WateringSelectionState(),
    onSelectStart: () -> Unit = {},
    onToggle: (String) -> Unit = {},
    onSelectAll: () -> Unit = {},
    onSelectCancel: () -> Unit = {},
    onBatchClick: () -> Unit = {},
) {
    val listState = rememberLazyListState()
    val nearEnd by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            info.totalItemsCount > 0 && last >= info.totalItemsCount - LOAD_MORE_THRESHOLD
        }
    }
    LaunchedEffect(nearEnd, history, tab) { if (nearEnd) onLoadMore() }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = { if (selection.active) SelectionBottomBar(selectedCount = selection.selected.size, onWater = onBatchClick) },
    ) { innerPadding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(top = 28.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "header") {
                val plants = (status as? WateringStatusState.Loaded)?.items.orEmpty()
                if (selection.active) {
                    // No modo seleção, o cabeçalho de seleção toma o lugar do título e das abas.
                    SelectionHeader(
                        selectedCount = selection.selected.size,
                        allSelected = plants.isNotEmpty() && selection.selected.size == plants.size,
                        onCancel = onSelectCancel,
                        onSelectAll = onSelectAll,
                        modifier = Modifier.padding(start = 8.dp, end = 12.dp),
                    )
                    return@item
                }
                Column(modifier = Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(R.string.watering_title),
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.weight(1f),
                        )
                        if (tab == WateringTab.Plants && plants.isNotEmpty()) {
                            TextButton(onClick = onSelectStart) {
                                Text(text = stringResource(R.string.watering_select), style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                    PillTabs(
                        options = listOf(stringResource(R.string.watering_tab_plants), stringResource(R.string.watering_tab_history)),
                        selectedIndex = tab.ordinal,
                        onSelect = { onTabSelected(WateringTab.entries[it]) },
                    )
                }
            }

            when (tab) {
                WateringTab.Plants -> plantsContent(status, wateringPlantIds, selection, onRetry, onWater, onToggle)
                WateringTab.History -> historyContent(history, onRetry, onWateringClick)
            }

            if (tab == WateringTab.History && (history as? PagedState.Loaded)?.isLoadingMore == true) {
                item(key = "loading-more") {
                    Box(modifier = Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                    }
                }
            }
        }
    }
}

private fun LazyListScope.plantsContent(
    state: WateringStatusState,
    wateringPlantIds: Set<String>,
    selection: WateringSelectionState,
    onRetry: () -> Unit,
    onWater: (String) -> Unit,
    onToggle: (String) -> Unit,
) {
    when (state) {
        WateringStatusState.Loading -> item(key = "loading") { LoadingState(modifier = Modifier.fillMaxWidth()) }
        is WateringStatusState.Failed -> item(key = "error") {
            LoadErrorState(
                title = stringResource(R.string.watering_load_error),
                message = state.message.asString(),
                onRetry = onRetry,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        is WateringStatusState.Loaded -> {
            if (state.items.isEmpty()) {
                item(key = "empty") {
                    EmptyState(
                        icon = R.drawable.ic_water,
                        title = stringResource(R.string.watering_empty_plants_title),
                        description = stringResource(R.string.watering_empty_plants_description),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            items(state.items.size, key = { "plant-${state.items[it].plantId}" }) { index ->
                val item = state.items[index]
                StatusRow(
                    status = item,
                    watering = item.plantId in wateringPlantIds,
                    onWater = { onWater(item.plantId) },
                    selecting = selection.active,
                    selected = item.plantId in selection.selected,
                    onToggle = { onToggle(item.plantId) },
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
            }
        }
    }
}

private fun LazyListScope.historyContent(
    state: PagedState<Watering>,
    onRetry: () -> Unit,
    onWateringClick: (Watering) -> Unit,
) {
    when (state) {
        PagedState.Loading -> item(key = "loading") { LoadingState(modifier = Modifier.fillMaxWidth()) }
        is PagedState.Failed -> item(key = "error") {
            LoadErrorState(
                title = stringResource(R.string.watering_load_error),
                message = state.message.asString(),
                onRetry = onRetry,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        is PagedState.Loaded -> {
            if (state.items.isEmpty()) {
                item(key = "empty") {
                    EmptyState(
                        icon = R.drawable.ic_water,
                        title = stringResource(R.string.watering_empty_history_title),
                        description = stringResource(R.string.watering_empty_history_description),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            items(state.items.size, key = { state.items[it].id }) { index ->
                val watering = state.items[index]
                HistoryRow(watering = watering, onClick = { onWateringClick(watering) }, modifier = Modifier.padding(horizontal = 20.dp))
            }
        }
    }
}

/**
 * Planta, há quanto tempo foi regada e o botão de regar. No modo seleção ([selecting]), a caixa de seleção
 * toma o lugar do botão, o toque na linha marca ou desmarca e a linha marcada ganha o contorno azul.
 */
@Composable
private fun StatusRow(
    status: PlantWateringStatus,
    watering: Boolean,
    onWater: () -> Unit,
    selecting: Boolean,
    selected: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val border = if (selecting && selected) {
        BorderStroke(2.dp, GardenTheme.colors.water)
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    }
    Surface(
        onClick = onToggle,
        enabled = selecting,
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = border,
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, top = 12.dp, end = 10.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            WaterIcon()
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = status.plantName,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = lastWateringText(lastWatering(status.lastWateredAt)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (selecting) {
                SelectCheck(
                    checked = selected,
                    onClick = onToggle,
                    contentDescription = stringResource(R.string.watering_select_named, status.plantName),
                )
            } else {
                WaterButton(
                    onClick = onWater,
                    contentDescription = stringResource(R.string.watering_water_named, status.plantName),
                    loading = watering,
                )
            }
        }
    }
}

/** Rega do histórico: planta e data; o toque abre a edição. */
@Composable
private fun HistoryRow(watering: Watering, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            WaterIcon()
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = watering.plantName,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = formatPerformedAt(watering.performedAt),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Preview(showBackground = true, heightDp = 800)
@Composable
private fun WateringSelectionPreview() {
    val now = LocalDateTime.now()
    GardenTheme(darkTheme = false) {
        WateringContent(
            tab = WateringTab.Plants,
            status = WateringStatusState.Loaded(
                listOf(
                    PlantWateringStatus("p1", "Alecrim", null),
                    PlantWateringStatus("p2", "Monstrinha", now.minusDays(5)),
                    PlantWateringStatus("p3", "Jiboia", now.minusDays(1)),
                ),
            ),
            history = PagedState.Loading,
            wateringPlantIds = emptySet(),
            snackbarHostState = SnackbarHostState(),
            onTabSelected = {},
            onLoadMore = {},
            onRetry = {},
            onWater = {},
            onWateringClick = {},
            selection = WateringSelectionState(active = true, selected = setOf("p1", "p2")),
        )
    }
}

@Preview(showBackground = true, heightDp = 800)
@Composable
private fun WateringPlantsPreview() {
    val now = LocalDateTime.now()
    GardenTheme(darkTheme = false) {
        WateringContent(
            tab = WateringTab.Plants,
            status = WateringStatusState.Loaded(
                listOf(
                    PlantWateringStatus("p1", "Alecrim", null),
                    PlantWateringStatus("p2", "Monstrinha", now.minusDays(5)),
                    PlantWateringStatus("p3", "Jiboia", now.minusDays(1)),
                    PlantWateringStatus("p4", "Samambaia", now),
                ),
            ),
            history = PagedState.Loading,
            wateringPlantIds = setOf("p3"),
            snackbarHostState = SnackbarHostState(),
            onTabSelected = {},
            onLoadMore = {},
            onRetry = {},
            onWater = {},
            onWateringClick = {},
        )
    }
}
