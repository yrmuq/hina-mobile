package dev.hina

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.work.*
import java.net.URL
import java.security.KeyStore
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

fun uuid() = UUID.randomUUID().toString()

fun JSONObject.copyJson() = JSONObject(toString())

fun JSONArray.rows() = List(length()) { getJSONObject(it) }

fun JSONObject.rows(key: String) = optJSONArray(key)?.rows().orEmpty()

fun newSeed(): String {
    val r = SecureRandom()
    return (1..32).map { "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"[r.nextInt(32)] }.joinToString("")
}

fun post(host: String, path: String, data: JSONObject, token: String = ""): JSONObject {
    val url = URL(host)
    require(
        url.protocol == "https" && url.userInfo == null && url.query == null && url.ref == null
    ) {
        "HTTPS"
    }
    val c = URL(host.trimEnd('/') + "/api/v1/" + path).openConnection() as HttpsURLConnection
    try {
        c.instanceFollowRedirects = false
        c.connectTimeout = 8000
        c.readTimeout = 20000
        c.requestMethod = "POST"
        c.setRequestProperty("Content-Type", "application/json")
        if (token.isNotBlank()) c.setRequestProperty("Authorization", "Bearer $token")
        c.doOutput = true
        c.outputStream.use { it.write(data.toString().toByteArray()) }
        if (c.responseCode != 200) error("HTTP " + c.responseCode)
        return JSONObject(c.inputStream.bufferedReader().use { it.readText() })
    } finally {
        c.disconnect()
    }
}

class Store(private val ctx: Context) {
    companion object {
        private val serial = Mutex()
        private val network = Mutex()
    }

