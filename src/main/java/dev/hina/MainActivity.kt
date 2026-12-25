package dev.hina

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.*
import java.util.Locale
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

object UiLang {
    @Volatile var pref: String = "auto"
}

class MainActivity : ComponentActivity() {
    private val sharedDraft = mutableStateOf<Pair<String, String>?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        planSync(this)
        handleShareIntent(intent)
        if (android.os.Build.VERSION.SDK_INT >= 33)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 10)
        val prefs = getSharedPreferences("hina_prefs", Context.MODE_PRIVATE)
        UiLang.pref = prefs.getString("lang", "auto") ?: "auto"
        val initialSecureEverywhere = prefs.getBoolean("secure_everywhere", false)
        applyScreenPrivacy(initialSecureEverywhere)
        setContent {
            var themePref by remember { mutableStateOf(prefs.getString("theme", "auto") ?: "auto") }
            var langPref by remember { mutableStateOf(UiLang.pref) }
            var secureEverywhere by remember { mutableStateOf(initialSecureEverywhere) }
            val dark =
                when (themePref) {
                    "dark" -> true
                    "light" -> false
                    else -> isSystemInDarkTheme()
                }
            MaterialTheme(
                colorScheme =
                    if (dark)
                        darkColorScheme(
                            primary = Color(0xff9585ff),
                            background = Color(0xff161822),
                            surface = Color(0xff1f2230),
                        )
                    else
                        lightColorScheme(
                            primary = Color(0xff5947ba),
                            background = Color(0xfff6f6fb),
                            surface = Color.White,
                        )
            ) {
                Planner(
                    sharedText = sharedDraft.value,
                    onConsumeShare = { sharedDraft.value = null },
                    themePref = themePref,
                    onThemeChange = {
                        themePref = it
                        prefs.edit().putString("theme", it).apply()
                    },
                    langPref = langPref,
                    onLangChange = {
                        langPref = it
                        UiLang.pref = it
                        prefs.edit().putString("lang", it).apply()
                    },
                    secureEverywhere = secureEverywhere,
                    onSecureEverywhereChange = {
                        secureEverywhere = it
                        prefs.edit().putBoolean("secure_everywhere", it).apply()
                    },
                    onScreenPrivacyChange = { applyScreenPrivacy(it) },
                )
            }
        }
    }

    private fun applyScreenPrivacy(secure: Boolean) {
        if (secure) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            setRecentsScreenshotEnabled(!secure)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty().trim()
            val body = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty().trim()
            if (subject.isNotEmpty() || body.isNotEmpty()) {
                sharedDraft.value = subject to body
            }
        }
    }
}

private fun String.realDate() = runCatching { LocalDate.parse(this) }.getOrNull()

private val tabs = listOf("inbox", "today", "tomorrow", "next", "recurring", "completed", "trash")
private val weekdays = listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU")
private val colorSwatches =
    listOf("", "#e53935", "#fb8c00", "#fdd835", "#43a047", "#00897b", "#1e88e5", "#5947ba", "#d81b60")

private val emojiCatalog =
    mapOf(
        "😀" to listOf("😀", "😎", "🥳", "🤔", "😴", "❤️", "🔥", "✨", "🎉", "💡", "🧠", "⚡"),
        "🏠" to listOf("🏠", "🛋️", "🍳", "🛁", "🪴", "🧹", "🛏️", "🚗", "✈️", "🗺️", "🏖️", "🏔️"),
        "💻" to listOf("💻", "📱", "🖥️", "⚙️", "🔧", "🛠️", "📦", "📁", "📂", "📝", "📚", "🔒"),
        "🛒" to listOf("🛒", "🍎", "🍕", "☕", "🎁", "💰", "💳", "🧾", "🏥", "💊", "🏋️", "🎯"),
        "🌿" to listOf("🌿", "🌸", "🌞", "🌙", "⭐", "🐶", "🐱", "🎵", "🎨", "📷", "🎬", "🏁"),
    )

fun text(s: String): String {
    val parts = s.split('|')
    val ru =
        when (UiLang.pref) {
            "ru" -> true
            "en" -> false
            else -> Locale.getDefault().language == "ru"
        }
    return if (ru) parts.last() else parts.first()
}

private fun label(s: String) =
    text(
        when (s) {
            "inbox" -> "📥 Inbox|📥 Входящие"
            "today" -> "☀️ Today|☀️ Сегодня"
            "tomorrow" -> "🌙 Tomorrow|🌙 Завтра"
            "next" -> "📆 Next|📆 Далее"
            "recurring" -> "🔁 Recurring|🔁 Повторяющиеся"
            "completed" -> "✅ Completed|✅ Выполнено"
            "trash" -> "🗑 Trash|🗑 Корзина"
            "date" -> "By date|По дате"
            else -> s
        }
    )

private fun parseColorHex(hex: String): Color? =
    if (hex.length == 7 && hex.startsWith('#')) {
        runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrNull()
    } else null

private fun taskTags(t: JSONObject): List<String> {
    val arr = t.optJSONArray("tags")
    if (arr != null) {
        return (0 until arr.length()).mapNotNull { arr.optString(it).trim().ifEmpty { null } }
    }
    return t.optString("tags")
        .split(',', ';')
        .map { it.trim().removePrefix("#") }
        .filter { it.isNotEmpty() }
}

private fun initials(name: String): String =
    name.filter { !it.isWhitespace() }.take(2).uppercase().ifEmpty { "?" }

@Composable
private fun Field(
    name: String,
    value: String,
    secret: Boolean = false,
    lines: Int = 1,
    change: (String) -> Unit,
) {
    OutlinedTextField(
        value,
        change,
        Modifier.fillMaxWidth(),
        label = { Text(text(name)) },
        singleLine = lines == 1,
        minLines = lines,
        visualTransformation =
            if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        shape = RoundedCornerShape(14.dp),
    )
}

@Composable
private fun SortIcon(tint: Color = LocalContentColor.current) {
    Canvas(Modifier.size(22.dp)) {
        val stroke = 2.dp.toPx()
        val y1 = size.height * 0.25f
        val y2 = size.height * 0.50f
        val y3 = size.height * 0.75f
        drawLine(tint, Offset(size.width * 0.12f, y1), Offset(size.width * 0.88f, y1), stroke, StrokeCap.Round)
        drawLine(tint, Offset(size.width * 0.12f, y2), Offset(size.width * 0.65f, y2), stroke, StrokeCap.Round)
        drawLine(tint, Offset(size.width * 0.12f, y3), Offset(size.width * 0.42f, y3), stroke, StrokeCap.Round)
    }
}

