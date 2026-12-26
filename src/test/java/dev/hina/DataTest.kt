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

    @Test
    fun encryptedJournalReplayPreservesBaseQueueAndTaskOrder() {
        val base =
            JSONObject(
                """{"id":"u","tasks":[{"id":"a"},{"id":"b"}],"pending":[{"mutation":"one"}],"preferences":{"sortMode":"manual"}}"""
            )
        val log =
            JSONObject(
                """{"profile":"u","entries":[
            {"promote":true,"tasks":[{"id":"c"}],"pending":[{"mutation":"two"}]},
            {"promote":true,"tasks":[{"id":"b","title":"draft"}],"pending":[{"mutation":"three"}]},
            {"promote":false,"tasks":[{"id":"a","sortOrder":"1"}],"pending":[]}
        ]}"""
            )
        val result = replayEdits(base, log)
        assertEquals(listOf("b", "c", "a"), result.rows("tasks").map { it.getString("id") })
        assertEquals("manual", result.getJSONObject("preferences").getString("sortMode"))
        assertEquals(
            listOf("one", "two", "three"),
            result.rows("pending").map { it.getString("mutation") },
        )
        assertEquals(
            result.toString(),
            replayEdits(JSONObject(base.toString()), JSONObject(log.toString())).toString(),
        )
        assertThrows(IllegalArgumentException::class.java) {
            replayEdits(base, log.copyJson().put("profile", "other"))
        }
        assertThrows(org.json.JSONException::class.java) {
            replayEdits(base, JSONObject("""{"profile":"u","entries":[{}]}"""))
        }
        assertEquals(2, base.rows("tasks").size)
        assertEquals(1, base.rows("pending").size)
    }

    @Test
    fun expiryAndPrivateCopies() {
        assertTrue(isExpiredSession("HTTP 401 · expired"))
        assertTrue(isExpiredSession("HTTP 401"))
        assertFalse(isExpiredSession("HTTP 403 · denied"))
        val state =
            JSONObject(
                """{"id":"host|u","projects":[{"name":"inbox","shared":true,"id":"team","owner":"u"},{"name":"inbox","owner":"u","id":"mine"}]}"""
            )
        assertEquals("mine", privateProject(state, "inbox"))
    }

    @Test
    fun onlyNewerResultsFromTheActiveAccountReachTheList() {
        val current = JSONObject().put("id", "u").put("_revision", 5)
        assertFalse(newerProfile(current, current.copyJson().put("_revision", 4)))
        assertFalse(newerProfile(current, current.copyJson()))
        assertFalse(newerProfile(current, JSONObject().put("id", "v").put("_revision", 6)))
        assertTrue(newerProfile(current, current.copyJson().put("_revision", 6)))
    }
}
