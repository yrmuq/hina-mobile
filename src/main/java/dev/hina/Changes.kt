package dev.hina

import org.json.JSONArray
import org.json.JSONObject

internal fun JSONObject.shallowCopy() =
    JSONObject().also { out -> keys().forEach { out.put(it, get(it)) } }

internal fun changeBody(before: JSONObject?, item: JSONObject): JSONObject {
    if (before == null) return item
    val out = item.shallowCopy()
    if (before.has("parent") && !item.has("parent")) out.put("parent", JSONObject.NULL)
    if (before.has("zone") && !item.has("zone")) out.put("zone", "")
    if (before.has("reminders") && !item.has("reminders")) out.put("reminders", JSONArray())
    return out
}

internal fun mergeEditor(base: JSONObject, edited: JSONObject, latest: JSONObject): JSONObject {
    val result = latest.copyJson()
    val fields = base.keys().asSequence().toSet() + edited.keys().asSequence().toSet()
    for (field in fields) {
        val old = base.opt(field)?.toString()
        val next = edited.opt(field)?.toString()
        if (old == next) continue
        val current = latest.opt(field)?.toString()
        check(current == old || current == next) { "HTTP 409" }
        if (edited.has(field)) result.put(field, edited.get(field)) else result.remove(field)
    }
    return result
}

internal fun trashBranch(tasks: List<JSONObject>, id: String): Set<String> {
    val root = tasks.first { it.optString("id") == id }
    require(root.optBoolean("deleted"))
    val children =
        tasks
            .filter {
                it.optBoolean("deleted") && it.optString("project") == root.optString("project")
            }
            .groupBy { it.optNonNullString("parent") }
    val ids = mutableSetOf(id)
    val queue = ArrayDeque<String>()
    queue.add(id)
    while (queue.isNotEmpty()) for (child in children[queue.removeFirst()].orEmpty()) {
        val key = child.getString("id")
        if (ids.add(key)) queue.add(key)
    }
    return ids
}

internal fun privateProject(state: JSONObject, name: String): String =
    state
        .rows("projects")
        .first {
            it.optString("name") == name &&
                !it.optBoolean("shared") &&
                !it.optBoolean("deleted") &&
                (state.optString("id") == "local" ||
                    it.optString("owner") == state.optString("id").substringAfterLast('|'))
        }
        .getString("id")

// Apply the small encrypted edits made since the last complete profile save.
// Never mutate the base object, including its queue, during replay.
internal fun replayEdits(profile: JSONObject, edits: JSONObject): JSONObject {
    require(profile.getString("id") == edits.getString("profile"))
    val tasks = profile.rows("tasks").associateByTo(linkedMapOf()) { it.getString("id") }
    val commands = profile.rows("pending").toMutableList()
    val front = linkedSetOf<String>()
    for (entry in edits.getJSONArray("entries").rows()) {
        for (row in entry.getJSONArray("tasks").rows()) {
            val id = row.getString("id")
            tasks[id] = row
            if (entry.getBoolean("promote")) {
                front.remove(id)
                front.add(id)
            }
        }
        commands.addAll(entry.getJSONArray("pending").rows())
    }
    val promoted = front.toList().asReversed().map { tasks.remove(it)!! }
    return profile
        .shallowCopy()
        .put("tasks", JSONArray(promoted + tasks.values))
        .put("pending", JSONArray(commands))
}

internal fun isExpiredSession(message: String?) = message?.substringBefore(" · ") == "HTTP 401"

internal fun newerProfile(current: JSONObject, incoming: JSONObject): Boolean =
    incoming.optString("id") == current.optString("id") &&
        incoming.optLong("_revision", 0) > current.optLong("_revision", -1)

internal fun privateImportTargets(state: JSONObject): Map<String, String> {
    val profile = state.getString("id")
    return state.rows("projects")
        .filter {
            !it.optBoolean("deleted") && it.optNonNullString("parent").isEmpty() &&
                !it.optBoolean("shared") && (profile == "local" ||
                (it.opt("shared") == false && it.optString("owner") == profile.substringAfterLast('|')))
        }
        .associate { it.getString("name").trim().lowercase() to it.getString("id") }
}

internal fun privateImportAllowed(state: JSONObject): Boolean =
    state.optString("id") == "local" || state.optBoolean("supportsPrivateOnly")

