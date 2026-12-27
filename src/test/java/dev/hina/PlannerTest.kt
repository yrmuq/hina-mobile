package dev.hina

import java.net.URI
import java.time.LocalDate
import java.time.LocalDateTime
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PlannerTest {
    @Test
    fun rejectsPlaintextAndRedirectsBeforeLogin() {
        val base = validateDavUrl("https://example.org/dav/")
        assertTrue(sameOrigin(base, URI("https://example.org:443/cal")))
        assertFalse(sameOrigin(base, URI("http://example.org/cal")))
        assertFalse(sameOrigin(base, URI("https://other.example.org/cal")))
        assertFalse(sameOrigin(base, URI("https://u@example.org/cal")))
        assertThrows(IllegalStateException::class.java) { validateDavUrl("HTTP://example.org") }
    }

    @Test
    fun importRequiresPrivateOwnerAndIgnoresSharedDefaults() {
        val state = JSONObject("""{"id":"s|me","preferences":{"inboxProject":"shared"},"projects":[
            {"id":"mine","owner":"me","name":"inbox","shared":false},
            {"id":"shared","owner":"me","name":"inbox","shared":true},
            {"id":"unknown","owner":"me","name":"date"},
            {"id":"other","owner":"another","name":"Work","shared":false},
            {"id":"deleted","owner":"me","name":"Work","deleted":true,"shared":false},
            {"id":"sub","owner":"me","name":"Work","parent":"mine","shared":false}
        ]}""")
        assertFalse(privateImportAllowed(state))
        assertTrue(privateImportAllowed(state.put("supportsPrivateOnly", true)))
        assertEquals(mapOf("inbox" to "mine"), privateImportTargets(state))
        val local = JSONObject("""{"id":"local","projects":[{"name":"inbox","id":"inbox"}]}""")
        assertTrue(privateImportAllowed(local))
        assertEquals("inbox", privateImportTargets(local)["inbox"])
    }

    @Test
    fun undoPreservesNewEditsAndRejectsConflicts() {
        val old = JSONObject("""{"id":"t","title":"old","project":"a","done":false}""")
        val moved = old.copyJson().put("project", "b")
        val undo = TaskUndo("me", old, moved)
        val later = moved.copyJson().put("title", "new").put("done", true)
        val result = undo.applyTo("me", later)
        assertEquals("new", result.getString("title"))
        assertTrue(result.getBoolean("done"))
        assertEquals("a", result.getString("project"))
        assertThrows(IllegalStateException::class.java) { undo.applyTo("other", later) }
        assertThrows(IllegalStateException::class.java) { undo.applyTo("me", later.put("project", "c")) }
        val completed = old.copyJson().put("done", true)
        val check = TaskUndo("me", old, completed)
        assertThrows(IllegalStateException::class.java) { check.applyTo("me", old) }
        assertEquals("new", check.applyTo("me", completed.put("title", "new")).getString("title"))
    }

    @Test
    fun countsHaveSeparateKeysForProjectsAndTabs() {
        for (inbox in listOf("inbox", "mine")) for (n in 0..2) {
            val tasks = List(n) { JSONObject().put("project", inbox).put("id", it.toString()) }
            val result = countViews(tasks, emptyList(), emptySet(), LocalDate.now(), inbox)
            assertEquals(n, result.tabs["inbox"] ?: 0)
            assertEquals(n, result.projects[inbox] ?: 0)
        }
    }

    @Test
    fun networkPermissionNeverPromptsAgainWithoutUserAction() {
        assertEquals(NetworkPrompt.EXPLAIN, networkPrompt(false, false, false, false))
        assertEquals(NetworkPrompt.GRANTED, networkPrompt(true, true, true, false))
        assertEquals(NetworkPrompt.REQUEST, networkPrompt(false, true, false, false))
        assertEquals(NetworkPrompt.REQUEST, networkPrompt(false, true, true, true))
        assertEquals(NetworkPrompt.SETTINGS, networkPrompt(false, true, true, false))
    }

    @Test
    fun paginationSendsIdsOnlyWithSupportAndRetainsVersions() {
        for (size in listOf(79, 80, 81, 160, 161)) for (supports in listOf(true, false)) {
            val changes = JSONArray("""[{"body":{"id":"a"}},{"body":{"id":"a"}},{"body":{"id":"b"}}]""")
            val versions = JSONObject().put("one", 4)
            val request = JSONObject().put("changes", changes).put("page", 0).put("versions", versions)
            val first = JSONObject().put("supportsAcknowledgedIds", supports)
            for (offset in 80 until size step 80) {
                nextTasksPage(request, first)
                assertEquals(offset, request.getInt("page"))
                assertSame(versions, request.getJSONObject("versions"))
                if (supports) {
                    assertEquals(0, request.getJSONArray("changes").length())
                    assertEquals("""["a","b"]""", request.getJSONArray("acknowledgedIds").toString())
                } else {
                    assertSame(changes, request.getJSONArray("changes"))
                    assertFalse(request.has("acknowledgedIds"))
                }
            }
        }
    }

    @Test
    fun snapshotAvoidsReloadExceptWhenEdited() {
        val original = JSONObject("""{"id":"me","_revision":5}""")
        val changed = original.copyJson().put("_revision", 6)
        var reads = 0
        repeat(1000) {
            assertSame(original, snapshotForSync(original, "me", 5) { reads++; changed })
        }
        assertEquals(0, reads)
        assertSame(changed, snapshotForSync(original, "me", 6) { reads++; changed })
        assertEquals(1, reads)
        assertThrows(IllegalStateException::class.java) {
            snapshotForSync(original, "other", 5) { changed }
        }
    }

    @Test
    fun emptyTasksAndStaleReminders() {
        val tasks = List(10_000) { JSONObject().put("id", it.toString()) }
        assertEquals(0, tasks.count(::hasReminders))
        val task = JSONObject("""{"day":"2027-01-19","offset":0}""")
        assertTrue(hasReminders(task))
        val scheduled = reminderFingerprint(task, "09:00")
        assertNotEquals(scheduled, reminderFingerprint(task, "10:00"))
        assertNotEquals(scheduled, reminderFingerprint(task.put("day", "2027-01-20"), "09:00"))
        assertFalse(hasReminders(task.put("reminders", JSONArray())))
    }

    @Test
    fun laterSlotTodaySurvivesOnlyUntilItsTime() {
        val task = JSONObject("""{"day":"2026-12-19","time":"10:00","daily":true,
            "recurrence":{"freq":"daily","maxCount":3}}""")
        val morning = LocalDateTime.parse("2026-12-21T09:00")
        assertEquals(morning.toLocalDate() to 2L, advanceRepeat(task, morning))
        assertNull(advanceRepeat(task, morning.plusHours(1)))
        assertNull(advanceRepeat(task, morning.plusHours(2)))
        task.getJSONObject("recurrence").put("mode", "after_completion")
        assertEquals(morning.toLocalDate().plusDays(1) to 1L, advanceRepeat(task, morning))
    }
}
