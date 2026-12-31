package dev.hina

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ProfileSafetyTest {
    private fun sample() = JSONObject(
        """{
          "id":"a|alex","login":"alex","preferences":{"inboxProject":"b"},
          "projects":[
            {"id":"a","name":"Travel"},{"id":"b","name":"Tickets","parent":"a"},
            {"id":"c","name":"inbox","shared":true,"owner":"alex"},
            {"id":"d","name":"inbox","shared":false,"owner":"alex"}
          ],
          "tasks":[{"id":"t","project":"b","title":"Trip","daily":true}]
        }"""
    )

    @Test
    fun staleWidgetReloadCannotUndoAccountSwitchOrReplaceNewerList() {
        val updates = WidgetUpdates()
        var shown = "previous"
        val delayed = updates.begin()
        updates.clear { shown = "" }
        updates.publish(delayed) { shown = "previous" }
        assertEquals("", shown)
        val old = updates.begin()
        updates.publish(updates.begin()) { shown = "local" }
        updates.publish(old) { shown = "late" }
        assertEquals("local", shown)
    }

    @Test
    fun completeOnlyAnActiveTaskInTheOriginalAccount() {
        val s = sample()
        val task = s.rows("tasks").first()
        assertNull(notificationCompletion(s, "local", task))
        assertTrue(notificationCompletion(s, "a|alex", task)!!.getBoolean("done"))
        assertFalse(task.has("done"))
        assertNull(notificationCompletion(s, "a|alex", task.shallowCopy().put("done", true)))
        assertNull(notificationCompletion(s, "a|alex", task.shallowCopy().put("deleted", true)))
        s.rows("projects").first().put("role", "viewer")
        assertNull(notificationCompletion(s, "a|alex", task))
    }

    @Test
    fun inactiveDefaultsDoNotCaptureNewTasksOrFallBackToSharedProjects() {
        val s = sample()
        fun inbox() = taskBinding(s, "inbox", writableProjects(s))
        assertEquals("b", inbox())
        val parent = s.rows("projects").first()
        for (flag in listOf("archived", "deleted", "hidden")) {
            parent.put(flag, true)
            assertEquals("d", inbox())
            parent.remove(flag)
        }
        parent.put("role", "viewer")
        s.rows("projects").last().put("deleted", true)
        assertEquals("", inbox())
        s.put("id", "local")
        s.rows("projects").last().remove("deleted")
        assertEquals("d", inbox())
    }

    @Test
    fun oneSaveForTheWholeLocalReorderAndNoneForAStaleOrder() {
        val projects = (0 until 100).map { JSONObject().put("id", "p$it") }
        val s = JSONObject().put("id", "local").put("projects", JSONArray(projects))
        val order = projects.map { it.shallowCopy() }.reversed()
        var writes = 0
        saveLocalOrder(s, order) { writes++ }
        assertEquals(1, writes)
        assertEquals("000099", projects.first().getString("sortOrder"))
        assertEquals("000000", projects.last().getString("sortOrder"))
        saveLocalOrder(s, projects.reversed()) { writes++ }
        val stale = projects.map { it.shallowCopy() }
        projects.last().put("archived", true)
        assertThrows(IllegalStateException::class.java) {
            saveLocalOrder(s, stale) { writes++ }
        }
        assertEquals(1, writes)
        assertEquals("000099", projects.first().getString("sortOrder"))
        s.put("id", "server|another")
        assertThrows(IllegalStateException::class.java) {
            saveLocalOrder(s, stale) { writes++ }
        }
    }
}
