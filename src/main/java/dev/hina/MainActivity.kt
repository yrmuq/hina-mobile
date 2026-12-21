package dev.hina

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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.*
import java.util.Locale
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        planSync(this)
        if (android.os.Build.VERSION.SDK_INT >= 33)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 10)
        setContent {
            val dark = isSystemInDarkTheme()
            MaterialTheme(
                colorScheme =
                    if (dark) darkColorScheme(primary = Color(0xffbeb5ff))
                    else
                        lightColorScheme(
                            primary = Color(0xff5846bd),
                            background = Color(0xfff8f8fc),
                            surface = Color.White,
                        )
            ) {
                Planner()
            }
        }
    }
}

private fun String.realDate() = runCatching { LocalDate.parse(this) }.getOrNull()

private val tabs = listOf("inbox", "today", "tomorrow", "next", "recurring", "completed", "trash")

fun text(s: String): String {
    val parts = s.split('|')
    return if (Locale.getDefault().language == "ru") parts.last() else parts.first()
}

private fun label(s: String) =
    text(
        when (s) {
            "inbox" -> "Inbox|Входящие"
            "today" -> "Today|Сегодня"
            "tomorrow" -> "Tomorrow|Завтра"
            "next" -> "Next|Далее"
            "recurring" -> "Recurring|Повторяющиеся"
            "completed" -> "Completed|Выполнено"
            "trash" -> "Trash|Корзина"
            "date" -> "By date|По дате"
            else -> s
        }
    )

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
        shape = RoundedCornerShape(15.dp),
    )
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

