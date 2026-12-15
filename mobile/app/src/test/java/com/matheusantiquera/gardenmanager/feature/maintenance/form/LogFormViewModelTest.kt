package com.matheusantiquera.gardenmanager.feature.maintenance.form

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.matheusantiquera.gardenmanager.R
import com.matheusantiquera.gardenmanager.core.network.ApiError
import com.matheusantiquera.gardenmanager.core.network.ApiResult
import com.matheusantiquera.gardenmanager.core.ui.UiText
import com.matheusantiquera.gardenmanager.data.maintenance.LogInput
import com.matheusantiquera.gardenmanager.data.maintenance.MaintenanceLog
import com.matheusantiquera.gardenmanager.data.maintenance.MaintenancePlant
import com.matheusantiquera.gardenmanager.data.maintenance.MaintenanceRepository
import com.matheusantiquera.gardenmanager.data.maintenance.MaintenanceSchedule
import com.matheusantiquera.gardenmanager.data.maintenance.MaintenanceType
import com.matheusantiquera.gardenmanager.data.plant.Plant
import com.matheusantiquera.gardenmanager.data.plant.PlantPage
import com.matheusantiquera.gardenmanager.data.plant.PlantRepository
import com.matheusantiquera.gardenmanager.feature.maintenance.MaintenanceResult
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LogFormViewModelTest {

    private val plantRepository = mockk<PlantRepository>()
    private val maintenanceRepository = mockk<MaintenanceRepository>()

    // 13:20:45 UTC: o padrão "agora" tem que vir sem os segundos.
    private val clock = Clock.fixed(Instant.parse("2026-10-07T13:20:45Z"), ZoneOffset.UTC)

    private val plant = Plant("p1", "Monstrinha", "Monstrinha", null, true, null, null)
    private val adubacao = MaintenanceType("t1", "Adubação")
    private val poda = MaintenanceType("t2", "Poda")
    private val schedule = MaintenanceSchedule(
        "m1", listOf(MaintenancePlant("p1", "Monstrinha"), MaintenancePlant("p3", "Jiboia")), "t1", "Adubação",
        LocalDateTime.of(2026, 10, 5, 8, 0), overdue = true,
        name = "Adubação orgânica", notes = "Adubo diluído",
    )
    private val log = MaintenanceLog(
        "l1", listOf(MaintenancePlant("p1", "Monstrinha"), MaintenancePlant("p2", "Alecrim")), "t2", "Poda",
        LocalDateTime.of(2026, 10, 1, 17, 15), fromSchedule = true,
        name = "Poda de limpeza", notes = "Podei",
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        coEvery { plantRepository.get("p1") } returns ApiResult.Success(plant)
        coEvery { maintenanceRepository.types() } returns ApiResult.Success(listOf(adubacao, poda))
        coEvery { maintenanceRepository.getSchedule("m1") } returns ApiResult.Success(schedule)
        coEvery { maintenanceRepository.getLog("l1") } returns ApiResult.Success(log)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(vararg args: Pair<String, Any?>) =
        LogFormViewModel(SavedStateHandle(mapOf(LogFormViewModel.ARG_PLANT_ID to "p1", *args)), plantRepository, maintenanceRepository, clock)

    @Test
    fun `registro avulso comeca agora, sem os segundos e sem tipo`() {
        val state = viewModel().uiState.value

        assertFalse(state.isEditing)
        assertFalse(state.isFromSchedule)
        assertEquals(listOf(PickedPlant("p1", "Monstrinha")), state.plants)
        assertNull(state.typeId)
        assertEquals(LocalDate.of(2026, 10, 7), state.date)
        assertEquals(LocalTime.of(13, 20), state.time)
    }

    @Test
    fun `concluir herda plantas, tipo, nome e observacoes do agendamento e usa a data de agora`() {
        val state = viewModel(LogFormViewModel.ARG_SCHEDULE_ID to "m1").uiState.value

        assertTrue(state.isFromSchedule)
        assertEquals(listOf(PickedPlant("p1", "Monstrinha"), PickedPlant("p3", "Jiboia")), state.plants)
        assertEquals("t1", state.typeId)
        assertEquals("Adubação orgânica", state.name)
        assertEquals("Adubo diluído", state.notes)
        assertEquals(LocalTime.of(13, 20), state.time)
    }

    @Test
    fun `editar carrega a execucao com as plantas e se ela nasceu de agendamento`() {
        val state = viewModel(LogFormViewModel.ARG_ID to "l1").uiState.value

        assertTrue(state.isEditing)
        assertEquals(listOf(PickedPlant("p1", "Monstrinha"), PickedPlant("p2", "Alecrim")), state.plants)
        assertTrue(state.createdFromSchedule)
        assertEquals("t2", state.typeId)
        assertEquals(LocalDate.of(2026, 10, 1), state.date)
        assertEquals(LocalTime.of(17, 15), state.time)
        assertEquals("Poda de limpeza", state.name)
        assertEquals("Podei", state.notes)
    }

    @Test
    fun `falha ao carregar o agendamento mostra o erro`() {
        coEvery { maintenanceRepository.getSchedule("m1") } returns ApiResult.Failure(ApiError.Http(404, "agendamento de manutenção não encontrado"))

        val state = viewModel(LogFormViewModel.ARG_SCHEDULE_ID to "m1").uiState.value

        assertEquals(UiText.Dynamic("agendamento de manutenção não encontrado"), state.loadError)
    }

    @Test
    fun `salvar sem tipo mostra erro`() {
        val viewModel = viewModel()

        viewModel.onSave()

        assertEquals(UiText.Resource(R.string.validation_maintenance_type_required), viewModel.uiState.value.typeError)
        coVerify(exactly = 0) { maintenanceRepository.createLog(any()) }
    }

    @Test
    fun `nome grande demais mostra erro sem chamar a API`() {
        val viewModel = viewModel()
        viewModel.onTypeChange("t1")
        viewModel.onNameChange("a".repeat(101))

        viewModel.onSave()

        assertEquals(UiText.Resource(R.string.validation_maintenance_name_too_long), viewModel.uiState.value.nameError)
        coVerify(exactly = 0) { maintenanceRepository.createLog(any()) }

        viewModel.onNameChange("Adubação")
        assertNull(viewModel.uiState.value.nameError)
    }

    @Test
    fun `data no futuro mostra erro sem chamar a API`() {
        val viewModel = viewModel()
        viewModel.onTypeChange("t1")
        viewModel.onTimeChange(LocalTime.of(13, 21))

        viewModel.onSave()

        assertEquals(UiText.Resource(R.string.validation_maintenance_performed_in_future), viewModel.uiState.value.dateTimeError)
        coVerify(exactly = 0) { maintenanceRepository.createLog(any()) }
    }

    @Test
    fun `mudar a data limpa o erro de futuro`() {
        val viewModel = viewModel()
        viewModel.onTypeChange("t1")
        viewModel.onDateChange(LocalDate.of(2026, 10, 8))
        viewModel.onSave()

        viewModel.onDateChange(LocalDate.of(2026, 10, 6))

        assertNull(viewModel.uiState.value.dateTimeError)
    }

    @Test
    fun `agora exato passa na validacao`() = runTest {
        coEvery { maintenanceRepository.createLog(any()) } returns ApiResult.Success(log)
        val viewModel = viewModel()
        viewModel.onTypeChange("t1")

        viewModel.events.test {
            viewModel.onSave()
            assertEquals(MaintenanceFormEvent.Done(MaintenanceResult.LogCreated), awaitItem())
        }
    }

    @Test
    fun `concluir envia o schedule_id e avisa que registrou`() = runTest {
        coEvery { maintenanceRepository.createLog(any()) } returns ApiResult.Success(log)
        val viewModel = viewModel(LogFormViewModel.ARG_SCHEDULE_ID to "m1")

        viewModel.events.test {
            viewModel.onSave()
            assertEquals(MaintenanceFormEvent.Done(MaintenanceResult.LogCreated), awaitItem())
        }

        coVerify {
            maintenanceRepository.createLog(LogInput(listOf("p1", "p3"), "t1", LocalDateTime.of(2026, 10, 7, 13, 20), "Adubação orgânica", "Adubo diluído", scheduleId = "m1"))
        }
    }

    @Test
    fun `editar atualiza pelo id e nao manda schedule_id`() = runTest {
        coEvery { maintenanceRepository.updateLog("l1", any()) } returns ApiResult.Success(log)
        val viewModel = viewModel(LogFormViewModel.ARG_ID to "l1")
        viewModel.onNameChange("   ")
        viewModel.onNotesChange("")

        viewModel.events.test {
            viewModel.onSave()
            assertEquals(MaintenanceFormEvent.Done(MaintenanceResult.LogUpdated), awaitItem())
        }

        coVerify { maintenanceRepository.updateLog("l1", LogInput(listOf("p1", "p2"), "t2", LocalDateTime.of(2026, 10, 1, 17, 15), name = null, notes = null, scheduleId = null)) }
    }

    @Test
    fun `falha da API ao salvar mostra o erro`() = runTest {
        coEvery { maintenanceRepository.createLog(any()) } returns ApiResult.Failure(ApiError.Http(422, "agendamento informado não encontrado"))
        val viewModel = viewModel(LogFormViewModel.ARG_SCHEDULE_ID to "m1")

        viewModel.onSave()
        testScheduler.advanceUntilIdle()

        assertEquals(UiText.Dynamic("agendamento informado não encontrado"), viewModel.uiState.value.error)
        assertFalse(viewModel.uiState.value.isSaving)
    }

    // Registro para várias plantas.

    private val alecrim = Plant("p2", "Alecrim", "Alecrim", null, true, null, null)
    private val jiboia = Plant("p3", "Jiboia", "Jiboia", null, true, null, null)
    private val now = LocalDateTime.of(2026, 10, 7, 13, 20)

    /** Registro novo aberto pela aba, sem planta: chave do plantId ausente. */
    private fun fromTab() = LogFormViewModel(SavedStateHandle(), plantRepository, maintenanceRepository, clock)

    @Test
    fun `aberto pela aba, comeca sem plantas e sem buscar planta`() {
        val state = fromTab().uiState.value

        assertTrue(state.plants.isEmpty())
        assertFalse(state.isLoading)
        coVerify(exactly = 0) { plantRepository.get(any()) }
    }

    @Test
    fun `editar e concluir ignoram a planta da rota e nao buscam planta`() {
        viewModel(LogFormViewModel.ARG_ID to "l1")
        viewModel(LogFormViewModel.ARG_SCHEDULE_ID to "m1")

        coVerify(exactly = 0) { plantRepository.get(any()) }
    }

    @Test
    fun `concluir com plantas ajustadas envia a lista nova`() = runTest {
        coEvery { maintenanceRepository.createLog(any()) } returns ApiResult.Success(log)
        val viewModel = viewModel(LogFormViewModel.ARG_SCHEDULE_ID to "m1")
        viewModel.onRemovePlant("p3")

        viewModel.events.test {
            viewModel.onSave()
            assertEquals(MaintenanceFormEvent.Done(MaintenanceResult.LogCreated), awaitItem())
        }

        coVerify {
            maintenanceRepository.createLog(LogInput(listOf("p1"), "t1", now, "Adubação orgânica", "Adubo diluído", scheduleId = "m1"))
        }
    }

    @Test
    fun `editar abre a janela com as plantas da execucao marcadas`() = runTest {
        coEvery { plantRepository.list("", null, true, 1) } returns ApiResult.Success(PlantPage(listOf(plant, alecrim, jiboia), page = 1, total = 3))
        val viewModel = viewModel(LogFormViewModel.ARG_ID to "l1")

        viewModel.onAddPlants()
        testScheduler.advanceUntilIdle()

        assertEquals(listOf("p1", "p2"), viewModel.picker.state.value!!.selected.map { it.id })
    }

    @Test
    fun `salvar sem planta mostra erro sem chamar a API`() {
        val viewModel = fromTab()
        viewModel.onTypeChange("t1")

        viewModel.onSave()

        assertEquals(UiText.Resource(R.string.validation_maintenance_plants_required), viewModel.uiState.value.plantsError)
        coVerify(exactly = 0) { maintenanceRepository.createLog(any()) }
    }

    @Test
    fun `a escolha da janela substitui as plantas e limpa o erro`() = runTest {
        coEvery { plantRepository.list("", null, true, 1) } returns ApiResult.Success(PlantPage(listOf(plant, alecrim, jiboia), page = 1, total = 3))
        val viewModel = fromTab()
        viewModel.onTypeChange("t1")
        viewModel.onSave()

        viewModel.onAddPlants()
        testScheduler.advanceUntilIdle()
        val picker = viewModel.picker.state.value!!
        assertEquals(listOf("p1", "p2", "p3"), picker.plants.map { it.id })
        viewModel.picker.onToggle(picker.plants[2])
        viewModel.picker.onToggle(picker.plants[0])
        viewModel.picker.confirm()

        assertNull(viewModel.picker.state.value)
        assertEquals(listOf(PickedPlant("p3", "Jiboia"), PickedPlant("p1", "Monstrinha")), viewModel.uiState.value.plants)
        assertNull(viewModel.uiState.value.plantsError)
    }

    @Test
    fun `fechar a janela descarta a marcacao`() = runTest {
        coEvery { plantRepository.list("", null, true, 1) } returns ApiResult.Success(PlantPage(listOf(plant, alecrim), page = 1, total = 2))
        val viewModel = viewModel()

        viewModel.onAddPlants()
        testScheduler.advanceUntilIdle()
        viewModel.picker.onToggle(PickedPlant("p2", "Alecrim"))
        viewModel.picker.close()

        assertEquals(listOf(PickedPlant("p1", "Monstrinha")), viewModel.uiState.value.plants)
    }

    @Test
    fun `buscar na janela espera a pausa e consulta pelo texto`() = runTest {
        coEvery { plantRepository.list(any(), null, true, 1) } returns ApiResult.Success(PlantPage(listOf(plant), page = 1, total = 1))
        coEvery { plantRepository.list("ali", null, true, 1) } returns ApiResult.Success(PlantPage(listOf(alecrim), page = 1, total = 1))
        val viewModel = fromTab()
        viewModel.onAddPlants()
        testScheduler.advanceUntilIdle()

        viewModel.picker.onQueryChange("a")
        viewModel.picker.onQueryChange("al")
        viewModel.picker.onQueryChange("ali")
        testScheduler.advanceUntilIdle()

        assertEquals(listOf("p2"), viewModel.picker.state.value!!.plants.map { it.id })
        coVerify(exactly = 0) { plantRepository.list("a", any(), any(), any()) }
        coVerify(exactly = 0) { plantRepository.list("al", any(), any(), any()) }
    }

    @Test
    fun `remover a planta escolhida tira ela da lista`() {
        val viewModel = viewModel()

        viewModel.onRemovePlant("p1")

        assertTrue(viewModel.uiState.value.plants.isEmpty())
    }

    @Test
    fun `varias plantas vao num registro so, na ordem escolhida`() = runTest {
        coEvery { maintenanceRepository.createLog(any()) } returns ApiResult.Success(log)
        coEvery { plantRepository.list("", null, true, 1) } returns ApiResult.Success(PlantPage(listOf(plant, alecrim), page = 1, total = 2))
        val viewModel = viewModel()
        viewModel.onAddPlants()
        testScheduler.advanceUntilIdle()
        viewModel.picker.onToggle(PickedPlant("p2", "Alecrim"))
        viewModel.picker.confirm()
        viewModel.onTypeChange("t1")
        viewModel.onNameChange(" Adubação orgânica ")

        viewModel.events.test {
            viewModel.onSave()
            assertEquals(MaintenanceFormEvent.Done(MaintenanceResult.LogCreated), awaitItem())
        }

        coVerify { maintenanceRepository.createLog(LogInput(listOf("p1", "p2"), "t1", now, "Adubação orgânica", null)) }
    }

    @Test
    fun `falha ao salvar mantem o formulario com o erro e as plantas`() = runTest {
        coEvery { maintenanceRepository.createLog(any()) } returns ApiResult.Failure(ApiError.Http(422, "planta arquivada não aceita novas manutenções"))
        coEvery { plantRepository.list("", null, true, 1) } returns ApiResult.Success(PlantPage(listOf(plant, alecrim), page = 1, total = 2))
        val viewModel = viewModel()
        viewModel.onAddPlants()
        testScheduler.advanceUntilIdle()
        viewModel.picker.onToggle(PickedPlant("p2", "Alecrim"))
        viewModel.picker.confirm()
        viewModel.onTypeChange("t1")

        viewModel.onSave()
        testScheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(UiText.Dynamic("planta arquivada não aceita novas manutenções"), state.error)
        assertFalse(state.isSaving)
        assertEquals(2, state.plants.size)
    }
}
