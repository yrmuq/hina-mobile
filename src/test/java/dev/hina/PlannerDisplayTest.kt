package dev.hina

import java.time.LocalDate
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PlannerDisplayTest {
    private val today = LocalDate.of(2026, 12, 28)

    private fun example() =
        JSONObject(
            """{
        "id":"a|alex","login":"alex","pending":[],
        "projects":[{"id":"one","name":"Travel"},{"id":"two","name":"Work","parent":"one"},
            {"id":"three","name":"Notes","parent":"two"},{"id":"other","name":"Books","members":[{"login":"alex","role":"viewer"}]},
            {"id":"view","name":"Shared","parent":"other"}],
        "tasks":[{"id":"a","project":"one","day":"2026-12-27","title":"A","time":"09:00","zone":"Asia/Tokyo","daily":true,"anchorDay":27},
            {"id":"b","project":"one","day":"2026-12-01","title":"B","done":true},
            {"id":"c","project":"one","day":"2026-12-01","deleted":true},
            {"id":"d","project":"two","day":"2026-12-26","title":"C"},
            {"id":"e","project":"view","day":"2026-12-26","title":"D"},
            {"id":"f","project":"one","day":"2026-12-27","parent":"c"},
            {"id":"g","project":"one","day":"2026-12-28","title":"G"}]}"""
        )

    private fun plan(state: JSONObject) =
        planDates(state, state.rows("tasks").map { it.getString("id") }.toSet(), today, today)

    @Test
    fun projectsFollowTheirParentAndCollapseTogether() {
        val projects = example().rows("projects")
        assertEquals(
            listOf("other", "view", "one", "two", "three"),
            projectLines(projects, emptySet()).map { it.project.getString("id") },
        )
        assertEquals(listOf(0, 1, 0), projectLines(projects, setOf("one")).map { it.depth })
        assertEquals(2, projectLines(projects, emptySet()).last().depth)
    }

    @Test
    fun labelDatesRelativeToTheViewer() {
        assertEquals("Пн 28 дек", prettyDay(today, today, true, true))
        assertEquals("Вчера", prettyDay(today.minusDays(1), today, true))
        assertEquals("Tomorrow", prettyDay(today.plusDays(1), today, false))
        assertEquals("Jan 2 2027", prettyDay(today.plusDays(5), today, false))
    }

    @Test
    fun activeAndCompletedCountsMatchTheProjectRing() {
        val s = example()
        val rows = s.rows("tasks")
        val counts = countViews(rows, s.rows("projects"), deletedAncestorIds(rows), today, "")
        assertEquals(1, counts.tabs["completed"])
        assertEquals(4, counts.tabs["all"])
        assertEquals(1f / 3, counts.progress.getValue("one"), .001f)
    }

    @Test
    fun reschedulingOnlyChangesSelectedEditableOverdueDates() {
        val s = example()
        val plan = plan(s)
        assertEquals(setOf("a", "d"), plan.dates.keys)
        assertEquals(setOf("d"), planDates(s, setOf("d", "g"), today, today).dates.keys)
        val rows = applyDates(s, plan, false)
        assertEquals(2, s.rows("pending").size)
        assertTrue(rows.all { it.optString("day") == today.toString() })
        assertEquals("09:00", rows.first().getString("time"))
        assertEquals(27, rows.first().getInt("anchorDay"))
        rows.first().put("title", "New title")
        applyDates(s, plan, true)
        assertEquals("New title", rows.first().getString("title"))
        assertEquals("2026-12-27", rows.first().getString("day"))
        assertEquals("2026-12-26", rows.last().getString("day"))
        assertEquals(
            today.toString(),
            s.rows("pending").first().getJSONObject("body").getString("day"),
        )
    }

    @Test
    fun noPartialWritesAfterAChangeToTimeOrPermissions() {
        for (change in listOf("clock", "permission", "profile")) {
            val s = example()
            val plan = plan(s)
            when (change) {
                "clock" -> s.rows("tasks")[3].put("time", "08:30")
                "permission" -> s.rows("projects")[1].put("role", "viewer")
                else -> s.put("id", "local")
            }
            assertThrows(IllegalStateException::class.java) { applyDates(s, plan, false) }
            assertEquals("2026-12-27", s.rows("tasks")[0].getString("day"))
            assertTrue(s.rows("pending").isEmpty())
        }
    }
}
