package dev.hina

import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportTest {
    @Test
    fun parsesTimePriorityTagsRruleAndAlarms() {
        val ics =
            "BEGIN:VTODO\r\nUID:u1\r\nSUMMARY:Review\\, docs\\\\v2\r\nDUE:20261222T143000\r\nPRIORITY:1\r\nCATEGORIES:work,hina\r\nRRULE:FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,FR\r\nBEGIN:VALARM\r\nACTION:DISPLAY\r\nTRIGGER:-PT30M\r\nEND:VALARM\r\nBEGIN:VALARM\r\nACTION:DISPLAY\r\nTRIGGER:-P1D\r\nEND:VALARM\r\nEND:VTODO"
        val preview = parseCalendar(ics, ZoneOffset.ofHours(3))
        assertEquals(1, preview.tasks.size)
        val t = preview.tasks[0]
        assertEquals("Review, docs\\v2", t.title)
        assertEquals("2026-12-22", t.day)
        assertEquals("14:30", t.time)
        assertEquals(1, t.priority)
        assertEquals("work,hina", t.tags)
        assertEquals("30", t.offset)
        assertEquals(listOf(30, 1440), t.reminders)
        assertEquals("weekly", t.recurrence?.getString("freq"))
        assertEquals(2, t.recurrence?.getInt("interval"))
    }

    @Test
    fun convertsUtcAndVtimezoneAcrossMidnight() {
        val ics =
            "BEGIN:VCALENDAR\r\nBEGIN:VTIMEZONE\r\nTZID:Custom/West2\r\nBEGIN:STANDARD\r\nTZOFFSETTO:-0200\r\nEND:STANDARD\r\nEND:VTIMEZONE\r\nBEGIN:VTODO\r\nUID:utc1\r\nSUMMARY:Late UTC\r\nDUE:20261225T223000Z\r\nEND:VTODO\r\nBEGIN:VTODO\r\nUID:tz1\r\nSUMMARY:West zone\r\nDUE;TZID=Custom/West2:20261225T100000\r\nEND:VTODO\r\nBEGIN:VTODO\r\nUID:date1\r\nSUMMARY:All day\r\nDUE;VALUE=DATE:20261225\r\nEND:VTODO\r\nEND:VCALENDAR"
        val p = parseCalendar(ics, ZoneOffset.ofHours(3))
        assertEquals("2026-12-26", p.tasks[0].day)
        assertEquals("01:30", p.tasks[0].time)
        assertEquals("2026-12-25", p.tasks[1].day)
        assertEquals("15:00", p.tasks[1].time)
        assertEquals("2026-12-25", p.tasks[2].day)
        assertEquals("", p.tasks[2].time)
    }

    @Test
    fun linksSubtasksMonthlyLastDayAndWarns() {
        val ics =
            "BEGIN:VCALENDAR\r\nBEGIN:VTODO\r\nUID:child1\r\nSUMMARY:Sub A\r\nSTATUS:COMPLETED\r\nRELATED-TO:root1\r\nEND:VTODO\r\nBEGIN:VTODO\r\nUID:root1\r\nSUMMARY:Parent\r\nDTSTART;VALUE=DATE:20261201\r\nDUE;VALUE=DATE:20261231\r\nRRULE:FREQ=MONTHLY;BYMONTHDAY=-1\r\nEND:VTODO\r\nBEGIN:VTODO\r\nUID:cancel1\r\nSUMMARY:Drop\r\nSTATUS:CANCELLED\r\nEND:VTODO\r\nBEGIN:VTODO\r\nUID:bad\r\nSUMMARY:Hourly\r\nDUE:20261225T100000\r\nRRULE:FREQ=HOURLY\r\nEND:VTODO\r\nEND:VCALENDAR"
        val p = parseCalendar(ics, ZoneOffset.ofHours(3))
        assertEquals(1, p.tasks.size)
        assertEquals("last_day", p.tasks[0].recurrence?.getString("monthlyMode"))
        assertEquals("Sub A", p.tasks[0].subtasks?.getJSONObject(0)?.getString("title"))
        assertEquals(true, p.tasks[0].subtasks?.getJSONObject(0)?.getBoolean("done"))
        assertEquals(2, p.skipped)
        assertTrue(p.warnings.any { "DTSTART" in it })
        assertTrue(p.warnings.any { "cancelled" in it })
    }

    @Test
    fun parsesBaikalCollectionsAndRejectsUnsafeXmlAndUrls() {
        val xml =
            """<d:multistatus xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav" xmlns:x="http://apple.com/ns/ical/">
              <d:response>
                <d:href>/dav.php/calendars/alice/work/</d:href>
                <d:propstat><d:prop>
                  <d:resourcetype><d:collection/><c:calendar/></d:resourcetype>
                  <d:displayname>Work &amp; Ops</d:displayname>
                  <x:calendar-color>#336699ff</x:calendar-color>
                  <c:supported-calendar-component-set><c:comp name="VTODO"/></c:supported-calendar-component-set>
                </d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat>
              </d:response>
              <d:response>
                <d:href>/dav.php/calendars/alice/ev/</d:href>
                <d:propstat><d:prop>
                  <d:resourcetype><d:collection/><c:calendar/></d:resourcetype>
                  <c:supported-calendar-component-set><c:comp name="VEVENT"/></c:supported-calendar-component-set>
                </d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat>
              </d:response>
            </d:multistatus>"""
        val cols = parseDavCollections(xml)
        assertEquals(1, cols.size)
        assertEquals("Work & Ops", cols[0].name)
        assertEquals("#336699", cols[0].color)
        assertTrue(runCatching { rejectUnsafeXml("<!DOCTYPE x>") }.isFailure)
        assertTrue(runCatching { validateDavUrl("https://u:p@example.org/") }.isFailure)
    }
}
