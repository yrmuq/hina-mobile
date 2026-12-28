package dev.hina

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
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
    var pref by mutableStateOf("auto")
}

class MainActivity : ComponentActivity() {
    private val sharedDraft = mutableStateOf<Pair<String, String>?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleShareIntent(intent)
        val prefs = getSharedPreferences("hina_prefs", Context.MODE_PRIVATE)
        UiLang.pref = prefs.getString("lang", "auto") ?: "auto"
        val initialSecureEverywhere = prefs.getBoolean("secure_everywhere", false)
        applyScreenPrivacy(initialSecureEverywhere)
        setContent {
            var themePref by remember { mutableStateOf(prefs.getString("theme", "auto") ?: "auto") }
            var langPref by remember { mutableStateOf(UiLang.pref) }
            var iconStyle by remember {
                mutableStateOf(prefs.getString("icon_style", "round") ?: "round")
            }
            var secureEverywhere by remember { mutableStateOf(initialSecureEverywhere) }
            val dark =
                when (themePref) {
                    "dark" -> true
                    "light" -> false
                    else -> isSystemInDarkTheme()
                }
            MaterialTheme(
                colorScheme = remember(dark) { hinaColors(dark) },
                typography = hinaType,
            ) {
                SideEffect {
                    val controller =
                        androidx.core.view.WindowCompat.getInsetsController(
                            window,
                            window.decorView,
                        )
                    controller.isAppearanceLightStatusBars = !dark
                    controller.isAppearanceLightNavigationBars = !dark
                }
                if (!LocalNetworkAccess(startup = true)) return@MaterialTheme
                LaunchedEffect(Unit) {
                    planSync(this@MainActivity)
                    if (android.os.Build.VERSION.SDK_INT >= 33)
                        requestPermissions(
                            arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),
                            10,
                        )
                }
                Planner(
                    sharedText = sharedDraft.value,
                    onConsumeShare = { sharedDraft.value = null },
                    themePref = themePref,
                    onThemeChange = {
                        themePref = it
                        prefs.edit().putString("theme", it).apply()
                        HinaWidgetProvider.refreshAll(this@MainActivity)
                    },
                    langPref = langPref,
                    onLangChange = {
                        langPref = it
                        UiLang.pref = it
                        prefs.edit().putString("lang", it).apply()
                        HinaWidgetProvider.refreshAll(this@MainActivity)
                    },
                    iconStyle = iconStyle,
                    onIconStyleChange = { nextStyle ->
                        iconStyle = nextStyle
                        prefs.edit().putString("icon_style", nextStyle).apply()
                        applyLauncherIcon(this@MainActivity, nextStyle)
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

private fun applyLauncherIcon(ctx: Context, style: String) {
    val pm = ctx.packageManager
    val roundName = ComponentName(ctx, "${ctx.packageName}.MainActivityRound")
    val squareName = ComponentName(ctx, "${ctx.packageName}.MainActivitySquare")
    val wantRound = style != "square"
    val enableName = if (wantRound) roundName else squareName
    val disableName = if (wantRound) squareName else roundName
    // Enable target alias first so launcher never sees zero enabled entry points.
    pm.setComponentEnabledSetting(
        enableName,
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
        PackageManager.DONT_KILL_APP,
    )
    pm.setComponentEnabledSetting(
        disableName,
        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
        PackageManager.DONT_KILL_APP,
    )
}

private val allTokenPerms =
    listOf(
        "tasks:read",
        "tasks:create",
        "tasks:update",
        "tasks:delete",
        "projects:read",
        "projects:write",
        "comments:write",
        "attachments:write",
        "webhooks:manage",
    )
private val allWebhookEvents =
    listOf(
        "task.created",
        "task.updated",
        "task.completed",
        "task.deleted",
        "task.restored",
        "comment.added",
        "project.created",
        "project.updated",
        "project.shared",
    )
private val monthShortEn =
    listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
private val monthShortRu =
    listOf("Янв", "Фев", "Мар", "Апр", "Май", "Июн", "Июл", "Авг", "Сен", "Окт", "Ноя", "Дек")

private fun formatReminderMins(mins: Int): String =
    when {
        mins <= 0 -> "0m"
        mins % 1440 == 0 -> "${mins / 1440}d"
        mins % 60 == 0 -> "${mins / 60}h"
        else -> "${mins}m"
    }

private fun parseMonthlyDaysInput(raw: String): List<Int>? {
    val out = mutableListOf<Int>()
    for (tok in raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
        val d = tok.toIntOrNull() ?: return null
        if (d != -1 && d !in 1..31) return null
        if (d !in out) out.add(d)
    }
    return out
}

private fun parseMonthlyWeekdaysInput(raw: String): List<JSONObject>? {
    val out = mutableListOf<JSONObject>()
    for (tok in raw.split(',').map { it.trim().uppercase() }.filter { it.isNotEmpty() }) {
        if (tok.length < 3) return null
        val wd = tok.takeLast(2)
        val n = tok.dropLast(2).toIntOrNull() ?: return null
        if (n == 0 || n !in -5..5 || wd !in weekdays) return null
        out.add(JSONObject().put("nth", n).put("weekday", wd))
    }
    return out
}

private fun descendantIds(state: JSONObject, rootId: String): Set<String> {
    if (rootId.isEmpty()) return emptySet()
    val out = mutableSetOf<String>()
    val stack = ArrayDeque<String>()
    val seen = mutableSetOf(rootId)
    stack.addLast(rootId)
    val all = state.rows("tasks")
    while (stack.isNotEmpty()) {
        val cur = stack.removeLast()
        all.forEach { t ->
            if (t.optNonNullString("parent") == cur) {
                val cid = t.optString("id")
                if (seen.add(cid)) {
                    out.add(cid)
                    stack.addLast(cid)
                }
            }
        }
    }
    return out
}

private fun resolveMappedFileUri(raw: String, ctx: Context): String {
    val trimmed = raw.trim()
    val prefs = ctx.getSharedPreferences("hina_prefs", Context.MODE_PRIVATE)
    val arr =
        runCatching { JSONArray(prefs.getString("path_mappings", "[]") ?: "[]") }.getOrNull()
            ?: return trimmed
    for (i in 0 until arr.length()) {
        val obj = arr.optJSONObject(i) ?: continue
        val remote = obj.optString("remote").trimEnd('/')
        val local = obj.optString("local").trimEnd('/')
        if (remote.isNotEmpty() && local.isNotEmpty() && trimmed.startsWith(remote)) {
            return local + trimmed.removePrefix(remote)
        }
    }
    return trimmed
}

private fun String.realDate() = runCatching { LocalDate.parse(this) }.getOrNull()

private val tabs = sidebarTabs + moreTabs
private val weekdays = listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU")
private val colorSwatches =
    listOf(
        "",
        "#e53935",
        "#fb8c00",
        "#fdd835",
        "#43a047",
        "#00897b",
        "#1e88e5",
        "#5947ba",
        "#d81b60",
    )

private val emojiCatalog =
    mapOf(
        "😀" to listOf("😀", "😎", "🥳", "🤔", "😴", "❤️", "🔥", "✨", "🎉", "💡", "🧠", "⚡"),
        "🏠" to listOf("🏠", "🛋️", "🍳", "🛁", "🪴", "🧹", "🛏️", "🚗", "✈️", "🗺️", "🏖️", "🏔️"),
        "💻" to listOf("💻", "📱", "🖥️", "⚙️", "🔧", "🛠️", "📦", "📁", "📂", "📝", "📚", "🔒"),
        "🛒" to listOf("🛒", "🍎", "🍕", "☕", "🎁", "💰", "💳", "🧾", "🏥", "💊", "🏋️", "🎯"),
        "🌿" to listOf("🌿", "🌸", "🌞", "🌙", "⭐", "🐶", "🐱", "🎵", "🎨", "📷", "🎬", "🏁"),
    )

internal fun appName() = if (BuildConfig.APPLICATION_ID.endsWith(".dev")) "Hina dev" else "Hina"

internal fun isRussian() =
    when (UiLang.pref) {
        "ru" -> true
        "en" -> false
        else -> Locale.getDefault().language == "ru"
    }

fun text(s: String): String = if (isRussian()) s.substringAfterLast('|') else s.substringBefore('|')

internal fun label(s: String) =
    when (s) {
        "inbox" -> text("Inbox|Входящие")
        "today" -> text("Today|Сегодня")
        "tomorrow" -> text("Tomorrow|Завтра")
        "next" -> text("Upcoming|Предстоящее")
        "recurring" -> text("Recurring|Повторяющиеся")
        "completed" -> text("Completed|Выполнено")
        "trash" -> text("Trash|Корзина")
        "date" -> text("By date|По дате")
        "all" -> text("All tasks|Все задачи")
        "tags" -> text("Labels|Метки")
        else -> s
    }

internal fun parseColorHex(hex: String): Color? =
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
    enabled: Boolean = true,
    change: (String) -> Unit,
) {
    OutlinedTextField(
        value,
        change,
        Modifier.fillMaxWidth(),
        enabled = enabled,
        label = { Text(text(name)) },
        singleLine = lines == 1,
        minLines = lines,
        visualTransformation =
            if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        shape = RoundedCornerShape(14.dp),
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Planner(
    sharedText: Pair<String, String>?,
    onConsumeShare: () -> Unit,
    themePref: String,
    onThemeChange: (String) -> Unit,
    langPref: String,
    onLangChange: (String) -> Unit,
    iconStyle: String,
    onIconStyleChange: (String) -> Unit,
    secureEverywhere: Boolean,
    onSecureEverywhereChange: (Boolean) -> Unit,
    onScreenPrivacyChange: (Boolean) -> Unit,
) {
    val ctx = LocalContext.current.applicationContext
    val actCtx = LocalContext.current
    val store = remember { Store(ctx) }
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val viewport = LocalConfiguration.current.screenWidthDp
    val isTablet = viewport >= 720
    val density = LocalDensity.current
    val colors = MaterialTheme.colorScheme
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
    val navPrefs = remember { ctx.getSharedPreferences("hina_prefs", Context.MODE_PRIVATE) }
    val collapsedTasks = remember { mutableStateMapOf<String, Boolean>() }
    val expandedDateTasks = remember { mutableStateMapOf<String, Boolean>() }
    val showAllSubtasksTasks = remember { mutableStateMapOf<String, Boolean>() }
    var projectsOpen by remember { mutableStateOf(navPrefs.getBoolean("projects_open", true)) }
    var sidebarShown by remember { mutableStateOf(navPrefs.getBoolean("sidebar_shown", true)) }
    val maxRail = (viewport * .45f).coerceIn(260f, 420f)
    var railWidth by
        remember(maxRail) {
            mutableFloatStateOf(navPrefs.getFloat("rail_width", 300f).coerceIn(246f, maxRail))
        }
    var reordering by remember(view, query, searchOpen) { mutableStateOf(false) }
    var settingsPage by remember(screen) { mutableStateOf("") }
    var lastUndo by remember { mutableStateOf<TaskUndo?>(null) }
    var lastBatch by remember { mutableStateOf<Reschedule?>(null) }
    var showDate by remember(view) { mutableStateOf(false) }
    var planned by remember(view) { mutableStateOf<Reschedule?>(null) }
    var shareTargetWarning by remember { mutableStateOf(false) }
    var localCount by remember { mutableStateOf(0) }
    val listState = rememberLazyListState()
    val scrolled by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }
    LaunchedEffect(view, query) { listState.scrollToItem(0) }
    fun goBack() {
        when {
            screen == "settings" && settingsPage.isNotEmpty() -> settingsPage = ""
            screen != "list" -> {
                screen = "list"
                status = ""
            }
            searchOpen -> {
                searchOpen = false
                query = ""
            }
            reordering -> reordering = false
            view.startsWith("tag:") -> view = "tags"
        }
    }
    val screenProtected =
        secureEverywhere || screen == "settings" || (infoBanner.isNotEmpty() && infoBannerSensitive)
    LaunchedEffect(screenProtected) { onScreenPrivacyChange(screenProtected) }
    val profile = state.optString("id")
    var rescheduling by remember(profile) { mutableStateOf(false) }
    val accessibility = androidx.compose.ui.platform.LocalAccessibilityManager.current
    LaunchedEffect(lastUndo, lastBatch) {
        if (lastUndo != null || lastBatch != null) {
            delay(
                accessibility?.calculateRecommendedTimeoutMillis(
                    6000L,
                    containsControls = true,
                    containsText = true,
                ) ?: 6000L
            )
            lastUndo = null
            lastBatch = null
        }
    }
    val linkedDrafts = remember(profile) { mutableMapOf<String, LinkedDraft>() }
    var editingExisting by remember(profile) { mutableStateOf(false) }
    var staged by remember(profile, draft) { mutableStateOf(emptyList<JSONObject>()) }
    var refreshAgain by remember { mutableStateOf(false) }
    val online = profile.isNotEmpty() && profile != "local"
    val projects = remember(state) { state.rows("projects") }
    val tasks = remember(state) { state.rows("tasks") }
    val projectById = remember(projects) { projects.associateBy { it.optString("id") } }
    val taskById = remember(tasks) { tasks.associateBy { it.optString("id") } }
    val deletedAnc = remember(tasks) { deletedAncestorIds(tasks) }
    val childCounts =
        remember(tasks) {
            val m = HashMap<String, IntArray>()
            tasks.forEach { t ->
                if (!t.optBoolean("deleted")) {
                    val par = t.optNonNullString("parent")
                    if (par.isNotEmpty()) {
                        val arr = m.getOrPut(par) { IntArray(2) }
                        arr[1]++
                        if (t.optBoolean("done")) arr[0]++
                    }
                }
            }
            m
        }
    val liveChildrenByParent =
        remember(tasks, deletedAnc) {
            val m = HashMap<String, MutableList<JSONObject>>()
            tasks.forEach { t ->
                if (!t.optBoolean("deleted") && t.optString("id") !in deletedAnc) {
                    val par = t.optNonNullString("parent")
                    if (par.isNotEmpty()) {
                        m.getOrPut(par) { mutableListOf() }.add(t)
                    }
                }
            }
            val cmp =
                compareBy<JSONObject>(
                    { it.optString("sortOrder", "n") },
                    { it.optNonNullString("day") },
                    { it.optString("title") },
                )
            m.values.forEach { it.sortWith(cmp) }
            m
        }

    fun resolveBinding(name: String): String {
        val prefKey = if (name == "inbox") "inboxProject" else "dateProject"
        val boundPref = state.optJSONObject("preferences")?.optNonNullString(prefKey).orEmpty()
        if (boundPref.isNotEmpty() && boundPref in projectById) {
            return boundPref
        }
        return projects.firstOrNull { it.optString("name") == name }?.optString("id").orEmpty()
    }

    val inboxId = remember(state) { resolveBinding("inbox") }
    val dateId = remember(state) { resolveBinding("date") }
    fun bound(name: String) = if (name == "inbox") inboxId else dateId
    fun isHidden(p: JSONObject): Boolean {
        val id = p.optString("id")
        val n = p.optString("name")
        return n in setOf("inbox", "date") || id == bound("inbox") || id == bound("date")
    }

    val current = if (view in tabs) null else projectById[view]

    fun refresh() {
        if (busy) {
            refreshAgain = true
            return
        }
        busy = true
        scope.launch {
            try {
                do {
                    refreshAgain = false
                    val snapshot = state
                    val synced = withContext(Dispatchers.IO) { store.sync() }
                    if (state === snapshot && newerProfile(snapshot, synced)) state = synced
                } while (refreshAgain && state.optString("id") != "local")
                status = ""
            } catch (e: Exception) {
                status =
                    if (e.message == "HINA-MOB10") privateImportWarning()
                    else
                        "HINA-MOB03 " +
                            when (e.message?.substringBefore(" · ")) {
                                "HTTP 401" ->
                                    text(
                                        "Session expired. Sign in again.|Сессия истекла. Войди снова."
                                    )
                                "HTTP 403" -> text("Access denied|Нет доступа")
                                "HTTP 409" ->
                                    text(
                                        "Conflict · local draft kept|Конфликт · локальная версия сохранена"
                                    )
                                else ->
                                    text("Offline · retry|Нет связи · повторить") +
                                        " " +
                                        (e.message?.takeIf { it.startsWith("HTTP") } ?: "")
                            }
            } finally {
                busy = false
            }
        }
    }

    fun runEdit(
        closeScreen: Boolean = true,
        onSaved: (JSONObject) -> Unit = {},
        action: suspend () -> JSONObject,
    ) {
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { action() }
                if (state.optString("id") != profile) return@launch
                if (result.optString("id") != profile || !newerProfile(result, state))
                    state = result
                onSaved(result)
                if (closeScreen) screen = "list"
                status = ""
                if (state.optString("id") != "local") refresh()
            } catch (e: Exception) {
                status =
                    when (e.message) {
                        "HINA-MOB10" -> privateImportWarning()
                        "HINA-MOB11" ->
                            text(
                                "HINA-MOB11 No private destination. Check the parent task and sync.|HINA-MOB11 Нет личного проекта для импорта. Проверь родительскую задачу и обнови список."
                            )
                        "HTTP 409" ->
                            text(
                                "HINA-MOB12 Task changed. Check its current details.|HINA-MOB12 Задача изменилась. Проверь её текущее состояние."
                            )
                        else ->
                            e.message?.takeIf { it.startsWith("HTTP") || it.startsWith("HINA-") }
                                ?: text("Check input or connection|Проверь данные и подключение")
                    }
            }
        }
    }

    fun save(
        b: JSONObject,
        closeScreen: Boolean = true,
        original: JSONObject? = null,
        children: List<JSONObject> = emptyList(),
        undo: TaskUndo? = null,
    ) {
        val item = b.shallowCopy()
        val p = item.optString("project")
        val dated = item.optNonNullString("day").isNotBlank()
        if (item.optNonNullString("parent").isEmpty()) {
            if (p == bound("inbox") && dated) item.put("project", bound("date"))
            if (p == bound("date") && !dated) item.put("project", bound("inbox"))
        }
        val defTime =
            state
                .optJSONObject("preferences")
                ?.optNonNullString("defaultReminderTime", "09:00")
                ?.ifBlank { "09:00" } ?: "09:00"
        val before = taskById[item.optString("id")]
        runEdit(
            closeScreen,
            onSaved = { result ->
                if (undo != null && lastUndo === undo) lastUndo = null
                if (undo == null && before != null) {
                    val after = result.getJSONArray("tasks").getJSONObject(0)
                    val old = original ?: before
                    val inverse = undoForEdit(profile, old, item, after)
                    if (inverse != null) {
                        lastBatch = null
                        lastUndo = inverse
                    }
                }
            },
        ) {
            store.edit(profile, item, original = original, children = children, undo = undo).also {
                val saved = it.getJSONArray("tasks").getJSONObject(0)
                if (hasReminders(saved) || (before != null && hasReminders(before)))
                    schedule(ctx, profile, saved, defTime)
            }
        }
    }

    LaunchedEffect(profile) {
        lastUndo = null
        lastBatch = null
        planned = null
        showDate = false
        if (online) {
            localCount =
                withContext(Dispatchers.IO) {
                    runCatching { store.localTaskCount() }.getOrDefault(0)
                }
            Store.synchronizedProfiles.collect { updated ->
                if (newerProfile(state, updated)) state = updated
            }
        }
    }

    LaunchedEffect(Unit) {
        try {
            state = withContext(Dispatchers.IO) { store.load() }
        } catch (e: Exception) {
            status =
                e.message?.takeIf { it.startsWith("HINA-") }
                    ?: "HINA-MOB01 " + text("Failed to load profile|Не удалось загрузить профиль")
            return@LaunchedEffect
        }
        var first = true
        while (true) {
            today = LocalDate.now()
            if (
                state.optString("id") != "local" &&
                    screen == "list" &&
                    (first || !DirectSync.running.value)
            )
                refresh()
            first = false
            delay(30000)
        }
    }

    // Handle Android Share menu (ACTION_SEND)
    LaunchedEffect(sharedText, profile) {
        if (sharedText != null && profile.isNotEmpty() && bound("inbox").isNotEmpty()) {
            val (subject, body) = sharedText
            val isUrl = body.startsWith("http://") || body.startsWith("https://")
            val targetId = bound("inbox")
            shareTargetWarning =
                projects.any { it.optString("id") == targetId && it.optBoolean("shared") }
            editingExisting = false
            draft =
                JSONObject()
                    .put("id", uuid())
                    .put("title", if (subject.isNotEmpty()) subject else body.take(120))
                    .put("url", if (isUrl) body else "")
                    .put(
                        "description",
                        if (!isUrl && (subject.isNotEmpty() || body.length > 120)) body else "",
                    )
                    .put("project", targetId)
                    .put("priority", 4)
            screen = "edit"
            onConsumeShare()
        }
    }

    BackHandler(enabled = screen != "list" || searchOpen || reordering || view.startsWith("tag:")) {
        goBack()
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
        var davStage by remember { mutableStateOf("") }
        var davProgress by remember { mutableStateOf<Float?>(null) }
        var davElapsedSec by remember { mutableStateOf(0) }
        var davJob by remember { mutableStateOf<Job?>(null) }
        var davCancel by remember { mutableStateOf<java.util.concurrent.atomic.AtomicBoolean?>(null) }
        LaunchedEffect(caldavBusy) {
            if (caldavBusy) {
                davElapsedSec = 0
                while (caldavBusy) {
                    delay(1000)
                    davElapsedSec++
                }
            }
        }
        DisposableEffect(Unit) {
            onDispose {
                davCancel?.set(true)
                davJob?.cancel()
            }
        }
        AlertDialog(
            onDismissRequest = {
                if (!caldavBusy) {
                    davPass = ""
                    davErr = ""
                    davStage = ""
                    davProgress = null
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
                    Field(
                        "CalDAV server URL (e.g. Baikal)|Адрес сервера CalDAV (напр. Baikal)",
                        davUrl,
                        enabled = !caldavBusy,
                    ) { davUrl = it }
                    Field("Username|Имя пользователя", davUser, enabled = !caldavBusy) { davUser = it }
                    OutlinedTextField(
                        value = davPass,
                        onValueChange = { davPass = it },
                        enabled = !caldavBusy,
                        label = { Text(text("Password|Пароль")) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (caldavBusy) {
                        Surface(
                            tonalElevation = 1.dp,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                    )
                                    Text(
                                        davStage.ifBlank { text("Connecting to server|Подключаюсь к серверу") },
                                        fontSize = 12.sp,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text("${davElapsedSec}s|${davElapsedSec} с"),
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.outline,
                                    )
                                }
                                val prog = davProgress
                                if (prog != null) {
                                    LinearProgressIndicator(
                                        progress = { prog.coerceIn(0f, 1f) },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                } else {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                }
                            }
                        }
                    }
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
                        davStage = text("Connecting to server|Подключаюсь к серверу")
                        davProgress = null
                        davElapsedSec = 0
                        val cancelFlag = java.util.concurrent.atomic.AtomicBoolean(false)
                        davCancel = cancelFlag
                        caldavBusy = true
                        davJob =
                            scope.launch {
                                try {
                                    val res =
                                        withContext(Dispatchers.IO) {
                                            fetchCalDavPreview(
                                                u,
                                                usr,
                                                pwd,
                                                isCancelled = { cancelFlag.get() },
                                                onProgress = { p ->
                                                    val (msg, frac) =
                                                        when (p) {
                                                            is DavProgress.Connecting ->
                                                                text("Connecting to server|Подключаюсь к серверу") + " (${p.endpoint})" to null
                                                            DavProgress.FindingHome ->
                                                                text("Finding task home|Ищу раздел с задачами") to null
                                                            DavProgress.ListingCollections ->
                                                                text("Listing task collections|Получаю список календарей") to null
                                                            is DavProgress.FetchingList ->
                                                                text("Loading list|Загружаю список") +
                                                                    " ${p.index}/${p.total}: ${p.name}" to
                                                                    ((p.index.toFloat() - 0.5f) / p.total.coerceAtLeast(1))
                                                            is DavProgress.ParsingList ->
                                                                text("Parsing list|Разбираю задачи") +
                                                                    " ${p.index}/${p.total}: ${p.name}" to
                                                                    (p.index.toFloat() / p.total.coerceAtLeast(1))
                                                            is DavProgress.LinkingSubtasks ->
                                                                text("Linking subtasks|Связываю подзадачи") + " (${p.totalLists})" to 1f
                                                        }
                                                    scope.launch(Dispatchers.Main) {
                                                        if (!cancelFlag.get()) {
                                                            davStage = msg
                                                            davProgress = frac
                                                        }
                                                    }
                                                },
                                            )
                                        }
                                    if (!cancelFlag.get()) {
                                        caldavBusy = false
                                        davCancel = null
                                        davJob = null
                                        davStage = ""
                                        davProgress = null
                                        caldavOpen = false
                                        preview = res
                                    }
                                } catch (_: java.util.concurrent.CancellationException) {
                                    if (davCancel === cancelFlag) {
                                        caldavBusy = false
                                        davCancel = null
                                        davJob = null
                                        davStage = ""
                                        davProgress = null
                                    }
                                } catch (e: Exception) {
                                    if (!cancelFlag.get()) {
                                        caldavBusy = false
                                        davCancel = null
                                        davJob = null
                                        davStage = ""
                                        davProgress = null
                                        davErr =
                                            e.message?.takeIf { it.startsWith("HINA-") }
                                                ?: text("HINA-MOB08 CalDAV import failed|HINA-MOB08 Не удалось загрузить из CalDAV")
                                    }
                                }
                            }
                    },
                ) { Text(if (caldavBusy) text("Loading…|Загрузка…") else text("Load preview|Загрузить предпросмотр")) }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        davCancel?.set(true)
                        davJob?.cancel()
                        davCancel = null
                        davJob = null
                        caldavBusy = false
                        davStage = ""
                        davProgress = null
                        davPass = ""
                        davErr = ""
                        caldavOpen = false
                    },
                ) { Text(text("Cancel|Отмена")) }
            },
        )
    }

    preview?.let { p ->
        val canImport = privateImportAllowed(state)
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
                    if (!canImport) Text(privateImportWarning(), color = MaterialTheme.colorScheme.error)
                    else Text(text("Only you can see this import. Shared projects are excluded.|Импорт доступен только тебе. Общие проекты исключены."))
                    if (status.startsWith("HINA-MOB11")) Text(status, color = MaterialTheme.colorScheme.error)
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
                    enabled = canImport,
                    onClick = {
                        runEdit(onSaved = { preview = null }) { store.importCalendar(profile, p) }
                    }
                ) { Text(text("Import|Импортировать")) }
            },
            dismissButton = {
                TextButton(onClick = { preview = null }) { Text(text("Cancel|Отмена")) }
            },
        )
    }

    fun matchesView(t: JSONObject, target: String): Boolean {
        val day = t.optNonNullString("day")
        val done = t.optBoolean("done")
        if (t.optBoolean("deleted")) return target == "trash"
        if (t.optString("id") in deletedAnc) return false
        if (target.startsWith("tag:")) {
            if (done) return false
            val want = target.removePrefix("tag:")
            return taskTags(t).any { it.equals(want, true) }
        }
        if (done) {
            if (target == "completed") return true
            if (t.optBoolean("daily")) return false
            val proj = projectById[target]
            return proj != null &&
                t.optString("project") == target &&
                (proj.optBoolean("shared") || proj.optBoolean("showCompleted"))
        }
        return when (target) {
            "all" -> true
            "inbox" -> t.optString("project") == bound("inbox")
            "today" -> day.isNotEmpty() && day <= today.toString()
            "tomorrow" -> day == today.plusDays(1).toString()
            "next" -> day.isNotEmpty() && day > today.toString()
            "recurring" -> t.optBoolean("daily")
            "completed",
            "trash" -> false
            else -> t.optString("project") == target
        }
    }

    val sortMode = state.optJSONObject("preferences")?.optString("sortMode", "manual") ?: "manual"
    val selected =
        remember(tasks, projects, deletedAnc, view, query, sortMode, today, inboxId) {
            tasks
                .filter { t ->
                    if (query.isNotBlank()) {
                        !t.optBoolean("deleted") &&
                            t.optString("id") !in deletedAnc &&
                            listOf("title", "description", "tags").any {
                                t.optString(it).contains(query, true)
                            }
                    } else matchesView(t, view)
                }
                .let { list ->
                    val sorted =
                        when (sortMode) {
                            "priority" ->
                                list.sortedWith(
                                    compareBy(
                                        { it.optInt("priority", 4) },
                                        { it.optNonNullString("day") },
                                    )
                                )
                            "title" -> list.sortedBy { it.optString("title").lowercase() }
                            "date" ->
                                list.sortedWith(
                                    compareBy(
                                        { it.optNonNullString("day") },
                                        { it.optInt("priority", 4) },
                                    )
                                )
                            else ->
                                list.sortedWith(
                                    compareBy(
                                        { it.optString("sortOrder", "n") },
                                        { it.optNonNullString("day") },
                                    )
                                )
                        }
                    if (view == "today" && query.isBlank()) {
                        val todayStr = today.toString()
                        sorted.sortedByDescending {
                            val d = it.optNonNullString("day")
                            d.isNotEmpty() && d < todayStr && !it.optBoolean("done")
                        }
                    } else sorted
                }
        }

    fun moveDates(batch: Reschedule, reverse: Boolean) {
        if (rescheduling || batch.profile != profile) return
        rescheduling = true
        runEdit(
            false,
            onSaved = {
                planned = null
                lastUndo = null
                lastBatch = if (reverse) null else batch
            },
        ) {
            try {
                store.reschedule(batch, reverse).also { result ->
                    val time =
                        result
                            .optJSONObject("preferences")
                            ?.optNonNullString("defaultReminderTime", "09:00") ?: "09:00"
                    result.rows("tasks").forEach { task ->
                        if (task.optString("id") in batch.dates && hasReminders(task))
                            schedule(ctx, profile, task, time)
                    }
                }
            } finally {
                withContext(Dispatchers.Main) {
                    rescheduling = false
                    planned = null
                }
            }
        }
    }
    if (showDate)
        CalendarDialog(today, { showDate = false }) { day ->
            val ids = selected.mapTo(hashSetOf()) { it.getString("id") }
            val next = planDates(state, ids, today, LocalDate.parse(day))
            if (next.dates.isNotEmpty()) planned = next
            else status = text("No tasks to move|Нет задач для переноса")
        }
    planned
        ?.takeIf { it.profile == profile }
        ?.let { batch ->
            val count = batch.dates.size
            val date = batch.dates.values.first().after
            AlertDialog(
                onDismissRequest = { if (!rescheduling) planned = null },
                title = { Text(text("Reschedule|Перепланировать")) },
                text = {
                    Text(
                        text("Overdue tasks|Просрочено") +
                            " · " +
                            count +
                            "\n" +
                            text("New date|Новая дата") +
                            " · " +
                            date
                    )
                },
                confirmButton = {
                    TextButton(enabled = !rescheduling, onClick = { moveDates(batch, false) }) {
                        Text(text("Move|Перенести"))
                    }
                },
                dismissButton = {
                    TextButton(enabled = !rescheduling, onClick = { planned = null }) {
                        Text(text("Cancel|Отмена"))
                    }
                },
            )
        }
    val isDateView = query.isBlank() && view in setOf("today", "tomorrow", "next")
    val isFlatView =
        query.isNotBlank() ||
            view in setOf("today", "tomorrow", "next", "recurring", "completed", "trash") ||
            view.startsWith("tag:")
    val collapsedSnapshot = collapsedTasks.toMap()
    val expandedDateSnapshot = expandedDateTasks.toMap()
    val showAllSnapshot = showAllSubtasksTasks.toMap()
    val visibleChildren =
        remember(selected, view, query, liveChildrenByParent) {
            if (
                view in setOf("trash", "completed", "all") ||
                    query.isNotBlank() ||
                    view.startsWith("tag:")
            )
                selected.groupBy { it.optNonNullString("parent") }
            else liveChildrenByParent
        }
    val treeData: Pair<List<Pair<JSONObject, Int>>, Map<String, Int>> =
        remember(
            selected,
            visibleChildren,
            isDateView,
            collapsedSnapshot,
            expandedDateSnapshot,
            showAllSnapshot,
        ) {
            val visIds = selected.map { it.optString("id") }.toSet()
            val roots =
                selected.filter { t ->
                    val par = t.optNonNullString("parent")
                    par.isEmpty() || par !in visIds
                }
            val hiddenCounts = HashMap<String, Int>()
            val out = mutableListOf<Pair<JSONObject, Int>>()
            val seen = mutableSetOf<String>()
            data class Node(
                val task: JSONObject,
                val depth: Int,
                val effParentDay: String,
                val showAllBranch: Boolean,
            )
            val stack = ArrayDeque<Node>()
            roots.asReversed().forEach { t ->
                val tid = t.optString("id")
                stack.addLast(Node(t, 0, t.optNonNullString("day"), showAllSnapshot[tid] == true))
            }
            while (stack.isNotEmpty()) {
                val node = stack.removeLast()
                val cid = node.task.optString("id")
                if (!seen.add(cid)) continue
                out.add(node.task to node.depth.coerceAtMost(5))
                val isExp =
                    if (isDateView) expandedDateSnapshot[cid] == true
                    else collapsedSnapshot[cid] != true
                if (isExp) {
                    val ch = visibleChildren[cid].orEmpty()
                    if (ch.isNotEmpty()) {
                        val ownDay = node.task.optNonNullString("day")
                        val effDay = ownDay.ifEmpty { node.effParentDay }
                        val branchAll = node.showAllBranch || showAllSnapshot[cid] == true
                        val matched = ArrayList<JSONObject>(ch.size)
                        var hidden = 0
                        for (c in ch) {
                            val cday = c.optNonNullString("day")
                            val ok =
                                !isDateView ||
                                    branchAll ||
                                    effDay.isEmpty() ||
                                    cday.isEmpty() ||
                                    cday == effDay
                            if (ok) matched.add(c) else hidden++
                        }
                        if (hidden > 0) hiddenCounts[cid] = hidden
                        for (i in matched.lastIndex downTo 0) {
                            stack.addLast(Node(matched[i], node.depth + 1, effDay, branchAll))
                        }
                    }
                }
            }
            out to hiddenCounts
        }
    val orderedSelected = treeData.first
    val hiddenSubCounts = treeData.second

    val tagCounts =
        remember(tasks, deletedAnc) {
            val m = sortedMapOf<String, Int>()
            tasks.forEach { t ->
                if (
                    !t.optBoolean("deleted") &&
                        t.optString("id") !in deletedAnc &&
                        !t.optBoolean("done")
                ) {
                    taskTags(t).forEach { tg -> m[tg] = (m[tg] ?: 0) + 1 }
                }
            }
            m
        }
    val viewCounts =
        remember(tasks, projects, deletedAnc, today, inboxId) {
            countViews(tasks, projects, deletedAnc, today, inboxId)
        }

    val visibleProjects =
        remember(state) { projects.filterNot { isHidden(it) || it.optBoolean("deleted") } }
    fun navigate(target: String) {
        query = ""
        searchOpen = target == "search"
        screen =
            when (target) {
                "settings" -> "settings"
                "project" -> {
                    draft = JSONObject().put("icon", "📂").put("color", "")
                    "project"
                }
                else -> {
                    if (!searchOpen) view = target
                    "list"
                }
            }
        if (!isTablet) scope.launch { drawerState.close() }
    }
    val drawerContent: @Composable () -> Unit = {
        ModalDrawerSheet(
            Modifier.width(if (isTablet) railWidth.dp else (viewport - 44).coerceIn(220, 332).dp),
            drawerShape =
                if (isTablet) RoundedCornerShape(0.dp)
                else RoundedCornerShape(topEnd = 18.dp, bottomEnd = 18.dp),
            drawerContainerColor = colors.surfaceVariant,
            drawerContentColor = colors.onSurface,
        ) {
            Navigation(
                state,
                visibleProjects,
                viewCounts,
                tagCounts.size,
                if (screen == "list") view else "",
                online,
                busy,
                iconStyle == "square",
                projectsOpen,
                toggleProjects = {
                    projectsOpen = !projectsOpen
                    navPrefs.edit().putBoolean("projects_open", projectsOpen).apply()
                },
                sync = { refresh() },
                navigate = ::navigate,
                move = { siblings, from, delta ->
                    val reordered = siblings.toMutableList()
                    reordered.add(from + delta, reordered.removeAt(from))
                    val base = state
                    runEdit(false) {
                        var out = base
                        reordered.forEachIndexed { index, row ->
                            val order = String.format(Locale.ROOT, "%06d", index)
                            if (row.optString("sortOrder") != order)
                                out =
                                    store.patchProject(
                                        row.getString("id"),
                                        JSONObject().put("sortOrder", order),
                                    )
                        }
                        out
                    }
                },
            )
        }
    }

    val listTitle =
        current?.let { it.optString("name") }
            ?: if (view.startsWith("tag:")) "#${view.removePrefix("tag:")}" else label(view)

    val screenTitle =
        when (screen) {
            "settings" -> settingsTitle(settingsPage)
            "project" -> text("New project|Новый проект")
            "edit_project" -> text("Edit project|Изменить проект")
            "share" -> text("Share|Поделиться")
            "edit" -> if (editingExisting) text("Task|Задача") else text("New task|Новая задача")
            else -> listTitle
        }

    val mainScaffold: @Composable () -> Unit = {
        Scaffold(
            snackbarHost = {
                if (screen == "list")
                    Box(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        lastUndo
                            ?.takeIf { it.profile == profile }
                            ?.let { undo ->
                                val prevTask = undo.before
                                val undoTitle = prevTask.optString("title")
                                Surface(
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                                ) {
                                    Row(
                                        Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            undoTitle,
                                            Modifier.weight(1f),
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        TextButton(
                                            onClick = {
                                                val clear: (JSONObject) -> Unit = {
                                                    if (lastUndo === undo) lastUndo = null
                                                }
                                                if (undo.recurring && online) {
                                                    runEdit(false, onSaved = clear) {
                                                        store.sync()
                                                        store.undoTask(
                                                            profile,
                                                            prevTask.getString("id"),
                                                        )
                                                        store.sync()
                                                    }
                                                } else if (undo.recurring) {
                                                    runEdit(false, onSaved = clear) {
                                                        store.undoLocal(undo).also {
                                                            rescheduleAll(ctx)
                                                        }
                                                    }
                                                } else {
                                                    save(prevTask, closeScreen = false, undo = undo)
                                                }
                                            }
                                        ) {
                                            Text(text("Undo|Отменить"))
                                        }
                                    }
                                }
                            }

                        lastBatch
                            ?.takeIf { it.profile == profile }
                            ?.let { batch ->
                                Snackbar(
                                    action = {
                                        TextButton(
                                            onClick = { moveDates(batch, true) },
                                            enabled = !rescheduling,
                                        ) {
                                            Text(
                                                text("Undo|Отменить"),
                                                color = colors.inversePrimary,
                                            )
                                        }
                                    }
                                ) {
                                    Text(text("Rescheduled|Перенесено") + " · " + batch.dates.size)
                                }
                            }
                    }
            },
            floatingActionButton = {
                if (
                    screen == "list" &&
                        bound("inbox").isNotEmpty() &&
                        !searchOpen &&
                        !reordering &&
                        view !in listOf("tags", "trash")
                )
                    FloatingActionButton(
                        onClick = {
                            val d =
                                when (view) {
                                    "today" -> today.toString()
                                    "tomorrow",
                                    "next" -> today.plusDays(1).toString()
                                    else -> ""
                                }
                            editingExisting = false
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
                        containerColor = colors.primaryContainer,
                        contentColor = colors.onPrimaryContainer,
                        shape = CircleShape,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_plus_large),
                            text("New task|Новая задача"),
                            Modifier.size(21.dp),
                        )
                    }
            },
        ) { pad ->
            Column(
                Modifier.padding(pad)
                    .imePadding()
                    .fillMaxSize()
                    .padding(horizontal = if (isTablet) 26.dp else 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (screen == "list" && searchOpen) {
                        val focus = remember { FocusRequester() }
                        LaunchedEffect(Unit) { focus.requestFocus() }
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            modifier = Modifier.fillMaxWidth().focusRequester(focus),
                            placeholder = { Text(text("Search all tasks|Поиск по задачам")) },
                            singleLine = true,
                            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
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
                        val onList = screen == "list"
                        if (onList && !view.startsWith("tag:")) {
                            Tool(
                                if (isTablet && sidebarShown) R.drawable.ic_panel
                                else R.drawable.ic_panel_open,
                                "Sidebar|Боковая панель",
                            ) {
                                if (isTablet) {
                                    sidebarShown = !sidebarShown
                                    navPrefs
                                        .edit()
                                        .putBoolean("sidebar_shown", sidebarShown)
                                        .apply()
                                } else scope.launch { drawerState.open() }
                            }
                        } else
                            IconButton(onClick = ::goBack) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, text("Back|Назад"))
                            }
                        Text(
                            if (!onList || scrolled) screenTitle else "",
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (onList) {
                            if (reordering)
                                TextButton(onClick = { reordering = false }) {
                                    Text(text("Done|Готово"))
                                }
                            else if (!isTablet || !sidebarShown)
                                Tool(R.drawable.ic_search, "Search|Поиск") { searchOpen = true }
                            if (view != "tags")
                                Box {
                                    Tool(R.drawable.ic_sort, "Sort|Сортировка") {
                                        sortMenuOpen = true
                                    }
                                    DropdownMenu(
                                        expanded = sortMenuOpen,
                                        onDismissRequest = { sortMenuOpen = false },
                                    ) {
                                        if (liveChildrenByParent.isNotEmpty()) {
                                            val parents =
                                                orderedSelected.mapNotNull { (task, _) ->
                                                    task.getString("id").takeIf {
                                                        it in liveChildrenByParent
                                                    }
                                                }
                                            val expand =
                                                parents.any {
                                                    if (isDateView) expandedDateTasks[it] != true
                                                    else collapsedTasks[it] == true
                                                }
                                            if (parents.isNotEmpty())
                                                DropdownMenuItem(
                                                    text = {
                                                        Text(
                                                            if (expand)
                                                                text(
                                                                    "Expand subtasks|Развернуть подзадачи"
                                                                )
                                                            else
                                                                text(
                                                                    "Collapse subtasks|Свернуть подзадачи"
                                                                )
                                                        )
                                                    },
                                                    onClick = {
                                                        sortMenuOpen = false
                                                        for (id in liveChildrenByParent.keys) if (
                                                            isDateView
                                                        )
                                                            expandedDateTasks[id] = expand
                                                        else collapsedTasks[id] = !expand
                                                    },
                                                )
                                        }
                                        if (
                                            sortMode == "manual" &&
                                                view != "trash" &&
                                                selected.size > 1
                                        )
                                            DropdownMenuItem(
                                                text = {
                                                    Text(text("Reorder tasks|Порядок задач"))
                                                },
                                                onClick = {
                                                    reordering = !reordering
                                                    sortMenuOpen = false
                                                },
                                            )
                                        HorizontalDivider()
                                        listOf(
                                                "manual" to "Manual|Вручную",
                                                "date" to "By date|По дате",
                                                "priority" to "By priority|По приоритету",
                                                "title" to "By title|По названию",
                                            )
                                            .forEach { (mode, lbl) ->
                                                DropdownMenuItem(
                                                    text = { Text(text(lbl)) },
                                                    trailingIcon =
                                                        if (sortMode == mode) {
                                                            {
                                                                Icon(
                                                                    Icons.Rounded.Check,
                                                                    contentDescription = null,
                                                                )
                                                            }
                                                        } else null,
                                                    onClick = {
                                                        sortMenuOpen = false
                                                        reordering = false
                                                        runEdit(false) {
                                                            store.patchPreferences(
                                                                JSONObject().put("sortMode", mode)
                                                            )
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
                                            contentDescription =
                                                text("Project actions|Действия проекта"),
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
                                                        if (showDone)
                                                            text(
                                                                "Hide completed|Скрыть выполненные"
                                                            )
                                                        else
                                                            text(
                                                                "Show completed|Показать выполненные"
                                                            )
                                                    )
                                                },
                                                onClick = {
                                                    projectMenuOpen = false
                                                    runEdit(false) {
                                                        store.patchProject(
                                                            view,
                                                            JSONObject()
                                                                .put("showCompleted", !showDone),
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
                                                draft =
                                                    JSONObject().put("icon", "📂").put("color", "")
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
                                        val isArch = current.optBoolean("archived")
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    if (isArch) text("Unarchive|Из архива")
                                                    else text("Archive|В архив")
                                                )
                                            },
                                            onClick = {
                                                projectMenuOpen = false
                                                val targetArch = !isArch
                                                if (targetArch) view = "today"
                                                runEdit(false) {
                                                    store.patchProject(
                                                        current.getString("id"),
                                                        JSONObject().put("archived", targetArch),
                                                    )
                                                }
                                            },
                                        )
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
                state.rows("projectDrafts").firstOrNull()?.let { project ->
                    TextButton(
                        onClick = {
                            runEdit(false) { store.retryProject(profile, project.getString("id")) }
                        }
                    ) {
                        Text(
                            text("Retry creating project|Повторить создание проекта") +
                                " · " +
                                project.optString("name")
                        )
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
                            Text(text("Save copy|Сохранить копию"))
                        }
                    }
                }
                if (infoBanner.isNotEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                    ) {
                        Row(
                            Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(infoBanner, Modifier.weight(1f), fontSize = 13.sp)
                            TextButton(
                                onClick = {
                                    infoBanner = ""
                                    infoBannerSensitive = false
                                }
                            ) {
                                Text("×")
                            }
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
                            page = settingsPage,
                            selectPage = { settingsPage = it },
                            store = store,
                            state = state,
                            online = online,
                            themePref = themePref,
                            onThemeChange = onThemeChange,
                            langPref = langPref,
                            onLangChange = onLangChange,
                            iconStyle = iconStyle,
                            onIconStyleChange = onIconStyleChange,
                            localCount = localCount,
                            onLocalMigrated = { ap, at ->
                                localCount = 0
                                infoBanner =
                                    text("Imported|Перенесено") +
                                        ": $at (${text("Projects|Проектов")}: $ap)"
                                infoBannerSensitive = false
                                refresh()
                            },
                            secureEverywhere = secureEverywhere,
                            onSecureEverywhereChange = onSecureEverywhereChange,
                            onInfo = { msg, sensitive ->
                                infoBanner = msg
                                infoBannerSensitive = sensitive
                            },
                            onError = { status = it },
                            onImportIcs = { picker.launch(arrayOf("*/*")) },
                            onImportCalDav = { caldavOpen = true },
                            onLocal = {
                                infoBanner = ""
                                infoBannerSensitive = false
                                lastUndo = null
                                view = "today"
                                query = ""
                                searchOpen = false
                                runEdit { store.local() }
                            },
                            onLogout = {
                                infoBanner = ""
                                infoBannerSensitive = false
                                lastUndo = null
                                view = "today"
                                query = ""
                                searchOpen = false
                                runEdit { store.logout() }
                            },
                            onLogin = { host, c ->
                                scope.launch {
                                    try {
                                        val res =
                                            withContext(Dispatchers.IO) { store.login(host, c) }
                                        state = res
                                        lastUndo = null
                                        view = "today"
                                        query = ""
                                        searchOpen = false
                                        val arr = res.optJSONArray("lastRecoveryCodes")
                                        if (arr != null && arr.length() > 0) {
                                            val codes =
                                                (0 until arr.length()).map { arr.getString(it) }
                                            infoBanner =
                                                text(
                                                    "Save recovery codes:|Сохрани резервные коды:"
                                                ) + " " + codes.joinToString("  ")
                                            infoBannerSensitive = true
                                        } else {
                                            infoBanner = ""
                                            infoBannerSensitive = false
                                        }
                                        screen = "list"
                                        status = ""
                                        if (res.optString("id") != "local") refresh()
                                    } catch (e: Exception) {
                                        status =
                                            e.message?.takeIf {
                                                it.startsWith("HTTP") || it.startsWith("HINA-")
                                            }
                                                ?: text(
                                                    "Check input or connection|Проверь данные и подключение"
                                                )
                                    }
                                }
                            },
                            onDomainChanged = { updated ->
                                state = updated
                                infoBanner =
                                    text(
                                        "Server domain verified & updated|Домен сервера проверен и обновлён"
                                    )
                                infoBannerSensitive = false
                            },
                            onPrefsUpdated = { updated -> state = updated },
                        )
                    "project",
                    "edit_project" ->
                        ProjectForm(
                            initial = draft,
                            isEdit = screen == "edit_project",
                            parentId = if (screen == "project") current?.optString("id") else null,
                            onSave = { name, icon, color, description ->
                                if (screen == "edit_project") {
                                    val pid = draft.getString("id")
                                    runEdit {
                                        store.patchProject(
                                            pid,
                                            JSONObject()
                                                .put("name", name)
                                                .put("icon", icon)
                                                .put("color", color)
                                                .put("description", description),
                                        )
                                    }
                                } else {
                                    val p =
                                        JSONObject()
                                            .put("id", uuid())
                                            .put("name", name)
                                            .put("icon", icon)
                                            .put("color", color)
                                            .put("description", description)
                                    if (current != null) p.put("parent", view)
                                    runEdit { store.edit(profile, p, true) }
                                }
                            },
                        )
                    "share" -> {
                        val rootId = current?.optNonNullString("root")?.ifBlank { view } ?: view
                        var login by remember(view) { mutableStateOf("") }
                        var inviteColor by remember(view) { mutableStateOf("") }
                        var targetActorId by remember(view) { mutableStateOf<String?>(null) }
                        val me = state.optString("login")
                        val meId = state.optString("id").substringAfter("|", "")
                        val isOwner = meId.isNotEmpty() && current?.optNonNullString("owner") == meId
                        val curMembers = current?.rows("members").orEmpty()
                        val activeEntry =
                            if (targetActorId != null) curMembers.find { it.optString("id") == targetActorId }
                            else curMembers.find { it.optString("login") == me }
                        val entryKey = activeEntry?.toString().orEmpty()
                        var mColor by remember(view, targetActorId, entryKey) { mutableStateOf(activeEntry?.optNonNullString("color").orEmpty()) }
                        var mRole by remember(view, targetActorId, entryKey) { mutableStateOf(activeEntry?.optNonNullString("role").orEmpty().ifBlank { "editor" }) }
                        var nCreate by remember(view, targetActorId, entryKey) { mutableStateOf(activeEntry?.optBoolean("notifyCreate", true) ?: true) }
                        var nEdit by remember(view, targetActorId, entryKey) { mutableStateOf(activeEntry?.optBoolean("notifyEdit", true) ?: true) }
                        var nDelete by remember(view, targetActorId, entryKey) { mutableStateOf(activeEntry?.optBoolean("notifyDelete", true) ?: true) }
                        var nComplete by remember(view, targetActorId, entryKey) { mutableStateOf(activeEntry?.optBoolean("notifyComplete", true) ?: true) }
                        var nComment by remember(view, targetActorId, entryKey) { mutableStateOf(activeEntry?.optBoolean("notifyComment", true) ?: true) }
                        var nInvite by remember(view, targetActorId, entryKey) { mutableStateOf(activeEntry?.optBoolean("notifyInvite", true) ?: true) }
                        Column(
                            Modifier.verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (isOwner) {
                                Field("Member login|Логин участника", login) { login = it }
                                Text(text("Invite color|Цвет участника"), fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                                Strip {
                                    colorSwatches.forEach { hex ->
                                        val c = parseColorHex(hex) ?: MaterialTheme.colorScheme.surfaceVariant
                                        Box(
                                            Modifier.size(26.dp)
                                                .background(c, CircleShape)
                                                .border(
                                                    if (inviteColor == hex) 3.dp else 1.dp,
                                                    if (inviteColor == hex) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                                    CircleShape,
                                                )
                                                .clickable { inviteColor = hex }
                                        )
                                    }
                                }
                                Button(
                                    enabled = login.isNotBlank(),
                                    onClick = {
                                        val targetLogin = login.trim()
                                        val targetColor = inviteColor
                                        login = ""
                                        inviteColor = ""
                                        runEdit(false) {
                                            store.share(profile, rootId, targetLogin, targetColor)
                                            store.load()
                                        }
                                    },
                                ) { Text(text("Share entire project|Открыть доступ ко всему проекту")) }
                            }
                            if (curMembers.isNotEmpty()) {
                                if (isOwner) HorizontalDivider()
                                Text(text("Members|Участники"), fontWeight = FontWeight.Bold)
                                curMembers.forEach { m ->
                                    val mId = m.optString("id")
                                    val mLogin = m.optString("login")
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            "• $mLogin (${m.optString("role")})",
                                            Modifier.weight(1f),
                                            fontSize = 13.sp,
                                        )
                                        if (isOwner) {
                                            FilterChip(
                                                selected = targetActorId == mId,
                                                onClick = { targetActorId = if (targetActorId == mId) null else mId },
                                                label = { Text(text("Prefs|Настр."), fontSize = 11.sp) },
                                            )
                                            if (mLogin != me) {
                                                TextButton(
                                                    onClick = {
                                                        if (targetActorId == mId) targetActorId = null
                                                        runEdit(false) {
                                                            store.share(profile, rootId, mLogin, remove = true)
                                                            store.load()
                                                        }
                                                    }
                                                ) { Text(text("Remove|Убрать"), color = MaterialTheme.colorScheme.error) }
                                            }
                                        }
                                    }
                                }
                                if (!(isOwner && targetActorId == null)) {
                                    HorizontalDivider()
                                    Text(
                                        buildString {
                                            append(text("Project notifications|Уведомления по проекту"))
                                            val editingWho = activeEntry?.optNonNullString("login").orEmpty()
                                            if (editingWho.isNotEmpty()) append(" · $editingWho")
                                        },
                                        fontWeight = FontWeight.Bold,
                                    )
                                    if (isOwner && targetActorId != null) {
                                        Strip {
                                            Text(text("Role|Роль"), fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                                            FilterChip(
                                                selected = mRole != "viewer",
                                                onClick = { mRole = "editor" },
                                                label = { Text(text("Editor|Редактор")) },
                                            )
                                            FilterChip(
                                                selected = mRole == "viewer",
                                                onClick = { mRole = "viewer" },
                                                label = { Text(text("Viewer|Наблюдатель")) },
                                            )
                                        }
                                    }
                                    Strip {
                                        FilterChip(nCreate, { nCreate = !nCreate }, { Text(text("Create|Создание")) })
                                        FilterChip(nEdit, { nEdit = !nEdit }, { Text(text("Edit|Правка")) })
                                        FilterChip(nDelete, { nDelete = !nDelete }, { Text(text("Delete|Удаление")) })
                                    }
                                    Strip {
                                        FilterChip(nComplete, { nComplete = !nComplete }, { Text(text("Complete|Выполнение")) })
                                        FilterChip(nComment, { nComment = !nComment }, { Text(text("Comment|Комментарий")) })
                                        FilterChip(nInvite, { nInvite = !nInvite }, { Text(text("Invite|Приглашение")) })
                                    }
                                    Strip {
                                        colorSwatches.forEach { hex ->
                                            val c = parseColorHex(hex) ?: MaterialTheme.colorScheme.surfaceVariant
                                            Box(
                                                Modifier.size(26.dp)
                                                    .background(c, CircleShape)
                                                    .border(
                                                        if (mColor == hex) 3.dp else 1.dp,
                                                        if (mColor == hex) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                                        CircleShape,
                                                    )
                                                    .clickable { mColor = hex }
                                            )
                                        }
                                    }
                                    Button(
                                        onClick = {
                                            val body =
                                                JSONObject()
                                                    .put("color", mColor)
                                                    .put("notifyCreate", nCreate)
                                                    .put("notifyEdit", nEdit)
                                                    .put("notifyDelete", nDelete)
                                                    .put("notifyComplete", nComplete)
                                                    .put("notifyComment", nComment)
                                                    .put("notifyInvite", nInvite)
                                            targetActorId?.let {
                                                body.put("actor", it)
                                                if (isOwner) body.put("role", mRole)
                                            }
                                            scope.launch {
                                                runCatching {
                                                    withContext(Dispatchers.IO) { store.updateMemberSettings(rootId, body) }
                                                }.onSuccess {
                                                    infoBanner = text("Saved|Сохранено")
                                                    infoBannerSensitive = false
                                                    refresh()
                                                }.onFailure { e -> status = e.message ?: "Error" }
                                            }
                                        }
                                    ) { Text(text("Save notifications|Сохранить уведомления")) }
                                }
                            }
                        }
                    }
                    "edit" ->
                        EditTask(
                            state = state,
                            t = draft,
                            projects = projects.filterNot { it.optBoolean("deleted") },
                            allTasks = tasks,
                            taskById = taskById,
                            childrenByParent = liveChildrenByParent,
                            staged = staged,
                            linkedDrafts = linkedDrafts,
                            removeStaged = { staged = staged - it },
                            shareWarning = shareTargetWarning,
                            onOpenUri = { uri ->
                                val resolved = resolveMappedFileUri(uri, actCtx)
                                runCatching {
                                        actCtx.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse(resolved))
                                        )
                                    }
                                    .onFailure {
                                        status =
                                            "HINA-MOB07 " +
                                                text("Cannot open link|Не удалось открыть ссылку")
                                    }
                            },
                            onOpenTask = { target ->
                                shareTargetWarning = false
                                editingExisting = true
                                draft = linkedDrafts[target.optString("id")]?.base ?: target
                                screen = "edit"
                            },
                            onToggleChild = { child, done ->
                                save(
                                    child.copyJson().put("done", done),
                                    closeScreen = false,
                                    original = child,
                                )
                            },
                            onDeleteChild = { child ->
                                save(
                                    child.copyJson().put("deleted", true),
                                    closeScreen = false,
                                    original = child,
                                )
                            },
                            onCreateChild = { parentTask, title ->
                                val child =
                                    JSONObject()
                                        .put("id", uuid())
                                        .put("project", parentTask.optString("project"))
                                        .put("parent", parentTask.optString("id"))
                                        .put("title", title)
                                        .put("done", false)
                                        .put("priority", 4)
                                        .put("sortOrder", "n")
                                for (k in
                                    listOf(
                                        "day",
                                        "time",
                                        "zone",
                                        "daily",
                                        "repeat",
                                        "anchorDay",
                                        "priority",
                                        "color",
                                    )) {
                                    if (parentTask.has(k) && !parentTask.isNull(k))
                                        child.put(k, parentTask.get(k))
                                }
                                parentTask.optJSONObject("recurrence")?.copyJson()?.let { rec ->
                                    rec.remove("completedCount")
                                    rec.remove("consumedCount")
                                    child.put("recurrence", rec)
                                }
                                if (editingExisting) save(child, closeScreen = false)
                                else staged = staged + child
                            },
                            save = {
                                shareTargetWarning = false
                                save(
                                    it,
                                    original = if (editingExisting) draft else null,
                                    children = staged,
                                )
                            },
                        )
                    else -> {
                        val directChildParents = visibleChildren.keys
                        val memberColors =
                            remember(projects) {
                                val m = HashMap<Pair<String, String>, Color>()
                                projects.forEach { p ->
                                    val pid = p.optString("id")
                                    p.rows("members").forEach { mem ->
                                        parseColorHex(mem.optNonNullString("color"))?.let { col ->
                                            m[pid to mem.optString("login")] = col
                                        }
                                    }
                                }
                                m
                            }
                        val defaultOnSurface = colors.onSurface
                        val defaultOutline = colors.onSurfaceVariant
                        val fallbackStrike = remember {
                            listOf(
                                Color(0xff9372df),
                                Color(0xffcd6d40),
                                Color(0xff368b7a),
                                Color(0xff527dbb),
                            )
                        }
                        val todayStr = today.toString()
                        val idxMap =
                            remember(selected) {
                                selected.mapIndexed { i, t -> t.getString("id") to i }.toMap()
                            }
                        val headers =
                            remember(orderedSelected, view, query, todayStr) {
                                val first = mutableMapOf<Boolean, String>()
                                if (view == "today" && query.isEmpty())
                                    for ((row, depth) in orderedSelected) {
                                        if (depth != 0) continue
                                        val day = row.optNonNullString("day")
                                        first.putIfAbsent(
                                            day.isNotEmpty() &&
                                                day < todayStr &&
                                                !row.optBoolean("done"),
                                            row.getString("id"),
                                        )
                                        if (first.size == 2) break
                                    }
                                first
                            }
                        fun rowMeta(t: JSONObject): TaskRowMeta {
                            val tid = t.getString("id")
                            val day = t.optNonNullString("day")
                            val done = t.optBoolean("done")
                            val late = day.isNotEmpty() && day < todayStr && !done
                            val header =
                                if (headers[late] != tid) null
                                else if (late) text("Overdue|Просрочено") else label("today")
                            val byName = t.optNonNullString("byName")
                            val strikeColor =
                                if (done && byName.isNotEmpty()) {
                                    memberColors[t.optString("project") to byName]
                                        ?: fallbackStrike[byName.hashCode().and(3)]
                                } else defaultOnSurface
                            val dotColor = parseColorHex(t.optNonNullString("color"))
                            val projName =
                                projectById[t.optString("project")]
                                    ?.let {
                                        if (it.optString("id") == view) ""
                                        else label(it.optString("name"))
                                    }
                                    .orEmpty()
                            val missedBadge =
                                if (late && t.optBoolean("daily"))
                                    missedCount(t, today)
                                        .takeIf { it > 1 }
                                        ?.let { "×$it" }
                                        .orEmpty()
                                else ""
                            val tagsStr = taskTags(t).joinToString(" ") { "#$it" }
                            val kidsArr = childCounts[tid]
                            val kidsBadge =
                                if (kidsArr != null && kidsArr[1] > 0) "${kidsArr[0]}/${kidsArr[1]}"
                                else null
                            val parId = t.optNonNullString("parent")
                            val parentLabel =
                                if (isFlatView && parId.isNotEmpty()) {
                                    taskById[parId]?.optString("title")?.let { "↳ $it" }
                                } else null
                            val imgCount = t.optJSONArray("images")?.length() ?: 0
                            val cmtCount = t.optJSONArray("comments")?.length() ?: 0
                            val extras =
                                listOfNotNull(
                                        if (t.optNonNullString("url").isNotBlank()) "🔗" else null,
                                        if (t.optNonNullString("fileUrl").isNotBlank()) "📁"
                                        else null,
                                        if (imgCount > 0) "🖼$imgCount" else null,
                                        if (cmtCount > 0) "💬$cmtCount" else null,
                                        kidsBadge,
                                    )
                                    .joinToString(" ")
                            val compAt = t.optNonNullString("completedAt")
                            val compAtBadge =
                                if (done && compAt.isNotBlank())
                                    "✓ " + compAt.take(16).replace('T', ' ')
                                else ""
                            val compCntBadge =
                                t.optInt("completedCount", 0)
                                    .takeIf { it > 0 }
                                    ?.let { "↻$it" }
                                    .orEmpty()
                            val sub =
                                listOf(
                                        missedBadge,
                                        t.optNonNullString("time"),
                                        compAtBadge,
                                        compCntBadge,
                                        projName,
                                        parentLabel.orEmpty(),
                                        tagsStr,
                                        extras,
                                    )
                                    .filter { it.isNotBlank() }
                                    .joinToString(" · ")
                            return TaskRowMeta(
                                recurring = t.optBoolean("daily"),
                                description = t.optNonNullString("description").isNotBlank(),
                                title = t.optString("title"),
                                day = day,
                                done = done,
                                late = late,
                                sectionHeader = header,
                                strikeColor = strikeColor,
                                priority = t.optInt("priority", 4),
                                dotColor = dotColor,
                                byInitials =
                                    if (done && byName.isNotEmpty()) initials(byName) else null,
                                subtitle = sub,
                                selectedIndex = idxMap[tid] ?: -1,
                            )
                        }
                        val wide =
                            (viewport - if (isTablet && sidebarShown) railWidth.toInt() else 0) >=
                                650 && density.fontScale <= 1.2f
                        val stepPx = with(density) { 80.dp.toPx() }
                        val latestSelected = rememberUpdatedState(selected)
                        val showManualSort =
                            reordering && sortMode == "manual" && view != "trash" && query.isBlank()
                        fun moveTask(id: String, delta: Int) {
                            val ids =
                                latestSelected.value.map { it.getString("id") }.toMutableList()
                            val from = ids.indexOf(id)
                            if (from < 0) return
                            val to = (from + delta).coerceIn(ids.indices)
                            if (from == to) return
                            ids.add(to, ids.removeAt(from))
                            runEdit(false) { store.reorder(profile, ids) }
                        }
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(top = 4.dp, bottom = 96.dp),
                        ) {
                            if (!searchOpen)
                                item(key = "__heading__") {
                                    ListHeading(
                                        view,
                                        listTitle,
                                        today,
                                        current?.let { parseColorHex(it.optString("color")) },
                                        viewCounts.progress[view] ?: 0f,
                                    )
                                }
                            if (view == "tags" && query.isBlank()) {
                                items(tagCounts.keys.toList(), key = { "tag:$it" }) { tag ->
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .clickable { navigate("tag:" + tag) }
                                            .padding(horizontal = 10.dp, vertical = 13.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        TabIcon("tags")
                                        Text(
                                            tag,
                                            Modifier.weight(1f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            tagCounts[tag].toString(),
                                            color = colors.onSurfaceVariant,
                                        )
                                        Icon(
                                            painterResource(R.drawable.ic_chevron_right),
                                            null,
                                            Modifier.size(16.dp),
                                        )
                                    }
                                }
                                if (tagCounts.isNotEmpty()) return@LazyColumn
                            }
                            if (view == "trash" && query.isEmpty()) {
                                item(key = "__trash_header__") {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(
                                            Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.End,
                                        ) {
                                            OutlinedButton(
                                                onClick = { runEdit(false) { store.purgeTrash() } }
                                            ) {
                                                Text(text("Purge trash|Очистить корзину"))
                                            }
                                        }
                                        val trashedProjs =
                                            projects.filter { it.optBoolean("deleted") }
                                        if (trashedProjs.isNotEmpty()) {
                                            Text(
                                                text("Trashed projects|Удалённые проекты"),
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 13.sp,
                                            )
                                            trashedProjs.forEach { tp ->
                                                Surface(
                                                    shape = RoundedCornerShape(12.dp),
                                                    modifier = Modifier.fillMaxWidth(),
                                                ) {
                                                    Row(
                                                        Modifier.padding(
                                                            horizontal = 12.dp,
                                                            vertical = 6.dp,
                                                        ),
                                                        verticalAlignment =
                                                            Alignment.CenterVertically,
                                                    ) {
                                                        Text(
                                                            tp.optString("name"),
                                                            Modifier.weight(1f),
                                                        )
                                                        TextButton(
                                                            onClick = {
                                                                runEdit(false) {
                                                                    store.restoreProject(
                                                                        tp.getString("id")
                                                                    )
                                                                }
                                                            }
                                                        ) {
                                                            Text(text("Restore|Восстановить"))
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            if (selected.isEmpty()) item { EmptyPlanner(query.isNotBlank(), view) }
                            items(
                                orderedSelected,
                                key = { it.first.getString("id") },
                                contentType = { "task" },
                            ) { (t, depth) ->
                                val tidStr = t.getString("id")
                                val meta = rowMeta(t)
                                meta.sectionHeader?.let { hdr ->
                                    Column(
                                        Modifier.padding(
                                            start = 8.dp,
                                            end = 8.dp,
                                            top =
                                                if (headers[true] != null && !meta.late) 22.dp
                                                else 0.dp,
                                            bottom = 3.dp,
                                        )
                                    ) {
                                        Row(
                                            Modifier.fillMaxWidth().heightIn(min = 44.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                hdr,
                                                Modifier.weight(1f).semantics { heading() },
                                                style = MaterialTheme.typography.titleMedium,
                                            )
                                            if (meta.late) {
                                                val caption = text("Reschedule|Перепланировать")
                                                if (viewport > 355 && density.fontScale <= 1.05f)
                                                    TextButton(
                                                        onClick = { showDate = true },
                                                        contentPadding =
                                                            PaddingValues(horizontal = 4.dp),
                                                    ) {
                                                        Icon(
                                                            painterResource(
                                                                R.drawable.ic_calendar_days
                                                            ),
                                                            null,
                                                            Modifier.size(16.dp),
                                                            tint = colors.onSurface,
                                                        )
                                                        Text(
                                                            " " + caption,
                                                            color = colors.onSurface,
                                                            fontWeight = FontWeight.Bold,
                                                        )
                                                    }
                                                else
                                                    Tool(R.drawable.ic_calendar_days, caption) {
                                                        showDate = true
                                                    }
                                            }
                                        }
                                        HorizontalDivider()
                                    }
                                }
                                val expanded =
                                    if (tidStr !in directChildParents) null
                                    else if (isDateView) expandedDateTasks[tidStr] == true
                                    else collapsedTasks[tidStr] != true
                                val canMove = showManualSort && meta.selectedIndex >= 0
                                TaskLine(
                                    meta,
                                    depth,
                                    today,
                                    wide,
                                    expanded,
                                    expand = {
                                        if (isDateView) expandedDateTasks[tidStr] = expanded != true
                                        else collapsedTasks[tidStr] = expanded == true
                                    },
                                    canComplete = view != "trash" && !(meta.done && meta.recurring),
                                    onDone = { done ->
                                        save(
                                            t.copyJson().put("done", done),
                                            closeScreen = false,
                                            original = t,
                                        )
                                    },
                                    open = {
                                        editingExisting = true
                                        shareTargetWarning = false
                                        draft = linkedDrafts[tidStr]?.base ?: t
                                        screen = "edit"
                                    },
                                    reorder = canMove,
                                ) {
                                    if (canMove) {
                                        val move =
                                            rememberUpdatedState<(Int) -> Unit> { delta ->
                                                moveTask(tidStr, delta)
                                            }
                                        Text(
                                            "≡",
                                            fontSize = 22.sp,
                                            color = defaultOutline,
                                            modifier =
                                                Modifier.padding(horizontal = 14.dp).pointerInput(
                                                    tidStr,
                                                    stepPx,
                                                ) {
                                                    var drag = 0f
                                                    detectVerticalDragGestures(
                                                        onDragStart = { drag = 0f },
                                                        onDragEnd = {
                                                            move.value((drag / stepPx).toInt())
                                                        },
                                                    ) { change, amount ->
                                                        change.consume()
                                                        drag += amount
                                                    }
                                                },
                                        )
                                        MoveButtons(
                                            meta.selectedIndex,
                                            selected.lastIndex,
                                            move.value,
                                        )
                                    }
                                    if (view == "trash" && t.optBoolean("deleted"))
                                        Tool(
                                            R.drawable.ic_trash,
                                            "Delete permanently|Удалить навсегда",
                                        ) {
                                            runEdit(false) { store.purgeTrashItem(tidStr) }
                                        }
                                }
                                if (isDateView && expanded == true) {
                                    val hidden = hiddenSubCounts[tidStr] ?: 0
                                    val all = showAllSubtasksTasks[tidStr] == true
                                    if (hidden > 0 || all)
                                        TextButton(
                                            onClick = { showAllSubtasksTasks[tidStr] = !all },
                                            modifier = Modifier.padding(start = 60.dp),
                                        ) {
                                            Text(
                                                if (all) text("Match date|По дате")
                                                else
                                                    text("All subtasks|Все подзадачи") + " +$hidden"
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

    if (isTablet) {
        Row(Modifier.fillMaxSize()) {
            if (sidebarShown) {
                drawerContent()
                Box(
                    Modifier.fillMaxHeight()
                        .width(9.dp)
                        .background(colors.background)
                        .draggable(
                            rememberDraggableState { delta ->
                                railWidth =
                                    (railWidth + delta / density.density).coerceIn(246f, maxRail)
                            },
                            Orientation.Horizontal,
                            onDragStopped = {
                                navPrefs.edit().putFloat("rail_width", railWidth).apply()
                            },
                        )
                ) {
                    Box(Modifier.fillMaxHeight().width(1.dp).background(colors.outlineVariant))
                }
            }
            Box(Modifier.weight(1f)) { mainScaffold() }
        }
    } else {
        ModalNavigationDrawer(
            drawerState = drawerState,
            gesturesEnabled = screen == "list",
            drawerContent = drawerContent,
            content = mainScaffold,
        )
    }
}

@Composable
private fun ProjectForm(
    initial: JSONObject,
    isEdit: Boolean,
    parentId: String?,
    onSave: (String, String, String, String) -> Unit,
) {
    val formKey = Triple(initial.optString("id"), isEdit, parentId)
    var name by remember(formKey) { mutableStateOf(initial.optString("name")) }
    var icon by remember(formKey) { mutableStateOf(initial.optString("icon", "📂").ifBlank { "📂" }) }
    var color by remember(formKey) { mutableStateOf(initial.optString("color")) }
    var description by remember(formKey) { mutableStateOf(initial.optString("description")) }
    var group by remember(formKey) { mutableStateOf("💻") }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            if (isEdit) text("Edit project|Изменить проект")
            else if (parentId != null) text("New subproject|Новый подпроект")
            else text("New project|Новый проект"),
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
        )
        Field("Project name|Название проекта", name) { name = it }
        Field("Description|Описание", description, lines = 2) { description = it.take(4096) }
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
            onClick = { onSave(name.trim(), icon.ifBlank { "📂" }, color, description.trim()) },
        ) { Text(text("Save|Сохранить")) }
    }
}

@Composable
private fun SettingsScreen(
    page: String,
    selectPage: (String) -> Unit,
    store: Store,
    state: JSONObject,
    online: Boolean,
    themePref: String,
    onThemeChange: (String) -> Unit,
    langPref: String,
    onLangChange: (String) -> Unit,
    iconStyle: String,
    onIconStyleChange: (String) -> Unit,
    localCount: Int,
    onLocalMigrated: (Int, Int) -> Unit,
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
    val profileId = state.optString("id")
    var pushMode by remember {
        mutableStateOf(prefs.getString("push_mode", "periodic") ?: "periodic")
    }
    var lastSyncAt by remember { mutableStateOf(prefs.getString("last_sync_at", "").orEmpty()) }
    var protocolWarning by remember { mutableStateOf(prefs.getBoolean("protocol_warning", false)) }
    var pushStatus by remember { mutableStateOf(prefs.getString("push_status", "").orEmpty()) }
    DisposableEffect(prefs) {
        val listener =
            android.content.SharedPreferences.OnSharedPreferenceChangeListener { settings, key ->
                when (key) {
                    "last_sync_at" -> lastSyncAt = settings.getString(key, "").orEmpty()
                    "protocol_warning" -> protocolWarning = settings.getBoolean(key, false)
                    "push_status" -> pushStatus = settings.getString(key, "").orEmpty()
                }
            }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    var host by remember(profileId) { mutableStateOf(state.optString("host", "https://")) }
    var name by remember(profileId) { mutableStateOf(state.optString("login")) }
    var pw by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var recovery by remember { mutableStateOf("") }
    var invite by remember { mutableStateOf("") }
    var tokName by remember { mutableStateOf("n8n") }
    var tokNeverExpires by remember { mutableStateOf(false) }
    var tokExpiryDays by remember { mutableStateOf("90") }
    var tokAllProjects by remember { mutableStateOf(true) }
    val tokProjectIds = remember(profileId) { mutableStateMapOf<String, Boolean>() }
    val tokPerms = remember {
        mutableStateMapOf<String, Boolean>().apply {
            allTokenPerms.forEach { p -> put(p, p != "webhooks:manage") }
        }
    }
    var sessions by remember(profileId) { mutableStateOf<List<JSONObject>>(emptyList()) }
    var grants by remember(profileId) { mutableStateOf<List<JSONObject>>(emptyList()) }
    var webhooks by remember(profileId) { mutableStateOf<List<JSONObject>>(emptyList()) }
    var serverInfo by remember(profileId) { mutableStateOf("") }
    var regenCode by remember(profileId) { mutableStateOf("") }
    var userColor by
        remember(profileId, state.optJSONObject("preferences")?.optNonNullString("userColor")) {
            mutableStateOf(
                state.optJSONObject("preferences")?.optNonNullString("userColor").orEmpty()
            )
        }
    var whName by remember { mutableStateOf("") }
    var whUrl by remember { mutableStateOf("https://") }
    var whAllProjects by remember { mutableStateOf(true) }
    val whProjectIds = remember(profileId) { mutableStateMapOf<String, Boolean>() }
    val whEvents = remember {
        mutableStateMapOf<String, Boolean>().apply {
            allWebhookEvents.forEach { ev -> put(ev, true) }
        }
    }
    var defRemTime by
        remember(
            profileId,
            state.optJSONObject("preferences")?.optNonNullString("defaultReminderTime"),
        ) {
            mutableStateOf(
                state
                    .optJSONObject("preferences")
                    ?.optNonNullString("defaultReminderTime", "09:00")
                    ?.ifBlank { "09:00" } ?: "09:00"
            )
        }
    var mapRemote by remember { mutableStateOf("") }
    var mapLocal by remember { mutableStateOf("") }
    var mappings by remember {
        mutableStateOf(
            runCatching {
                    val arr = JSONArray(prefs.getString("path_mappings", "[]") ?: "[]")
                    (0 until arr.length()).mapNotNull { i ->
                        val o = arr.optJSONObject(i) ?: return@mapNotNull null
                        o.optString("remote") to o.optString("local")
                    }
                }
                .getOrDefault(emptyList<Pair<String, String>>())
        )
    }
    var remCodes by remember(profileId) { mutableStateOf(0) }
    val secret = remember { newSeed() }

    LaunchedEffect(online, profileId) {
        if (online) {
            val (sRes, gRes, wRes, iRes) =
                withContext(Dispatchers.IO) {
                    val s = runCatching { store.listSessions() }.getOrNull()
                    val g = runCatching { store.listGrants() }.getOrNull()
                    val w = runCatching { store.listWebhooks() }.getOrNull()
                    val inf = runCatching { store.fetchInfo() }.getOrNull()
                    listOf(s, g, w, inf)
                }
            sRes?.let { s ->
                sessions = s.rows("sessions")
                remCodes = s.optInt("recoveryCodesRemaining", 0)
            }
            gRes?.let { g -> grants = g.rows("grants") }
            wRes?.let { w -> webhooks = w.rows("webhooks") }
            iRes?.let { inf ->
                val ver = inf.optNonNullString("version")
                val sid = inf.optNonNullString("serverId")
                if (ver.isNotEmpty() || sid.isNotEmpty()) serverInfo = "v$ver · ID $sid"
            }
        } else {
            sessions = emptyList()
            grants = emptyList()
            webhooks = emptyList()
            serverInfo = ""
            remCodes = 0
        }
    }

    val settingsScroll = rememberScrollState()
    LaunchedEffect(page) { settingsScroll.scrollTo(0) }
    Column(
        Modifier.fillMaxHeight()
            .widthIn(max = 620.dp)
            .fillMaxWidth()
            .verticalScroll(settingsScroll)
            .padding(horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (page == "") PreferencesIndex(online, state.optNonNullString("login"), selectPage)
        if (page == "appearance") {
            Text(
                text("Appearance & Language|Тема и язык"),
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
            )
            Strip {
                listOf(
                        "auto" to "System|Системная",
                        "light" to "Light|Светлая",
                        "dark" to "Dark|Тёмная",
                    )
                    .forEach { (k, lbl) ->
                        FilterChip(themePref == k, { onThemeChange(k) }, { Text(text(lbl)) })
                    }
            }
            Strip {
                listOf("auto" to "Auto|Авто", "en" to "English|English", "ru" to "Русский|Русский")
                    .forEach { (k, lbl) ->
                        FilterChip(langPref == k, { onLangChange(k) }, { Text(text(lbl)) })
                    }
            }
            Text(
                text("App icon|Значок приложения"),
                fontWeight = FontWeight.Medium,
                fontSize = 14.sp,
            )
            Strip {
                FilterChip(
                    iconStyle != "square",
                    { onIconStyleChange("round") },
                    { Text(text("Round|Круглый")) },
                )
                FilterChip(
                    iconStyle == "square",
                    { onIconStyleChange("square") },
                    { Text(text("Square|Квадратный")) },
                )
            }
        }
        if (page == "privacy") {
            Text(
                text("Screen privacy|Приватность экрана"),
                fontWeight = FontWeight.Medium,
                fontSize = 14.sp,
            )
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
        }
        if (page == "push") {
            Text(
                text("Notifications transport|Транспорт уведомлений"),
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
            )
            Strip {
                listOf(
                        "fcm" to "Firebase (FCM)",
                        "unifiedpush" to "UnifiedPush / ntfy",
                        "direct" to "DirectSync",
                        "periodic" to "Periodic",
                    )
                    .forEach { (mode, lbl) ->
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
            if (lastSyncAt.isNotEmpty() || pushStatus.isNotEmpty() || protocolWarning) {
                if (protocolWarning) {
                    Text(
                        text(
                            "Server uses a newer sync protocol. Update Hina.|Сервер использует более новый протокол. Обнови Hina."
                        ),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                val statusTxt =
                    listOfNotNull(
                            if (lastSyncAt.isNotEmpty())
                                text("Last sync|Последняя синхронизация") +
                                    ": ${lastSyncAt.take(19).replace('T', ' ')} UTC"
                            else null,
                            if (pushStatus == "error")
                                text(
                                    "HINA-MOB06 Push registration failed|HINA-MOB06 Не удалось включить доставку уведомлений"
                                )
                            else if (pushStatus.isNotEmpty())
                                text("Push status|Статус доставки") + ": $pushStatus"
                            else null,
                        )
                        .joinToString(" · ")
                if (statusTxt.isNotEmpty()) {
                    Text(statusTxt, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                }
            }
        }
        if (page == "account") {
            Text(
                text("Server & Account|Сервер и аккаунт"),
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
            )
            if (online && serverInfo.isNotEmpty()) {
                Text(serverInfo, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
            }
            LocalNetworkAccess(startup = false)
            Field("HTTPS", host) { host = it }
            Field("Login|Логин", name) { name = it }
            Field("Password|Пароль", pw, true) { pw = it }
            Field("TOTP", code) { code = it }
            Field("Recovery code (optional)|Резервный код (опционально)", recovery) {
                recovery = it
            }
            Field("Invitation for new account|Приглашение (только регистрация)", invite, true) {
                invite = it
            }
            if (invite.isNotEmpty()) {
                Text(text("Add key to 2FA app|Добавь ключ в 2FA") + "\n$secret", fontSize = 13.sp)
            }
            Strip {
                Button(
                    onClick = {
                        val c =
                            JSONObject()
                                .put("login", name.trim())
                                .put("password", pw)
                                .put("code", code)
                        if (recovery.isNotBlank()) c.put("recoveryCode", recovery.trim())
                        if (invite.isNotBlank())
                            c.put("invite", invite.trim()).put("secret", secret)
                        onLogin(host.trim(), c)
                    }
                ) {
                    Text(text("Connect|Подключиться"))
                }
                if (online) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                try {
                                    val updated =
                                        withContext(Dispatchers.IO) {
                                            store.changeServerDomain(host)
                                        }
                                    onDomainChanged(updated)
                                } catch (e: Exception) {
                                    onError(e.message ?: "HINA-MOB02")
                                }
                            }
                        }
                    ) {
                        Text(text("Change domain|Сменить домен"))
                    }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                try {
                                    val sid =
                                        withContext(Dispatchers.IO) {
                                            store.verifyCurrentServerIdentity()
                                        }
                                    onInfo(
                                        text(
                                            "Server identity verified|Подлинность сервера подтверждена"
                                        ) + ": $sid",
                                        false,
                                    )
                                } catch (e: Exception) {
                                    onError(e.message ?: "HINA-MOB02")
                                }
                            }
                        }
                    ) {
                        Text(text("Verify server|Проверить сервер"))
                    }
                }
            }

            if (online) {
                Text(
                    text("Account color|Цвет аккаунта"),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.outline,
                )
                Strip {
                    colorSwatches.forEach { hex ->
                        val c = parseColorHex(hex) ?: MaterialTheme.colorScheme.surfaceVariant
                        Box(
                            Modifier.size(26.dp)
                                .background(c, CircleShape)
                                .border(
                                    if (userColor == hex) 3.dp else 1.dp,
                                    if (userColor == hex) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outline,
                                    CircleShape,
                                )
                                .clickable {
                                    val prevColor = userColor
                                    userColor = hex
                                    scope.launch {
                                        runCatching {
                                                withContext(Dispatchers.IO) {
                                                    store.patchPreferences(
                                                        JSONObject().put("userColor", hex)
                                                    )
                                                }
                                            }
                                            .onSuccess { onPrefsUpdated(it) }
                                            .onFailure { e ->
                                                userColor = prevColor
                                                onError(e.message ?: "Error")
                                            }
                                    }
                                }
                        )
                    }
                }
                Strip {
                    TextButton(
                        onClick = {
                            PushManager.applyTransport(context.applicationContext, "periodic")
                            onLogout()
                        }
                    ) {
                        Text(text("Sign out|Выйти"))
                    }
                    TextButton(
                        onClick = {
                            PushManager.applyTransport(context.applicationContext, "periodic")
                            onLocal()
                        }
                    ) {
                        Text(text("Local profile|Локальный профиль"))
                    }
                }

                HorizontalDivider()
                Text(
                    text("Active sessions|Активные устройства") + " (2FA codes: $remCodes)",
                    fontWeight = FontWeight.Bold,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f)) {
                        Field("TOTP for new codes|TOTP для новых кодов", regenCode) {
                            regenCode = it
                        }
                    }
                    OutlinedButton(
                        enabled = regenCode.isNotBlank(),
                        onClick = {
                            scope.launch {
                                try {
                                    val res =
                                        withContext(Dispatchers.IO) {
                                            store.regenerateRecoveryCodes(regenCode)
                                        }
                                    val arr = res.optJSONArray("recoveryCodes") ?: JSONArray()
                                    val codes = (0 until arr.length()).map { arr.getString(it) }
                                    remCodes = codes.size
                                    regenCode = ""
                                    onInfo(
                                        text("Save recovery codes:|Сохрани резервные коды:") +
                                            " " +
                                            codes.joinToString("  "),
                                        true,
                                    )
                                } catch (e: Exception) {
                                    onError(e.message ?: "Error")
                                }
                            }
                        },
                    ) {
                        Text(text("New codes|Новые коды"))
                    }
                }
                sessions.forEach { s ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${s.optString("label")} ${if (s.optBoolean("current")) "(current)" else ""}",
                            Modifier.weight(1f),
                            fontSize = 13.sp,
                        )
                        TextButton(
                            onClick = {
                                val sid = s.getString("id")
                                scope.launch {
                                    runCatching {
                                            withContext(Dispatchers.IO) { store.revokeSession(sid) }
                                        }
                                        .onSuccess {
                                            sessions =
                                                sessions.filterNot { it.getString("id") == sid }
                                        }
                                        .onFailure { e -> onError(e.message ?: "Error") }
                                }
                            }
                        ) {
                            Text(text("Revoke|Отозвать"))
                        }
                    }
                }
            }
        }
        if (online && page == "tokens") {
            Text(
                text("Integration tokens (n8n / MCP)|Токены интеграций (n8n / MCP)"),
                fontWeight = FontWeight.Bold,
            )
            Field("Token name|Название токена", tokName) { tokName = it }
            Strip {
                FilterChip(
                    selected = tokAllProjects,
                    onClick = { tokAllProjects = !tokAllProjects },
                    label = { Text(text("All projects|Все проекты")) },
                )
                if (!tokAllProjects) {
                    state
                        .rows("projects")
                        .filter {
                            !it.optBoolean("deleted") && it.optNonNullString("parent").isBlank()
                        }
                        .forEach { p ->
                            val pid = p.getString("id")
                            val sel = tokProjectIds[pid] == true
                            FilterChip(
                                selected = sel,
                                onClick = { tokProjectIds[pid] = !sel },
                                label = { Text(p.optString("name")) },
                            )
                        }
                }
            }
            Text(
                text("Permissions|Права"),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.outline,
            )
            Strip {
                allTokenPerms.forEach { perm ->
                    val on = tokPerms[perm] == true
                    FilterChip(
                        selected = on,
                        onClick = { tokPerms[perm] = !on },
                        label = { Text(perm, fontSize = 11.sp) },
                    )
                }
            }
            FilterChip(
                selected = tokNeverExpires,
                onClick = { tokNeverExpires = !tokNeverExpires },
                label = { Text(text("No expiration|Без срока")) },
            )
            if (!tokNeverExpires) {
                Field("Expiry days (1-365)|Срок в днях (1-365)", tokExpiryDays) {
                    tokExpiryDays = it
                }
            }
            Strip {
                Button(
                    onClick = {
                        val selProjs = tokProjectIds.filterValues { it }.keys.toList()
                        val selPerms = tokPerms.filterValues { it }.keys.toList()
                        if (!tokAllProjects && selProjs.isEmpty()) {
                            onError(text("Select at least one project|Выбери хотя бы один проект"))
                            return@Button
                        }
                        if (selPerms.isEmpty()) {
                            onError(
                                text("Select at least one permission|Выбери хотя бы одно право")
                            )
                            return@Button
                        }
                        val expDays =
                            if (tokNeverExpires) 90
                            else {
                                val parsed = tokExpiryDays.trim().toIntOrNull()
                                if (parsed == null || parsed !in 1..365) {
                                    onError(
                                        text("Expiry must be 1..365 days|Срок от 1 до 365 дней")
                                    )
                                    return@Button
                                }
                                parsed
                            }
                        scope.launch {
                            try {
                                val res =
                                    withContext(Dispatchers.IO) {
                                        store.createGrant(
                                            "api",
                                            tokName,
                                            tokNeverExpires,
                                            tokAllProjects,
                                            selProjs,
                                            selPerms,
                                            expDays,
                                        )
                                    }
                                onInfo("API token: " + res.getString("token"), true)
                                grants =
                                    withContext(Dispatchers.IO) {
                                        store.listGrants().rows("grants")
                                    }
                            } catch (e: Exception) {
                                onError(e.message ?: "Error")
                            }
                        }
                    }
                ) {
                    Text("+ API")
                }
                OutlinedButton(
                    onClick = {
                        val selProjs = tokProjectIds.filterValues { it }.keys.toList()
                        val selPerms = tokPerms.filterValues { it }.keys.toList()
                        if (!tokAllProjects && selProjs.isEmpty()) {
                            onError(text("Select at least one project|Выбери хотя бы один проект"))
                            return@OutlinedButton
                        }
                        if (selPerms.isEmpty()) {
                            onError(
                                text("Select at least one permission|Выбери хотя бы одно право")
                            )
                            return@OutlinedButton
                        }
                        val expDays =
                            if (tokNeverExpires) 90
                            else {
                                val parsed = tokExpiryDays.trim().toIntOrNull()
                                if (parsed == null || parsed !in 1..365) {
                                    onError(
                                        text("Expiry must be 1..365 days|Срок от 1 до 365 дней")
                                    )
                                    return@OutlinedButton
                                }
                                parsed
                            }
                        scope.launch {
                            try {
                                val res =
                                    withContext(Dispatchers.IO) {
                                        store.createGrant(
                                            "mcp",
                                            tokName,
                                            tokNeverExpires,
                                            tokAllProjects,
                                            selProjs,
                                            selPerms,
                                            expDays,
                                        )
                                    }
                                onInfo("MCP token: " + res.getString("token"), true)
                                grants =
                                    withContext(Dispatchers.IO) {
                                        store.listGrants().rows("grants")
                                    }
                            } catch (e: Exception) {
                                onError(e.message ?: "Error")
                            }
                        }
                    }
                ) {
                    Text("+ MCP")
                }
                if (grants.isNotEmpty()) {
                    TextButton(
                        onClick = {
                            scope.launch {
                                runCatching {
                                        withContext(Dispatchers.IO) { store.revokeAllGrants() }
                                    }
                                    .onSuccess {
                                        grants = emptyList()
                                        onInfo(
                                            text("All tokens revoked|Все токены отозваны"),
                                            false,
                                        )
                                    }
                                    .onFailure { e -> onError(e.message ?: "Error") }
                            }
                        }
                    ) {
                        Text(
                            text("Revoke all|Отозвать все"),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
            val projNames =
                state.rows("projects").associate { it.optString("id") to it.optString("name") }
            grants.forEach { g ->
                val expLabel =
                    if (g.isNull("expires") || g.optString("expires").isBlank()) {
                        text("No expiration|Без срока")
                    } else {
                        g.optString("expires").take(10)
                    }
                val scopeLabel =
                    if (g.optBoolean("allProjects", true)) {
                        text("All projects|Все проекты")
                    } else {
                        val arr = g.optJSONArray("scopes") ?: JSONArray()
                        (0 until arr.length()).joinToString(", ") { i ->
                            val sid = arr.optString(i)
                            projNames[sid] ?: sid.take(8)
                        }
                    }
                val permsArr = g.optJSONArray("permissions") ?: JSONArray()
                val permsLabel =
                    (0 until permsArr.length()).joinToString(", ") { permsArr.optString(it) }
                val usedLabel =
                    if (!g.isNull("lastUsedAt") && g.optString("lastUsedAt").isNotBlank()) {
                        text("Used|Исп.") +
                            ": " +
                            g.optString("lastUsedAt").take(16).replace('T', ' ')
                    } else null
                val meta =
                    listOfNotNull(
                            scopeLabel.ifBlank { null },
                            permsLabel.ifBlank { null },
                            usedLabel,
                        )
                        .joinToString(" · ")
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "${g.optString("name")} [${g.optString("kind")}] · $expLabel",
                            fontSize = 13.sp,
                        )
                        if (meta.isNotEmpty()) {
                            Text(meta, fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                        }
                    }
                    TextButton(
                        onClick = {
                            val gid = g.getString("id")
                            scope.launch {
                                runCatching {
                                        withContext(Dispatchers.IO) { store.revokeGrant(gid) }
                                    }
                                    .onSuccess {
                                        grants = grants.filterNot { it.getString("id") == gid }
                                    }
                                    .onFailure { e -> onError(e.message ?: "Error") }
                            }
                        }
                    ) {
                        Text(text("Revoke|Отозвать"))
                    }
                }
            }
        }
        if (online && page == "hooks") {
            Text(text("Outgoing webhooks|Исходящие вебхуки"), fontWeight = FontWeight.Bold)
            Strip {
                FilterChip(
                    selected = whAllProjects,
                    onClick = { whAllProjects = !whAllProjects },
                    label = { Text(text("All projects|Все проекты")) },
                )
                if (!whAllProjects) {
                    state
                        .rows("projects")
                        .filter {
                            !it.optBoolean("deleted") && it.optNonNullString("parent").isBlank()
                        }
                        .forEach { p ->
                            val pid = p.getString("id")
                            val sel = whProjectIds[pid] == true
                            FilterChip(
                                selected = sel,
                                onClick = { whProjectIds[pid] = !sel },
                                label = { Text(p.optString("name")) },
                            )
                        }
                }
            }
            Text(
                text("Events|События"),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.outline,
            )
            Strip {
                allWebhookEvents.forEach { ev ->
                    val on = whEvents[ev] == true
                    FilterChip(
                        selected = on,
                        onClick = { whEvents[ev] = !on },
                        label = { Text(ev, fontSize = 11.sp) },
                    )
                }
            }
            Field("Webhook name|Название вебхука", whName) { whName = it }
            Field("Webhook HTTPS URL|HTTPS-адрес вебхука", whUrl) { whUrl = it }
            Button(
                onClick = {
                    val selProjs = whProjectIds.filterValues { it }.keys.toList()
                    val selEvents = whEvents.filterValues { it }.keys.toList()
                    if (whName.isBlank() || whUrl.isBlank()) {
                        onError(text("Name and URL required|Нужны название и адрес"))
                        return@Button
                    }
                    val whUri = runCatching { java.net.URI(whUrl.trim()) }.getOrNull()
                    if (
                        whUri == null ||
                            !whUri.scheme.equals("https", ignoreCase = true) ||
                            whUri.host.isNullOrBlank() ||
                            whUri.userInfo != null
                    ) {
                        onError(text("Use a valid https:// URL|Укажи корректный https:// адрес"))
                        return@Button
                    }
                    if (!whAllProjects && selProjs.isEmpty()) {
                        onError(text("Select at least one project|Выбери хотя бы один проект"))
                        return@Button
                    }
                    if (selEvents.isEmpty()) {
                        onError(text("Select at least one event|Выбери хотя бы одно событие"))
                        return@Button
                    }
                    scope.launch {
                        try {
                            val res =
                                withContext(Dispatchers.IO) {
                                    store.createWebhook(
                                        whName.trim(),
                                        whUrl.trim(),
                                        whAllProjects,
                                        selProjs,
                                        selEvents,
                                    )
                                }
                            onInfo("Webhook secret: " + res.optString("secret"), true)
                            whName = ""
                            webhooks =
                                withContext(Dispatchers.IO) {
                                    store.listWebhooks().rows("webhooks")
                                }
                        } catch (e: Exception) {
                            onError(e.message ?: "Error")
                        }
                    }
                }
            ) {
                Text(text("Create webhook|Создать вебхук"))
            }
            webhooks.forEach { w ->
                val lastCode = if (!w.isNull("lastStatus")) w.optInt("lastStatus", 0) else 0
                val lastErr = if (!w.isNull("lastError")) w.optString("lastError") else ""
                val lastTrig =
                    if (!w.isNull("lastTriggeredAt")) w.optString("lastTriggeredAt") else ""
                val whStatus =
                    listOfNotNull(
                            if (lastCode > 0) "HTTP $lastCode" else null,
                            if (lastTrig.isNotBlank()) lastTrig.take(16).replace('T', ' ')
                            else null,
                            if (lastErr.isNotBlank()) lastErr else null,
                        )
                        .joinToString(" · ")
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${w.optString("name")} · ${w.optString("url")}", fontSize = 12.sp)
                        if (whStatus.isNotEmpty()) {
                            Text(
                                whStatus,
                                fontSize = 11.sp,
                                color =
                                    if (lastErr.isNotBlank() || lastCode >= 400)
                                        MaterialTheme.colorScheme.error
                                    else MaterialTheme.colorScheme.outline,
                            )
                        }
                    }
                    TextButton(
                        onClick = {
                            val wid = w.getString("id")
                            scope.launch {
                                runCatching {
                                        withContext(Dispatchers.IO) { store.deleteWebhook(wid) }
                                    }
                                    .onSuccess {
                                        webhooks = webhooks.filterNot { it.getString("id") == wid }
                                    }
                                    .onFailure { e -> onError(e.message ?: "Error") }
                            }
                        }
                    ) {
                        Text(text("Delete|Удалить"))
                    }
                }
            }
        }
        if (online && page == "import") {
            if (localCount > 0) {
                HorizontalDivider()
                Button(
                    onClick = {
                        scope.launch {
                            runCatching {
                                    withContext(Dispatchers.IO) { store.migrateLocalToAccount() }
                                }
                                .onSuccess { (ap, at) -> onLocalMigrated(ap, at) }
                                .onFailure { e -> onError(e.message ?: "Error") }
                        }
                    }
                ) {
                    Text(text("Import local tasks|Перенести локальные задачи") + " ($localCount)")
                }
            }
        }
        if (page == "defaults") {
            Text(
                text("Project bindings & defaults|Привязки разделов и время"),
                fontWeight = FontWeight.Bold,
            )
            val curPrefs = state.optJSONObject("preferences") ?: JSONObject()
            val curInbox = curPrefs.optNonNullString("inboxProject")
            val curDate = curPrefs.optNonNullString("dateProject")
            Strip {
                Text(label("inbox") + " →", fontSize = 12.sp)
                state
                    .rows("projects")
                    .filterNot { it.optBoolean("deleted") }
                    .forEach { p ->
                        val pid = p.getString("id")
                        FilterChip(
                            selected = curInbox == pid,
                            onClick = {
                                scope.launch {
                                    runCatching {
                                            withContext(Dispatchers.IO) {
                                                store.patchPreferences(
                                                    JSONObject().put("inboxProject", pid)
                                                )
                                            }
                                        }
                                        .onSuccess { onPrefsUpdated(it) }
                                        .onFailure { e -> onError(e.message ?: "Error") }
                                }
                            },
                            label = { Text(label(p.optString("name"))) },
                        )
                    }
            }
            Strip {
                Text(label("date") + " →", fontSize = 12.sp)
                state
                    .rows("projects")
                    .filterNot { it.optBoolean("deleted") }
                    .forEach { p ->
                        val pid = p.getString("id")
                        FilterChip(
                            selected = curDate == pid,
                            onClick = {
                                scope.launch {
                                    runCatching {
                                            withContext(Dispatchers.IO) {
                                                store.patchPreferences(
                                                    JSONObject().put("dateProject", pid)
                                                )
                                            }
                                        }
                                        .onSuccess { onPrefsUpdated(it) }
                                        .onFailure { e -> onError(e.message ?: "Error") }
                                }
                            },
                            label = { Text(label(p.optString("name"))) },
                        )
                    }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    Field("Default reminder time (HH:mm)|Время напоминаний (ЧЧ:ММ)", defRemTime) {
                        defRemTime = it
                    }
                }
                Button(
                    onClick = {
                        if (runCatching { LocalTime.parse(defRemTime.trim()) }.isFailure) {
                            onError(text("Use HH:mm|Формат ЧЧ:ММ"))
                            return@Button
                        }
                        scope.launch {
                            runCatching {
                                    withContext(Dispatchers.IO) {
                                        val updated =
                                            store.patchPreferences(
                                                JSONObject()
                                                    .put("defaultReminderTime", defRemTime.trim())
                                            )
                                        rescheduleAll(context.applicationContext)
                                        updated
                                    }
                                }
                                .onSuccess {
                                    onPrefsUpdated(it)
                                    onInfo(text("Preferences saved|Настройки сохранены"), false)
                                }
                                .onFailure { e -> onError(e.message ?: "Error") }
                        }
                    }
                ) {
                    Text(text("Save|Сохранить"))
                }
            }
        }
        if (page == "files") {
            Text(
                text("Path prefix mappings (SMB / NFS)|Сопоставление путей (SMB / NFS)"),
                fontWeight = FontWeight.Bold,
            )
            mappings.forEachIndexed { idx, (rem, loc) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("$rem → $loc", Modifier.weight(1f), fontSize = 12.sp)
                    TextButton(
                        onClick = {
                            val next = mappings.filterIndexed { i, _ -> i != idx }
                            mappings = next
                            val arr = JSONArray()
                            next.forEach { (r, l) ->
                                arr.put(JSONObject().put("remote", r).put("local", l))
                            }
                            prefs.edit().putString("path_mappings", arr.toString()).apply()
                        }
                    ) {
                        Text("×")
                    }
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    Field("Remote prefix|Сетевой префикс", mapRemote) { mapRemote = it }
                }
                Box(Modifier.weight(1f)) {
                    Field("Local path|Локальный путь", mapLocal) { mapLocal = it }
                }
                TextButton(
                    onClick = {
                        if (mapRemote.isNotBlank() && mapLocal.isNotBlank()) {
                            val next = mappings + (mapRemote.trim() to mapLocal.trim())
                            mappings = next
                            val arr = JSONArray()
                            next.forEach { (r, l) ->
                                arr.put(JSONObject().put("remote", r).put("local", l))
                            }
                            prefs.edit().putString("path_mappings", arr.toString()).apply()
                            mapRemote = ""
                            mapLocal = ""
                        }
                    }
                ) {
                    Text("+")
                }
            }
        }
        if (page == "import") {
            Column {
                TextButton(onClick = onImportIcs) { Text(text("Import ICS file|Импорт ICS-файла")) }
                TextButton(onClick = onImportCalDav) {
                    Text(text("Import from CalDAV|Импорт из CalDAV"))
                }
            }
        }
        Spacer(Modifier.height(48.dp))
    }
}

private data class LinkedDraft(
    val base: JSONObject,
    val body: JSONObject,
    val comment: String,
    val rule: List<String>,
    val child: String,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditTask(
    linkedDrafts: MutableMap<String, LinkedDraft>,
    state: JSONObject,
    t: JSONObject,
    projects: List<JSONObject>,
    allTasks: List<JSONObject>,
    taskById: Map<String, JSONObject>,
    childrenByParent: Map<String, List<JSONObject>>,
    shareWarning: Boolean,
    onOpenUri: (String) -> Unit,
    onOpenTask: (JSONObject) -> Unit,
    onToggleChild: (JSONObject, Boolean) -> Unit,
    onDeleteChild: (JSONObject) -> Unit,
    staged: List<JSONObject>,
    removeStaged: (JSONObject) -> Unit,
    onCreateChild: (JSONObject, String) -> Unit,
    save: (JSONObject) -> Unit,
) {
    val taskKey = state.optString("id") + "|" + t.optString("id")
    val cached = remember(taskKey) { linkedDrafts.remove(t.getString("id")) }
    var b by remember(taskKey) { mutableStateOf(cached?.body ?: t.shallowCopy()) }
    var mdPreview by remember(taskKey) { mutableStateOf(false) }
    var newComment by remember(taskKey) { mutableStateOf(cached?.comment.orEmpty()) }
    var child by remember(taskKey) { mutableStateOf(cached?.child.orEmpty()) }
    fun set(k: String, v: Any) {
        b = b.shallowCopy().put(k, v)
    }

    val rec = b.optJSONObject("recurrence")
    var recInterval by
        remember(taskKey) {
            mutableStateOf(cached?.rule?.get(0) ?: (rec?.optInt("interval", 1) ?: 1).toString())
        }
    var recEnd by
        remember(taskKey) {
            mutableStateOf(cached?.rule?.get(1) ?: rec?.optNonNullString("endDate").orEmpty())
        }
    var recMax by
        remember(taskKey) {
            mutableStateOf(
                cached?.rule?.get(2)
                    ?: if (rec != null && rec.has("maxCount") && !rec.isNull("maxCount"))
                        rec.optInt("maxCount").toString()
                    else ""
            )
        }
    var recMonthlyDays by
        remember(taskKey) {
            mutableStateOf(
                cached?.rule?.get(3)
                    ?: rec?.optJSONArray("monthlyDays")
                        ?.let { arr ->
                            (0 until arr.length()).joinToString(",") { arr.getInt(it).toString() }
                        }
                        .orEmpty()
            )
        }
    var recMonthlyWds by
        remember(taskKey) {
            mutableStateOf(
                cached?.rule?.get(4)
                    ?: rec?.optJSONArray("monthlyWeekdays")
                        ?.let { arr ->
                            (0 until arr.length())
                                .mapNotNull { i ->
                                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                                    "${o.optInt("nth")}${o.optString("weekday")}"
                                }
                                .joinToString(",")
                        }
                        .orEmpty()
            )
        }

    val activeFreq =
        if (b.optBoolean("daily"))
            b.optJSONObject("recurrence")?.optNonNullString("freq")?.ifBlank { null }
                ?: b.optNonNullString("repeat").ifBlank { "daily" }
        else ""
    val dayVal = b.optNonNullString("day")
    val timeVal = b.optNonNullString("time")
    val zoneVal = b.optNonNullString("zone").trim()
    val zoneValid =
        zoneVal.isEmpty() ||
            (zoneVal.length <= 64 &&
                zoneVal.all {
                    it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "_+-/"
                } &&
                runCatching { ZoneId.of(zoneVal) }.isSuccess)
    val timeValid = timeVal.isEmpty() || timeVal.matches(Regex("""^([01]\d|2[0-3]):[0-5]\d$"""))
    val recDaily = b.optBoolean("daily")
    val recMaxParsed = recMax.trim().takeIf { it.isNotEmpty() }?.toIntOrNull()
    val recIntParsed = recInterval.trim().takeIf { it.isNotEmpty() }?.toIntOrNull()
    val recValid =
        !recDaily ||
            ((recInterval.isBlank() || (recIntParsed != null && recIntParsed in 1..365)) &&
                (recEnd.isBlank() || recEnd.trim().realDate() != null) &&
                (recMax.isBlank() || (recMaxParsed != null && recMaxParsed in 1..10_000)) &&
                (activeFreq !in listOf("monthly", "yearly") ||
                    ((recMonthlyDays.isBlank() || parseMonthlyDaysInput(recMonthlyDays) != null) &&
                        (recMonthlyWds.isBlank() ||
                            parseMonthlyWeekdaysInput(recMonthlyWds) != null))))
    val enabled =
        b.optString("title").isNotBlank() &&
            (dayVal == "" || dayVal.realDate() != null) &&
            (!recDaily || dayVal != "") &&
            timeValid &&
            zoneValid &&
            recValid

    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    val titleFocus = remember(taskKey) { FocusRequester() }
    var section by
        remember(taskKey) { mutableStateOf(if (newComment.isNotBlank()) "extras" else "") }
    val scroll = key(taskKey) { rememberScrollState() }
    var calendar by remember(taskKey) { mutableStateOf(false) }
    val projectName =
        projects
            .firstOrNull { it.optString("id") == b.optString("project") }
            ?.optString("name")
            .orEmpty()
    val open: (String) -> Unit = { section = if (section == it) "" else it }
    LaunchedEffect(taskKey) { if (!t.has("title")) titleFocus.requestFocus() }
    LaunchedEffect(section) { if (section.isNotEmpty()) scroll.scrollTo(0) }
    if (calendar) CalendarDialog(dayVal.realDate(), { calendar = false }) { set("day", it) }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(
            Modifier.weight(1f)
                .widthIn(max = 720.dp)
                .fillMaxWidth()
                .verticalScroll(scroll)
                .padding(top = 6.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (shareWarning) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text(
                            "Target project is shared with other members|Целевой проект общий для нескольких участников"
                        ),
                        Modifier.padding(10.dp),
                        fontSize = 12.sp,
                    )
                }
            }

            Surface(
                Modifier.fillMaxWidth(),
                color = colors.surfaceContainer,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, colors.outlineVariant),
            ) {
                Column(Modifier.padding(horizontal = 10.dp, vertical = 5.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (taskById.containsKey(t.getString("id")))
                            TaskBox(
                                b.optBoolean("done"),
                                b.optInt("priority", 4),
                                b.optString("title"),
                                !t.optBoolean("deleted") &&
                                    !(t.optBoolean("daily") && t.optBoolean("done")),
                            ) {
                                set("done", it)
                            }
                        DraftField(
                            b.optString("title"),
                            "Task name|Название задачи",
                            Modifier.weight(1f).padding(start = 5.dp).focusRequester(titleFocus),
                            true,
                        ) {
                            set("title", it)
                        }
                    }
                    HorizontalDivider()
                    if (mdPreview) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                b.optString("description").lines().forEach { line ->
                                    when {
                                        line.startsWith("# ") ->
                                            Text(
                                                line.removePrefix("# "),
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 18.sp,
                                            )
                                        line.startsWith("## ") ->
                                            Text(
                                                line.removePrefix("## "),
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 16.sp,
                                            )
                                        line.startsWith("- [x] ") ->
                                            Text(
                                                "☑ " + line.removePrefix("- [x] "),
                                                textDecoration = TextDecoration.LineThrough,
                                            )
                                        line.startsWith("- [ ] ") ->
                                            Text("☐ " + line.removePrefix("- [ ] "))
                                        line.startsWith("- ") ->
                                            Text("• " + line.removePrefix("- "))
                                        else -> Text(line)
                                    }
                                }
                            }
                        }
                    } else {
                        DraftField(
                            b.optString("description"),
                            "Description|Описание",
                            Modifier.padding(horizontal = 5.dp),
                        ) {
                            set("description", it)
                        }
                    }
                    if (dayVal.isNotBlank() || b.optString("description").isNotBlank()) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (dayVal.isNotBlank())
                                DateBadge(
                                    dayVal,
                                    LocalDate.now(),
                                    recDaily,
                                    dayVal < LocalDate.now().toString(),
                                    Modifier.weight(1f, fill = false).clickable {
                                        focus.clearFocus()
                                        open("date")
                                    },
                                )
                            if (timeVal.isNotEmpty())
                                Text("  " + timeVal, style = MaterialTheme.typography.bodySmall)
                            Spacer(Modifier.weight(.2f))
                            if (b.optString("description").isNotEmpty())
                                TextButton(onClick = { mdPreview = !mdPreview }) {
                                    Text(
                                        if (mdPreview) text("Edit|Изменить")
                                        else text("Preview|Просмотр")
                                    )
                                }
                        }
                    }
                    EditorTools(b, section, open)
                }
            }
            if (section == "project") {
                Text(text("Project|Проект"), style = MaterialTheme.typography.titleMedium)
                var projectQuery by remember(taskKey) { mutableStateOf("") }
                if (projects.size > 12)
                    Field("Find project|Найти проект", projectQuery) { projectQuery = it }
                val matching =
                    remember(projects, projectQuery) {
                        if (projectQuery.isBlank()) projects
                        else projects.filter { it.optString("name").contains(projectQuery, true) }
                    }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(matching) { p ->
                        FilterChip(
                            b["project"] == p["id"],
                            { set("project", p["id"]) },
                            { Text(label(p.getString("name"))) },
                        )
                    }
                }
            }
            if (section == "date") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text("Date and time|Дата и время"),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    TextButton(onClick = { calendar = true }) { Text(text("Calendar|Календарь")) }
                }
                Field("YYYY-MM-DD|ГГГГ-ММ-ДД", b.optNonNullString("day")) { set("day", it) }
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
                Field("Time HH:mm|Время ЧЧ:ММ", b.optNonNullString("time")) { set("time", it) }
                Field(
                    "Timezone (optional)|Часовой пояс (опционально)",
                    b.optNonNullString("zone"),
                ) {
                    set("zone", it)
                }
            }
            if (section == "priority") {
                Text(
                    text("Priority and color|Приоритет и цвет"),
                    style = MaterialTheme.typography.titleMedium,
                )
                // Priority & Color swatches
                Strip {
                    (1..4).forEach { i ->
                        FilterChip(
                            b.optInt("priority", 4) == i,
                            { set("priority", i) },
                            { Text("P$i") },
                        )
                    }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(colorSwatches.toList()) { hex ->
                        val c = parseColorHex(hex) ?: MaterialTheme.colorScheme.surfaceVariant
                        Box(
                            Modifier.size(26.dp)
                                .background(c, CircleShape)
                                .border(
                                    if (b.optString("color") == hex) 3.dp else 1.dp,
                                    if (b.optString("color") == hex)
                                        MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outline,
                                    CircleShape,
                                )
                                .clickable { set("color", hex) }
                        )
                    }
                }
            }
            if (section == "tags") {
                Field("Tags|Теги", taskTags(b).joinToString(", ")) { set("tags", it) }
            }
            if (section == "links") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { Field("URL", b.optString("url")) { set("url", it) } }
                    if (b.optString("url").startsWith("http")) {
                        TextButton(onClick = { onOpenUri(b.optString("url")) }) {
                            Text(text("Open|Открыть"))
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        Field("File / SMB / NFS|Файл / SMB / NFS", b.optString("fileUrl")) {
                            set("fileUrl", it)
                        }
                    }
                    if (b.optString("fileUrl").isNotBlank()) {
                        TextButton(onClick = { onOpenUri(b.optString("fileUrl")) }) {
                            Text(text("Open|Открыть"))
                        }
                    }
                }
            }
            if (section == "reminders") {
                val existingRems: List<Int> =
                    b.optJSONArray("reminders")?.let { arr ->
                        (0 until arr.length()).map { arr.optInt(it) }.filter { it in 0..5_256_000 }
                    }
                        ?: listOfNotNull(
                            b.optNonNullString("offset").toIntOrNull()?.takeIf {
                                it in 0..5_256_000
                            }
                        )
                var days by remember(taskKey) { mutableStateOf("") }
                var hrs by remember(taskKey) { mutableStateOf("") }
                var mins by remember(taskKey) { mutableStateOf("") }
                Text(text("Remind me before|Напомнить за"))
                if (existingRems.isNotEmpty()) {
                    Strip {
                        existingRems.forEach { m ->
                            InputChip(
                                selected = true,
                                onClick = {
                                    val nextList = existingRems.filterNot { it == m }
                                    val copy = b.copyJson()
                                    if (nextList.isEmpty()) {
                                        copy.remove("reminders")
                                        copy.put("offset", "")
                                    } else {
                                        copy.put("reminders", JSONArray(nextList))
                                        copy.put("offset", nextList.first().toString())
                                    }
                                    b = copy
                                },
                                label = { Text("${formatReminderMins(m)} ×") },
                            )
                        }
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f)) {
                        Field("Days|Дни", days) {
                            if (it.isEmpty() || (it.toIntOrNull() ?: -1) in 0..3649) days = it
                        }
                    }
                    Box(Modifier.weight(1f)) {
                        Field("Hours|Часы", hrs) {
                            if (it.isEmpty() || (it.toIntOrNull() ?: -1) in 0..23) hrs = it
                        }
                    }
                    Box(Modifier.weight(1f)) {
                        Field("Min|Мин", mins) {
                            if (it.isEmpty() || (it.toIntOrNull() ?: -1) in 0..59) mins = it
                        }
                    }
                    TextButton(
                        onClick = {
                            val v =
                                (days.toIntOrNull() ?: 0) * 1440 +
                                    (hrs.toIntOrNull() ?: 0) * 60 +
                                    (mins.toIntOrNull() ?: 0)
                            if (v in 0..5_256_000 && existingRems.size < 20 && v !in existingRems) {
                                val nextList = (existingRems + v).sorted()
                                b =
                                    b.copyJson()
                                        .put("reminders", JSONArray(nextList))
                                        .put("offset", nextList.first().toString())
                                days = ""
                                hrs = ""
                                mins = ""
                            }
                        }
                    ) {
                        Text("+")
                    }
                }
            }
            if (section == "repeat") {
                Strip {
                    listOf(
                            "" to "Once|Один раз",
                            "daily" to "Daily|Ежедневно",
                            "weekly" to "Weekly|Еженедельно",
                            "monthly" to "Monthly|Ежемесячно",
                            "yearly" to "Yearly|Ежегодно",
                        )
                        .forEach { (period, caption) ->
                            FilterChip(
                                activeFreq == period,
                                {
                                    val next =
                                        b.copyJson()
                                            .put("repeat", period)
                                            .put("daily", period != "")
                                    if (period == "") {
                                        next.remove("recurrence")
                                        recInterval = "1"
                                        recEnd = ""
                                        recMax = ""
                                        recMonthlyDays = ""
                                        recMonthlyWds = ""
                                    } else {
                                        val r =
                                            next.optJSONObject("recurrence")?.copyJson()
                                                ?: JSONObject()
                                                    .put("mode", "scheduled")
                                                    .put("interval", 1)
                                        r.put("freq", period)
                                        if (period == "daily") {
                                            r.remove("byWeekday")
                                            r.remove("monthlyMode")
                                            r.remove("nth")
                                            r.remove("weekday")
                                            r.remove("monthlyDays")
                                            r.remove("monthlyWeekdays")
                                            r.remove("byMonth")
                                            recMonthlyDays = ""
                                            recMonthlyWds = ""
                                        } else if (period == "weekly") {
                                            r.remove("monthlyMode")
                                            r.remove("nth")
                                            r.remove("weekday")
                                            r.remove("monthlyDays")
                                            r.remove("monthlyWeekdays")
                                            r.remove("byMonth")
                                            recMonthlyDays = ""
                                            recMonthlyWds = ""
                                        } else if (period == "monthly") {
                                            r.remove("byWeekday")
                                            r.remove("byMonth")
                                        } else if (period == "yearly") {
                                            r.remove("byWeekday")
                                            r.remove("monthlyMode")
                                            r.remove("nth")
                                            r.remove("weekday")
                                        }
                                        next.put("recurrence", r)
                                    }
                                    b = next
                                },
                                { Text(text(caption)) },
                            )
                        }
                }
                if (activeFreq.isNotEmpty()) {
                    val curRec =
                        b.optJSONObject("recurrence")
                            ?: JSONObject()
                                .put("mode", "scheduled")
                                .put("freq", activeFreq)
                                .put("interval", 1)
                    val mode = curRec.optString("mode", "scheduled")
                    Strip {
                        FilterChip(
                            mode == "scheduled",
                            { set("recurrence", curRec.copyJson().put("mode", "scheduled")) },
                            { Text(text("Scheduled|По расписанию")) },
                        )
                        FilterChip(
                            mode == "after_completion",
                            {
                                set("recurrence", curRec.copyJson().put("mode", "after_completion"))
                            },
                            { Text(text("After completion|После выполнения")) },
                        )
                    }
                    if (activeFreq == "weekly") {
                        val chosen =
                            (0 until (curRec.optJSONArray("byWeekday")?.length() ?: 0))
                                .map { curRec.getJSONArray("byWeekday").getString(it) }
                                .toSet()
                        Strip {
                            weekdays.forEach { wd ->
                                FilterChip(
                                    wd in chosen,
                                    {
                                        val nextSet = if (wd in chosen) chosen - wd else chosen + wd
                                        set(
                                            "recurrence",
                                            curRec
                                                .copyJson()
                                                .put("byWeekday", JSONArray(nextSet.toList())),
                                        )
                                    },
                                    { Text(wd) },
                                )
                            }
                        }
                    }
                    if (activeFreq == "monthly") {
                        val mm = curRec.optString("monthlyMode", "day_of_month")
                        Strip {
                            FilterChip(
                                mm == "day_of_month",
                                {
                                    val nr = curRec.copyJson().put("monthlyMode", "day_of_month")
                                    nr.remove("nth")
                                    nr.remove("weekday")
                                    set("recurrence", nr)
                                },
                                { Text(text("Day of month|Число месяца")) },
                            )
                            FilterChip(
                                mm == "last_day",
                                {
                                    val nr = curRec.copyJson().put("monthlyMode", "last_day")
                                    nr.remove("nth")
                                    nr.remove("weekday")
                                    set("recurrence", nr)
                                },
                                { Text(text("Last day|Последний день")) },
                            )
                            FilterChip(
                                mm == "nth_weekday",
                                {
                                    set(
                                        "recurrence",
                                        curRec
                                            .copyJson()
                                            .put("monthlyMode", "nth_weekday")
                                            .put("nth", curRec.optInt("nth", 1))
                                            .put(
                                                "weekday",
                                                curRec.optString("weekday", "MO").ifBlank { "MO" },
                                            ),
                                    )
                                },
                                { Text(text("Nth weekday|День недели по счёту")) },
                            )
                        }
                        if (mm == "nth_weekday") {
                            val curNth = curRec.optInt("nth", 1)
                            val curWd = curRec.optString("weekday", "MO")
                            Strip {
                                listOf(
                                        1 to "1",
                                        2 to "2",
                                        3 to "3",
                                        4 to "4",
                                        -1 to text("Last|Посл."),
                                    )
                                    .forEach { (n, lbl) ->
                                        FilterChip(
                                            curNth == n,
                                            { set("recurrence", curRec.copyJson().put("nth", n)) },
                                            { Text(lbl) },
                                        )
                                    }
                            }
                            Strip {
                                weekdays.forEach { wd ->
                                    FilterChip(
                                        curWd == wd,
                                        { set("recurrence", curRec.copyJson().put("weekday", wd)) },
                                        { Text(wd) },
                                    )
                                }
                            }
                        }
                    }
                    if (activeFreq == "yearly") {
                        val selMonths =
                            (0 until (curRec.optJSONArray("byMonth")?.length() ?: 0))
                                .map { curRec.getJSONArray("byMonth").getInt(it) }
                                .toSet()
                        val mLabels =
                            if (
                                UiLang.pref == "ru" ||
                                    (UiLang.pref == "auto" && Locale.getDefault().language == "ru")
                            )
                                monthShortRu
                            else monthShortEn
                        Strip {
                            mLabels.forEachIndexed { idx, lbl ->
                                val mNum = idx + 1
                                FilterChip(
                                    mNum in selMonths,
                                    {
                                        val next =
                                            (if (mNum in selMonths) selMonths - mNum
                                                else selMonths + mNum)
                                                .sorted()
                                        val nr = curRec.copyJson()
                                        if (next.isEmpty()) nr.remove("byMonth")
                                        else nr.put("byMonth", JSONArray(next))
                                        set("recurrence", nr)
                                    },
                                    { Text(lbl) },
                                )
                            }
                        }
                    }
                    if (activeFreq == "monthly" || activeFreq == "yearly") {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box(Modifier.weight(1f)) {
                                Field("Days (1,15,-1)|Числа (1,15,-1)", recMonthlyDays) {
                                    recMonthlyDays = it
                                }
                            }
                            Box(Modifier.weight(1f)) {
                                Field("Wds (1FR,3FR)|Дни (1FR,3FR)", recMonthlyWds) {
                                    recMonthlyWds = it
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.weight(1f)) {
                            Field("Every N|Каждые N", recInterval) { recInterval = it }
                        }
                        Box(Modifier.weight(1f)) {
                            Field("End YYYY-MM-DD|До даты", recEnd) { recEnd = it }
                        }
                        Box(Modifier.weight(1f)) { Field("Max|Макс", recMax) { recMax = it } }
                    }
                }
            }
            if (section == "extras") {
                Images(state, b) { set("images", it) }

                // Comments
                Text(text("Comments|Комментарии"), fontWeight = FontWeight.Medium)
                b.rows("comments").forEach { c ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(8.dp)) {
                            Text(
                                "${c.optString("author")} · ${c.optString("created")}",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.outline,
                            )
                            Text(c.optString("text"), fontSize = 14.sp)
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        Field("Add comment…|Добавить комментарий…", newComment) { newComment = it }
                    }
                    TextButton(
                        enabled = newComment.isNotBlank(),
                        onClick = {
                            val cur =
                                b.rows("comments") +
                                    JSONObject()
                                        .put("id", uuid())
                                        .put("author", state.optString("login"))
                                        .put("text", newComment.trim())
                                        .put("created", Instant.now().toString())
                            set("comments", JSONArray(cur))
                            newComment = ""
                        },
                    ) {
                        Text("+")
                    }
                }
            }
            var navigate by remember(taskKey) { mutableStateOf<JSONObject?>(null) }
            val initialRule =
                remember(taskKey) {
                    listOf(recInterval, recEnd, recMax, recMonthlyDays, recMonthlyWds)
                }
            fun follow(target: JSONObject) {
                if (
                    cached != null ||
                        child.isNotBlank() ||
                        b.toString() != t.toString() ||
                        newComment.isNotBlank() ||
                        staged.isNotEmpty() ||
                        initialRule !=
                            listOf(recInterval, recEnd, recMax, recMonthlyDays, recMonthlyWds)
                )
                    navigate = target
                else onOpenTask(target)
            }
            navigate?.let { target ->
                AlertDialog(
                    onDismissRequest = { navigate = null },
                    title = {
                        Text(
                            text(
                                "Keep this draft while opening another task?|Оставить черновик и перейти к другой задаче?"
                            )
                        )
                    },
                    confirmButton = {
                        TextButton(
                            enabled = staged.isEmpty() && t.getString("id") in taskById,
                            onClick = {
                                linkedDrafts[t.getString("id")] =
                                    LinkedDraft(
                                        t,
                                        b,
                                        newComment,
                                        listOf(
                                            recInterval,
                                            recEnd,
                                            recMax,
                                            recMonthlyDays,
                                            recMonthlyWds,
                                        ),
                                        child,
                                    )
                                navigate = null
                                onOpenTask(target)
                            },
                        ) {
                            Text(text("Keep and open|Оставить и открыть"))
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { navigate = null }) {
                            Text(text("Keep editing|Продолжить правку"))
                        }
                    },
                )
            }
            // Parent link / lazy searchable reparent selector (O(1) lookup, candidates built only
            // when
            // opened)
            val parentTaskId = b.optNonNullString("parent")
            var parentPickerOpen by remember(taskKey) { mutableStateOf(false) }
            var reparentQuery by remember(taskKey) { mutableStateOf("") }
            if (parentTaskId.isNotEmpty()) {
                taskById[parentTaskId]?.let { par ->
                    TextButton(onClick = { follow(par) }) { Text("← ${par.optString("title")}") }
                }
            }
            val showParentPicker = parentPickerOpen || reparentQuery.isNotBlank()
            FilterChip(
                selected = showParentPicker,
                onClick = { parentPickerOpen = !parentPickerOpen },
                label = { Text(text("Change parent|Выбрать родителя")) },
            )
            if (showParentPicker) {
                val myId = b.optString("id")
                val myProj = b.optString("project")
                val myDescs =
                    remember(taskKey, childrenByParent) {
                        val out = HashSet<String>()
                        if (myId.isNotEmpty()) {
                            val stack = ArrayDeque<String>()
                            stack.addLast(myId)
                            while (stack.isNotEmpty()) {
                                val cur = stack.removeLast()
                                childrenByParent[cur].orEmpty().forEach { c ->
                                    val cid = c.optString("id")
                                    if (out.add(cid)) stack.addLast(cid)
                                }
                            }
                        }
                        out
                    }
                val projNameMap =
                    remember(projects) {
                        projects.associate { it.optString("id") to it.optString("name") }
                    }
                val reparentCandidates =
                    remember(allTasks, myId, myDescs, reparentQuery) {
                        allTasks
                            .filter {
                                val cid = it.optString("id")
                                !it.optBoolean("deleted") &&
                                    cid != myId &&
                                    cid !in myDescs &&
                                    (reparentQuery.isBlank() ||
                                        it.optString("title")
                                            .contains(reparentQuery, ignoreCase = true))
                            }
                            .take(30)
                    }
                Field("Search parent|Поиск родителя", reparentQuery) { reparentQuery = it }
                Strip {
                    FilterChip(
                        selected = parentTaskId.isEmpty(),
                        onClick = { b = b.copyJson().apply { remove("parent") } },
                        label = { Text(text("Top-level|Верхний уровень")) },
                    )
                    reparentCandidates.forEach { cand ->
                        val cid = cand.getString("id")
                        val cproj = cand.optString("project")
                        val baseTitle = cand.optString("title").take(18)
                        val chipText =
                            if (cproj != myProj) {
                                "$baseTitle · ${projNameMap[cproj].orEmpty().take(10)}"
                            } else baseTitle
                        FilterChip(
                            selected = parentTaskId == cid,
                            onClick = { set("parent", cid) },
                            label = { Text(chipText) },
                        )
                    }
                }
            }

            // All subtasks shown on demand regardless of date or recurrence
            var subtasksOpen by
                remember(taskKey) {
                    mutableStateOf(
                        childrenByParent[b.optString("id")].orEmpty().isNotEmpty() ||
                            child.isNotBlank()
                    )
                }

            staged.forEach { pending ->
                TextButton(onClick = { removeStaged(pending) }) {
                    Text("× " + pending.optString("title"))
                }
            }
            val children = childrenByParent[b.optString("id")].orEmpty()
            TextButton(onClick = { subtasksOpen = !subtasksOpen }) {
                Text(
                    if (subtasksOpen) text("Hide subtasks|Скрыть подзадачи") + " (${children.size})"
                    else if (children.isEmpty()) text("+ Add subtask|+ Добавить подзадачу")
                    else text("Subtasks|Подзадачи") + " (${children.size})"
                )
            }
            if (subtasksOpen) {
                children.forEach { item ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TaskBox(
                            item.optBoolean("done"),
                            item.optInt("priority", 4),
                            item.optString("title"),
                            !(item.optBoolean("done") && item.optBoolean("daily")),
                        ) { done ->
                            onToggleChild(item, done)
                        }
                        Text(
                            buildString {
                                append(item.optString("title"))
                                if (item.optNonNullString("day").isNotEmpty())
                                    append(" · ${item.optNonNullString("day")}")
                            },
                            Modifier.weight(1f).clickable { follow(item) },
                        )
                        Tool(R.drawable.ic_trash, "Delete subtask|Удалить подзадачу") {
                            onDeleteChild(item)
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        Field("Subtask|Подзадача", child) { child = it.take(2000) }
                    }
                    TextButton(
                        {
                            onCreateChild(b, child.trim())
                            child = ""
                        },
                        enabled = child.isNotBlank() && b.optString("id").isNotEmpty(),
                    ) {
                        Text("+")
                    }
                }
            }

            val compAt = b.optNonNullString("completedAt")
            val compCnt = b.optInt("completedCount", 0)
            if (compAt.isNotBlank() || compCnt > 0) {
                val compParts =
                    listOfNotNull(
                        if (compAt.isNotBlank())
                            text("Completed|Выполнено") + ": " + compAt.take(16).replace('T', ' ')
                        else null,
                        if (compCnt > 0) text("Completions|Раз выполнено") + ": $compCnt" else null,
                    )
                Text(
                    compParts.joinToString(" · "),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
        }
        Column(Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
            if (!enabled && b.optString("title").isNotBlank()) {
                Text(
                    when {
                        dayVal.isBlank() && recDaily ->
                            text("Choose a date for the repeat|Выбери дату для повтора")
                        !recValid -> text("Check repeat settings|Проверь настройки повтора")
                        else ->
                            text(
                                "Check date, time and time zone|Проверь дату, время и часовой пояс"
                            )
                    },
                    Modifier.clickable { section = if (!recValid) "repeat" else "date" }
                        .padding(6.dp),
                    color = colors.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            HorizontalDivider()
            Row(
                Modifier.fillMaxWidth().padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    Modifier.weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            focus.clearFocus()
                            open("project")
                        }
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        painterResource(R.drawable.ic_folder),
                        text("Project|Проект"),
                        Modifier.size(18.dp),
                    )
                    Text(
                        label(projectName),
                        Modifier.weight(1f, fill = false),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Icon(painterResource(R.drawable.ic_chevron_down), null, Modifier.size(14.dp))
                }
                if (taskById.containsKey(t.getString("id"))) {
                    if (t.optBoolean("deleted"))
                        TextButton(onClick = { save(t.copyJson().put("deleted", false)) }) {
                            Text(text("Restore|Вернуть"))
                        }
                    else
                        Tool(R.drawable.ic_trash, "Move to trash|В корзину") {
                            save(t.copyJson().put("deleted", true))
                        }
                }
                Button(
                    onClick = {
                        val out = b.shallowCopy()
                        if (zoneVal.isEmpty()) out.remove("zone") else out.put("zone", zoneVal)
                        if (out.optBoolean("daily")) {
                            val r =
                                out.optJSONObject("recurrence")?.copyJson()
                                    ?: JSONObject()
                                        .put("mode", "scheduled")
                                        .put(
                                            "freq",
                                            out.optNonNullString("repeat").ifBlank { "daily" },
                                        )
                            r.put("interval", (recIntParsed ?: 1).coerceIn(1, 365))
                            if (recEnd.isNotBlank() && recEnd.trim().realDate() != null)
                                r.put("endDate", recEnd.trim())
                            else r.remove("endDate")
                            recMaxParsed?.takeIf { it in 1..10_000 }?.let { r.put("maxCount", it) }
                                ?: r.remove("maxCount")
                            val freqNow = r.optString("freq")
                            if (freqNow == "monthly" || freqNow == "yearly") {
                                val parsedDays = parseMonthlyDaysInput(recMonthlyDays)
                                if (parsedDays != null && parsedDays.isNotEmpty())
                                    r.put("monthlyDays", JSONArray(parsedDays))
                                else if (recMonthlyDays.isBlank()) r.remove("monthlyDays")
                                val parsedWds = parseMonthlyWeekdaysInput(recMonthlyWds)
                                if (parsedWds != null && parsedWds.isNotEmpty())
                                    r.put("monthlyWeekdays", JSONArray(parsedWds))
                                else if (recMonthlyWds.isBlank()) r.remove("monthlyWeekdays")
                            }
                            out.put("recurrence", r)
                        }
                        if (
                            t.optNonNullString("day") != out.optNonNullString("day") ||
                                t.optNonNullString("repeat") != out.optNonNullString("repeat")
                        ) {
                            out.put(
                                "anchorDay",
                                out.optNonNullString("day").realDate()?.dayOfMonth ?: 1,
                            )
                        }
                        save(out)
                    },
                    enabled = enabled,
                    shape = RoundedCornerShape(12.dp),
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = colors.primaryContainer,
                            contentColor = colors.onPrimaryContainer,
                        ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_send), null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(text("Save|Сохранить"))
                }
            }
        }
    }
}

private fun privateImportWarning() =
    text(
        "HINA-MOB10 Update the server and sync before importing into your account. Local import is available.|HINA-MOB10 Для импорта в аккаунт обнови сервер и выполни синхронизацию. Локальный импорт доступен."
    )
