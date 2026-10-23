package com.matheusantiquera.gardenmanager.data.watering

import com.matheusantiquera.gardenmanager.data.maintenance.PlantRefResponse
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class WateringResponse(
    val id: String,
    val plant: PlantRefResponse,
    @SerialName("performed_at") val performedAt: String, // AAAA-MM-DD HH:mm:ss, no fuso da API
)

@Serializable
data class WateringStatusResponse(
    val plant: PlantRefResponse,
    @SerialName("last_watered_at") val lastWateredAt: String? = null, // nulo: nunca regada
)

@Serializable
data class WateringStatusListResponse(
    val data: List<WateringStatusResponse>,
)

@Serializable
data class CreateWateringRequest(
    @SerialName("plant_id") val plantId: String,
    @SerialName("performed_at") val performedAt: String,
)

@Serializable
data class UpdateWateringRequest(
    @SerialName("performed_at") val performedAt: String,
)