    private val db: SQLiteDatabase by lazy {
        ctx.openOrCreateDatabase("hina.db", Context.MODE_PRIVATE, null).also {
            it.execSQL("CREATE TABLE IF NOT EXISTS profiles(id TEXT PRIMARY KEY, payload BLOB)")
        }
    }
    private val key by lazy {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        ks.getKey("hina.v1", null) as? SecretKey
            ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
                init(
                    KeyGenParameterSpec.Builder(
                            "hina.v1",
                            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                        )
                        .setBlockModes("GCM")
                        .setEncryptionPaddings("NoPadding")
                        .build()
                )
                generateKey()
            }
    }

    private fun read(id: String): JSONObject? =
        db.rawQuery("SELECT payload FROM profiles WHERE id=?", arrayOf(id)).use {
            if (!it.moveToFirst()) null
            else {
                val blob = it.getBlob(0)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, blob, 0, 12))
                cipher.updateAAD(id.toByteArray())
                JSONObject(String(cipher.doFinal(blob, 12, blob.size - 12)))
            }
        }

    private fun save(id: String, value: JSONObject) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(id.toByteArray())
        val blob = cipher.iv + cipher.doFinal(value.toString().toByteArray())
        db.execSQL("INSERT OR REPLACE INTO profiles VALUES(?,?)", arrayOf(id, blob))
    }

    private fun active() = read("active")?.optString("id") ?: "local"

    private fun current(): JSONObject {
        val id = active()
        return read(id)
            ?: JSONObject(
                """{"id":"local","projects":[{"name":"inbox","id":"inbox"},{"name":"date","id":"date"}],"tasks":[],"pending":[],"create":[]}"""
            )
    }

    suspend fun load() = serial.withLock { current() }

    suspend fun local() =
        serial.withLock {
            save("active", JSONObject().put("id", "local"))
            current()
        }

    suspend fun login(host: String, data: JSONObject): JSONObject =
        network.withLock {
            val result = post(host, "login", data.put("device", "Android"))
            serial.withLock {
                val actor = UUID.fromString(result.getString("id")).toString()
                val id = host.trimEnd('/') + "|" + actor
                require(result.getString("token").length == 64)
                val state =
                    read(id)
                        ?: read(actor)?.takeIf {
                            it.optString("host").trimEnd('/') == host.trimEnd('/')
                        }
                        ?: result
                            .put("pending", JSONArray())
                            .put("create", JSONArray())
                            .put("tasks", JSONArray())
                            .put("projects", JSONArray())
                state.put("id", id).put("host", host)
                credentials(state, result)
                save(id, state)
                save("active", JSONObject().put("id", id))
                state
            }
        }

    suspend fun edit(profile: String, body: JSONObject, project: Boolean = false) =
        serial.withLock {
            val s = current()
            check(profile == s.getString("id"))
            val list = if (project) "projects" else "tasks"
            var rows = s.rows(list)
            val before = rows.firstOrNull { it["id"] == body["id"] }
            if (
                profile == "local" &&
                    !project &&
                    body.optBoolean("daily") &&
                    body.optBoolean("done") &&
                    before?.optBoolean("done") != true
            ) {
                val due = java.time.LocalDate.parse(body.getString("day"))
                val period = body.optString("repeat")
                val anchor = body.optInt("anchorDay", due.dayOfMonth)
                val count = missed(due, java.time.LocalDate.now().plusDays(1), period, anchor)
                val next = repeatDay(due, period, maxOf(1, count), anchor)
                val occurrence =
                    body.copyJson().put("id", uuid()).put("day", next.toString()).put("done", false)
                occurrence.put("anchorDay", anchor)
                occurrence.rows("subtasks").forEach { it.put("done", false) }
                rows = rows + occurrence
                schedule(ctx, profile, occurrence)
            }
            if (profile != "local") {
                if (project) s.getJSONArray("create").put(body)
                else
                    s.getJSONArray("pending")
                        .put(
                            JSONObject()
                                .put("body", body)
                                .put("base", before)
                                .put("mutation", uuid())
                        )
            }
            s.put(list, JSONArray(listOf(body) + rows.filter { it["id"] != body["id"] }))
            save(profile, s)
            s
        }

    suspend fun importCalendar(profile: String, entries: List<Candidate>) =
        serial.withLock {
            val s = current()
            check(profile == s["id"])
            val exists = s.rows("tasks").map { it.getString("id") }.toSet()
            val projects =
                s.rows("projects").associate { it.getString("name") to it.getString("id") }
            for (item in entries) {
                val id = importedId(profile, item.uid)
                if (id in exists) continue
                val body =
                    JSONObject()
                        .put("id", id)
                        .put("title", item.title)
                        .put("day", item.day)
                        .put("daily", item.daily)
                        .put("done", item.done)
                        .put("description", item.description)
                        .put("url", item.url)
                        .put(
                            "project",
                            projects.getValue(if (item.day.isEmpty()) "inbox" else "date"),
                        )
                require(
                    item.title.toByteArray().size <= 2000 &&
                        body.toString().toByteArray().size < 60000
                )
                s.getJSONArray("tasks").put(body)
                if (profile != "local")
                    s.getJSONArray("pending")
                        .put(JSONObject().put("mutation", uuid()).put("body", body))
            }
            save(profile, s)
            s
        }

    suspend fun keepCopy(profile: String, expected: String) =
        serial.withLock {
            val s = current()
            check(s["id"] == profile)
            val drafts = s.getJSONArray("drafts")
            val item = drafts.getJSONObject(0)
            check(item.getString("id") == expected)
            drafts.remove(0)
            for (field in
                listOf(
                    "by",
                    "byName",
                    "completedAt",
                    "successor",
                    "rev",
                    "icsUid",
                    "parent",
                    "parentId",
                )) item.remove(field)
            val name = if (item.optString("day").isEmpty()) "inbox" else "date"
            val project = s.rows("projects").first { it.optString("name") == name }.getString("id")
            item.put("id", uuid()).put("done", false).put("deleted", false).put("project", project)
            s.getJSONArray("tasks").put(item)
            s.getJSONArray("pending").put(JSONObject().put("body", item).put("mutation", uuid()))
            save(profile, s)
            s
        }

    private fun credentials(state: JSONObject, result: JSONObject) {
        for (k in listOf("token", "refresh")) {
            val secret = result.getString(k)
            require(secret.length == 64)
            state.put(k, secret)
        }
        state.put("renewAt", System.currentTimeMillis() + 720000L)
    }

    // Only the network mutex holder may rotate. Never overwrite edits made during the request.
    private suspend fun authorized(): JSONObject {
        val s = load()
        val id = s.getString("id")
        if (id == "local" || (s.optLong("renewAt") - System.currentTimeMillis()) in 1..720000L)
            return s
        if (!s.has("refresh")) error("HTTP 401")
        val reply =
            post(
                s.getString("host"),
                "refresh",
                JSONObject().put("refresh", s.getString("refresh")),
            )
        check(id.endsWith("|" + reply.getString("id")))
        return serial.withLock {
            val current = checkNotNull(read(id))
            credentials(current, reply)
            save(id, current)
            check(active() == id)
            current
        }
    }

    suspend fun picture(profile: String, path: String): ByteArray =
        network.withLock {
            val s = authorized()
            check(profile == s.getString("id"))
            photoRequest(s, path)
        }

    suspend fun stage(profile: String, bytes: ByteArray): String =
        serial.withLock {
            val id = uuid()
            val file = java.io.File(ctx.filesDir, "pictures").apply { mkdirs() }.resolve(id)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            cipher.updateAAD("$profile|$id".toByteArray())
            file.outputStream().use {
                it.write(cipher.iv)
                it.write(cipher.doFinal(bytes))
            }
            id
        }

    fun staged(profile: String, raw: String): ByteArray {
        val id = UUID.fromString(raw).toString()
        val blob = java.io.File(ctx.filesDir, "pictures/$id").readBytes()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, blob, 0, 12))
        cipher.updateAAD("$profile|$id".toByteArray())
        return cipher.doFinal(blob, 12, blob.size - 12)
    }

    // Keep mappings durable so sending an offline mutation twice yields the same payload.
    private suspend fun prepare(s: JSONObject, command: JSONObject): JSONObject {
        val profile = s.getString("id")
        val out = command.copyJson()
        for (field in listOf("base", "body")) {
            val task = out.optJSONObject(field) ?: continue
            val images = task.optJSONArray("images") ?: continue
            for (i in 0 until images.length()) {
                val image = images.getJSONObject(i)
                if (!image.has("staged")) continue
                val id = UUID.fromString(image.getString("staged")).toString()
                val project = UUID.fromString(task.getString("project")).toString()
                val cache = "uploaded|$profile|$project|$id"
                val ref =
                    serial.withLock { read(cache) }
                        ?: run {
                            val uploaded =
                                JSONObject(
                                    String(photoRequest(s, "uploads/$project", staged(profile, id)))
                                )
                            UUID.fromString(uploaded.getString("uploadId"))
                            serial.withLock { save(cache, uploaded) }
                            uploaded
                        }
                images.put(i, ref)
            }
        }
        return out
    }

    suspend fun share(profile: String, id: String, user: String) =
        network.withLock {
            val s = authorized()
            check(s["id"] == profile)
            post(
                s.getString("host"),
                "projects",
                JSONObject().put("project", id).put("share", user),
                s.getString("token"),
            )
        }

    suspend fun awaitUpdate(): Boolean {
        // Do not block edits, refreshes or foreground pulls while the server waits.
        val s = network.withLock { authorized() }
        if (
            s.optString("id") == "local" ||
                s.rows("pending").isNotEmpty() ||
                s.rows("create").isNotEmpty()
        )
            return true
        val result =
            post(
                s.getString("host"),
                "watch",
                JSONObject().put("cursor", s.optLong("cursor", -1)),
                s.getString("token"),
            )
        return result.getBoolean("changed")
    }

    suspend fun logout(): JSONObject =
        network.withLock {
            val s =
                try {
                    authorized()
                } catch (e: IllegalStateException) {
                    if (e.message == "HTTP 401") load() else throw e
                }
            val id = s.getString("id")
            if (id != "local") {
                try {
                    post(s.getString("host"), "logout", JSONObject(), s.getString("token"))
                } catch (e: IllegalStateException) {
                    if (e.message != "HTTP 401") throw e
                }
                serial.withLock {
                    val stored = checkNotNull(read(id))
                    for (k in listOf("token", "refresh", "renewAt")) stored.remove(k)
                    save(id, stored)
                }
            }
            local()
        }

    suspend fun sync(): JSONObject =
        network.withLock {
            val original = authorized()
            val profile = original.getString("id")
            if (profile == "local") return@withLock original
            val host = original.getString("host")
            val token = original.getString("token")
            original.rows("create").forEach { post(host, "projects", it, token) }
            var bytes = 0
            val commands =
                original.rows("pending").take(100).takeWhile {
                    bytes += it.toString().toByteArray().size
                    bytes < 950000
                }
            val prepared = commands.map { prepare(original, it) }
            val blocked = mutableSetOf<String>()
            fun send(changes: List<JSONObject>) =
                post(host, "sync", JSONObject().put("changes", JSONArray(changes)), token)
            val reply =
                try {
                    send(prepared)
                } catch (e: IllegalStateException) {
                    if (e.message != "HTTP 409") throw e
                    for ((id, group) in
                        prepared.groupBy { it.getJSONObject("body").getString("id") }) {
                        try {
                            send(group)
                        } catch (conflict: IllegalStateException) {
                            if (conflict.message != "HTTP 409") throw conflict
                            blocked.add(id)
                        }
                    }
                    send(emptyList())
                }
            require(reply.has("projects") && reply.has("tasks"))
            serial.withLock {
                val s = current()
                check(s["id"] == profile)
                val drafts =
                    s.rows("drafts") + s.rows("tasks").filter { it.getString("id") in blocked }
                s.put("drafts", JSONArray(drafts))
                val rest =
                    s.rows("pending").drop(commands.size).filterNot {
                        it.getJSONObject("body").getString("id") in blocked
                    }
                val local = s.rows("create").drop(original.rows("create").size)
                val tasks = reply.rows("tasks").associateBy { it.getString("id") }.toMutableMap()
                rest.map { it.getJSONObject("body") }.forEach { tasks[it.getString("id")] = it }
                val previous = s.rows("tasks").associateBy { it.getString("id") }
                s.put("pending", JSONArray(rest))
                    .put("create", JSONArray(local))
                    .put("tasks", JSONArray(tasks.values))
                    .put("projects", JSONArray(local + reply.rows("projects")))
                s.put("cursor", reply.getLong("cursor"))
                val last = s.optLong("last", -1)
                val events = reply.rows("events")
                s.put("last", maxOf(last, events.maxOfOrNull { it.getLong("id") } ?: 0L))
                save(profile, s)
                tasks.forEach { (id, t) ->
                    if (
                        t.optString("offset").isNotEmpty() &&
                            previous[id]?.toString() != t.toString()
                    )
                        schedule(ctx, profile, t)
                }
                if (last >= 0)
                    events
                        .filter { it.getLong("id") > last }
                        .forEach {
                            val task = tasks[it.optString("task")] ?: return@forEach
                            notify(
                                ctx,
                                it.getInt("id"),
                                it.getString("actor") + " · " + it.getString("action"),
                                task.optString("title"),
                            )
                        }
                s
            }
        }
}

