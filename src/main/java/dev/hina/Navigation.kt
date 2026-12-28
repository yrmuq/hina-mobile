package dev.hina

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

internal val sidebarTabs = listOf("inbox", "today", "next", "completed", "all", "tags")
internal val moreTabs = listOf("tomorrow", "recurring", "trash")

@Composable
internal fun Tool(
    id: Int,
    description: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    action: () -> Unit,
) {
    IconButton(onClick = action, modifier = modifier, enabled = enabled) {
        Icon(painterResource(id), text(description), Modifier.size(20.dp))
    }
}

@Composable
private fun NavigationRow(
    selected: Boolean,
    count: Int,
    indent: Int = 0,
    action: () -> Unit,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth()
            .padding(vertical = 1.dp)
            .clip(RoundedCornerShape(10.dp))
            .then(if (selected) Modifier.background(colors.secondaryContainer) else Modifier)
            .semantics { this.selected = selected }
            .clickable(onClick = action)
            .heightIn(min = 46.dp)
            .padding(start = (10 + indent.coerceAtMost(4) * 17).dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        content()
        if (count > 0) Text(count.toString(), color = colors.onSurfaceVariant, fontSize = 14.sp)
    }
}

internal data class ProjectLine(
    val project: JSONObject,
    val depth: Int,
    val siblings: List<JSONObject>,
    val index: Int,
    val hasChildren: Boolean,
)

internal fun projectLines(active: List<JSONObject>, closed: Set<String>): List<ProjectLine> {
    val ids = active.mapTo(hashSetOf()) { it.getString("id") }
    val children =
        active
            .sortedWith(compareBy({ it.optString("sortOrder", "n") }, { it.optString("name") }))
            .groupBy { it.optNonNullString("parent").takeIf(ids::contains).orEmpty() }
    val lines = mutableListOf<ProjectLine>()
    val stack = ArrayDeque<ProjectLine>()
    fun push(parent: String, depth: Int) {
        val siblings = children[parent] ?: return
        for (i in siblings.indices.reversed()) {
            val p = siblings[i]
            stack.addLast(
                ProjectLine(p, depth, siblings, i, children.containsKey(p.getString("id")))
            )
        }
    }
    push("", 0)
    while (stack.isNotEmpty()) {
        val row = stack.removeLast()
        lines += row
        val id = row.project.getString("id")
        if (id !in closed) push(id, row.depth + 1)
    }
    return lines
}

