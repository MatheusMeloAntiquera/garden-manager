package com.matheusantiquera.gardenmanager.feature.watering.form

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.matheusantiquera.gardenmanager.R
import com.matheusantiquera.gardenmanager.core.network.ApiError
import com.matheusantiquera.gardenmanager.core.network.ApiResult
import com.matheusantiquera.gardenmanager.core.ui.UiText
import com.matheusantiquera.gardenmanager.data.watering.Watering
import com.matheusantiquera.gardenmanager.data.watering.WateringRepository
import com.matheusantiquera.gardenmanager.feature.watering.WateringResult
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WateringFormViewModelTest {

    private val repository = mockk<WateringRepository>()
    private val clock = Clock.fixed(Instant.parse("2026-10-07T13:20:45Z"), ZoneOffset.UTC)
    private val watering = Watering("w1", "p1", "Monstrinha", LocalDateTime.of(2026, 10, 4, 8, 30))

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        coEvery { repository.get("w1") } returns ApiResult.Success(watering)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel() = WateringFormViewModel(SavedStateHandle(mapOf(WateringFormViewModel.ARG_ID to "w1")), repository, clock)

    @Test
    fun `carrega a planta e a data da rega`() {
        val state = viewModel().uiState.value

        assertFalse(state.isLoading)
        assertEquals("Monstrinha", state.plantName)
        assertEquals(LocalDate.of(2026, 10, 4), state.date)
        assertEquals(LocalTime.of(8, 30), state.time)
        assertEquals(watering.performedAt, state.savedPerformedAt)
    }

    @Test
    fun `falha ao carregar mostra o erro`() {
        coEvery { repository.get("w1") } returns ApiResult.Failure(ApiError.Http(404, "rega não encontrada"))

        val state = viewModel().uiState.value

        assertEquals(UiText.Dynamic("rega não encontrada"), state.loadError)
    }

    @Test
    fun `data no futuro nao salva`() {
        val viewModel = viewModel()
        viewModel.onDateChange(LocalDate.of(2026, 10, 7))
        viewModel.onTimeChange(LocalTime.of(13, 21))

        viewModel.onSave()

        assertEquals(UiText.Resource(R.string.validation_maintenance_performed_in_future), viewModel.uiState.value.dateTimeError)
        coVerify(exactly = 0) { repository.update(any(), any()) }
    }

    @Test
    fun `salvar envia a nova data e termina com atualizada`() = runTest {
        coEvery { repository.update("w1", LocalDateTime.of(2026, 10, 6, 18, 5)) } returns ApiResult.Success(watering)
        val viewModel = viewModel()
        viewModel.onDateChange(LocalDate.of(2026, 10, 6))
        viewModel.onTimeChange(LocalTime.of(18, 5))

        viewModel.events.test {
            viewModel.onSave()
            assertEquals(WateringFormEvent.Done(WateringResult.Updated), awaitItem())
        }
        assertFalse(viewModel.uiState.value.isSaving)
    }

    @Test
    fun `falha ao salvar mostra o erro da API`() = runTest {
        coEvery { repository.update("w1", any()) } returns ApiResult.Failure(ApiError.Http(422, "planta arquivada"))
        val viewModel = viewModel()

        viewModel.onSave()
        testScheduler.advanceUntilIdle()

        assertEquals(UiText.Dynamic("planta arquivada"), viewModel.uiState.value.error)
        assertFalse(viewModel.uiState.value.isSaving)
    }

    @Test
    fun `excluir pede confirmacao e cancelar fecha sem excluir`() {
        val viewModel = viewModel()

        viewModel.onDeleteClick()
        assertTrue(viewModel.uiState.value.showDeleteConfirmation)

        viewModel.onDeleteDismiss()
        assertFalse(viewModel.uiState.value.showDeleteConfirmation)
        coVerify(exactly = 0) { repository.delete(any()) }
    }

    @Test
    fun `confirmar exclui e termina com excluida`() = runTest {
        coEvery { repository.delete("w1") } returns ApiResult.Success(Unit)
        val viewModel = viewModel()
        viewModel.onDeleteClick()

        viewModel.events.test {
            viewModel.onDeleteConfirm()
            assertEquals(WateringFormEvent.Done(WateringResult.Deleted), awaitItem())
        }
        assertFalse(viewModel.uiState.value.isDeleting)
    }

    @Test
    fun `falha ao excluir fecha a confirmacao e mostra o erro`() = runTest {
        coEvery { repository.delete("w1") } returns ApiResult.Failure(ApiError.Network)
        val viewModel = viewModel()
        viewModel.onDeleteClick()

        viewModel.onDeleteConfirm()
        testScheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.showDeleteConfirmation)
        assertFalse(state.isDeleting)
        assertEquals(UiText.Resource(R.string.error_network), state.error)
    }
}
