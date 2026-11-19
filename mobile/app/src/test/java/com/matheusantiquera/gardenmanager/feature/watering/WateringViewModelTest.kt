package com.matheusantiquera.gardenmanager.feature.watering

import com.matheusantiquera.gardenmanager.R
import com.matheusantiquera.gardenmanager.core.network.ApiError
import com.matheusantiquera.gardenmanager.core.network.ApiResult
import com.matheusantiquera.gardenmanager.core.ui.UiText
import com.matheusantiquera.gardenmanager.data.maintenance.MaintenancePage
import com.matheusantiquera.gardenmanager.data.watering.PlantWateringStatus
import com.matheusantiquera.gardenmanager.data.watering.Watering
import com.matheusantiquera.gardenmanager.data.watering.WateringRepository
import com.matheusantiquera.gardenmanager.feature.schedule.PagedState
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WateringViewModelTest {

    private val repository = mockk<WateringRepository>()

    // 13:20:45 UTC: a rega registrada agora vai sem os segundos.
    private val clock = Clock.fixed(Instant.parse("2026-10-07T13:20:45Z"), ZoneOffset.UTC)
    private val now = LocalDateTime.of(2026, 10, 7, 13, 20)

    private val never = PlantWateringStatus("p2", "Alecrim", null)
    private val monstrinha = PlantWateringStatus("p1", "Monstrinha", LocalDateTime.of(2026, 10, 4, 8, 30))
    private val created = Watering("w9", "p1", "Monstrinha", now)

    private fun watering(id: String) = Watering(id, "p1", "Monstrinha", LocalDateTime.of(2026, 10, 4, 8, 30))

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        coEvery { repository.status() } returns ApiResult.Success(listOf(never, monstrinha))
        coEvery { repository.history(1) } returns ApiResult.Success(MaintenancePage(listOf(watering("w1")), page = 1, total = 1))
        coEvery { repository.create("p1", now) } returns ApiResult.Success(created)
        coEvery { repository.delete("w9") } returns ApiResult.Success(Unit)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel() = WateringViewModel(repository, clock)

    @Test
    fun `abre na aba Plantas e o historico so carrega ao trocar de aba`() {
        val viewModel = viewModel()

        viewModel.load()

        assertEquals(WateringTab.Plants, viewModel.tab.value)
        assertEquals(WateringStatusState.Loaded(listOf(never, monstrinha)), viewModel.status.value)
        assertEquals(PagedState.Loading, viewModel.history.state.value)
        coVerify(exactly = 0) { repository.history(any()) }

        viewModel.onTabSelected(WateringTab.History)

        assertEquals(listOf("w1"), (viewModel.history.state.value as PagedState.Loaded).items.map { it.id })
    }

    @Test
    fun `regar registra agora sem os segundos e recarrega a lista e o historico`() {
        val viewModel = viewModel()
        viewModel.load()
        val updated = monstrinha.copy(lastWateredAt = now)
        coEvery { repository.status() } returns ApiResult.Success(listOf(never, updated))
        coEvery { repository.history(1) } returns ApiResult.Success(MaintenancePage(listOf(created, watering("w1")), page = 1, total = 2))

        viewModel.onWater("p1")

        coVerify { repository.create("p1", now) }
        assertEquals(created, viewModel.actions.state.value.registered)
        assertTrue(viewModel.actions.state.value.watering.isEmpty())
        assertEquals(WateringStatusState.Loaded(listOf(never, updated)), viewModel.status.value)
        assertEquals(listOf("w9", "w1"), (viewModel.history.state.value as PagedState.Loaded).items.map { it.id })
    }

    @Test
    fun `a mensagem de registrada aparece uma vez`() {
        val viewModel = viewModel()
        viewModel.onWater("p1")

        viewModel.actions.clearRegistered()

        assertNull(viewModel.actions.state.value.registered)
    }

    @Test
    fun `desfazer exclui a rega criada e recarrega`() {
        val viewModel = viewModel()
        viewModel.load()
        viewModel.onWater("p1")
        coEvery { repository.status() } returns ApiResult.Success(listOf(never, monstrinha))

        viewModel.onUndo(created)

        coVerify { repository.delete("w9") }
        // Carga inicial, depois de regar e depois de desfazer.
        coVerify(exactly = 3) { repository.status() }
        assertEquals(WateringStatusState.Loaded(listOf(never, monstrinha)), viewModel.status.value)
        assertNull(viewModel.actions.state.value.error)
    }

    @Test
    fun `falha ao regar mostra o erro e nao oferece desfazer`() {
        coEvery { repository.create("p1", now) } returns ApiResult.Failure(ApiError.Http(422, "planta arquivada"))
        val viewModel = viewModel()
        viewModel.load()

        viewModel.onWater("p1")

        val state = viewModel.actions.state.value
        assertEquals(UiText.Dynamic("planta arquivada"), state.error)
        assertNull(state.registered)
        assertTrue(state.watering.isEmpty())
        coVerify(exactly = 1) { repository.status() }

        viewModel.actions.clearError()
        assertNull(viewModel.actions.state.value.error)
    }

    @Test
    fun `falha ao desfazer mostra o erro`() {
        coEvery { repository.delete("w9") } returns ApiResult.Failure(ApiError.Network)
        val viewModel = viewModel()

        viewModel.onUndo(created)

        assertEquals(UiText.Resource(R.string.error_network), viewModel.actions.state.value.error)
    }

    @Test
    fun `falha na primeira carga mostra o erro e numa recarga mantem a lista`() {
        coEvery { repository.status() } returns ApiResult.Failure(ApiError.Network)
        val viewModel = viewModel()
        viewModel.load()
        assertEquals(WateringStatusState.Failed(UiText.Resource(R.string.error_network)), viewModel.status.value)

        coEvery { repository.status() } returns ApiResult.Success(listOf(never))
        viewModel.load()
        coEvery { repository.status() } returns ApiResult.Failure(ApiError.Network)
        viewModel.load()

        assertEquals(WateringStatusState.Loaded(listOf(never)), viewModel.status.value)
    }

    @Test
    fun `loadMore acrescenta a proxima pagina do historico e para quando acabam`() {
        coEvery { repository.history(1) } returns ApiResult.Success(MaintenancePage(listOf(watering("w1")), page = 1, total = 21))
        coEvery { repository.history(2) } returns ApiResult.Success(MaintenancePage(listOf(watering("w2")), page = 2, total = 21))
        val viewModel = viewModel()
        viewModel.onTabSelected(WateringTab.History)

        viewModel.loadMore()

        val loaded = viewModel.history.state.value as PagedState.Loaded
        assertEquals(listOf("w1", "w2"), loaded.items.map { it.id })
        assertFalse(loaded.hasMore)
        viewModel.loadMore()
        coVerify(exactly = 0) { repository.history(3) }
    }

    @Test
    fun `loadMore na aba Plantas nao busca o historico`() {
        val viewModel = viewModel()
        viewModel.load()

        viewModel.loadMore()

        coVerify(exactly = 0) { repository.history(any()) }
    }

    // Modo seleção: regar várias plantas de uma vez.

    private fun selecting(vararg plantIds: String): WateringViewModel {
        val viewModel = viewModel()
        viewModel.load()
        viewModel.onSelectStart()
        plantIds.forEach(viewModel::onToggle)
        return viewModel
    }

    @Test
    fun `selecionar alterna as plantas e selecionar todas marca e desmarca`() {
        val viewModel = selecting("p1")
        assertTrue(viewModel.selection.value.active)
        assertEquals(setOf("p1"), viewModel.selection.value.selected)

        viewModel.onToggle("p1")
        assertTrue(viewModel.selection.value.selected.isEmpty())

        viewModel.onSelectAll()
        assertEquals(setOf("p1", "p2"), viewModel.selection.value.selected)
        viewModel.onSelectAll()
        assertTrue(viewModel.selection.value.selected.isEmpty())
    }

    @Test
    fun `cancelar sai do modo e limpa a selecao`() {
        val viewModel = selecting("p1", "p2")

        viewModel.onSelectCancel()

        assertEquals(WateringSelectionState(), viewModel.selection.value)
    }

    @Test
    fun `no modo selecao as abas ficam travadas`() {
        val viewModel = selecting("p1")

        viewModel.onTabSelected(WateringTab.History)

        assertEquals(WateringTab.Plants, viewModel.tab.value)
    }

    @Test
    fun `sem plantas na lista nao entra no modo selecao`() {
        coEvery { repository.status() } returns ApiResult.Success(emptyList())
        val viewModel = viewModel()
        viewModel.load()

        viewModel.onSelectStart()

        assertFalse(viewModel.selection.value.active)
    }

    @Test
    fun `regar as escolhidas abre a janela em agora`() {
        val viewModel = selecting("p1")

        viewModel.onBatchClick()

        val dialog = viewModel.selection.value.dialog
        assertEquals(now.toLocalDate(), dialog?.date)
        assertEquals(now.toLocalTime(), dialog?.time)
    }

    @Test
    fun `sem planta escolhida a janela nao abre`() {
        val viewModel = selecting()

        viewModel.onBatchClick()

        assertNull(viewModel.selection.value.dialog)
    }

    @Test
    fun `data no futuro nao envia o lote`() {
        val viewModel = selecting("p1")
        viewModel.onBatchClick()
        viewModel.onBatchTimeChange(LocalTime.of(13, 21))

        viewModel.onBatchConfirm()

        assertEquals(
            UiText.Resource(R.string.validation_maintenance_performed_in_future),
            viewModel.selection.value.dialog?.dateTimeError,
        )
        coVerify(exactly = 0) { repository.createBatch(any(), any()) }
    }

    @Test
    fun `confirmar envia as plantas na ordem da lista, sai do modo e recarrega`() = runTest {
        val performedAt = LocalDateTime.of(2026, 10, 6, 18, 5)
        val batch = listOf(Watering("w10", "p2", "Alecrim", performedAt), Watering("w11", "p1", "Monstrinha", performedAt))
        coEvery { repository.createBatch(listOf("p2", "p1"), performedAt) } returns ApiResult.Success(batch)
        val viewModel = selecting("p1", "p2")
        viewModel.onBatchClick()
        viewModel.onBatchDateChange(LocalDate.of(2026, 10, 6))
        viewModel.onBatchTimeChange(LocalTime.of(18, 5))

        viewModel.onBatchConfirm()
        assertTrue(viewModel.selection.value.dialog?.isSaving == true)
        testScheduler.advanceUntilIdle()

        coVerify { repository.createBatch(listOf("p2", "p1"), performedAt) }
        assertEquals(WateringSelectionState(registeredCount = 2), viewModel.selection.value)
        // Carga inicial e depois do lote.
        coVerify(exactly = 2) { repository.status() }
        coVerify { repository.history(1) }

        viewModel.clearBatchRegistered()
        assertNull(viewModel.selection.value.registeredCount)
    }

    @Test
    fun `falha no lote mantem a janela aberta com o erro`() = runTest {
        coEvery { repository.createBatch(any(), any()) } returns ApiResult.Failure(ApiError.Http(422, "planta arquivada"))
        val viewModel = selecting("p1")
        viewModel.onBatchClick()

        viewModel.onBatchConfirm()
        testScheduler.advanceUntilIdle()

        val state = viewModel.selection.value
        assertTrue(state.active)
        assertEquals(setOf("p1"), state.selected)
        val dialog = state.dialog
        assertNotNull(dialog)
        dialog!!
        assertEquals(UiText.Dynamic("planta arquivada"), dialog.error)
        assertFalse(dialog.isSaving)
        assertNull(state.registeredCount)
    }

    @Test
    fun `recarregar tira da selecao as plantas que sairam da lista`() {
        val viewModel = selecting("p1", "p2")
        coEvery { repository.status() } returns ApiResult.Success(listOf(never))

        viewModel.load()

        assertEquals(setOf("p2"), viewModel.selection.value.selected)
    }
}
