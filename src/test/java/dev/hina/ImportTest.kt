package dev.hina

import org.junit.Assert.assertEquals
import org.junit.Test

class ImportTest {
    @Test
    fun parsesTimePriorityTagsRruleAndAlarm() {
        val ics =
            "BEGIN:VTODO\r\nUID:u1\r\nSUMMARY:Review\\, docs\r\nDUE:20261222T143000\r\nPRIORITY:1\r\nCATEGORIES:work,hina\r\nRRULE:FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,FR\r\nBEGIN:VALARM\r\nTRIGGER:-PT30M\r\nEND:VALARM\r\nEND:VTODO"
        val preview = parseCalendar(ics)
        assertEquals(1, preview.tasks.size)
        val t = preview.tasks[0]
        assertEquals("Review, docs", t.title)
        assertEquals("2026-12-22", t.day)
        assertEquals("14:30", t.time)
        assertEquals(1, t.priority)
        assertEquals("work,hina", t.tags)
        assertEquals("30", t.offset)
        assertEquals("weekly", t.recurrence?.getString("freq"))
        assertEquals(2, t.recurrence?.getInt("interval"))
    }
}
