package dev.hina

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PlannerMemoryTest {
    private val origin = EditorOrigin("travel", "train", true)
    private fun task(id: String) = JSONObject().put("id", id).put("title", "Train")
    private fun snapshot(id: String, revision: Long) =
        JSONObject().put("id", id).put("_revision", revision)

    @Test
    fun onlyExplicitSubprojectsHaveAParent() {
        val root = newProjectDraft()
        val nested = newProjectDraft("shared")
        assertFalse(root.has("parent"))
        assertEquals("shared", nested.getString("parent"))
        assertFalse(newProjectDraft().has("parent"))
    }

    @Test
    fun recreationKeepsNewTaskAndStagedChildrenOnlyInItsProfile() {
        val memory = TaskEditorMemory()
        memory.open("local", task("p"), false, origin, shareWarning = true)
        val draft = memory.current("local")!!
        draft.body.value = draft.body.value.shallowCopy().put("title", "Train tickets")
        draft.child.value = "Next stop"
        draft.comment.value = "Draft"
        draft.staged = listOf(task("c").put("parent", "p"))
        draft.section.value = "repeat"
        draft.interval.value = "3"

        assertNull(memory.current(""))
        val restored = memory.attach("local")!!
        assertEquals("Train tickets", restored.body.value.getString("title"))
        assertEquals("Train", restored.base.getString("title"))
        assertEquals("c", restored.staged.single().getString("id"))
        assertEquals("Next stop", restored.child.value)
        assertEquals("Draft", restored.comment.value)
        assertEquals("repeat", restored.section.value)
        assertEquals("3", restored.interval.value)
        assertEquals(origin, restored.origin)
        assertTrue(restored.shareWarning)
        assertFalse(restored.existing)
        assertNull(memory.current("server|me"))
        assertNull(memory.attach("server|me"))
        assertNull(memory.attach("local"))
    }

    @Test
    fun followingLinksRetainsTheOriginalForConflictChecksUntilExplicitClose() {
        val memory = TaskEditorMemory()
        val parent = task("p")
        memory.open("a", parent, true, origin)
        val first = memory.current("a")!!
        assertFalse(first.changed())
        first.monthlyDays.value = "5,15"
        assertTrue(first.changed())
        memory.open("a", task("c"), true, origin, keepPrevious = true)
        memory.close(first)
        assertEquals("c", memory.attach("a")!!.base.getString("id"))
        memory.open("a", task("p").put("title", "Changed elsewhere"), true, origin)
        val restored = memory.current("a")!!
        assertSame(parent, restored.base)
        assertEquals("5,15", restored.monthlyDays.value)
        memory.close(restored)
        assertNull(memory.attach("a"))
        memory.open("a", parent, true, origin)
        assertFalse(memory.current("a")!!.changed())
    }

    @Test
    fun profileSwitchAlsoClearsLinkedDrafts() {
        val memory = TaskEditorMemory()
        memory.open("a", task("p"), true, origin)
        memory.current("a")!!.comment.value = "Private"
        memory.open("a", task("c"), true, origin, keepPrevious = true)
        memory.attach("b")
        memory.open("a", task("p"), true, origin)
        assertEquals("", memory.current("a")!!.comment.value)
    }

    @Test
    fun notificationsBeforeLoadCannotReplaceTheActiveProfileOrRollBackChanges() {
        val inbox = InitialProfiles()
        val empty = JSONObject()
        val completed = snapshot("local", 4)
        assertSame(empty, inbox.receive(empty, completed))
        assertSame(empty, inbox.receive(empty, snapshot("local", 2)))
        assertSame(empty, inbox.receive(empty, snapshot("other", 9)))
        val current = inbox.loaded(empty, snapshot("local", 3))
        assertSame(completed, current)
        assertSame(current, inbox.receive(current, snapshot("other", 10)))
        assertSame(current, inbox.receive(current, snapshot("local", 3)))
        val newest = snapshot("local", 5)
        assertSame(newest, inbox.receive(current, newest))
    }

    @Test
    fun lateInitialReadCannotReplaceCurrentAccountOrNewerRevision() {
        val inbox = InitialProfiles()
        val active = snapshot("account", 7)
        assertSame(active, inbox.loaded(active, snapshot("old", 20)))
        assertSame(active, inbox.loaded(active, snapshot("account", 6)))
    }
}
