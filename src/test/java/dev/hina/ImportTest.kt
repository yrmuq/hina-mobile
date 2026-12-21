package dev.hina

import org.junit.Assert.*
import org.junit.Test

class ImportTest {
    @Test
    fun folded() {
        val item =
            "BEGIN:VTODO\r\nUID:1\r\nSUMMARY:Hello\\,\r\n  world\r\nDUE;VALUE=DATE:20261222\r\nEND:VTODO\r\n"
        val parsed = parseCalendar(item + item)
        assertEquals(1, parsed.tasks.size)
        assertEquals("Hello, world", parsed.tasks.single().title)
        assertEquals("2026-12-22", parsed.tasks.single().day)
    }

    @Test
    fun unsupported() {
        assertEquals(
            1,
            parseCalendar("BEGIN:VTODO\nUID:2\nSUMMARY:Hi\nRRULE:FREQ=MONTHLY\nEND:VTODO").skipped,
        )
    }

    @Test
    fun isolate() {
        assertNotEquals(importedId("one", "x"), importedId("two", "x"))
    }
}