@Composable
internal fun Navigation(
    state: JSONObject,
    projects: List<JSONObject>,
    counts: ViewCounts,
    tagCount: Int,
    current: String,
    online: Boolean,
    busy: Boolean,
    square: Boolean,
    projectsOpen: Boolean,
    toggleProjects: () -> Unit,
    sync: () -> Unit,
    navigate: (String) -> Unit,
    move: (List<JSONObject>, Int, Int) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    var archivedOpen by remember { mutableStateOf(false) }
    var reorder by remember { mutableStateOf(false) }
    var closed by remember(state.optString("id")) { mutableStateOf(emptySet<String>()) }
    val (archived, active) = remember(projects) { projects.partition { it.optBoolean("archived") } }
    val lines = remember(active, closed) { projectLines(active, closed) }
    val pending = state.optJSONArray("pending")?.length() ?: 0
    Column(Modifier.fillMaxSize().padding(horizontal = 10.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painterResource(if (square) R.drawable.hina_square else R.drawable.hina_round),
                null,
                Modifier.padding(start = 8.dp).size(22.dp),
            )
            Tool(R.drawable.ic_search, "Search|Поиск") { navigate("search") }
            Text(
                appName(),
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            Spacer(Modifier.width(20.dp))
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Rounded.MoreVert, text("Menu|Меню"))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(text("Settings|Настройки")) },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_settings), null) },
                        onClick = {
                            menu = false
                            navigate("settings")
                        },
                    )
                    moreTabs.forEach { key ->
                        DropdownMenuItem(
                            text = { Text(label(key)) },
                            leadingIcon = { TabIcon(key) },
                            onClick = {
                                menu = false
                                navigate(key)
                            },
                            trailingIcon = { counts.tabs[key]?.let { Text(it.toString()) } },
                        )
                    }
                    if (active.size > 1)
                        DropdownMenuItem(
                            text = { Text(text("Reorder projects|Порядок проектов")) },
                            onClick = {
                                menu = false
                                reorder = true
                                if (!projectsOpen) toggleProjects()
                            },
                        )
                }
            }
        }
        LazyColumn(contentPadding = PaddingValues(top = 4.dp, bottom = 28.dp)) {
            items(sidebarTabs, key = { "view:$it" }) { key ->
                NavigationRow(
                    key == current,
                    if (key == "tags") tagCount else counts.tabs[key] ?: 0,
                    action = { navigate(key) },
                ) {
                    TabIcon(key)
                    Text(
                        label(key),
                        Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            item {
                Row(
                    Modifier.padding(top = 22.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        Modifier.weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = toggleProjects)
                            .padding(start = 10.dp, top = 6.dp, bottom = 6.dp)
                    ) {
                        Text(
                            state.optNonNullString("login").ifBlank {
                                text("Personal projects|Личные проекты")
                            },
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            when {
                                !projectsOpen -> text("Show projects|Показать проекты")
                                !online -> text("On this device|На этом устройстве")
                                busy -> text("Syncing…|Синхронизация…")
                                pending > 0 ->
                                    text("Waiting to sync|Ожидают отправки") + " · " + pending
                                else -> text("Hina account|Аккаунт Hina")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    if (reorder)
                        TextButton(onClick = { reorder = false }) { Text(text("Done|Готово")) }
                    else {
                        if (online)
                            Tool(
                                R.drawable.ic_refresh_cw,
                                "Sync|Синхронизация",
                                enabled = !busy,
                                action = sync,
                            )
                        Tool(R.drawable.ic_plus_large, "New project|Новый проект") {
                            navigate("project")
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(horizontal = 8.dp))
                Spacer(Modifier.height(6.dp))
            }
            if (projectsOpen) {
                items(lines, key = { "project:" + it.project.getString("id") }) { line ->
                    val p = line.project
                    val pid = p.getString("id")
                    val name = p.optString("name")
                    NavigationRow(
                        pid == current,
                        if (reorder) 0 else counts.projects[pid] ?: 0,
                        line.depth,
                        { navigate(pid) },
                    ) {
                        if (line.hasChildren)
                            Tool(
                                if (pid in closed) R.drawable.ic_arrow_right
                                else R.drawable.ic_arrow_down,
                                if (pid in closed) "Expand|Развернуть" else "Collapse|Свернуть",
                                Modifier.width(32.dp),
                            ) {
                                closed = if (pid in closed) closed - pid else closed + pid
                            }
                        ProjectRing(
                            parseColorHex(p.optNonNullString("color")),
                            counts.progress[pid] ?: 0f,
                        )
                        Text(
                            listOf(
                                    p.optNonNullString("icon").takeUnless { it == "📂" }.orEmpty(),
                                    name,
                                )
                                .filter { it.isNotBlank() }
                                .joinToString(" "),
                            Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (reorder) {
                            MoveButtons(line.index, line.siblings.lastIndex) { delta ->
                                move(line.siblings, line.index, delta)
                            }
                        }
                    }
                }
                if (archived.isNotEmpty()) {
                    item {
                        NavigationRow(
                            false,
                            archived.size,
                            action = { archivedOpen = !archivedOpen },
                        ) {
                            Icon(
                                painterResource(
                                    if (archivedOpen) R.drawable.ic_chevron_down
                                    else R.drawable.ic_chevron_right
                                ),
                                null,
                                Modifier.size(18.dp),
                            )
                            Text(text("Archive|Архив"), Modifier.weight(1f))
                        }
                    }
                    if (archivedOpen)
                        items(archived, key = { "archived:" + it.getString("id") }) { p ->
                            val id = p.getString("id")
                            NavigationRow(
                                id == current,
                                counts.projects[id] ?: 0,
                                1,
                                { navigate(id) },
                            ) {
                                Text(
                                    p.optString("name"),
                                    Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                }
            }
        }
    }
}

@Composable
internal fun MoveButtons(index: Int, last: Int, move: (Int) -> Unit) {
    if (index > 0)
        IconButton(onClick = { move(-1) }, Modifier.width(36.dp)) {
            Icon(
                painterResource(R.drawable.ic_arrow_down),
                text("Move up|Переместить выше"),
                Modifier.size(18.dp).rotate(180f),
            )
        }
    if (index in 0 until last)
        Tool(R.drawable.ic_arrow_down, "Move down|Переместить ниже", Modifier.width(36.dp)) {
            move(1)
        }
}
