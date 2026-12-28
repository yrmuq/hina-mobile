package dev.hina

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.ZoneOffset
import org.json.JSONObject

@Composable
internal fun DraftField(
    value: String,
    hint: String,
    modifier: Modifier = Modifier,
    title: Boolean = false,
    change: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val style =
        if (title) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge
    val name = text(hint)
    BasicTextField(
        value,
        change,
        modifier.fillMaxWidth().semantics { contentDescription = name }.padding(vertical = 10.dp),
        textStyle = style.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        minLines = if (title) 1 else 3,
        keyboardOptions =
            KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences,
                imeAction = if (title) ImeAction.Next else ImeAction.Default,
            ),
        singleLine = title,
        decorationBox = { field ->
            Box {
                if (value.isEmpty()) Text(name, color = colors.onSurfaceVariant, style = style)
                field()
            }
        },
    )
}

private data class EditTool(val key: String, val icon: Int, val hint: String)

private val tools =
    listOf(
        EditTool("date", R.drawable.ic_month, "Date and time|Дата и время"),
        EditTool("extras", R.drawable.ic_paperclip, "Photos and comments|Фото и комментарии"),
        EditTool("tags", R.drawable.ic_tag, "Labels|Метки"),
        EditTool("priority", R.drawable.ic_flag, "Priority and color|Приоритет и цвет"),
        EditTool("reminders", R.drawable.ic_alarm_clock, "Reminders|Напоминания"),
        EditTool("repeat", R.drawable.ic_repeat, "Repeat|Повтор"),
        EditTool("links", R.drawable.ic_link, "Links|Ссылки"),
    )

@Composable
internal fun EditorTools(task: JSONObject, section: String, toggle: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        tools.forEach { tool ->
            val selected = section == tool.key
            val active =
                when (tool.key) {
                    "date" -> task.optNonNullString("day").isNotEmpty()
                    "repeat" -> task.optBoolean("daily")
                    "reminders" ->
                        (task.optJSONArray("reminders")?.length() ?: 0) > 0 ||
                            task.optNonNullString("offset").isNotBlank()
                    "extras" ->
                        (task.optJSONArray("images")?.length() ?: 0) +
                            (task.optJSONArray("comments")?.length() ?: 0) > 0
                    "links" ->
                        task.optNonNullString("url").isNotBlank() ||
                            task.optNonNullString("fileUrl").isNotBlank()
                    "tags" -> task.optNonNullString("tags") !in listOf("", "[]")
                    else -> false
                }
            val tint =
                when {
                    tool.key == "priority" && task.optInt("priority", 4) < 4 ->
                        colors.priority(task.optInt("priority"))
                    active || selected -> colors.primary
                    else -> colors.onSurface
                }
            IconButton(
                onClick = {
                    focus.clearFocus()
                    toggle(tool.key)
                },
                modifier = Modifier.width(44.dp).semantics { this.selected = selected },
            ) {
                Icon(
                    painterResource(tool.icon),
                    text(tool.hint),
                    Modifier.background(
                            if (selected) colors.secondaryContainer
                            else androidx.compose.ui.graphics.Color.Transparent,
                            RoundedCornerShape(8.dp),
                        )
                        .padding(9.dp)
                        .size(19.dp),
                    tint = tint,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CalendarDialog(day: LocalDate?, dismiss: () -> Unit, pick: (String) -> Unit) {
    val date =
        rememberDatePickerState(
            initialSelectedDateMillis =
                (day ?: LocalDate.now()).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        )
    DatePickerDialog(
        onDismissRequest = dismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    date.selectedDateMillis?.let {
                        pick(
                            java.time.Instant.ofEpochMilli(it)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()
                                .toString()
                        )
                    }
                    dismiss()
                },
                enabled = date.selectedDateMillis != null,
            ) {
                Text(text("Select|Выбрать"))
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(text("Cancel|Отмена")) } },
    ) {
        DatePicker(date, title = null, headline = null, showModeToggle = false)
    }
}
