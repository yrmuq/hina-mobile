package dev.hina

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class RepeatsTest {
    @Test
    fun skipped() {
        val d = LocalDate.of(2026, 1, 31)
        assertEquals(7, missed(d, d.plusDays(7), "daily"))
        assertEquals(1, missed(d, d.plusWeeks(1), "weekly"))
        assertEquals(2, missed(d, d.plusWeeks(1).plusDays(1), "weekly"))
        assertEquals(1, missed(d, d.plusMonths(1), "monthly"))
        assertEquals(d.plusMonths(2), repeatDay(d.plusMonths(1), "monthly", 1, 31))
        assertEquals(29, repeatDay(LocalDate.of(2027, 2, 28), "yearly", 1, 29).dayOfMonth)
    }
}
