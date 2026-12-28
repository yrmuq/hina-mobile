package dev.hina

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

private data class Category(val key: String, val icon: Int, val title: String, val sub: String)

private val account =
    Category(
        "account",
        R.drawable.ic_circle_user_round,
        "Accounts|Аккаунты",
        "Sign in and sync with Hina|Вход и синхронизация с Hina",
    )
private val tools =
    listOf(
        Category(
            "appearance",
            R.drawable.ic_palette,
            "Appearance|Внешний вид",
            "Theme, language and app icon|Тема, язык и значок приложения",
        ),
        Category(
            "privacy",
            R.drawable.ic_panel,
            "Screen privacy|Приватность экрана",
            "Screen capture protection|Защита от снимков экрана",
        ),
        Category(
            "defaults",
            R.drawable.ic_check_round,
            "Task settings|Настройки задач",
            "Default projects and reminders|Проекты и напоминания по умолчанию",
        ),
        Category(
            "push",
            R.drawable.ic_alarm_clock,
            "Notifications|Уведомления",
            "Delivery and sync status|Доставка и состояние синхронизации",
        ),
    )
private val more =
    listOf(
        Category("import", R.drawable.ic_file_down, "Import|Импорт", "ICS, CalDAV"),
        Category("files", R.drawable.ic_folder, "File paths|Пути к файлам", "SMB, NFS"),
        Category("tokens", R.drawable.ic_link, "Integration tokens|Токены интеграций", "n8n, MCP"),
        Category(
            "hooks",
            R.drawable.ic_globe,
            "Webhooks|Вебхуки",
            "Outgoing events|Исходящие события",
        ),
    )
private val categories = (tools + more + account).associateBy { it.key }

internal fun settingsTitle(page: String) = text(categories[page]?.title ?: "Settings|Настройки")

@Composable
private fun Group(rows: List<Category>, select: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        color = colors.surfaceContainer,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Column {
            rows.forEachIndexed { index, c ->
                if (index > 0) HorizontalDivider(Modifier.padding(start = 44.dp))
                Row(
                    Modifier.fillMaxWidth()
                        .clickable { select(c.key) }
                        .padding(horizontal = 14.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(painterResource(c.icon), null, Modifier.size(19.dp))
                    Column(Modifier.weight(1f)) {
                        Text(text(c.title))
                        Text(
                            text(c.sub),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(15.dp))
                }
            }
        }
    }
}

@Composable
internal fun PreferencesIndex(online: Boolean, login: String, select: (String) -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Group(listOf(if (online) account.copy(sub = login) else account), select)
        Group(tools, select)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text("Other settings|Другие настройки"),
                style = MaterialTheme.typography.titleMedium,
            )
            Group(if (online) more else more.take(2), select)
        }
    }
}
