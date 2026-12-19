package br.com.salarycontroller.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

class DateConversionsTest {
    @Test
    fun roundTripsBoundaryDatesThroughUtcMillis() {
        val dates = listOf(
            LocalDate.of(2027, 1, 1),
            LocalDate.of(2027, 12, 31),
            LocalDate.of(2027, 2, 28),
            LocalDate.of(2024, 2, 29)
        )
        for (date in dates) {
            val millis = date.toUtcMillis()
            val utc = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC)
            assertEquals(0, utc.hour)
            assertEquals(0, utc.minute)
            assertEquals(date, utcMillisToLocalDate(millis))
        }
    }

    @Test
    fun utcMidnightMapsToSameCalendarDateDespiteManausOffset() {
        val date = LocalDate.of(2027, 1, 1)
        val millis = date.toUtcMillis()
        val inManaus = Instant.ofEpochMilli(millis).atZone(ZoneId.of("America/Manaus"))
        assertEquals(LocalDate.of(2026, 12, 31), inManaus.toLocalDate())
        assertEquals(date, utcMillisToLocalDate(millis))
        assertEquals(LocalDate.of(2027, 12, 31), utcMillisToLocalDate(LocalDate.of(2027, 12, 31).toUtcMillis()))
    }
}