@Composable
private fun DrawerRow(
    selected: Boolean,
    onClick: () -> Unit,
    badge: String? = null,
    indent: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    val bg = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent
    val fg = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Row(
        Modifier.fillMaxWidth()
            .padding(vertical = 1.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(
                start = if (indent) 26.dp else 10.dp,
                end = 10.dp,
                top = 7.dp,
                bottom = 7.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides fg) {
            Row(
                Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
            if (!badge.isNullOrEmpty()) {
                Spacer(Modifier.width(8.dp))
                Text(
                    badge,
                    fontSize = 12.sp,
                    color = if (selected) fg else MaterialTheme.colorScheme.outline,
                )
            }
        }
    }
}

@Composable
private fun Strip(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Planner(
    sharedText: Pair<String, String>?,
    onConsumeShare: () -> Unit,
    themePref: String,
    onThemeChange: (String) -> Unit,
    langPref: String,
    onLangChange: (String) -> Unit,
    secureEverywhere: Boolean,
    onSecureEverywhereChange: (Boolean) -> Unit,
    onScreenPrivacyChange: (Boolean) -> Unit,
) {
    val ctx = LocalContext.current.applicationContext
    val actCtx = LocalContext.current
    val store = remember { Store(ctx) }
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val isTablet = LocalConfiguration.current.screenWidthDp >= 720
    var state by remember { mutableStateOf(JSONObject()) }
    var screen by remember { mutableStateOf("list") }
    var view by remember { mutableStateOf("today") }
    var query by remember { mutableStateOf("") }
    var searchOpen by remember { mutableStateOf(false) }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var projectMenuOpen by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf(JSONObject()) }
    var status by remember { mutableStateOf("") }
    var infoBanner by remember { mutableStateOf("") }
    var infoBannerSensitive by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var today by remember { mutableStateOf(LocalDate.now()) }
    val collapsed = remember { mutableStateMapOf<String, Boolean>() }
    val screenProtected = secureEverywhere || screen == "settings" || (infoBanner.isNotEmpty() && infoBannerSensitive)
    LaunchedEffect(screenProtected) { onScreenPrivacyChange(screenProtected) }
    val profile = state.optString("id")
    val online = profile.isNotEmpty() && profile != "local"
    val projects = state.rows("projects")
    val tasks = state.rows("tasks")

    fun bound(name: String): String {
        val prefKey = if (name == "inbox") "inboxProject" else "dateProject"
        val boundPref = state.optJSONObject("preferences")?.optString(prefKey).orEmpty()
        if (boundPref.isNotEmpty() && projects.any { it.optString("id") == boundPref }) {
            return boundPref
        }
        return projects.firstOrNull { it.optString("name") == name }?.optString("id").orEmpty()
    }

    fun isHidden(p: JSONObject): Boolean {
        val id = p.optString("id")
        val n = p.optString("name")
        return n in setOf("inbox", "date") || id == bound("inbox") || id == bound("date")
    }

    val current = projects.find { it.optString("id") == view && view !in tabs }

    fun refresh() {
        if (busy) return
        busy = true
        scope.launch {
            try {
                state =
                    withContext(Dispatchers.IO) {
                        store.sync()
                        store.load()
                    }
                status = ""
            } catch (e: Exception) {
                status =
                    when (e.message) {
                        "HTTP 401" -> text("Session expired. Sign in again.|Сессия истекла. Войди снова.")
                        "HTTP 409" -> text("Conflict · local draft kept|Конфликт · локальная версия сохранена")
                        else -> text("Offline · retry|Нет связи · повторить") + " " + (e.message?.takeIf { it.startsWith("HTTP") } ?: "")
                    }
            } finally {
                busy = false
            }
        }
    }

    fun runEdit(closeScreen: Boolean = true, action: suspend () -> JSONObject) {
        scope.launch {
            try {
                state = withContext(Dispatchers.IO) { action() }
                if (closeScreen) screen = "list"
                status = ""
                if (state.optString("id") != "local") refresh()
            } catch (e: Exception) {
                status =
                    e.message?.takeIf { it.startsWith("HTTP") || it.startsWith("HINA-") }
                        ?: text("Check input or connection|Проверь данные и подключение")
            }
        }
    }

    fun save(b: JSONObject, closeScreen: Boolean = true) {
        val item = b.copyJson()
        val p = item.optString("project")
        val dated = item.optString("day").isNotBlank()
        if (item.optString("parent").isEmpty()) {
            if (p == bound("inbox") && dated) item.put("project", bound("date"))
            if (p == bound("date") && !dated) item.put("project", bound("inbox"))
        }
        runEdit(closeScreen) { store.edit(profile, item).also { schedule(ctx, profile, item) } }
    }

    LaunchedEffect(Unit) {
        state = withContext(Dispatchers.IO) { store.load() }
        while (true) {
            today = LocalDate.now()
            if (state.optString("id") != "local" && screen == "list") refresh()
            delay(30000)
        }
    }

    // Handle Android Share menu (ACTION_SEND)
    LaunchedEffect(sharedText, profile) {
        if (sharedText != null && profile.isNotEmpty() && bound("inbox").isNotEmpty()) {
            val (subject, body) = sharedText
            val isUrl = body.startsWith("http://") || body.startsWith("https://")
            draft =
                JSONObject()
                    .put("id", uuid())
                    .put("title", if (subject.isNotEmpty()) subject else body.take(120))
                    .put("url", if (isUrl) body else "")
                    .put("description", if (!isUrl && subject.isNotEmpty()) body else "")
                    .put("project", bound("inbox"))
                    .put("priority", 4)
            screen = "edit"
            onConsumeShare()
        }
    }

    BackHandler(enabled = screen != "list" || searchOpen) {
        if (searchOpen) {
            searchOpen = false
            query = ""
        } else {
            screen = "list"
            status = ""
        }
    }

    var preview by remember { mutableStateOf<Preview?>(null) }
    var caldavOpen by remember { mutableStateOf(false) }
    var caldavBusy by remember { mutableStateOf(false) }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null)
                scope.launch {
                    try {
                        preview =
                            withContext(Dispatchers.IO) {
                                require(uri.scheme == "content")
                                ctx.contentResolver.openInputStream(uri)!!.bufferedReader().use { r ->
                                    val b = StringBuilder()
                                    val buffer = CharArray(4096)
                                    while (true) {
                                        val n = r.read(buffer)
                                        if (n < 0) break
                                        b.append(buffer, 0, n)
                                        require(b.length <= 32_000_000)
                                    }
                                    parseCalendar(b.toString())
                                }
                            }
                    } catch (e: Exception) {
                        status = text("HINA-MOB05 Cannot import this file|HINA-MOB05 Не удалось импортировать файл")
                    }
                }
        }

    if (caldavOpen) {
        var davUrl by remember { mutableStateOf("https://") }
        var davUser by remember { mutableStateOf("") }
        var davPass by remember { mutableStateOf("") }
        var davErr by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = {
                if (!caldavBusy) {
                    davPass = ""
                    caldavOpen = false
                }
            },
            title = { Text(text("Import from CalDAV|Импорт из CalDAV")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text("One-time import only. Credentials are not saved.|Только разовый импорт. Логин и пароль не сохраняются."),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Field("CalDAV server URL (e.g. Baikal)|Адрес сервера CalDAV (напр. Baikal)", davUrl) { davUrl = it }
                    Field("Username|Имя пользователя", davUser) { davUser = it }
                    OutlinedTextField(
                        value = davPass,
                        onValueChange = { davPass = it },
                        label = { Text(text("Password|Пароль")) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (davErr.isNotEmpty()) {
                        Text(davErr, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !caldavBusy,
                    onClick = {
                        val u = davUrl
                        val usr = davUser
                        val pwd = davPass
                        davPass = ""
                        davErr = ""
                        caldavBusy = true
                        scope.launch {
                            try {
                                val res = withContext(Dispatchers.IO) { fetchCalDavPreview(u, usr, pwd) }
                                caldavBusy = false
                                caldavOpen = false
                                preview = res
                            } catch (e: Exception) {
                                caldavBusy = false
                                davErr =
                                    e.message?.takeIf { it.startsWith("HINA-") }
                                        ?: text("HINA-MOB08 CalDAV import failed|HINA-MOB08 Не удалось загрузить из CalDAV")
                            }
                        }
                    },
                ) { Text(if (caldavBusy) "..." else text("Load preview|Загрузить предпросмотр")) }
            },
            dismissButton = {
                TextButton(
                    enabled = !caldavBusy,
                    onClick = {
                        davPass = ""
                        caldavOpen = false
                    },
                ) { Text(text("Cancel|Отмена")) }
            },
        )
    }

    preview?.let { p ->
        val dups = remember(p, state) { store.countImportDuplicates(state, p) }
        val newTasks = (p.tasks.size - dups).coerceAtLeast(0)
        val totalSubs = p.tasks.count { !it.parentUid.isNullOrEmpty() }
        AlertDialog(
            onDismissRequest = { preview = null },
            title = { Text("${if (p.source == "caldav") "CalDAV" else "ICS"} · $newTasks") },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text("Tasks|Задач") + ": $newTasks · " +
                            text("Subtasks|Подзадач") + ": $totalSubs · " +
                            text("Duplicates|Дублей") + ": $dups · " +
                            text("Skipped|Пропущено") + ": ${p.skipped}",
                        fontWeight = FontWeight.Medium,
                        fontSize = 13.sp,
                    )
                    if (p.source == "caldav") {
                        if (p.lists.isEmpty()) {
                            Text(text("No task lists found|Списки задач не найдены"), fontSize = 13.sp)
                        } else {
                            Text(text("Projects to import|Проекты для импорта"), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            p.lists.forEach { l ->
                                Text(
                                    "• ${l.name} — ${l.tasks.size} (${text("Subtasks|Подзадач")}: ${l.subtasks}, ${text("Done|Выполнено")}: ${l.done})",
                                    fontSize = 12.sp,
                                )
                            }
                        }
                    }
                    if (p.warnings.isNotEmpty()) {
                        Text(
                            text("Warnings|Предупреждения"),
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        p.warnings.take(12).forEach { w ->
                            Text("⚠ $w", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        preview = null
                        runEdit { store.importCalendar(profile, p) }
                    }
                ) { Text(text("Import|Импортировать")) }
            },
            dismissButton = {
                TextButton(onClick = { preview = null }) { Text(text("Cancel|Отмена")) }
            },
        )
    }

    fun matchesView(t: JSONObject, target: String): Boolean {
        val day = t.optString("day")
        val done = t.optBoolean("done")
        if (t.optBoolean("deleted") || hasDeletedAncestor(state, t)) return target == "trash"
        if (target.startsWith("tag:")) {
            if (done) return false
            val want = target.removePrefix("tag:")
            return taskTags(t).any { it.equals(want, true) }
        }
        if (done) {
            if (target == "completed") return true
            if (t.optBoolean("daily")) return false
            val proj = projects.find { it.optString("id") == target }
            return proj != null &&
                t.optString("project") == target &&
                (proj.optBoolean("shared") || proj.optBoolean("showCompleted"))
        }
        return when (target) {
            "inbox" -> t.optString("project") == bound("inbox")
            "today" -> day.isNotEmpty() && day <= today.toString()
            "tomorrow" -> day == today.plusDays(1).toString()
            "next" -> day.isNotEmpty() && day > today.toString()
            "recurring" -> t.optBoolean("daily")
            "completed", "trash" -> false
            else -> t.optString("project") == target
        }
    }

    val sortMode = state.optJSONObject("preferences")?.optString("sortMode", "manual") ?: "manual"
    val selected =
        tasks
            .filter { t ->
                if (query.isNotBlank()) {
                    !t.optBoolean("deleted") &&
                        listOf("title", "description", "tags").any {
                            t.optString(it).contains(query, true)
                        }
                } else matchesView(t, view)
            }
            .let { list ->
                when (sortMode) {
                    "priority" -> list.sortedWith(compareBy({ it.optInt("priority", 4) }, { it.optString("day") }))
                    "title" -> list.sortedBy { it.optString("title").lowercase() }
                    "date" -> list.sortedWith(compareBy({ it.optString("day") }, { it.optInt("priority", 4) }))
                    else -> list.sortedWith(compareBy({ it.optString("sortOrder", "n") }, { it.optString("day") }))
                }
            }

    val isFlatView =
        query.isNotBlank() ||
            view in setOf("today", "tomorrow", "next", "recurring", "completed", "trash") ||
            view.startsWith("tag:")
    val orderedSelected: List<Pair<JSONObject, Int>> =
        if (isFlatView) {
            selected.map { it to 0 }
        } else {
            val visIds = selected.map { it.optString("id") }.toSet()
            val byParent = mutableMapOf<String, MutableList<JSONObject>>()
            val roots = mutableListOf<JSONObject>()
            selected.forEach { t ->
                val par = t.optString("parent")
                if (par.isNotEmpty() && par in visIds) {
                    byParent.getOrPut(par) { mutableListOf() }.add(t)
                } else roots.add(t)
            }
            val out = mutableListOf<Pair<JSONObject, Int>>()
            val stack = ArrayDeque<Pair<JSONObject, Int>>()
            val seen = mutableSetOf<String>()
            roots.asReversed().forEach { stack.addLast(it to 0) }
            while (stack.isNotEmpty()) {
                val (cur, depth) = stack.removeLast()
                val cid = cur.optString("id")
                if (!seen.add(cid)) continue
                out.add(cur to depth.coerceAtMost(5))
                byParent[cid]?.asReversed()?.forEach { stack.addLast(it to (depth + 1)) }
            }
            out
        }

    val tagCounts =
        remember(tasks) {
            val m = sortedMapOf<String, Int>()
            tasks.forEach { t ->
                if (!t.optBoolean("deleted") && !t.optBoolean("done")) {
                    taskTags(t).forEach { tg -> m[tg] = (m[tg] ?: 0) + 1 }
                }
            }
            m
        }

    val drawerContent: @Composable () -> Unit = {
        ModalDrawerSheet(Modifier.width(276.dp)) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 8.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 8.dp, end = 0.dp, top = 4.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Hina",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(2.dp))
                    IconButton(
                        onClick = { if (online) refresh() },
                        enabled = online && !busy,
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            Icons.Rounded.Refresh,
                            contentDescription = text("Sync|Синхронизация"),
                            modifier = Modifier.size(20.dp),
                            tint =
                                if (online) MaterialTheme.colorScheme.onSurfaceVariant
                                else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                        )
                    }
                    val pendingCount = state.rows("pending").size
                    if (online && pendingCount > 0) {
                        Text(
                            pendingCount.toString(),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(
                        onClick = {
                            screen = "settings"
                            searchOpen = false
                            query = ""
                            scope.launch { drawerState.close() }
                        },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            Icons.Rounded.Settings,
                            contentDescription = text("Settings|Настройки"),
                            modifier = Modifier.size(21.dp),
                            tint =
                                if (screen == "settings") MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                tabs.forEach { item ->
                    val cnt = tasks.count { matchesView(it, item) }
                    val isSel = screen == "list" && view == item
                    DrawerRow(
                        selected = isSel,
                        badge = if (cnt > 0 && item != "completed") cnt.toString() else null,
                        onClick = {
                            view = item
                            query = ""
                            searchOpen = false
                            screen = "list"
                            scope.launch { drawerState.close() }
                        },
                    ) {
                        Text(
                            label(item),
                            fontSize = 14.sp,
                            fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                Text(
                    text("PROJECTS|ПРОЕКТЫ"),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
                )
                val visibleProjects = projects.filterNot(::isHidden)
                val topProjects = visibleProjects.filter { it.optString("parent").isBlank() }
                topProjects.forEach { p ->
                    val pid = p.getString("id")
                    val children = visibleProjects.filter { it.optString("parent") == pid }
                    val isCollapsed = collapsed[pid] == true
                    val cnt = tasks.count { matchesView(it, pid) }
                    val isSel = screen == "list" && view == pid
                    DrawerRow(
                        selected = isSel,
                        badge = if (cnt > 0) cnt.toString() else null,
                        onClick = {
                            view = pid
                            query = ""
                            searchOpen = false
                            screen = "list"
                            scope.launch { drawerState.close() }
                        },
                    ) {
                        if (children.isNotEmpty()) {
                            Text(
                                if (isCollapsed) "▸ " else "▾ ",
                                fontSize = 13.sp,
                                modifier = Modifier.clickable { collapsed[pid] = !isCollapsed },
                            )
                        }
                        parseColorHex(p.optString("color"))?.let { col ->
                            Box(Modifier.size(7.dp).background(col, CircleShape))
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(
                            "${p.optString("icon")} ${p.optString("name")}",
                            fontSize = 14.sp,
                            fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!isCollapsed) {
                        children.forEach { ch ->
                            val cid = ch.getString("id")
                            val ccnt = tasks.count { matchesView(it, cid) }
                            val chSel = screen == "list" && view == cid
                            DrawerRow(
                                selected = chSel,
                                indent = true,
                                badge = if (ccnt > 0) ccnt.toString() else null,
                                onClick = {
                                    view = cid
                                    query = ""
                                    searchOpen = false
                                    screen = "list"
                                    scope.launch { drawerState.close() }
                                },
                            ) {
                                parseColorHex(ch.optString("color"))?.let { col ->
                                    Box(Modifier.size(6.dp).background(col, CircleShape))
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(
                                    "${ch.optString("icon")} ${ch.optString("name")}",
                                    fontSize = 14.sp,
                                    fontWeight = if (chSel) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                DrawerRow(
                    selected = false,
                    onClick = {
                        draft = JSONObject().put("icon", "📂").put("color", "")
                        screen = "project"
                        searchOpen = false
                        query = ""
                        scope.launch { drawerState.close() }
                    },
                ) {
                    Text(
                        text("+ New project|+ Новый проект"),
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (tagCounts.isNotEmpty()) {
                    HorizontalDivider(Modifier.padding(vertical = 6.dp))
                    Text(
                        text("TAGS|ТЕГИ"),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
                    )
                    tagCounts.forEach { (tg, cnt) ->
                        val key = "tag:$tg"
                        val tgSel = screen == "list" && view == key
                        DrawerRow(
                            selected = tgSel,
                            badge = cnt.toString(),
                            onClick = {
                                view = key
                                query = ""
                                searchOpen = false
                                screen = "list"
                                scope.launch { drawerState.close() }
                            },
                        ) {
                            Text(
                                "#$tg",
                                fontSize = 14.sp,
                                fontWeight = if (tgSel) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }

    val listTitle =
        current?.let { "${it.optString("icon")} ${it.optString("name")}" }
            ?: if (view.startsWith("tag:")) "#${view.removePrefix("tag:")}" else label(view)

    val screenTitle =
        when (screen) {
            "settings" -> text("Settings|Настройки")
            "project" -> text("New project|Новый проект")
            "edit_project" -> text("Edit project|Изменить проект")
            "share" -> text("Share|Поделиться")
            "edit" -> text("Task|Задача")
            else -> listTitle
        }

    val mainScaffold: @Composable () -> Unit = {
        Scaffold(
            floatingActionButton = {
                if (screen == "list" && bound("inbox").isNotEmpty())
                    FloatingActionButton(
                        onClick = {
                            val d =
                                when (view) {
                                    "today" -> today.toString()
                                    "tomorrow", "next" -> today.plusDays(1).toString()
                                    else -> ""
                                }
                            draft =
                                JSONObject()
                                    .put("id", uuid())
                                    .put("day", d)
                                    .put("priority", 4)
                                    .put(
                                        "project",
                                        current?.getString("id")
                                            ?: bound(if (d == "") "inbox" else "date"),
                                    )
                            if (view.startsWith("tag:")) {
                                draft.put("tags", view.removePrefix("tag:"))
                            }
                            screen = "edit"
                        },
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        shape = CircleShape,
                    ) { Text("+", fontSize = 28.sp) }
            }
        ) { pad ->
            Column(Modifier.padding(pad).imePadding().padding(horizontal = 14.dp).fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (screen == "list" && searchOpen) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text(text("Search all tasks|Поиск по задачам")) },
                            singleLine = true,
                            leadingIcon = {
                                Icon(Icons.Rounded.Search, contentDescription = null)
                            },
                            trailingIcon = {
                                IconButton(
                                    onClick = {
                                        query = ""
                                        searchOpen = false
                                    }
                                ) {
                                    Icon(
                                        Icons.Rounded.Close,
                                        contentDescription = text("Close|Закрыть"),
                                    )
                                }
                            },
                            shape = RoundedCornerShape(14.dp),
                        )
                    } else {
                        if (screen == "list") {
                            if (!isTablet) {
                                IconButton(onClick = { scope.launch { drawerState.open() } }) {
                                    Icon(
                                        Icons.Rounded.Menu,
                                        contentDescription = text("Menu|Меню"),
                                    )
                                }
                            }
                        } else {
                            IconButton(
                                onClick = {
                                    screen = "list"
                                    status = ""
                                }
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = text("Back|Назад"),
                                )
                            }
                        }
                        Text(
                            screenTitle,
                            Modifier.weight(1f).padding(start = if (screen == "list" && isTablet) 4.dp else 0.dp),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground,
                            fontSize = 20.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (screen == "list") {
                            IconButton(onClick = { searchOpen = true }) {
                                Icon(
                                    Icons.Rounded.Search,
                                    contentDescription = text("Search|Поиск"),
                                )
                            }
                            Box {
                                IconButton(onClick = { sortMenuOpen = true }) {
                                    SortIcon(MaterialTheme.colorScheme.onBackground)
                                }
                                DropdownMenu(
                                    expanded = sortMenuOpen,
                                    onDismissRequest = { sortMenuOpen = false },
                                ) {
                                    listOf(
                                        "manual" to "Manual|Вручную",
                                        "date" to "By date|По дате",
                                        "priority" to "By priority|По приоритету",
                                        "title" to "By title|По названию",
                                    ).forEach { (mode, lbl) ->
                                        DropdownMenuItem(
                                            text = { Text(text(lbl)) },
                                            trailingIcon =
                                                if (sortMode == mode) {
                                                    { Icon(Icons.Rounded.Check, contentDescription = null) }
                                                } else null,
                                            onClick = {
                                                sortMenuOpen = false
                                                runEdit(false) {
                                                    store.patchPreferences(JSONObject().put("sortMode", mode))
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                            if (current != null) {
                                Box {
                                    IconButton(onClick = { projectMenuOpen = true }) {
                                        Icon(
                                            Icons.Rounded.MoreVert,
                                            contentDescription = text("Project actions|Действия проекта"),
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = projectMenuOpen,
                                        onDismissRequest = { projectMenuOpen = false },
                                    ) {
                                        if (!current.optBoolean("shared")) {
                                            val showDone = current.optBoolean("showCompleted")
                                            DropdownMenuItem(
                                                text = {
                                                    Text(
                                                        if (showDone) text("Hide completed|Скрыть выполненные")
                                                        else text("Show completed|Показать выполненные")
                                                    )
                                                },
                                                onClick = {
                                                    projectMenuOpen = false
                                                    runEdit(false) {
                                                        store.patchProject(
                                                            view,
                                                            JSONObject().put("showCompleted", !showDone),
                                                        )
                                                    }
                                                },
                                            )
                                        }
                                        DropdownMenuItem(
                                            text = { Text(text("Edit project|Изменить проект")) },
                                            onClick = {
                                                projectMenuOpen = false
                                                draft = current.copyJson()
                                                screen = "edit_project"
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text(text("+ Subproject|+ Подпроект")) },
                                            onClick = {
                                                projectMenuOpen = false
                                                draft = JSONObject().put("icon", "📂").put("color", "")
                                                screen = "project"
                                            },
                                        )
                                        if (online) {
                                            DropdownMenuItem(
                                                text = { Text(text("Share|Поделиться")) },
                                                onClick = {
                                                    projectMenuOpen = false
                                                    screen = "share"
                                                },
                                            )
                                        }
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text("Delete project|Удалить проект"),
                                                    color = MaterialTheme.colorScheme.error,
                                                )
                                            },
                                            onClick = {
                                                projectMenuOpen = false
                                                val delId = view
                                                view = "today"
                                                runEdit { store.deleteProject(delId) }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                state.rows("drafts").firstOrNull()?.let { task ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text("Conflict · draft|Конфликт · черновик") + " " + task.optString("title"),
                            Modifier.weight(1f),
                            maxLines = 2,
                        )
                        TextButton(onClick = { runEdit { store.keepCopy(profile, task.getString("id")) } }) {
                            Text(text("Save copy|Сохранить копию"))
                        }
                    }
                }
                if (infoBanner.isNotEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                    ) {
                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(infoBanner, Modifier.weight(1f), fontSize = 13.sp)
                            TextButton(onClick = {
                                infoBanner = ""
                                infoBannerSensitive = false
                            }) { Text("×") }
                        }
                    }
                }
                if (status.isNotEmpty()) {
                    Text(
                        status,
                        Modifier.clickable { refresh() }.padding(bottom = 6.dp),
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                when (screen) {
                    "settings" ->
                        SettingsScreen(
                            store = store,
                            state = state,
                            online = online,
                            themePref = themePref,
                            onThemeChange = onThemeChange,
                            langPref = langPref,
                            onLangChange = onLangChange,
                            secureEverywhere = secureEverywhere,
                            onSecureEverywhereChange = onSecureEverywhereChange,
                            onInfo = { msg, sensitive ->
                                infoBanner = msg
                                infoBannerSensitive = sensitive
                            },
                            onError = { status = it },
                            onImportIcs = { picker.launch(arrayOf("*/*")) },
                            onImportCalDav = { caldavOpen = true },
                            onLocal = { runEdit { store.local() } },
                            onLogout = { runEdit { store.logout() } },
                            onLogin = { host, c ->
                                runEdit {
                                    val res = store.login(host, c)
                                    res.optJSONArray("lastRecoveryCodes")?.let { arr ->
                                        val codes = (0 until arr.length()).map { arr.getString(it) }
                                        infoBanner =
                                            text("Save recovery codes:|Сохрани резервные коды:") +
                                                " " + codes.joinToString("  ")
                                        infoBannerSensitive = true
                                    }
                                    res
                                }
                            },
                            onDomainChanged = { updated ->
                                state = updated
                                infoBanner = text("Server domain verified & updated|Домен сервера проверен и обновлён")
                                infoBannerSensitive = false
                            },
                            onPrefsUpdated = { updated -> state = updated },
                        )
                    "project", "edit_project" ->
                        ProjectForm(
                            initial = draft,
                            isEdit = screen == "edit_project",
                            parentId = if (screen == "project") current?.optString("id") else null,
                            onSave = { name, icon, color ->
                                if (screen == "edit_project") {
                                    val pid = draft.getString("id")
                                    runEdit {
                                        store.patchProject(
                                            pid,
                                            JSONObject().put("name", name).put("icon", icon).put("color", color),
                                        )
                                    }
                                } else {
                                    val p =
                                        JSONObject()
                                            .put("id", uuid())
                                            .put("name", name)
                                            .put("icon", icon)
                                            .put("color", color)
                                    if (current != null) p.put("parent", view)
                                    runEdit { store.edit(profile, p, true) }
                                }
                            },
                        )
                    "share" -> {
                        var login by remember { mutableStateOf("") }
                        Field("Member login|Логин участника", login) { login = it }
                        Button(
                            onClick = {
                                runEdit {
                                    store.share(profile, view, login)
                                    store.load()
                                }
                            }
                        ) { Text(text("Share entire project|Открыть доступ ко всему проекту")) }
                    }
                    "edit" ->
                        EditTask(
                            state = state,
                            t = draft,
                            projects = projects,
                            onOpenUri = { uri ->
                                runCatching {
                                    actCtx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)))
                                }.onFailure {
                                    status = "HINA-MOB07 " + text("Cannot open link|Не удалось открыть ссылку")
                                }
                            },
                            onOpenTask = { target ->
                                draft = target
                                screen = "edit"
                            },
                            onToggleChild = { child, done ->
                                save(child.copyJson().put("done", done), closeScreen = false)
                            },
                            onDeleteChild = { child ->
                                save(child.copyJson().put("deleted", true), closeScreen = false)
                            },
                            onCreateChild = { parentTask, title ->
                                save(
                                    JSONObject()
                                        .put("id", uuid())
                                        .put("project", parentTask.optString("project"))
                                        .put("parent", parentTask.optString("id"))
                                        .put("title", title)
                                        .put("done", false)
                                        .put("priority", 4)
                                        .put("sortOrder", "n"),
                                    closeScreen = false,
                                )
                            },
                            save = { save(it) },
                        )
                    else -> {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            contentPadding = PaddingValues(top = 4.dp, bottom = 96.dp),
                        ) {
                            if (selected.isEmpty()) {
                                item {
                                    Text(
                                        text("No tasks|Нет задач"),
                                        Modifier.padding(vertical = 32.dp),
                                        color = MaterialTheme.colorScheme.outline,
                                    )
                                }
                            }
                            items(orderedSelected, key = { it.first.getString("id") }) { (t, depth) ->
                                val day = t.optString("day")
                                val late = day.isNotEmpty() && day < today.toString() && !t.optBoolean("done")
                                if (
                                    view == "today" &&
                                        query.isEmpty() &&
                                        selected.firstOrNull {
                                            (it.optString("day") < today.toString()) == late
                                        } == t
                                ) {
                                    Text(
                                        if (late) text("Overdue|Просроченные") else label("today"),
                                        fontWeight = FontWeight.Bold,
                                        color = if (late) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onBackground,
                                        modifier = Modifier.padding(vertical = 6.dp),
                                    )
                                }
                                val done = t.optBoolean("done")
                                val byName = t.optString("byName")
                                val strikeColor =
                                    if (done && byName.isNotEmpty())
                                        listOf(
                                            Color(0xff9372df),
                                            Color(0xffcd6d40),
                                            Color(0xff368b7a),
                                            Color(0xff527dbb),
                                        )[byName.hashCode().and(3)]
                                    else MaterialTheme.colorScheme.onSurface
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    modifier =
                                        Modifier.fillMaxWidth()
                                            .padding(start = (depth * 20).dp)
                                            .clickable {
                                                draft = t
                                                screen = "edit"
                                            },
                                ) {
                                    Row(
                                        Modifier.padding(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Checkbox(
                                            done,
                                            { save(t.copyJson().put("done", it), closeScreen = false) },
                                            enabled = view != "trash" && !(done && t.optBoolean("daily")),
                                            colors =
                                                CheckboxDefaults.colors(
                                                    uncheckedColor =
                                                        when (t.optInt("priority")) {
                                                            1 -> Color(0xffd9383a)
                                                            2 -> Color(0xffec9031)
                                                            3 -> Color(0xff3973ba)
                                                            else -> MaterialTheme.colorScheme.outline
                                                        }
                                                ),
                                        )
                                        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                parseColorHex(t.optString("color"))?.let { col ->
                                                    Box(
                                                        Modifier.size(8.dp)
                                                            .background(col, CircleShape)
                                                    )
                                                    Spacer(Modifier.width(6.dp))
                                                }
                                                Text(
                                                    t.optString("title"),
                                                    color = strikeColor,
                                                    fontWeight = FontWeight.Medium,
                                                    textDecoration =
                                                        if (done) TextDecoration.LineThrough else null,
                                                    modifier = Modifier.weight(1f, fill = false),
                                                )
                                                if (done && byName.isNotEmpty()) {
                                                    Spacer(Modifier.width(6.dp))
                                                    Surface(color = strikeColor, shape = CircleShape) {
                                                        Text(
                                                            initials(byName),
                                                            color = Color.White,
                                                            fontSize = 10.sp,
                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                                        )
                                                    }
                                                }
                                            }
                                            val projName =
                                                projects
                                                    .find { it["id"] == t["project"] }
                                                    ?.let {
                                                        if (isHidden(it)) "" else "${it.optString("icon")} ${it.optString("name")}"
                                                    }
                                                    .orEmpty()
                                            val missedBadge =
                                                if (late && t.optBoolean("daily"))
                                                    " ×" + missedCount(t, today)
                                                else ""
                                            val tagsStr = taskTags(t).joinToString(" ") { "#$it" }
                                            val kids = childTasks(state, t.optString("id"))
                                            val kidsBadge =
                                                if (kids.isNotEmpty()) "${kids.count { it.optBoolean("done") }}/${kids.size}"
                                                else null
                                            val parentLabel =
                                                if (isFlatView && t.optString("parent").isNotEmpty())
                                                    tasks.find { it.optString("id") == t.optString("parent") }
                                                        ?.optString("title")
                                                        ?.let { "↳ $it" }
                                                else null
                                            val extras =
                                                listOfNotNull(
                                                    if (t.optString("url").isNotBlank()) "🔗" else null,
                                                    if (t.optString("fileUrl").isNotBlank()) "📁" else null,
                                                    t.rows("images").takeIf { it.isNotEmpty() }?.let { "🖼${it.size}" },
                                                    t.rows("comments").takeIf { it.isNotEmpty() }?.let { "💬${it.size}" },
                                                    kidsBadge,
                                                ).joinToString(" ")
                                            val sub =
                                                listOf(day + missedBadge, t.optString("time"), projName, parentLabel.orEmpty(), tagsStr, extras)
                                                    .filter { it.isNotBlank() }
                                                    .joinToString(" · ")
                                            if (sub.isNotEmpty()) {
                                                Text(
                                                    sub,
                                                    color =
                                                        if (late) MaterialTheme.colorScheme.error
                                                        else MaterialTheme.colorScheme.outline,
                                                    fontSize = 12.sp,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (isTablet) {
        PermanentNavigationDrawer(drawerContent = drawerContent, content = mainScaffold)
    } else {
        ModalNavigationDrawer(drawerState = drawerState, drawerContent = drawerContent, content = mainScaffold)
    }
}

@Composable
private fun ProjectForm(
    initial: JSONObject,
    isEdit: Boolean,
    parentId: String?,
    onSave: (String, String, String) -> Unit,
) {
    var name by remember { mutableStateOf(initial.optString("name")) }
    var icon by remember { mutableStateOf(initial.optString("icon", "📂").ifBlank { "📂" }) }
    var color by remember { mutableStateOf(initial.optString("color")) }
    var group by remember { mutableStateOf("💻") }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            if (isEdit) text("Edit project|Изменить проект")
            else if (parentId != null) text("New subproject|Новый подпроект")
            else text("New project|Новый проект"),
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
        )
        Field("Project name|Название проекта", name) { name = it }
        Field("Emoji|Эмодзи", icon) { icon = it }
        Strip {
            emojiCatalog.keys.forEach { g ->
                FilterChip(group == g, { group = g }, { Text(g) })
            }
        }
        Strip {
            emojiCatalog[group].orEmpty().forEach { em ->
                FilterChip(icon == em, { icon = em }, { Text(em, fontSize = 18.sp) })
            }
        }
        Strip {
            colorSwatches.forEach { hex ->
                val c = parseColorHex(hex) ?: MaterialTheme.colorScheme.surfaceVariant
                Box(
                    Modifier.size(28.dp)
                        .background(c, CircleShape)
                        .border(
                            if (color == hex) 3.dp else 1.dp,
                            if (color == hex) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                            CircleShape,
                        )
                        .clickable { color = hex }
                )
            }
        }
        Button(
            enabled = name.isNotBlank() && name.trim() !in listOf("inbox", "date"),
            onClick = { onSave(name.trim(), icon.ifBlank { "📂" }, color) },
        ) { Text(text("Save|Сохранить")) }
    }
}

@Composable
private fun SettingsScreen(
    store: Store,
    state: JSONObject,
    online: Boolean,
    themePref: String,
    onThemeChange: (String) -> Unit,
    langPref: String,
    onLangChange: (String) -> Unit,
    secureEverywhere: Boolean,
    onSecureEverywhereChange: (Boolean) -> Unit,
    onInfo: (String, Boolean) -> Unit,
    onError: (String) -> Unit,
    onImportIcs: () -> Unit,
    onImportCalDav: () -> Unit,
    onLocal: () -> Unit,
    onLogout: () -> Unit,
    onLogin: (String, JSONObject) -> Unit,
    onDomainChanged: (JSONObject) -> Unit,
    onPrefsUpdated: (JSONObject) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("hina_prefs", Context.MODE_PRIVATE) }
    var pushMode by remember { mutableStateOf(prefs.getString("push_mode", "periodic") ?: "periodic") }
    var host by remember { mutableStateOf(state.optString("host", "https://")) }
    var name by remember { mutableStateOf(state.optString("login")) }
    var pw by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var recovery by remember { mutableStateOf("") }
    var invite by remember { mutableStateOf("") }
    var tokName by remember { mutableStateOf("n8n") }
    var tokNeverExpires by remember { mutableStateOf(false) }
    var sessions by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var grants by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var remCodes by remember { mutableStateOf(0) }
    val secret = remember { newSeed() }

    LaunchedEffect(online) {
        if (online) {
            withContext(Dispatchers.IO) {
                runCatching { store.listSessions() }.getOrNull()?.let { s ->
                    sessions = s.rows("sessions")
                    remCodes = s.optInt("recoveryCodesRemaining", 0)
                }
                runCatching { store.listGrants() }.getOrNull()?.let { g ->
                    grants = g.rows("grants")
                }
            }
        }
    }

    Column(
        Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text("Appearance & Language|Тема и язык"), fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Strip {
            listOf("auto" to "System|Системная", "light" to "Light|Светлая", "dark" to "Dark|Тёмная").forEach { (k, lbl) ->
                FilterChip(themePref == k, { onThemeChange(k) }, { Text(text(lbl)) })
            }
        }
        Strip {
            listOf("auto" to "Auto|Авто", "en" to "English|English", "ru" to "Русский|Русский").forEach { (k, lbl) ->
                FilterChip(langPref == k, { onLangChange(k) }, { Text(text(lbl)) })
            }
        }
        Text(text("Screen privacy|Приватность экрана"), fontWeight = FontWeight.Medium, fontSize = 14.sp)
        Strip {
            FilterChip(
                selected = !secureEverywhere,
                onClick = { onSecureEverywhereChange(false) },
                label = { Text(text("Sensitive screens only|Только важные экраны")) },
            )
            FilterChip(
                selected = secureEverywhere,
                onClick = { onSecureEverywhereChange(true) },
                label = { Text(text("Hide everywhere|Скрывать везде")) },
            )
        }

        HorizontalDivider()
        Text(text("Notifications transport|Транспорт уведомлений"), fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Strip {
            listOf(
                "fcm" to "Firebase (FCM)",
                "unifiedpush" to "UnifiedPush / ntfy",
                "direct" to "DirectSync",
                "periodic" to "Periodic",
            ).forEach { (mode, lbl) ->
                FilterChip(
                    selected = pushMode == mode,
                    onClick = {
                        pushMode = mode
                        PushManager.applyTransport(context.applicationContext, mode)
                    },
                    label = { Text(lbl) },
                )
            }
        }

        HorizontalDivider()
        Text(text("Server & Account|Сервер и аккаунт"), fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Field("HTTPS", host) { host = it }
        Field("Login|Логин", name) { name = it }
        Field("Password|Пароль", pw, true) { pw = it }
        Field("TOTP", code) { code = it }
        Field("Recovery code (optional)|Резервный код (опционально)", recovery) { recovery = it }
        Field("Invitation for new account|Приглашение (только регистрация)", invite, true) { invite = it }
        if (invite.isNotEmpty()) {
            Text(text("Add key to 2FA app|Добавь ключ в 2FA") + "\n$secret", fontSize = 13.sp)
        }
        Strip {
            Button(
                onClick = {
                    val c = JSONObject().put("login", name.trim()).put("password", pw).put("code", code)
                    if (recovery.isNotBlank()) c.put("recoveryCode", recovery.trim())
                    if (invite.isNotBlank()) c.put("invite", invite.trim()).put("secret", secret)
                    onLogin(host.trim(), c)
                }
            ) { Text(text("Connect|Подключиться")) }
            if (online) {
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            try {
                                val updated = withContext(Dispatchers.IO) { store.changeServerDomain(host) }
                                onDomainChanged(updated)
                            } catch (e: Exception) {
                                onError(e.message ?: "HINA-MOB02")
                            }
                        }
                    }
                ) { Text(text("Change domain|Сменить домен")) }
            }
        }

        if (online) {
            Strip {
                TextButton(onClick = {
                    PushManager.applyTransport(context.applicationContext, "periodic")
                    onLogout()
                }) { Text(text("Sign out|Выйти")) }
                TextButton(onClick = {
                    PushManager.applyTransport(context.applicationContext, "periodic")
                    onLocal()
                }) { Text(text("Local profile|Локальный профиль")) }
            }

            HorizontalDivider()
            Text(
                text("Active sessions|Активные устройства") + " (2FA codes: $remCodes)",
                fontWeight = FontWeight.Bold,
            )
            sessions.forEach { s ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${s.optString("label")} ${if (s.optBoolean("current")) "(current)" else ""}",
                        Modifier.weight(1f),
                        fontSize = 13.sp,
                    )
                    TextButton(
                        onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) { runCatching { store.revokeSession(s.getString("id")) } }
                                sessions = sessions.filterNot { it.getString("id") == s.getString("id") }
                            }
                        }
                    ) { Text(text("Revoke|Отозвать")) }
                }
            }

            HorizontalDivider()
            Text(text("Integration tokens (n8n / MCP)|Токены интеграций (n8n / MCP)"), fontWeight = FontWeight.Bold)
            Field("Token name|Название токена", tokName) { tokName = it }
            FilterChip(
                selected = tokNeverExpires,
                onClick = { tokNeverExpires = !tokNeverExpires },
                label = { Text(text("No expiration|Без срока")) },
            )
            Strip {
                Button(
                    onClick = {
                        scope.launch {
                            try {
                                val res = withContext(Dispatchers.IO) { store.createGrant("api", tokName, tokNeverExpires) }
                                onInfo("API token: " + res.getString("token"), true)
                                grants = withContext(Dispatchers.IO) { store.listGrants().rows("grants") }
                            } catch (e: Exception) {
                                onError(e.message ?: "Error")
                            }
                        }
                    }
                ) { Text("+ API") }
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            try {
                                val res = withContext(Dispatchers.IO) { store.createGrant("mcp", tokName, tokNeverExpires) }
                                onInfo("MCP token: " + res.getString("token"), true)
                                grants = withContext(Dispatchers.IO) { store.listGrants().rows("grants") }
                            } catch (e: Exception) {
                                onError(e.message ?: "Error")
                            }
                        }
                    }
                ) { Text("+ MCP") }
            }
            grants.forEach { g ->
                val expLabel =
                    if (g.isNull("expires") || g.optString("expires").isBlank()) {
                        text("No expiration|Без срока")
                    } else {
                        g.optString("expires").take(10)
                    }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${g.optString("name")} [${g.optString("kind")}] · $expLabel",
                        Modifier.weight(1f),
                        fontSize = 13.sp,
                    )
                    TextButton(
                        onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) { runCatching { store.revokeGrant(g.getString("id")) } }
                                grants = grants.filterNot { it.getString("id") == g.getString("id") }
                            }
                        }
                    ) { Text(text("Revoke|Отозвать")) }
                }
            }
        }

        HorizontalDivider()
        Strip {
            TextButton(onClick = onImportIcs) { Text(text("Import ICS file|Импорт ICS-файла")) }
            TextButton(onClick = onImportCalDav) { Text(text("Import from CalDAV|Импорт из CalDAV")) }
        }
        Spacer(Modifier.height(48.dp))
    }
}

@Composable
private fun EditTask(
    state: JSONObject,
    t: JSONObject,
    projects: List<JSONObject>,
    onOpenUri: (String) -> Unit,
    onOpenTask: (JSONObject) -> Unit,
    onToggleChild: (JSONObject, Boolean) -> Unit,
    onDeleteChild: (JSONObject) -> Unit,
    onCreateChild: (JSONObject, String) -> Unit,
    save: (JSONObject) -> Unit,
) {
    var b by remember(t.optString("id")) { mutableStateOf(t.copyJson()) }
    var mdPreview by remember { mutableStateOf(false) }
    var newComment by remember { mutableStateOf("") }
    fun set(k: String, v: Any) {
        b = b.copyJson().put(k, v)
    }

    val rec = b.optJSONObject("recurrence")
    var recInterval by remember { mutableStateOf((rec?.optInt("interval", 1) ?: 1).toString()) }
    var recEnd by remember { mutableStateOf(rec?.optString("endDate").orEmpty()) }
    var recMax by remember { mutableStateOf(if (rec?.has("maxCount") == true) rec.optInt("maxCount").toString() else "") }

    Column(
        Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Field("Title|Задача", b.optString("title")) { set("title", it) }
        Strip {
            projects.forEach { p ->
                FilterChip(
                    b["project"] == p["id"],
                    { set("project", p["id"]) },
                    { Text(label(p.getString("name"))) },
                )
            }
        }
        Field("YYYY-MM-DD|ГГГГ-ММ-ДД", b.optString("day")) { set("day", it) }
        Strip {
            listOf("inbox", "today", "tomorrow").forEachIndexed { i, d ->
                TextButton(
                    onClick = {
                        set("day", if (i == 0) "" else LocalDate.now().plusDays((i - 1).toLong()).toString())
                    }
                ) { Text(if (i == 0) text("No date|Без даты") else label(d)) }
            }
        }
        Field("Time HH:mm|Время ЧЧ:ММ", b.optString("time")) { set("time", it) }

        val total = b.optString("offset").toIntOrNull()
        var days by remember { mutableStateOf(total?.div(1440)?.toString().orEmpty()) }
        var hrs by remember { mutableStateOf(total?.div(60)?.rem(24)?.toString().orEmpty()) }
        var mins by remember { mutableStateOf(total?.rem(60)?.toString().orEmpty()) }
        fun updateOffset() {
            set(
                "offset",
                if (days + hrs + mins == "") ""
                else ((days.toIntOrNull() ?: 0) * 1440 + (hrs.toIntOrNull() ?: 0) * 60 + (mins.toIntOrNull() ?: 0)).toString(),
            )
        }
        Text(text("Remind me before|Напомнить за"))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.weight(1f)) {
                Field("Days|Дни", days) { if (it.isEmpty() || (it.toIntOrNull() ?: -1) in 0..3649) { days = it; updateOffset() } }
            }
            Box(Modifier.weight(1f)) {
                Field("Hours|Часы", hrs) { if (it.isEmpty() || (it.toIntOrNull() ?: -1) in 0..23) { hrs = it; updateOffset() } }
            }
            Box(Modifier.weight(1f)) {
                Field("Min|Мин", mins) { if (it.isEmpty() || (it.toIntOrNull() ?: -1) in 0..59) { mins = it; updateOffset() } }
            }
        }

        // Priority & Color swatches
        Strip {
            (1..4).forEach { i ->
                FilterChip(b.optInt("priority", 4) == i, { set("priority", i) }, { Text("P$i") })
            }
        }
        Strip {
            colorSwatches.forEach { hex ->
                val c = parseColorHex(hex) ?: MaterialTheme.colorScheme.surfaceVariant
                Box(
                    Modifier.size(26.dp)
                        .background(c, CircleShape)
                        .border(
                            if (b.optString("color") == hex) 3.dp else 1.dp,
                            if (b.optString("color") == hex) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                            CircleShape,
                        )
                        .clickable { set("color", hex) }
                )
            }
        }

        // Full Recurrence
        val activeFreq = if (b.optBoolean("daily")) b.optJSONObject("recurrence")?.optString("freq")?.ifBlank { null } ?: b.optString("repeat").ifBlank { "daily" } else ""
        Strip {
            listOf("" to "Once|Один раз", "daily" to "Daily|Ежедневно", "weekly" to "Weekly|Еженедельно", "monthly" to "Monthly|Ежемесячно", "yearly" to "Yearly|Ежегодно").forEach { (period, caption) ->
                FilterChip(
                    activeFreq == period,
                    {
                        set("repeat", period)
                        set("daily", period != "")
                        if (period == "") {
                            b = b.copyJson().apply { remove("recurrence") }
                        } else {
                            val r = b.optJSONObject("recurrence")?.copyJson() ?: JSONObject().put("mode", "scheduled").put("interval", 1)
                            r.put("freq", period)
                            set("recurrence", r)
                        }
                    },
                    { Text(text(caption)) },
                )
            }
        }
        if (activeFreq.isNotEmpty()) {
            val curRec = b.optJSONObject("recurrence") ?: JSONObject().put("mode", "scheduled").put("freq", activeFreq).put("interval", 1)
            val mode = curRec.optString("mode", "scheduled")
            Strip {
                FilterChip(mode == "scheduled", { set("recurrence", curRec.copyJson().put("mode", "scheduled")) }, { Text(text("Scheduled|По расписанию")) })
                FilterChip(mode == "after_completion", { set("recurrence", curRec.copyJson().put("mode", "after_completion")) }, { Text(text("After completion|После выполнения")) })
            }
            if (activeFreq == "weekly") {
                val chosen = (0 until (curRec.optJSONArray("byWeekday")?.length() ?: 0)).map { curRec.getJSONArray("byWeekday").getString(it) }.toSet()
                Strip {
                    weekdays.forEach { wd ->
                        FilterChip(
                            wd in chosen,
                            {
                                val nextSet = if (wd in chosen) chosen - wd else chosen + wd
                                set("recurrence", curRec.copyJson().put("byWeekday", JSONArray(nextSet.toList())))
                            },
                            { Text(wd) },
                        )
                    }
                }
            }
            if (activeFreq == "monthly") {
                val mm = curRec.optString("monthlyMode", "day_of_month")
                Strip {
                    FilterChip(mm == "day_of_month", { set("recurrence", curRec.copyJson().put("monthlyMode", "day_of_month")) }, { Text(text("Day of month|Число месяца")) })
                    FilterChip(mm == "last_day", { set("recurrence", curRec.copyJson().put("monthlyMode", "last_day")) }, { Text(text("Last day|Последний день")) })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.weight(1f)) { Field("Every N|Каждые N", recInterval) { recInterval = it } }
                Box(Modifier.weight(1f)) { Field("End YYYY-MM-DD|До даты", recEnd) { recEnd = it } }
                Box(Modifier.weight(1f)) { Field("Max|Макс", recMax) { recMax = it } }
            }
        }

        // Parent link when editing a subtask
        val parentTaskId = b.optString("parent")
        if (parentTaskId.isNotEmpty()) {
            state.rows("tasks").firstOrNull { it.optString("id") == parentTaskId }?.let { par ->
                TextButton(onClick = { onOpenTask(par) }) {
                    Text("← ${par.optString("title")}")
                }
            }
        }

        // Full-fledged child tasks
        var child by remember { mutableStateOf("") }
        val children = childTasks(state, b.optString("id"))
        Text(text("Subtasks|Подзадачи"), fontWeight = FontWeight.Medium)
        children.forEach { item ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    item.optBoolean("done"),
                    { done -> onToggleChild(item, done) },
                )
                Text(
                    buildString {
                        append(item.optString("title"))
                        if (item.optString("day").isNotEmpty()) append(" · ${item.optString("day")}")
                    },
                    Modifier.weight(1f).clickable { onOpenTask(item) },
                )
                TextButton({ onDeleteChild(item) }) { Text("×") }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { Field("Subtask|Подзадача", child) { child = it.take(2000) } }
            TextButton(
                {
                    onCreateChild(b, child.trim())
                    child = ""
                },
                enabled = child.isNotBlank() && b.optString("id").isNotEmpty(),
            ) { Text("+") }
        }

        // Markdown Description with Preview toggle
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text("Description (Markdown)|Описание (Markdown)"), Modifier.weight(1f), fontWeight = FontWeight.Medium)
            TextButton(onClick = { mdPreview = !mdPreview }) {
                Text(if (mdPreview) text("Edit|Редактировать") else text("Preview|Просмотр"))
            }
        }
        if (mdPreview) {
            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    b.optString("description").lines().forEach { line ->
                        when {
                            line.startsWith("# ") -> Text(line.removePrefix("# "), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            line.startsWith("## ") -> Text(line.removePrefix("## "), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            line.startsWith("- [x] ") -> Text("☑ " + line.removePrefix("- [x] "), textDecoration = TextDecoration.LineThrough)
                            line.startsWith("- [ ] ") -> Text("☐ " + line.removePrefix("- [ ] "))
                            line.startsWith("- ") -> Text("• " + line.removePrefix("- "))
                            else -> Text(line)
                        }
                    }
                }
            }
        } else {
            Field("Description|Описание", b.optString("description"), lines = 3) { set("description", it) }
        }

        Field("Tags|Теги", taskTags(b).joinToString(", ")) { set("tags", it) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { Field("URL", b.optString("url")) { set("url", it) } }
            if (b.optString("url").startsWith("http")) {
                TextButton(onClick = { onOpenUri(b.optString("url")) }) { Text(text("Open|Открыть")) }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { Field("File / SMB / NFS|Файл / SMB / NFS", b.optString("fileUrl")) { set("fileUrl", it) } }
            if (b.optString("fileUrl").isNotBlank()) {
                TextButton(onClick = { onOpenUri(b.optString("fileUrl")) }) { Text(text("Open|Открыть")) }
            }
        }

        Images(state, b) { set("images", it) }

        // Comments
        Text(text("Comments|Комментарии"), fontWeight = FontWeight.Medium)
        b.rows("comments").forEach { c ->
            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(8.dp)) {
                    Text("${c.optString("author")} · ${c.optString("created")}", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                    Text(c.optString("text"), fontSize = 14.sp)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { Field("Add comment…|Добавить комментарий…", newComment) { newComment = it } }
            TextButton(
                enabled = newComment.isNotBlank(),
                onClick = {
                    val cur = b.rows("comments") + JSONObject().put("id", uuid()).put("author", state.optString("login")).put("text", newComment.trim()).put("created", Instant.now().toString())
                    set("comments", JSONArray(cur))
                    newComment = ""
                },
            ) { Text("+") }
        }

        val enabled =
            b.optString("title").isNotBlank() &&
                (b.optString("day") == "" || b.optString("day").realDate() != null) &&
                (!b.optBoolean("daily") || b.optString("day") != "") &&
                (b.optString("time") == "" || runCatching { LocalTime.parse(b.optString("time")) }.isSuccess)
        Strip {
            Button(
                onClick = {
                    val out = b.copyJson()
                    if (out.optBoolean("daily")) {
                        val r = out.optJSONObject("recurrence")?.copyJson() ?: JSONObject().put("mode", "scheduled").put("freq", out.optString("repeat").ifBlank { "daily" })
                        r.put("interval", (recInterval.toIntOrNull() ?: 1).coerceIn(1, 365))
                        if (recEnd.realDate() != null) r.put("endDate", recEnd.trim()) else r.remove("endDate")
                        recMax.toIntOrNull()?.takeIf { it > 0 }?.let { r.put("maxCount", it) } ?: r.remove("maxCount")
                        out.put("recurrence", r)
                    }
                    if (t.optString("day") != out.optString("day") || t.optString("repeat") != out.optString("repeat")) {
                        out.put("anchorDay", out.optString("day").realDate()?.dayOfMonth ?: 1)
                    }
                    save(out)
                },
                enabled = enabled,
            ) { Text(text("Save|Сохранить")) }
            if (t.has("title")) {
                TextButton(onClick = { save(t.copyJson().put("deleted", !t.optBoolean("deleted"))) }) {
                    Text(if (t.optBoolean("deleted")) text("Restore|Вернуть") else label("trash"))
                }
            }
        }
        Spacer(Modifier.height(48.dp))
    }
}
