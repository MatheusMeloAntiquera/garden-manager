package com.matheusantiquera.gardenmanager.feature.watering

import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class WateringFormatTest {

    private val today = LocalDate.of(2026, 10, 7)

    @Test
    fun `sem rega e nunca regada`() {
        assertEquals(LastWatering.Never, lastWatering(null, today))
    }

    @Test
    fun `conta dias de calendario, nao horas`() {
        assertEquals(LastWatering.Today, lastWatering(LocalDateTime.of(2026, 10, 7, 0, 5), today))
        assertEquals(LastWatering.Yesterday, lastWatering(LocalDateTime.of(2026, 10, 6, 23, 50), today))
        assertEquals(LastWatering.DaysAgo(3), lastWatering(LocalDateTime.of(2026, 10, 4, 8, 30), today))
    }

    @Test
    fun `rega com data a frente de hoje conta como hoje`() {
        assertEquals(LastWatering.Today, lastWatering(LocalDateTime.of(2026, 10, 8, 9, 0), today))
    }
}
