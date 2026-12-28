package dev.hina

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate

internal data class TaskRowMeta(
    val title: String,
    val day: String,
    val done: Boolean,
    val late: Boolean,
    val sectionHeader: String?,
    val strikeColor: Color,
    val priority: Int,
    val dotColor: Color?,
    val byInitials: String?,
    val subtitle: String,
    val selectedIndex: Int,
    val recurring: Boolean,
    val description: Boolean,
)

@Composable
internal fun TaskBox(
    done: Boolean,
    priority: Int,
    name: String,
    enabled: Boolean,
    toggle: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val border = if (done) colors.primaryContainer else colors.priority(priority)
    val desc = text("Completed|Выполнено") + " · " + name
    Box(
        Modifier.width(38.dp)
            .height(46.dp)
            .semantics { contentDescription = desc }
            .toggleable(done, enabled, role = Role.Checkbox, onValueChange = toggle),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(20.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(if (done) border else Color.Transparent)
                .border(2.dp, border, RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (done) Icon(Icons.Rounded.Check, null, Modifier.size(16.dp), tint = Color.White)
        }
    }
}

@Composable
internal fun TaskLine(
    meta: TaskRowMeta,
    depth: Int,
    today: LocalDate,
    wide: Boolean,
    expanded: Boolean?,
    expand: () -> Unit,
    canComplete: Boolean,
    onDone: (Boolean) -> Unit,
    open: () -> Unit,
    reorder: Boolean,
    actions: @Composable RowScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val hasDate = meta.day.isNotBlank()
    Column(
        Modifier.fillMaxWidth()
            .padding(start = (depth.coerceAtMost(if (wide) 5 else 3) * if (wide) 27 else 16).dp)
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (expanded != null) {
                val name =
                    if (expanded) text("Collapse subtasks|Свернуть подзадачи")
                    else text("Expand subtasks|Развернуть подзадачи")
                Box(
                    Modifier.width(32.dp).height(46.dp).clickable(onClick = expand),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(
                            if (expanded) R.drawable.ic_arrow_down else R.drawable.ic_arrow_right
                        ),
                        name,
                        Modifier.size(15.dp),
                        tint = colors.onSurfaceVariant,
                    )
                }
            } else Spacer(Modifier.width(32.dp))
            TaskBox(meta.done, meta.priority, meta.title, canComplete, onDone)
            Column(
                Modifier.weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = open)
                    .heightIn(min = 48.dp)
                    .padding(vertical = 7.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    if (wide && hasDate)
                        DateBadge(
                            meta.day,
                            today,
                            meta.recurring,
                            meta.late,
                            Modifier.widthIn(max = 140.dp),
                        )
                    meta.dotColor?.let { Box(Modifier.size(8.dp).background(it, CircleShape)) }
                    Row(
                        Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Text(
                            meta.title,
                            Modifier.weight(1f, fill = false),
                            color = meta.strikeColor,
                            maxLines = if (wide) 1 else 2,
                            overflow = TextOverflow.Ellipsis,
                            textDecoration = if (meta.done) TextDecoration.LineThrough else null,
                        )
                        if (meta.description)
                            Icon(
                                painterResource(R.drawable.ic_paper),
                                text("Description|Описание"),
                                Modifier.size(13.dp),
                                tint = colors.onSurfaceVariant,
                            )
                        meta.byInitials?.let { initials ->
                            Text(
                                initials,
                                Modifier.background(meta.strikeColor, CircleShape)
                                    .padding(horizontal = 5.dp),
                                color = Color.White,
                                fontSize = 11.sp,
                            )
                        }
                    }
                    if (wide && meta.subtitle.isNotBlank()) {
                        Text(
                            meta.subtitle,
                            Modifier.weight(.55f),
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.End,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (!wide && (hasDate || meta.subtitle.isNotEmpty())) {
                    Spacer(Modifier.height(3.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        if (hasDate)
                            DateBadge(
                                meta.day,
                                today,
                                meta.recurring,
                                meta.late,
                                Modifier.widthIn(max = 142.dp),
                            )
                        if (meta.subtitle.isNotEmpty())
                            Text(
                                meta.subtitle,
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                    }
                }
            }
            if (!reorder) actions()
        }
        if (reorder)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
                content = actions,
            )
    }
}

@Composable
internal fun ListHeading(
    view: String,
    title: String,
    today: LocalDate,
    projectColor: Color?,
    progress: Float,
) {
    Row(
        Modifier.fillMaxWidth()
            .padding(start = 8.dp, end = 6.dp, bottom = 20.dp, top = 4.dp)
            .semantics { heading() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (view in sidebarTabs || view in moreTabs || view.startsWith("tag:")) TabIcon(view, 26)
        else ProjectRing(projectColor, progress, 24)
        Text(
            title,
            Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.titleLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (view == "today" || view == "tomorrow") {
            val date = if (view == "today") today else today.plusDays(1)
            Text(
                prettyDay(date, today, isRussian(), true),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun EmptyPlanner(search: Boolean, view: String) {
    Column(
        Modifier.fillMaxWidth().padding(top = 54.dp, start = 16.dp, end = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            painterResource(
                when {
                    search -> R.drawable.ic_search
                    view == "tags" -> R.drawable.ic_tag_outline
                    else -> R.drawable.ic_circle_check_big
                }
            ),
            null,
            Modifier.size(62.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            when {
                search -> text("Nothing found|Ничего не найдено")
                view == "trash" -> text("Trash is empty|Корзина пуста")
                view == "completed" -> text("No completed tasks|Нет выполненных задач")
                view == "tags" -> text("No labels|Нет меток")
                else -> text("Add tasks|Добавь задачи")
            },
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        if (!search && view !in listOf("trash", "completed", "tags"))
            Text(
                text("Tap + to create a task|Нажми «+», чтобы создать задачу"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
    }
}