@Composable
private fun Planner() {
    val ctx = LocalContext.current.applicationContext
    val store = remember { Store(ctx) }
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf(JSONObject()) }
    var screen by remember { mutableStateOf("list") }
    var view by remember { mutableStateOf("today") }
    var query by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf(JSONObject()) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var today by remember { mutableStateOf(LocalDate.now()) }
    val profile = state.optString("id")
    val online = profile.isNotEmpty() && profile != "local"
    val projects = state.rows("projects")
    val tasks = state.rows("tasks")
    fun bound(name: String) =
        projects.firstOrNull { it.optString("name") == name }?.optString("id").orEmpty()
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
                    if (e.message == "HTTP 401")
                        text("Session expired. Sign in again.|Сессия истекла. Войди снова.")
                    else if (e.message == "HTTP 409")
                        text("Conflict · local draft kept|Конфликт · локальная версия сохранена")
                    else
                        text("Offline · retry|Нет связи · повторить") +
                            " " +
                            (e.message?.takeIf { it.startsWith("HTTP") } ?: "")
            } finally {
                busy = false
            }
        }
    }
    fun runEdit(action: suspend () -> JSONObject) {
        scope.launch {
            try {
                state = withContext(Dispatchers.IO) { action() }
                screen = "list"
                status = ""
                if (state.optString("id") != "local") refresh()
            } catch (e: Exception) {
                status =
                    e.message?.takeIf { it.startsWith("HTTP") }
                        ?: text("Check input or connection|Проверь данные и подключение")
            }
        }
    }
    fun save(b: JSONObject) {
        val item = b.copyJson()
        val p = item.optString("project")
        val dated = item.optString("day").isNotBlank()
        if (p == bound("inbox") && dated) item.put("project", bound("date"))
        if (p == bound("date") && !dated) item.put("project", bound("inbox"))
        runEdit { store.edit(profile, item).also { schedule(ctx, profile, item) } }
    }
    LaunchedEffect(Unit) {
        state = withContext(Dispatchers.IO) { store.load() }
        while (true) {
            today = LocalDate.now()
            if (state.optString("id") != "local" && screen == "list") refresh()
            delay(30000)
        }
    }
    BackHandler(enabled = screen != "list") {
        screen = "list"
        status = ""
    }
    var preview by remember { mutableStateOf<Preview?>(null) }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null)
                scope.launch {
                    try {
                        preview =
                            withContext(Dispatchers.IO) {
                                require(uri.scheme == "content")
                                ctx.contentResolver.openInputStream(uri)!!.bufferedReader().use { r
                                    ->
                                    val b = StringBuilder()
                                    val buffer = CharArray(4096)
                                    while (true) {
                                        val n = r.read(buffer)
                                        if (n < 0) break
                                        b.append(buffer, 0, n)
                                        require(b.length <= 2000000)
                                    }
                                    parseCalendar(b.toString())
                                }
                            }
                    } catch (e: Exception) {
                        status = text("Cannot import this file|Не удалось импортировать файл")
                    }
                }
        }
    preview?.let { p ->
        AlertDialog(
            onDismissRequest = { preview = null },
            title = { Text("ICS · " + p.tasks.size) },
            text = {
                Text(
                    text(
                        "Only dates, titles, descriptions, URLs, completion and simple daily repeats will be imported. Times and alarms are omitted. Skipped items|Импортируются даты, названия, описания, ссылки, выполнение и простые ежедневные повторы. Время и напоминания пропускаются. Пропущено записей"
                    ) + " " + p.skipped
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        preview = null
                        runEdit { store.importCalendar(profile, p.tasks) }
                    }
                ) {
                    Text(text("Import|Импортировать"))
                }
            },
            dismissButton = {
                TextButton(onClick = { preview = null }) { Text(text("Cancel|Отмена")) }
            },
        )
    }
    val selected =
        tasks
            .filter { t ->
                val day = t.optString("day")
                val done = t.optBoolean("done")
                val match =
                    when {
                        view == "trash" -> t.optBoolean("deleted")
                        t.optBoolean("deleted") -> false
                        query.isNotBlank() ->
                            listOf("title", "description", "tags").any {
                                t.optString(it).contains(query, true)
                            }
                        view == "completed" -> done
                        done ->
                            current?.optBoolean("shared") == true &&
                                t.optString("project") == view &&
                                !t.optBoolean("daily")
                        view == "inbox" -> t.optString("project") == bound("inbox")
                        view == "today" -> day != "" && day <= today.toString()
                        view == "tomorrow" -> day == today.plusDays(1).toString()
                        view == "next" -> day > today.toString()
                        view == "recurring" -> t.optBoolean("daily")
                        else -> t.optString("project") == view
                    }
                match
            }
            .sortedWith(compareBy({ it.optString("day") }, { it.optInt("priority", 4) }))
    Scaffold(
        floatingActionButton = {
            if (screen == "list" && bound("inbox") != "")
                FloatingActionButton(
                    onClick = {
                        val d =
                            when (view) {
                                "today" -> today.toString()
                                "tomorrow",
                                "next" -> today.plusDays(1).toString()
                                else -> ""
                            }
                        draft =
                            JSONObject()
                                .put("id", uuid())
                                .put("day", d)
                                .put(
                                    "project",
                                    current?.getString("id")
                                        ?: bound(if (d == "") "inbox" else "date"),
                                )
                        screen = "edit"
                    },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    shape = CircleShape,
                ) {
                    Text("+", fontSize = 30.sp)
                }
        }
    ) { pad ->
        Column(Modifier.padding(pad).imePadding().padding(horizontal = 18.dp).fillMaxSize()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (screen == "list") "Hina" else "‹  Hina",
                    Modifier.clickable {
                            screen = "list"
                            status = ""
                        }
                        .padding(vertical = 14.dp),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 20.sp,
                )
                Spacer(Modifier.weight(1f))
                if (online)
                    TextButton(onClick = { refresh() }, enabled = !busy) {
                        Text(if (busy) "…" else "↻  " + state.rows("pending").size)
                    }
                TextButton(onClick = { screen = "account" }) {
                    Text(state.optString("login", text("Connect|Подключить")))
                }
            }
            state.rows("drafts").firstOrNull()?.let { task ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text("Conflict · draft|Конфликт · черновик") +
                            " " +
                            task.optString("title"),
                        Modifier.weight(1f),
                        maxLines = 2,
                    )
                    TextButton(
                        onClick = { runEdit { store.keepCopy(profile, task.getString("id")) } }
                    ) {
                        Text(text("Save private copy|Сохранить личную копию"))
                    }
                }
            }
            if (status != "")
                Text(
                    status,
                    Modifier.clickable { refresh() },
                    color = MaterialTheme.colorScheme.error,
                )
            when (screen) {
                "account" ->
                    Account(
                        online,
                        { runEdit { store.local() } },
                        { runEdit { store.logout() } },
                        { host, c -> runEdit { store.login(host, c) } },
                    )
                "project" -> {
                    var icon by remember { mutableStateOf("📂") }
                    var name by remember { mutableStateOf("") }
                    Field("Emoji|Эмодзи", icon) { icon = it }
                    Field("Project|Проект", name) { name = it }
                    Button(
                        enabled = name.isNotBlank() && name.trim() !in listOf("inbox", "date"),
                        onClick = {
                            val p =
                                JSONObject()
                                    .put("id", uuid())
                                    .put("name", name.trim())
                                    .put("icon", icon)
                            if (current != null) p.put("parent", view)
                            runEdit { store.edit(profile, p, true) }
                        },
                    ) {
                        Text(
                            text(
                                if (current == null) "Create|Создать"
                                else "Create subproject|Создать подпроект"
                            )
                        )
                    }
                }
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
                    ) {
                        Text(text("Share entire project|Открыть доступ ко всему проекту"))
                    }
                }
                "edit" -> Edit(state, draft, projects, ::save)
                else -> {
                    Strip {
                        tabs.forEach { item ->
                            FilterChip(
                                view == item,
                                {
                                    view = item
                                    query = ""
                                },
                                { Text(label(item)) },
                            )
                        }
                    }
                    Strip {
                        projects
                            .filter { it.optString("name") !in listOf("inbox", "date") }
                            .forEach { p ->
                                val id = p.getString("id")
                                AssistChip(
                                    {
                                        view = id
                                        query = ""
                                    },
                                    { Text(p.optString("icon") + " " + p.getString("name")) },
                                )
                            }
                        TextButton(onClick = { screen = "project" }) {
                            Text(text("+ Project|+ Проект"))
                        }
                        TextButton(onClick = { picker.launch(arrayOf("*/*")) }) { Text("ICS") }
                        if (online && current != null)
                            TextButton(onClick = { screen = "share" }) {
                                Text(text("Share|Поделиться"))
                            }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            current?.optString("name") ?: label(view),
                            Modifier.weight(1f),
                            fontSize = 32.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(selected.size.toString(), color = MaterialTheme.colorScheme.primary)
                    }
                    Field("Search all tasks|Поиск по задачам", query) { query = it }
                    Spacer(Modifier.height(12.dp))
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        contentPadding = PaddingValues(bottom = 96.dp),
                    ) {
                        if (selected.isEmpty())
                            item {
                                Text(
                                    text("No tasks|Нет задач"),
                                    Modifier.padding(vertical = 32.dp),
                                    color = MaterialTheme.colorScheme.outline,
                                )
                            }
                        items(selected, key = { it.getString("id") }) { t ->
                            val day = t.optString("day")
                            val late = day != "" && day < today.toString() && !t.optBoolean("done")
                            if (
                                view == "today" &&
                                    query == "" &&
                                    selected.firstOrNull {
                                        (it.optString("day") < today.toString()) == late
                                    } == t
                            )
                                Text(
                                    if (late) text("Overdue|Просроченные") else label("today"),
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(vertical = 8.dp),
                                )
                            val done = t.optBoolean("done")
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                modifier =
                                    Modifier.fillMaxWidth().clickable {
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
                                        { save(t.copyJson().put("done", it)) },
                                        enabled =
                                            view != "trash" && !(done && t.optBoolean("daily")),
                                        colors =
                                            CheckboxDefaults.colors(
                                                uncheckedColor =
                                                    when (t.optInt("priority")) {
                                                        1 -> Color.Red
                                                        2 -> Color(0xffec9031)
                                                        3 -> Color(0xff3973ba)
                                                        else -> MaterialTheme.colorScheme.outline
                                                    }
                                            ),
                                    )
                                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                                        Text(
                                            t.optString("title"),
                                            color =
                                                if (done && t.has("byName"))
                                                    listOf(
                                                        Color(0xff9372df),
                                                        Color(0xffcd6d40),
                                                        Color(0xff368b7a),
                                                        Color(0xff527dbb),
                                                    )[t.optString("byName").hashCode().and(3)]
                                                else MaterialTheme.colorScheme.onSurface,
                                            fontWeight = FontWeight.Medium,
                                            textDecoration =
                                                if (done) TextDecoration.LineThrough else null,
                                        )
                                        val name =
                                            projects
                                                .find { it["id"] == t["project"] }
                                                ?.optString("name")
                                                .orEmpty()
                                        val count =
                                            if (late && t.optBoolean("daily"))
                                                " ×" +
                                                    missed(
                                                        LocalDate.parse(day),
                                                        today,
                                                        t.optString("repeat"),
                                                        t.optInt(
                                                            "anchorDay",
                                                            LocalDate.parse(day).dayOfMonth,
                                                        ),
                                                    )
                                            else ""
                                        val sub =
                                            listOf(
                                                    if (done) t.optString("byName", "") else "",
                                                    day + count,
                                                    t.optString("time"),
                                                    name
                                                        .takeUnless {
                                                            it == "date" || it == "inbox"
                                                        }
                                                        .orEmpty(),
                                                )
                                                .filter { it.isNotBlank() }
                                                .joinToString(" · ")
                                        if (sub != "")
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

@Composable
private fun Account(
    online: Boolean,
    local: () -> Unit,
    logout: () -> Unit,
    login: (String, JSONObject) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val direct by DirectSync.running.collectAsState()
    val service = android.content.Intent(context, DirectSync::class.java)
    var host by remember { mutableStateOf("https://") }
    var name by remember { mutableStateOf("") }
    var pw by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var invite by remember { mutableStateOf("") }
    val secret = remember { newSeed() }
    Column(
        Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(text("Server|Сервер"), fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Field("HTTPS", host) { host = it }
        Field("Login|Логин", name) { name = it }
        Field("Password|Пароль", pw, true) { pw = it }
        Field("Invitation for a new account|Приглашение для регистрации", invite, true) {
            invite = it
        }
        if (invite.isNotEmpty())
            Text(
                text("Enter this key in your authenticator|Добавь ключ в приложение 2FA") +
                    "\n" +
                    secret
            )
        Field("TOTP", code) { code = it }
        Button(
            onClick = {
                val c = JSONObject().put("login", name.trim()).put("password", pw).put("code", code)
                if (invite.isNotBlank()) c.put("invite", invite.trim()).put("secret", secret)
                login(host.trim(), c)
            }
        ) {
            Text(text("Connect|Подключиться"))
        }
        if (online) {
            TextButton(
                onClick = {
                    if (direct) context.stopService(service)
                    else
                        runCatching { context.startForegroundService(service) }
                            .onFailure {
                                android.widget.Toast.makeText(
                                        context,
                                        text(
                                            "Unavailable. Periodic sync continues.|Недоступно. Периодическая синхронизация продолжится."
                                        ),
                                        android.widget.Toast.LENGTH_LONG,
                                    )
                                    .show()
                            }
                }
            ) {
                Text(
                    if (direct) text("Stop direct sync|Остановить прямую синхронизацию")
                    else text("Start direct sync|Включить прямую синхронизацию")
                )
            }
            TextButton(
                onClick = {
                    context.stopService(service)
                    logout()
                }
            ) {
                Text(text("Sign out on this device|Выйти на этом устройстве"))
            }
        }
        if (online)
            TextButton(
                onClick = {
                    context.stopService(service)
                    local()
                }
            ) {
                Text(text("Open local profile|Открыть локальный профиль"))
            }
    }
}

@Composable
private fun Edit(
    state: JSONObject,
    t: JSONObject,
    projects: List<JSONObject>,
    save: (JSONObject) -> Unit,
) {
    var b by remember { mutableStateOf(t.copyJson()) }
    fun set(k: String, v: Any) {
        b = b.copyJson().put(k, v)
    }
    Column(
        Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp),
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
                        set(
                            "day",
                            if (i == 0) ""
                            else LocalDate.now().plusDays((i - 1).toLong()).toString(),
                        )
                    }
                ) {
                    Text(if (i == 0) text("No date|Без даты") else label(d))
                }
            }
        }
        Field("Time HH:mm|Время ЧЧ:ММ", b.optString("time")) { set("time", it) }
        val total = b.optString("offset").toIntOrNull()
        var days by remember { mutableStateOf(total?.div(1440)?.toString().orEmpty()) }
        var hrs by remember { mutableStateOf(total?.div(60)?.rem(24)?.toString().orEmpty()) }
        var mins by remember { mutableStateOf(total?.rem(60)?.toString().orEmpty()) }
        fun offset() {
            set(
                "offset",
                if (days + hrs + mins == "") ""
                else
                    ((days.toIntOrNull() ?: 0) * 1440 +
                            (hrs.toIntOrNull() ?: 0) * 60 +
                            (mins.toIntOrNull() ?: 0))
                        .toString(),
            )
        }
        Text(text("Remind me before|Напомнить за"))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.weight(1f)) {
                Field("Days|Дни", days) {
                    if (it.isEmpty() || (it.toIntOrNull() ?: -1) in 0..3649) {
                        days = it
                        offset()
                    }
                }
            }
            Box(Modifier.weight(1f)) {
                Field("Hours|Часы", hrs) {
                    if (it.isEmpty() || (it.toIntOrNull() ?: -1) in 0..23) {
                        hrs = it
                        offset()
                    }
                }
            }
            Box(Modifier.weight(1f)) {
                Field("Min|Мин", mins) {
                    if (it.isEmpty() || (it.toIntOrNull() ?: -1) in 0..59) {
                        mins = it
                        offset()
                    }
                }
            }
        }
        Strip {
            (1..4).forEach { i ->
                FilterChip(b.optInt("priority", 4) == i, { set("priority", i) }, { Text("P$i") })
            }
        }
        Strip {
            for ((period, caption) in
                listOf(
                    "" to "Once|Один раз",
                    "daily" to "Daily|Ежедневно",
                    "weekly" to "Weekly|Еженедельно",
                    "monthly" to "Monthly|Ежемесячно",
                    "yearly" to "Yearly|Ежегодно",
                )) {
                val active =
                    if (b.optBoolean("daily")) b.optString("repeat").ifBlank { "daily" } else ""
                FilterChip(
                    active == period,
                    {
                        set("repeat", period)
                        set("daily", period != "")
                    },
                    { Text(text(caption)) },
                )
            }
        }
        var child by remember { mutableStateOf("") }
        val children = b.rows("subtasks")
        children.forEachIndexed { i, item ->
            Row {
                Checkbox(
                    item.optBoolean("done"),
                    { done ->
                        set(
                            "subtasks",
                            JSONArray(
                                children.mapIndexed { j, t ->
                                    if (i == j) t.copyJson().put("done", done) else t
                                }
                            ),
                        )
                    },
                )
                Text(item.getString("title"), Modifier.weight(1f).padding(top = 10.dp))
                TextButton({
                    set("subtasks", JSONArray(children.filterIndexed { j, _ -> j != i }))
                }) {
                    Text("×")
                }
            }
        }
        Row {
            Box(Modifier.weight(1f)) { Field("Subtask|Подзадача", child) { child = it.take(256) } }
            TextButton(
                {
                    set(
                        "subtasks",
                        JSONArray(
                            children +
                                JSONObject()
                                    .put("id", uuid())
                                    .put("title", child.trim())
                                    .put("done", false)
                        ),
                    )
                    child = ""
                },
                enabled = child.isNotBlank() && children.size < 100,
            ) {
                Text("+")
            }
        }
        Field("Description|Описание", b.optString("description"), lines = 3) {
            set("description", it)
        }
        Field("Tags|Теги", b.optString("tags")) { set("tags", it) }
        Field("URL", b.optString("url")) { set("url", it) }
        Field("File / folder|Файл или папка", b.optString("fileUrl")) { set("fileUrl", it) }
        Images(state, b) { set("images", it) }
        val enabled =
            b.optString("title").isNotBlank() &&
                (b.optString("day") == "" || b.optString("day").realDate() != null) &&
                (!b.optBoolean("daily") || b.optString("day") != "") &&
                (b.optString("time") == "" ||
                    runCatching { LocalTime.parse(b.optString("time")) }.isSuccess)
        Strip {
            Button(
                onClick = {
                    if (
                        t.optString("day") != b.optString("day") ||
                            t.optString("repeat") != b.optString("repeat")
                    )
                        b.put("anchorDay", b.optString("day").realDate()?.dayOfMonth ?: 1)
                    save(b)
                },
                enabled = enabled,
            ) {
                Text(text("Save|Сохранить"))
            }
            if (t.has("title"))
                TextButton(
                    onClick = { save(t.copyJson().put("deleted", !t.optBoolean("deleted"))) }
                ) {
                    Text(if (t.optBoolean("deleted")) text("Restore|Вернуть") else label("trash"))
                }
        }
    }
}