fun notify(ctx: Context, id: Int, title: String, body: String) {
    val manager = ctx.getSystemService(NotificationManager::class.java)
    if (!manager.areNotificationsEnabled()) return
    manager.createNotificationChannel(
        NotificationChannel("hina", "Hina", NotificationManager.IMPORTANCE_DEFAULT)
    )
    manager.notify(
        id,
        Notification.Builder(ctx, "hina")
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(title)
            .setContentText(body)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setAutoCancel(true)
            .build(),
    )
}

class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork() =
        withContext(Dispatchers.IO) {
            try {
                Store(applicationContext).sync()
                Result.success()
            } catch (e: Exception) {
                if (runAttemptCount < 3) Result.retry() else Result.failure()
            }
        }
}

fun planSync(ctx: Context) {
    WorkManager.getInstance(ctx)
        .enqueueUniquePeriodicWork(
            "sync",
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                )
                .build(),
        )
}

fun schedule(ctx: Context, profile: String, task: JSONObject) {
    val work = WorkManager.getInstance(ctx)
    val key = profile + task.getString("id")
    work.cancelUniqueWork(key)
    if (task.optBoolean("done") || task.optBoolean("deleted")) return
    val offset = task.optString("offset").toLongOrNull()?.takeIf { it in 0..5256000 } ?: return
    val time = task.optString("time").ifBlank { "09:00" }
    val date =
        runCatching { java.time.LocalDateTime.parse(task.optString("day") + "T" + time) }
            .getOrNull() ?: return
    val whenDue =
        date
            .minusMinutes(offset)
            .atZone(java.time.ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()
    if (whenDue < System.currentTimeMillis()) return
    val request =
        OneTimeWorkRequestBuilder<Reminder>()
            .setInitialDelay(
                (whenDue - System.currentTimeMillis()).coerceAtLeast(0),
                TimeUnit.MILLISECONDS,
            )
            .setInputData(workDataOf("profile" to profile, "task" to task.getString("id")))
            .build()
    work.enqueueUniqueWork(key, ExistingWorkPolicy.REPLACE, request)
}

class Reminder(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork() =
        withContext(Dispatchers.IO) {
            val s = Store(applicationContext).load()
            if (s["id"] == inputData.getString("profile"))
                s.rows("tasks")
                    .find {
                        it["id"] == inputData.getString("task") &&
                            !it.optBoolean("done") &&
                            !it.optBoolean("deleted")
                    }
                    ?.let {
                        notify(
                            applicationContext,
                            it.getString("id").hashCode(),
                            "Hina",
                            it.getString("title"),
                        )
                    }
            Result.success()
        }
}
