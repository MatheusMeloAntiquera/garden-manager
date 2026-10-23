package com.matheusantiquera.gardenmanager.data.watering

import com.matheusantiquera.gardenmanager.data.maintenance.parseMaintenanceDateTime
import java.time.LocalDateTime

/** Uma rega registrada. As datas usam o mesmo formato das manutenções. */
data class Watering(
    val id: String,
    val plantId: String,
    val plantName: String,
    val performedAt: LocalDateTime,
)

/** Uma planta ativa e a data da última rega dela; [lastWateredAt] é nulo se nunca foi regada. */
data class PlantWateringStatus(
    val plantId: String,
    val plantName: String,
    val lastWateredAt: LocalDateTime?,
)

fun WateringResponse.toWatering(): Watering = Watering(
    id = id,
    plantId = plant.id,
    plantName = plant.displayName,
    performedAt = parseMaintenanceDateTime(performedAt),
)

fun WateringStatusResponse.toStatus(): PlantWateringStatus = PlantWateringStatus(
    plantId = plant.id,
    plantName = plant.displayName,
    lastWateredAt = lastWateredAt?.let(::parseMaintenanceDateTime),
)
