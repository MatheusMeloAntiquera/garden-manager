package com.matheusantiquera.gardenmanager.feature.watering

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.matheusantiquera.gardenmanager.R
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/** Há quanto tempo a planta foi regada, contado em dias de calendário. */
sealed interface LastWatering {
    data object Never : LastWatering
    data object Today : LastWatering
    data object Yesterday : LastWatering
    data class DaysAgo(val days: Long) : LastWatering
}

/** Uma rega com data à frente de [today] (relógio do aparelho atrasado) conta como hoje. */
fun lastWatering(lastWateredAt: LocalDateTime?, today: LocalDate = LocalDate.now()): LastWatering {
    if (lastWateredAt == null) return LastWatering.Never
    return when (val days = ChronoUnit.DAYS.between(lastWateredAt.toLocalDate(), today)) {
        in Long.MIN_VALUE..0L -> LastWatering.Today
        1L -> LastWatering.Yesterday
        else -> LastWatering.DaysAgo(days)
    }
}

/** Texto da lista da aba Regas: "Última rega há 3 dias", "Nunca regada". */
@Composable
fun lastWateringText(last: LastWatering): String = when (last) {
    LastWatering.Never -> stringResource(R.string.watering_never)
    LastWatering.Today -> stringResource(R.string.watering_last_today)
    LastWatering.Yesterday -> stringResource(R.string.watering_last_yesterday)
    is LastWatering.DaysAgo -> pluralStringResource(R.plurals.watering_last_days, last.days.toInt(), last.days.toInt())
}

/** Texto do detalhe da planta: "Última rega: há 3 dias", "Nunca regada". */
@Composable
fun plantLastWateringText(last: LastWatering): String = when (last) {
    LastWatering.Never -> stringResource(R.string.watering_never)
    LastWatering.Today -> stringResource(R.string.plant_watering_last_today)
    LastWatering.Yesterday -> stringResource(R.string.plant_watering_last_yesterday)
    is LastWatering.DaysAgo -> pluralStringResource(R.plurals.plant_watering_last_days, last.days.toInt(), last.days.toInt())
}