internal data class TaskUndo(val profile: String, val before: JSONObject, val after: JSONObject) {
    val recurring = after.optBoolean("daily") && !before.optBoolean("done") && after.optBoolean("done")
    fun applyTo(active: String, current: JSONObject): JSONObject {
        check(active == profile && current.getString("id") == after.getString("id")) { "HTTP 409" }
        val fields = listOf("done", "deleted", "project", "parent")
        val edited = current.copyJson()
        for (field in fields) {
            fun value(row: JSONObject): Any =
                if (field == "done" || field == "deleted") row.optBoolean(field)
                else row.optNonNullString(field)
            if (value(before) == value(after)) continue
            check(value(current) == value(after)) { "HTTP 409" }
            edited.put(field, value(before))
        }
        return edited
    }
}

internal data class ViewCounts(
    val tabs: Map<String, Int>,
    val projects: Map<String, Int>,
    val progress: Map<String, Float>,
)

internal fun countViews(
    tasks: List<JSONObject>,
    projects: List<JSONObject>,
    deletedAnc: Set<String>,
    today: java.time.LocalDate,
    inboxId: String,
): ViewCounts {
    val todayStr = today.toString()
    val tomorrowStr = today.plusDays(1).toString()
    val visibleDone = projects.filter { it.optBoolean("shared") || it.optBoolean("showCompleted") }
        .map { it.optString("id") }.toSet()
    val sections = HashMap<String, Int>()
    val counts = HashMap<String, Int>()
    val totals = HashMap<String, Int>()
    val completed = HashMap<String, Int>()
    fun count(key: String) { sections[key] = (sections[key] ?: 0) + 1 }
    for (task in tasks) {
        if (task.optBoolean("deleted")) {
            count("trash")
            continue
        }
        if (task.optString("id") in deletedAnc) continue
        val pid = task.optString("project")
        val done = task.optBoolean("done")
        if (pid.isNotEmpty() && (!done || (!task.optBoolean("daily") && pid in visibleDone)))
            counts[pid] = (counts[pid] ?: 0) + 1
        totals[pid] = (totals[pid] ?: 0) + 1
        if (done) {
            count("completed")
            completed[pid] = (completed[pid] ?: 0) + 1
            continue
        }
        count("all")
        if (pid == inboxId) count("inbox")
        val day = task.optNonNullString("day")
        if (day.isNotEmpty() && day <= todayStr) count("today")
        if (day == tomorrowStr) count("tomorrow")
        if (day > todayStr) count("next")
        if (task.optBoolean("daily")) count("recurring")
    }
    return ViewCounts(
        sections,
        counts,
        completed.mapValues { (id, n) -> n.toFloat() / totals.getValue(id) },
    )
}

internal fun nextTasksPage(request: JSONObject, first: JSONObject) {
    val changes = request.getJSONArray("changes")
    if (changes.length() > 0 && first.optBoolean("supportsAcknowledgedIds")) {
        val ids = changes.rows().map { it.getJSONObject("body").getString("id") }.distinct()
        request.put("acknowledgedIds", JSONArray(ids)).put("changes", JSONArray())
    }
    request.put("page", request.getInt("page") + 80)
}

internal fun snapshotForSync(
    original: JSONObject,
    profile: String,
    revision: Long,
    reload: () -> JSONObject,
): JSONObject {
    check(original.getString("id") == profile) { "HTTP 409" }
    return if (original.optLong("_revision", -1) == revision) original else reload()
}

internal fun undoForEdit(profile: String, old: JSONObject, edited: JSONObject, saved: JSONObject): TaskUndo? {
    val before = saved.shallowCopy()
    var changed = false
    for (field in listOf("done", "deleted")) {
        if (old.optBoolean(field) != edited.optBoolean(field)) {
            before.put(field, old.optBoolean(field))
            changed = true
        }
    }
    if (old.optString("project") != edited.optString("project")) {
        before.put("project", old.getString("project"))
        changed = true
    }
    if (!changed) return null
    if (old.optNonNullString("parent") != edited.optNonNullString("parent") ||
        old.optBoolean("deleted") != edited.optBoolean("deleted"))
        before.put("parent", old.optNonNullString("parent"))
    return TaskUndo(profile, before, saved)
}
