package dev.hina

import java.io.File
import java.time.LocalDate
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class RepeatsTest {
    @Test
    fun matchesGoldenFixtures() {
        val raw = File("docs/examples.json").readText()
        val doc = JSONObject(raw)
        val cases = doc.getJSONArray("recurrence")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val name = c.getString("name")
            val task = c.getJSONObject("task")
            val today = LocalDate.parse(c.getString("today"))
            val expMissed = c.getLong("missed")
            val expNext = if (c.isNull("next")) null else c.getString("next")
            assertEquals("missed mismatch for $name", expMissed, missedCount(task, today))
            assertEquals(
                "next mismatch for $name",
                expNext,
                nextAfterCompletion(task, today)?.toString(),
            )
        }
    }

    @Test
    fun legacyMonthlyAnchor() {
        assertEquals(
            LocalDate.of(2026, 2, 28),
            repeatDay(LocalDate.of(2026, 1, 31), "monthly", 1, 31),
        )
        assertEquals(
            2L,
            missed(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 9), "weekly"),
        )
    }
}
