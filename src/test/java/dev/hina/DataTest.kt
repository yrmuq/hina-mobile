package dev.hina

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DataTest {
    @Test
    fun mergeKeepsConcurrentEditsAndExplicitClears() {
        val old =
            JSONObject(
                """{"title":"initial","description":"old","parent":"p","zone":"UTC","reminders":[15]}"""
            )
        val edited = JSONObject("""{"title":"new","description":"old"}""")
        val merged = mergeEditor(old, edited, old.copyJson().put("description", "remote"))
        assertEquals("remote", merged.getString("description"))
        assertEquals("new", merged.getString("title"))
        val wire = changeBody(old, merged)
        assertTrue(wire.has("parent") && wire.isNull("parent"))
        assertEquals("", wire.getString("zone"))
        assertEquals(0, wire.getJSONArray("reminders").length())
        assertThrows(IllegalStateException::class.java) {
            mergeEditor(old, edited, old.copyJson().put("title", "other"))
        }
    }

    @Test
    fun purgeStaysInsideTrashedProjectBranch() {
        val rows =
            org.json
                .JSONArray(
                    """[{"id":"a","project":"p","deleted":true},{"id":"b","project":"p","parent":"a","deleted":true},{"id":"c","project":"q","parent":"a"}]"""
                )
                .rows()
        assertEquals(setOf("a", "b"), trashBranch(rows, "a"))
        assertThrows(IllegalArgumentException::class.java) { trashBranch(rows, "c") }
    }
}
