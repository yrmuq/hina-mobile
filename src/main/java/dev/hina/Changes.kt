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
