package dev.hina

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import org.json.JSONObject

internal fun newProjectDraft(parent: String? = null): JSONObject =
    JSONObject().put("icon", "📂").put("color", "").apply {
        if (!parent.isNullOrBlank()) put("parent", parent)
    }

// Only the first disk read identifies the active profile. Events can arrive while it is in flight.
internal class InitialProfiles {
    private val pending = mutableMapOf<String, JSONObject>()

    fun receive(current: JSONObject, incoming: JSONObject): JSONObject {
        if (current.optString("id").isNotEmpty())
            return if (newerProfile(current, incoming)) incoming else current
        val id = incoming.optString("id")
        val previous = pending[id]
        if (id.isNotEmpty() && (previous == null || newerProfile(previous, incoming)))
            pending[id] = incoming
        return current
    }

    fun loaded(current: JSONObject, disk: JSONObject): JSONObject {
        val active = if (current.optString("id").isEmpty()) disk else receive(current, disk)
        val latest = pending[active.optString("id")]
        pending.clear()
        return if (latest != null && newerProfile(active, latest)) latest else active
    }
}

internal data class EditorOrigin(val view: String, val query: String, val searchOpen: Boolean)

// Keep task data in memory across configuration changes, never in the saved state bundle.
internal class TaskEditorMemory : ViewModel() {
    private var profile = ""
    private var active by mutableStateOf<TaskDraft?>(null)
    private val linked = mutableMapOf<String, TaskDraft>()
    var sharedText by mutableStateOf<Pair<String, String>?>(null)

    fun current(id: String): TaskDraft? = if (profile == id) active else null

    fun attach(id: String): TaskDraft? {
        require(id.isNotEmpty())
        if (id != profile) {
            active = null
            linked.clear()
            profile = id
        }
        return active
    }

    fun open(
        id: String,
        task: JSONObject,
        existing: Boolean,
        origin: EditorOrigin,
        shareWarning: Boolean = false,
        keepPrevious: Boolean = false,
    ) {
        val previous = attach(id)
        if (keepPrevious && previous != null)
            linked[previous.base.getString("id")] = previous
        val saved = if (existing) linked.remove(task.getString("id")) else null
        active =
            saved?.also { it.origin = origin }
                ?: TaskDraft(task, existing, origin, shareWarning)
    }

    fun close(editor: TaskDraft?) {
        if (active === editor) active = null
    }
}

internal class TaskDraft(
    val base: JSONObject,
    val existing: Boolean,
    var origin: EditorOrigin,
    val shareWarning: Boolean,
) {
    val body = mutableStateOf(base.shallowCopy())
    val comment = mutableStateOf("")
    val child = mutableStateOf("")
    var staged by mutableStateOf(emptyList<JSONObject>())
    val section = mutableStateOf("")
    private val rule = base.optJSONObject("recurrence")
    val interval = mutableStateOf((rule?.optInt("interval", 1) ?: 1).toString())
    val end = mutableStateOf(rule?.optNonNullString("endDate").orEmpty())
    val max = mutableStateOf(rule?.optNonNullString("maxCount").orEmpty())
    val monthlyDays =
        mutableStateOf(
            rule?.optJSONArray("monthlyDays")
                ?.let { arr -> (0 until arr.length()).joinToString(",") { arr.getInt(it).toString() } }
                .orEmpty()
        )
    val monthlyWeekdays =
        mutableStateOf(
            rule?.optJSONArray("monthlyWeekdays")
                ?.let { arr ->
                    (0 until arr.length())
                        .mapNotNull { i ->
                            val day = arr.optJSONObject(i) ?: return@mapNotNull null
                            "${day.optInt("nth")}${day.optString("weekday")}"
                        }
                        .joinToString(",")
                }
                .orEmpty()
        )
    private val ruleFields = listOf(interval, end, max, monthlyDays, monthlyWeekdays)
    private val originalRule = ruleFields.map { it.value }

    fun changed(): Boolean =
        child.value.isNotBlank() ||
            comment.value.isNotBlank() ||
            staged.isNotEmpty() ||
            ruleFields.map { it.value } != originalRule ||
            body.value.toString() != base.toString()
}
