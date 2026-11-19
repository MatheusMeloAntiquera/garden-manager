package com.matheusantiquera.gardenmanager.data.watering

import com.matheusantiquera.gardenmanager.core.network.ApiResult
import com.matheusantiquera.gardenmanager.core.network.apiCall
import com.matheusantiquera.gardenmanager.data.maintenance.MAINTENANCE_PAGE_SIZE
import com.matheusantiquera.gardenmanager.data.maintenance.MaintenancePage
import com.matheusantiquera.gardenmanager.data.maintenance.formatMaintenanceDateTime
import java.time.LocalDateTime
import javax.inject.Inject
import javax.inject.Singleton
import retrofit2.HttpException

@Singleton
class WateringRepository @Inject constructor(
    private val api: WateringApi,
) {

    /** Plantas ativas com a última rega de cada uma, as que mais precisam de água primeiro. */
    suspend fun status(): ApiResult<List<PlantWateringStatus>> = apiCall {
        api.status().data.map { it.toStatus() }
    }

    /**
     * Uma página das regas das plantas ativas, da mais recente à mais antiga. As plantas arquivadas ficam
     * de fora, como no histórico da Agenda.
     */
    suspend fun history(page: Int): ApiResult<MaintenancePage<Watering>> = apiCall {
        val response = api.waterings(plantActive = true, page = page, pageSize = MAINTENANCE_PAGE_SIZE)
        MaintenancePage(response.data.map { it.toWatering() }, response.page, response.total)
    }

    /** A rega mais recente da planta, ou nulo se ela nunca foi regada. */
    suspend fun lastForPlant(plantId: String): ApiResult<Watering?> = apiCall {
        api.plantWaterings(plantId, page = 1, pageSize = 1).data.firstOrNull()?.toWatering()
    }

    suspend fun get(id: String): ApiResult<Watering> = apiCall { api.watering(id).toWatering() }

    suspend fun create(plantId: String, performedAt: LocalDateTime): ApiResult<Watering> = apiCall {
        api.create(CreateWateringRequest(plantId = plantId, performedAt = formatMaintenanceDateTime(performedAt))).toWatering()
    }

    /**
     * Registra a mesma rega para todas as [plantIds], tudo ou nada: se uma planta não puder ser regada (por
     * exemplo, arquivada), a API recusa e nada é gravado.
     */
    suspend fun createBatch(plantIds: List<String>, performedAt: LocalDateTime): ApiResult<List<Watering>> = apiCall {
        api.createBatch(CreateWateringBatchRequest(plantIds = plantIds, performedAt = formatMaintenanceDateTime(performedAt)))
            .data.map { it.toWatering() }
    }

    /** Só a data e a hora mudam: a planta de uma rega é fixa. */
    suspend fun update(id: String, performedAt: LocalDateTime): ApiResult<Watering> = apiCall {
        api.update(id, UpdateWateringRequest(performedAt = formatMaintenanceDateTime(performedAt))).toWatering()
    }

    suspend fun delete(id: String): ApiResult<Unit> = apiCall {
        val response = api.delete(id)
        if (!response.isSuccessful) throw HttpException(response)
    }
}
