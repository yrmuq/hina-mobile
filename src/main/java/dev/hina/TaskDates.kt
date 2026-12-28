package dev.hina

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONObject

private val monthRu = DateTimeFormatter.ofPattern("d MMM", Locale.forLanguageTag("ru"))
private val monthEn = DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH)
private val headerRu = DateTimeFormatter.ofPattern("EEE d MMM", Locale.forLanguageTag("ru"))
private val headerEn = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.ENGLISH)

internal fun prettyDay(
    date: LocalDate,
    today: LocalDate,
    russian: Boolean,
    header: Boolean = false,
): String {
    if (header)
        return date.format(if (russian) headerRu else headerEn).trimEnd('.').replaceFirstChar {
            it.uppercase()
        }
    return when (today.until(date, java.time.temporal.ChronoUnit.DAYS)) {
        0L -> if (russian) "Сегодня" else "Today"
        1L -> if (russian) "Завтра" else "Tomorrow"
        -1L -> if (russian) "Вчера" else "Yesterday"
        else ->
            date.format(if (russian) monthRu else monthEn).trimEnd('.') +
                if (date.year != today.year) " " + date.year else ""
    }
}

internal data class DateChange(
    val before: String,
    val after: String,
    val project: String,
    val time: String,
    val zone: String,
)

internal data class Reschedule(val profile: String, val dates: Map<String, DateChange>)

// Match the calendar date shown on Android. Leave the time, time zone and repeat rule intact.
private fun editableTasks(state: JSONObject, tasks: List<JSONObject>): Sequence<JSONObject> {
    val login = state.optNonNullString("login")
    val projects = state.rows("projects")
    val children = projects.groupBy { it.optNonNullString("parent") }
    val writable = projects.mapTo(hashSetOf()) { it.getString("id") }
    val denied = ArrayDeque<String>()
    for (p in projects) {
        if (
            p.optBoolean("hidden") ||
                p.optBoolean("archived") ||
                p.optBoolean("deleted") ||
                p.optString("role") == "viewer" ||
                login.isNotEmpty() &&
                    p.rows("members").any {
                        it.optString("login") == login && it.optString("role") == "viewer"
                    }
        )
            denied.addLast(p.getString("id"))
    }
    while (denied.isNotEmpty()) {
        val project = denied.removeLast()
        if (writable.remove(project))
            children[project]?.forEach { denied.addLast(it.getString("id")) }
    }
    val hidden = deletedAncestorIds(tasks)
    return tasks.asSequence().filter { t ->
        t.optString("project") in writable &&
            t.optString("id") !in hidden &&
            !t.optBoolean("done") &&
            !t.optBoolean("deleted") &&
            !t.optBoolean("hidden")
    }
}

internal fun planDates(
    state: JSONObject,
    visible: Set<String>,
    today: LocalDate,
    target: LocalDate,
): Reschedule {
    val changes = mutableMapOf<String, DateChange>()
    for (task in editableTasks(state, state.rows("tasks"))) {
        val id = task.getString("id")
        if (id !in visible) continue
        val day = task.optNonNullString("day")
        if (
            day.isEmpty() ||
                day >= today.toString() ||
                day == target.toString() ||
                runCatching { LocalDate.parse(day) }.isFailure
        )
            continue
        changes[id] =
            DateChange(
                day,
                target.toString(),
                task.getString("project"),
                task.optNonNullString("time"),
                task.optNonNullString("zone"),
            )
    }
    return Reschedule(state.getString("id"), changes)
}

// Validate the whole selection before changing even one row.
internal fun applyDates(state: JSONObject, plan: Reschedule, undo: Boolean): List<JSONObject> {
    check(state.getString("id") == plan.profile && plan.dates.isNotEmpty()) { "HTTP 409" }
    val seen = hashSetOf<String>()
    val updates =
        editableTasks(state, state.rows("tasks"))
            .filter { t ->
                val id = t.getString("id")
                val shift = plan.dates[id] ?: return@filter false
                check(
                    seen.add(id) &&
                        t.optNonNullString("day") == (if (undo) shift.after else shift.before) &&
                        t.optNonNullString("time") == shift.time &&
                        t.optNonNullString("zone") == shift.zone &&
                        t.optString("project") == shift.project
                ) {
                    "HTTP 409"
                }
                true
            }
            .toList()
    check(seen.size == plan.dates.size) { "HTTP 409" }
    updates.forEach { t ->
        val shift = plan.dates.getValue(t.getString("id"))
        val previous = t.shallowCopy()
        t.put("day", if (undo) shift.before else shift.after)
        if (plan.profile != "local")
            state
                .getJSONArray("pending")
                .put(
                    JSONObject()
                        .put("mutation", uuid())
                        .put("base", previous)
                        .put("body", t.shallowCopy())
                )
    }
    return updates
}
