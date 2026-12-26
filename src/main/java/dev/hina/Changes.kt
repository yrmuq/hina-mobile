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
