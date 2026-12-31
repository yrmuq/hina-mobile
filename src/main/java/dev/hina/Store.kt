package dev.hina

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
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
import javax.crypto.spec.SecretKeySpec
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

/** Android libcore's `optString` returns literal `"null"` for `JSONObject.NULL`. */
fun JSONObject.optNonNullString(key: String, default: String = ""): String =
    if (isNull(key)) default else optString(key, default)

fun newSeed(): String {
    val r = SecureRandom()
    return (1..32).map { "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"[r.nextInt(32)] }.joinToString("")
}

fun randomHex(bytes: Int): String {
    val buf = ByteArray(bytes)
    SecureRandom().nextBytes(buf)
    return buf.joinToString("") { "%02x".format(it) }
}

fun hmacSha256Hex(key: String, msg: String): String {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(key.toByteArray(), "HmacSHA256"))
    return mac.doFinal(msg.toByteArray()).joinToString("") { "%02x".format(it) }
}

fun apiCall(
    host: String,
    method: String,
    path: String,
    data: JSONObject? = null,
    token: String = "",
): JSONObject {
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
        c.requestMethod = method
        c.setRequestProperty("Content-Type", "application/json")
        if (token.isNotBlank()) c.setRequestProperty("Authorization", "Bearer $token")
        if (data != null && method in setOf("POST", "PATCH", "PUT")) {
            c.doOutput = true
            c.outputStream.use { it.write(data.toString().toByteArray()) }
        }
        if (c.responseCode !in 200..299) {
            val errDetail =
                runCatching {
                    val raw = c.errorStream?.bufferedReader()?.use { it.readText().take(512) }.orEmpty()
                    val j = if (raw.isNotBlank()) JSONObject(raw) else null
                    val code = j?.optNonNullString("code").orEmpty()
                    val slug = j?.optNonNullString("error").orEmpty()
                    listOfNotNull(code.ifBlank { null }, slug.ifBlank { null }).joinToString(" ")
                }.getOrDefault("")
            error(if (errDetail.isNotEmpty()) "HTTP ${c.responseCode} · $errDetail" else "HTTP ${c.responseCode}")
        }
        val body = c.inputStream.bufferedReader().use { it.readText() }
        return if (body.isBlank()) JSONObject() else JSONObject(body)
    } finally {
        c.disconnect()
    }
}

internal fun deletedAncestorIds(tasks: List<JSONObject>): Set<String> {
    val byId = tasks.associateBy { it.optString("id") }
    val cache = HashMap<Pair<String, String>, Boolean>(tasks.size)
    val out = HashSet<String>()
    for (task in tasks) {
        val tid = task.optString("id")
        val chain = ArrayList<Pair<String, String>>()
        var cur = task.optNonNullString("parent")
        var childProj = task.optString("project")
        var isDel = false
        for (i in 0 until 64) {
            if (cur.isEmpty()) break
            val key = cur to childProj
            val cached = cache[key]
            if (cached != null) {
                isDel = cached
                break
            }
            val p = byId[cur] ?: break
            if (p.optString("project") != childProj) break
            if (p.optBoolean("deleted")) {
                isDel = true
                break
            }
            chain.add(key)
            childProj = p.optString("project")
            cur = p.optNonNullString("parent")
        }
        for (c in chain) cache[c] = isDel
        if (isDel && tid.isNotEmpty()) out.add(tid)
    }
    return out
}

internal fun hasDeletedAncestor(state: JSONObject, task: JSONObject): Boolean {
    val byId = state.rows("tasks").associateBy { it.optString("id") }
    var cur = task.optNonNullString("parent")
    var childProj = task.optString("project")
    repeat(64) {
        if (cur.isEmpty()) return false
        val p = byId[cur] ?: return false
        if (p.optString("project") != childProj) return false
        if (p.optBoolean("deleted")) return true
        childProj = p.optString("project")
        cur = p.optNonNullString("parent")
    }
    return false
}

internal fun reminderSignature(task: JSONObject): String =
    buildString {
        append(if (task.optBoolean("done")) '1' else '0')
        append(if (task.optBoolean("deleted")) '1' else '0')
        append('|').append(task.optNonNullString("day"))
        append('|').append(task.optNonNullString("time"))
        append('|').append(task.optNonNullString("zone"))
        append('|').append(task.optNonNullString("offset"))
        append('|').append(task.optJSONArray("reminders")?.toString().orEmpty())
    }

internal fun childTasks(state: JSONObject, parentId: String): List<JSONObject> {
    if (parentId.isEmpty()) return emptyList()
    return state.rows("tasks")
        .filter { it.optNonNullString("parent") == parentId && !it.optBoolean("deleted") }
        .sortedWith(compareBy({ it.optString("sortOrder", "n") }, { it.optNonNullString("day") }, { it.optString("title") }))
}

internal fun migrateInlineSubtasks(state: JSONObject) {
    val arr = state.optJSONArray("tasks") ?: return
    var hasAnySubtasks = false
    for (i in 0 until arr.length()) {
        if (arr.optJSONObject(i)?.has("subtasks") == true) {
            hasAnySubtasks = true
            break
        }
    }
    if (!hasAnySubtasks) return
    val existing = state.rows("tasks")
    val knownIds = existing.map { it.optString("id") }.toMutableSet()
    val updated = JSONArray()
    val extracted = mutableListOf<JSONObject>()
    for (task in existing) {
        val copy = task.copyJson()
        val rootId = copy.optString("id")
        val proj = copy.optString("project")
        val subs = copy.optJSONArray("subtasks")
        if (subs != null) {
            copy.remove("subtasks")
            val localIds = mutableSetOf(rootId)
            for (i in 0 until subs.length()) {
                val item = subs.optJSONObject(i) ?: continue
                val cid = item.optString("id").ifBlank { uuid() }
                if (!knownIds.add(cid)) continue
                localIds.add(cid)
                val title = item.optString("title").trim()
                if (title.isEmpty()) continue
                val rawPar = item.optNonNullString("parent")
                val par = if (rawPar.isNotEmpty() && rawPar in localIds) rawPar else rootId
                val child =
                    JSONObject()
                        .put("id", cid)
                        .put("project", proj)
                        .put("parent", par)
                        .put("title", title)
                        .put("done", item.optBoolean("done"))
                        .put("sortOrder", item.optString("sortOrder", "n").ifBlank { "n" })
                        .put("rev", 1)
                for (k in listOf("day", "time", "priority", "description", "url", "fileUrl", "tags", "color")) {
                    if (item.has(k) && !item.isNull(k)) child.put(k, item.get(k))
                }
                extracted.add(child)
            }
        }
        updated.put(copy)
    }
    extracted.forEach { updated.put(it) }
    state.put("tasks", updated)
}

fun post(host: String, path: String, data: JSONObject, token: String = ""): JSONObject =
    apiCall(host, "POST", path, data, token)

class Store(private val ctx: Context) {
    companion object {
        private val serial = Mutex()
        private val network = Mutex()
        private val revision = java.util.concurrent.atomic.AtomicLong()
        internal val synchronizedProfiles = kotlinx.coroutines.flow.MutableSharedFlow<JSONObject>(
            extraBufferCapacity = 1,
            onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST,
        )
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

    private fun readRecord(id: String): JSONObject? {
        val size =
            db.rawQuery("SELECT length(payload) FROM profiles WHERE id=?", arrayOf(id)).use {
                if (!it.moveToFirst()) return null
                it.getInt(0)
            }
        val blob = ByteArray(size)
        var at = 0
        while (at < size) {
            db.rawQuery(
                    "SELECT substr(payload,?,524288) FROM profiles WHERE id=?",
                    arrayOf((at + 1).toString(), id),
                )
                .use {
                    check(it.moveToFirst())
                    val bytes = it.getBlob(0)
                    check(bytes.isNotEmpty())
                    bytes.copyInto(blob, at)
                    at += bytes.size
                }
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, blob, 0, 12))
        cipher.updateAAD(id.toByteArray())
        return JSONObject(String(cipher.doFinal(blob, 12, blob.size - 12)))
    }

    private fun read(id: String): JSONObject? {
        val base = readRecord(id) ?: return null
        if (!base.has("tasks")) return base
        return readRecord("edits|$id")?.let { replayEdits(base, it) } ?: base
    }

    private fun encrypt(id: String, plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(id.toByteArray())
        val out = ByteArray(12 + cipher.getOutputSize(plain.size))
        cipher.iv.copyInto(out, 0)
        val written = cipher.doFinal(plain, 0, plain.size, out, 12)
        val blob = if (written + 12 == out.size) out else out.copyOf(12 + written)
        return blob
    }

    // Only ordinary edits and rank changes use the journal. Cascade, repeat and
    // sync changes checkpoint the whole profile and clear the journal atomically.
    private fun saveRows(
        profile: String,
        state: JSONObject,
        changed: List<JSONObject>,
        start: Int,
        promote: Boolean,
    ) {
        if (changed.isEmpty()) return
        val key = "edits|$profile"
        if (
            changed.size <= 16 &&
                db.rawQuery("SELECT 1 FROM profiles WHERE id=?", arrayOf(profile)).use {
                    it.moveToFirst()
                }
        ) {
            val log =
                readRecord(key) ?: JSONObject().put("profile", profile).put("entries", JSONArray())
            val entries = log.getJSONArray("entries")
            val pending = state.getJSONArray("pending")
            val queue = JSONArray()
            for (i in start until pending.length()) queue.put(pending.getJSONObject(i))
            entries.put(
                JSONObject()
                    .put("promote", promote)
                    .put("tasks", JSONArray(changed))
                    .put("pending", queue)
            )
            val bytes = log.toString().toByteArray()
            if (entries.length() <= 24 && bytes.size <= 256 * 1024) {
                db.execSQL(
                    "INSERT OR REPLACE INTO profiles VALUES(?,?)",
                    arrayOf(key, encrypt(key, bytes)),
                )
                state.put("_revision", revision.incrementAndGet())
                return
            }
        }
        save(profile, state)
    }

    private fun save(id: String, value: JSONObject) {
        val blob = encrypt(id, value.toString().toByteArray())
        db.beginTransaction()
        try {
            db.execSQL("INSERT OR REPLACE INTO profiles VALUES(?,?)", arrayOf(id, blob))
            if (value.has("tasks"))
                db.execSQL("DELETE FROM profiles WHERE id=?", arrayOf("edits|$id"))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (value.has("tasks")) value.put("_revision", revision.incrementAndGet())
        if (id == "active") {
            ctx.getSharedPreferences("hina_prefs", Context.MODE_PRIVATE)
                .edit()
                .putString("push_stamp", uuid())
                .apply()
            HinaWidgetProvider.refreshAll(ctx, clear = true)
            // Reminders and shared activity can contain the previous account's task titles.
            ctx.getSystemService(NotificationManager::class.java)?.let { manager ->
                manager.activeNotifications.filter { it.notification.channelId == "hina" }
                    .forEach { manager.cancel(it.tag, it.id) }
            }
        }
    }

    private fun active() = read("active")?.optString("id") ?: "local"

    private fun current(): JSONObject {
        val id = active()
        val s =
            read(id)
                ?: JSONObject(
                    """{"id":"local","projects":[{"name":"inbox","id":"inbox"},{"name":"date","id":"date"}],"tasks":[],"pending":[],"create":[],"preferences":{"inboxProject":"inbox","dateProject":"date","defaultReminderTime":"09:00","sortMode":"manual"}}"""
                )
        migrateInlineSubtasks(s)
        return s.put("_revision",revision.get())
    }

    suspend fun replaceReminders() = serial.withLock {
        val state = current()
        val profile = state.getString("id")
        val prefix = reminderTag(profile, "")
        val work = WorkManager.getInstance(ctx)
        val existing = work.getWorkInfosByTag(Reminder::class.java.name).get().filterNot { it.state.isFinished }
        var legacy = false
        for (entry in existing) {
            if (entry.tags.any { it.startsWith(prefix) }) work.cancelWorkById(entry.id)
            else if (entry.tags.none { it.startsWith("rem|") }) legacy = true
        }
        val defaultTime = state.optJSONObject("preferences")
            ?.optNonNullString("defaultReminderTime").orEmpty().ifBlank { "09:00" }
        for (task in state.rows("tasks")) {
            if (legacy) {
                val key = profile + task.getString("id")
                if (work.getWorkInfosForUniqueWork(key).get().any { !it.state.isFinished })
                    work.cancelUniqueWork(key)
            }
            if (hasReminders(task)) schedule(ctx, profile, task, defaultTime, cancelExisting = false)
        }
    }

    suspend fun load() = serial.withLock { current() }

    suspend fun local() =
        serial.withLock {
            save("active", JSONObject().put("id", "local"))
            current()
        }

    suspend fun login(host: String, data: JSONObject): JSONObject =
        network.withLock {
            val cleanHost = host.trim().trimEnd('/')
            val result = post(cleanHost, "login", data.put("device", "Android"))
            serial.withLock {
                val actor = UUID.fromString(result.getString("id")).toString()
                val serverId = result.optString("serverId")
                val id = if (serverId.isNotBlank()) "$serverId|$actor" else "$cleanHost|$actor"
                require(result.getString("token").length == 64)
                val state =
                    read(id)
                        ?: read("$cleanHost|$actor")
                        ?: read(actor)?.takeIf {
                            it.optString("host").trimEnd('/') == cleanHost
                        }
                        ?: result
                            .put("pending", JSONArray())
                            .put("create", JSONArray())
                            .put("tasks", JSONArray())
                            .put("projects", JSONArray())
                state.put("id", id).put("host", cleanHost)
                if (serverId.isNotBlank()) state.put("serverId", serverId)
                if (result.has("recoveryCodes")) {
                    state.put("lastRecoveryCodes", result.getJSONArray("recoveryCodes"))
                } else {
                    state.remove("lastRecoveryCodes")
                }
                credentials(state, result)
                save(id, state)
                save("active", JSONObject().put("id", id))
                state
            }
        }

    /** Verify cryptographic server identity before switching domain to protect tokens. */
    suspend fun changeServerDomain(newHostRaw: String): JSONObject =
        network.withLock {
            val s = authorized()
            val id = s.getString("id")
            val serverId = s.optString("serverId")
            val family = s.optString("family")
            val proofKey = s.optString("serverProofKey")
            require(serverId.isNotBlank() && family.isNotBlank() && proofKey.isNotBlank()) {
                "HINA-MOB02 Re-sign in to enable domain migration"
            }
            val newHost = newHostRaw.trim().trimEnd('/')
            val nonce = randomHex(16)
            val resp =
                post(
                    newHost,
                    "identity/verify",
                    JSONObject().put("family", family).put("nonce", nonce),
                )
            val expected = hmacSha256Hex(proofKey, "$serverId:$family:$nonce")
            require(resp.optString("serverId") == serverId && resp.optString("proof") == expected) {
                "HINA-MOB02 Server identity mismatch"
            }
            serial.withLock {
                val cur = checkNotNull(read(id))
                cur.put("host", newHost)
                save(id, cur)
                cur
            }
        }

    /** Verify cryptographic identity of the currently configured server. */
    suspend fun verifyCurrentServerIdentity(): String =
        network.withLock {
            val s = authorized()
            val host = s.getString("host").trim().trimEnd('/')
            val serverId = s.optString("serverId")
            val family = s.optString("family")
            val proofKey = s.optString("serverProofKey")
            require(serverId.isNotBlank() && family.isNotBlank() && proofKey.isNotBlank()) {
                "HINA-MOB02 Re-sign in to verify server identity"
            }
            val nonce = randomHex(16)
            val resp =
                post(
                    host,
                    "identity/verify",
                    JSONObject().put("family", family).put("nonce", nonce),
                )
            val expected = hmacSha256Hex(proofKey, "$serverId:$family:$nonce")
            require(resp.optString("serverId") == serverId && resp.optString("proof") == expected) {
                "HINA-MOB02 Server identity mismatch"
            }
            serverId
        }

    suspend fun fetchPushConfig(): JSONObject =
        network.withLock {
            val s = authorized()
            if (s.getString("id") == "local") return@withLock JSONObject()
            post(s.getString("host"), "push", JSONObject().put("provider", "config"), s.getString("token"))
        }

    suspend fun registerPush(provider: String, endpoint: String?, current:()->Boolean): JSONObject =
        network.withLock {
            val s = authorized()
            if(!current()) return@withLock JSONObject()
            if (s.getString("id") == "local") return@withLock JSONObject()
            val body = JSONObject().put("provider", provider)
            if (endpoint != null) body.put("endpoint", endpoint)
            post(s.getString("host"), "push", body, s.getString("token"))
        }

    suspend fun listSessions(): JSONObject =
        network.withLock {
            val s = authorized()
            apiCall(s.getString("host"), "GET", "sessions", null, s.getString("token"))
        }

    suspend fun revokeSession(family: String) =
        network.withLock {
            val s = authorized()
            apiCall(s.getString("host"), "DELETE", "sessions/$family", null, s.getString("token"))
        }

    suspend fun fetchInfo(): JSONObject =
        network.withLock {
            val s = authorized()
            if (s.getString("id") == "local") return@withLock JSONObject()
            apiCall(s.getString("host"), "GET", "info", null, s.getString("token"))
        }

    suspend fun regenerateRecoveryCodes(code: String): JSONObject =
        network.withLock {
            val s = authorized()
            post(
                s.getString("host"),
                "account/recovery-codes",
                JSONObject().put("code", code.trim()),
                s.getString("token"),
            )
        }

    suspend fun listGrants(): JSONObject =
        network.withLock {
            val s = authorized()
            apiCall(s.getString("host"), "GET", "grants", null, s.getString("token"))
        }

    suspend fun createGrant(
        kind: String,
        name: String,
        neverExpires: Boolean = false,
        allProjects: Boolean = true,
        projectIds: List<String> = emptyList(),
        permissions: List<String> = emptyList(),
        expiresInDays: Int = 90,
    ): JSONObject =
        network.withLock {
            val s = authorized()
            val payload =
                JSONObject()
                    .put("kind", kind)
                    .put("name", name.ifBlank { kind })
                    .put("allProjects", allProjects)
            if (!allProjects && projectIds.isNotEmpty()) {
                payload.put("projectIds", JSONArray(projectIds))
            }
            if (permissions.isNotEmpty()) {
                payload.put("permissions", JSONArray(permissions))
            } else {
                payload.put("write", true)
            }
            if (neverExpires) payload.put("neverExpires", true)
            else payload.put("expiresInDays", expiresInDays.coerceIn(1, 365))
            post(s.getString("host"), "grants", payload, s.getString("token"))
        }

    suspend fun revokeAllGrants() =
        network.withLock {
            val s = authorized()
            post(
                s.getString("host"),
                "grants",
                JSONObject().put("revoke", true),
                s.getString("token"),
            )
        }

    suspend fun revokeGrant(id: String) =
        network.withLock {
            val s = authorized()
            apiCall(s.getString("host"), "DELETE", "grants/$id", null, s.getString("token"))
        }

    suspend fun listWebhooks(): JSONObject =
        network.withLock {
            val s = authorized()
            apiCall(s.getString("host"), "GET", "webhooks", null, s.getString("token"))
        }

    suspend fun createWebhook(
        name: String,
        url: String,
        allProjects: Boolean = true,
        projectIds: List<String> = emptyList(),
        events: List<String> =
            listOf(
                "task.created",
                "task.updated",
                "task.completed",
                "task.deleted",
                "task.restored",
                "comment.added",
            ),
    ): JSONObject =
        network.withLock {
            val s = authorized()
            val body =
                JSONObject()
                    .put("name", name.trim())
                    .put("url", url.trim())
                    .put("allProjects", allProjects)
                    .put("events", JSONArray(events))
            if (!allProjects && projectIds.isNotEmpty()) {
                body.put("projectIds", JSONArray(projectIds))
            }
            post(s.getString("host"), "webhooks", body, s.getString("token"))
        }

    suspend fun deleteWebhook(id: String) =
        network.withLock {
            val s = authorized()
            apiCall(s.getString("host"), "DELETE", "webhooks/$id", null, s.getString("token"))
        }

    suspend fun updateMemberSettings(projectId: String, body: JSONObject) =
        network.withLock {
            val s = authorized()
            apiCall(
                s.getString("host"),
                "PATCH",
                "projects/$projectId/member",
                body,
                s.getString("token"),
            )
        }

    suspend fun undoTask(profile: String, taskId: String): JSONObject =
        network.withLock {
            val s = authorized()
            check(s.getString("id") == profile) { "HTTP 409" }
            apiCall(s.getString("host"), "POST", "tasks/$taskId/undo", JSONObject(), s.getString("token"))
        }

    suspend fun purgeTrash() = purge(null)

    suspend fun purgeTrashItem(taskId: String) = purge(taskId)

    private suspend fun purge(taskId: String?): JSONObject {
        val profile = load().getString("id")
        if (profile != "local") sync()
        return network.withLock {
            val s = authorized()
            check(s.getString("id") == profile)
            val all = s.rows("tasks")
            val candidates =
                if (taskId != null) trashBranch(all, taskId)
                else all.filter { it.optBoolean("deleted") }.map { it.getString("id") }.toSet()
            check(s.rows("pending").isEmpty() && s.rows("create").isEmpty())
            val reply =
                if (profile == "local") null
                else if (taskId == null)
                    apiCall(
                        s.getString("host"),
                        "POST",
                        "trash/purge",
                        JSONObject(),
                        s.getString("token"),
                    )
                else
                    apiCall(
                        s.getString("host"),
                        "DELETE",
                        "trash/$taskId",
                        null,
                        s.getString("token"),
                    )
            fun confirmed(key: String): Set<String> {
                val arr = reply?.optJSONArray(key) ?: return emptySet()
                return (0 until arr.length()).map { arr.getString(it) }.toSet()
            }
            val removed = if (reply == null) candidates else confirmed("removedIds")
            val projects = confirmed("removedProjects")
            serial.withLock {
                val cur = current()
                check(cur.getString("id") == profile)
                val pending =
                    cur.rows("pending").map { it.getJSONObject("body").getString("id") }.toSet()
                val drop = removed - pending
                val keep =
                    cur.rows("tasks").filterNot {
                        it.getString("id") in drop && it.optBoolean("deleted")
                    }
                if (profile == "local")
                    keep.forEach { if (it.optNonNullString("parent") in drop) it.remove("parent") }
                cur.put("tasks", JSONArray(keep))
                cur.put(
                    "projects",
                    JSONArray(
                        cur.rows("projects").filterNot {
                            it.optString("id") in projects ||
                                (profile == "local" && taskId == null && it.optBoolean("deleted"))
                        }
                    ),
                )
                if (reply != null && !reply.has("removedIds")) cur.remove("versions")
                save(profile, cur)
                HinaWidgetProvider.refreshAll(ctx)
                cur
            }
        }
    }

    suspend fun restoreProject(projectId: String): JSONObject {
        val s =
            network.withLock {
                val authState = authorized()
                if (authState.getString("id") != "local") {
                    apiCall(
                        authState.getString("host"),
                        "POST",
                        "projects/$projectId/restore",
                        JSONObject(),
                        authState.getString("token"),
                    )
                }
                authState
            }
        return serial
            .withLock {
                val cur = current()
                if (cur.getString("id") != s.getString("id")) return@withLock cur
                val projs = cur.rows("projects")
                val group =
                    projs
                        .firstOrNull { it.optString("id") == projectId }
                        ?.optNonNullString("trashGroup")
                        .orEmpty()
                fun restore(row: JSONObject) {
                    if (
                        row.optString("id") == projectId ||
                            (group.isNotBlank() && row.optString("trashGroup") == group)
                    ) {
                        row.put("deleted", false).remove("trashGroup")
                    }
                }
                projs.forEach(::restore)
                if (cur.getString("id") == "local") cur.rows("tasks").forEach(::restore)
                save(cur.getString("id"), cur)
                HinaWidgetProvider.refreshAll(ctx)
                cur
            }
            .also { if (it.optString("id") == "local") rescheduleAll(ctx) }
    }

    suspend fun localTaskCount(): Int =
        serial.withLock {
            val loc = read("local") ?: return@withLock 0
            val locTasks = loc.rows("tasks")
            val delAnc = deletedAncestorIds(locTasks)
            locTasks.count { !it.optBoolean("deleted") && it.optString("id") !in delAnc }
        }

    suspend fun migrateLocalToAccount(): Pair<Int, Int> =
        serial.withLock {
            val acct = current()
            val acctId = acct.getString("id")
            if (acctId == "local") return@withLock 0 to 0
            val loc = read("local") ?: return@withLock 0 to 0
            val locProjs = loc.rows("projects")
            val acctProjs = acct.rows("projects")
            fun findBound(s: JSONObject, name: String): String {
                val prefKey = if (name == "inbox") "inboxProject" else "dateProject"
                val bp = s.optJSONObject("preferences")?.optNonNullString(prefKey).orEmpty()
                if (bp.isNotEmpty() && s.rows("projects").any { it.optString("id") == bp }) return bp
                return s.rows("projects").firstOrNull { it.optString("name") == name }?.optString("id").orEmpty()
            }
            val locInbox = findBound(loc, "inbox")
            val locDate = findBound(loc, "date")
            val acctInbox = privateProject(acct,"inbox")
            val acctDate = privateProject(acct,"date")
            val migrated=acct.optJSONObject("localCopies") ?: JSONObject().also {acct.put("localCopies",it)}
            fun mapped(key:String)=migrated.optNonNullString(key).ifBlank {uuid()}
            if (acctInbox.isEmpty()) return@withLock 0 to 0
            val projMap = mutableMapOf<String, String>()
            projMap[locInbox] = acctInbox
            projMap[locDate] = acctDate.ifEmpty { acctInbox }
            val unsortedCustom =
                locProjs.filter {
                    !it.optBoolean("deleted") &&
                        it.optString("name") !in setOf("inbox", "date") &&
                        it.optString("id") !in setOf(locInbox, locDate)
                }
            unsortedCustom.forEach { projMap[it.optString("id")] = mapped("project:"+it.getString("id")) }
            val locProjById = locProjs.associateBy { it.optString("id") }
            fun projDepth(p: JSONObject): Int {
                var d = 0
                var cur = p.optNonNullString("parent")
                repeat(64) {
                    if (cur.isEmpty()) return d
                    d++
                    cur = locProjById[cur]?.optNonNullString("parent").orEmpty()
                }
                return d
            }
            val customProjs = unsortedCustom.sortedBy { projDepth(it) }
            val newProjsArr = acct.getJSONArray("projects")
            val createArr = acct.getJSONArray("create")
            var ap = 0
            for (p in customProjs) {
                val copy = p.copyJson()
                val newId = projMap[copy.optString("id")] ?: continue
                val origin="project:"+p.getString("id")
                if(migrated.has(origin)) continue
                migrated.put(origin,newId)
                copy.remove("trashGroup")
                copy.put("id", newId)
                val oldPar = copy.optNonNullString("parent")
                if (oldPar.isNotEmpty() && oldPar in projMap) copy.put("parent", projMap[oldPar])
                else copy.remove("parent")
                if (copy.optNonNullString("sortOrder").isEmpty()) copy.put("sortOrder", "n")
                newProjsArr.put(copy)
                createArr.put(copy)
                ap++
            }
            val locTasks = loc.rows("tasks")
            val locDelAnc = deletedAncestorIds(locTasks)
            val liveTasks = locTasks.filter { !it.optBoolean("deleted") && it.optString("id") !in locDelAnc }
            val taskMap = liveTasks.associate { it.optString("id") to mapped("task:"+it.getString("id")) }
            val byId = liveTasks.associateBy { it.optString("id") }
            fun depthOf(t: JSONObject): Int {
                var d = 0
                var cur = t.optNonNullString("parent")
                repeat(64) {
                    if (cur.isEmpty()) return d
                    d++
                    cur = byId[cur]?.optNonNullString("parent").orEmpty()
                }
                return d
            }
            val ordered = liveTasks.sortedBy { depthOf(it) }
            val tasksArr = acct.getJSONArray("tasks")
            val pendingArr = acct.getJSONArray("pending")
            var at = 0
            for (t in ordered) {
                val copy = t.copyJson()
                val origin="task:"+t.getString("id")
                if (migrated.has(origin)) continue
                val target=taskMap.getValue(t.getString("id"))
                migrated.put(origin,target)
                copy.put("id",target)
                copy.remove("trashGroup")
                copy.put("project", projMap[copy.optString("project")] ?: acctInbox)
                val oldPar = copy.optNonNullString("parent")
                if (oldPar.isNotEmpty() && oldPar in taskMap) copy.put("parent", taskMap[oldPar])
                else copy.remove("parent")
                copy.remove("rev")
                copy.remove("successor")
                copy.optJSONArray("images")?.let { imgs ->
                    val migratedImgs = JSONArray()
                    for (i in 0 until imgs.length()) {
                        val im = imgs.optJSONObject(i) ?: continue
                        when {
                            im.has("staged") -> {
                                run {
                                    val bytes = staged("local", im.getString("staged"))
                                    val newId = uuid()
                                    val file = java.io.File(ctx.filesDir, "pictures").apply { mkdirs() }.resolve(newId)
                                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                                    cipher.init(Cipher.ENCRYPT_MODE, key)
                                    cipher.updateAAD("$acctId|$newId".toByteArray())
                                    file.outputStream().use { out ->
                                        out.write(cipher.iv)
                                        out.write(cipher.doFinal(bytes))
                                    }
                                    migratedImgs.put(JSONObject().put("staged", newId))
                                }
                            }
                            im.has("local") -> {
                                run {
                                    val lid = UUID.fromString(im.getString("local")).toString()
                                    val f = java.io.File(ctx.filesDir, "pictures/$lid")
                                    check(f.isFile && f.length() in 1..(8L * 1024 * 1024))
                                    run {
                                        val bytes = f.readBytes()
                                        val newId = uuid()
                                        val file = java.io.File(ctx.filesDir, "pictures").apply { mkdirs() }.resolve(newId)
                                        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                                        cipher.init(Cipher.ENCRYPT_MODE, key)
                                        cipher.updateAAD("$acctId|$newId".toByteArray())
                                        file.outputStream().use { out ->
                                            out.write(cipher.iv)
                                            out.write(cipher.doFinal(bytes))
                                        }
                                        migratedImgs.put(JSONObject().put("staged", newId))
                                    }
                                }
                            }
                            else -> migratedImgs.put(im)
                        }
                    }
                    copy.put("images", migratedImgs)
                }
                tasksArr.put(copy)
                pendingArr.put(JSONObject().put("mutation", uuid()).put("body", copy))
                at++
            }
            if (acctProjs.isEmpty() && ap == 0 && at == 0) return@withLock 0 to 0
            save(acctId, acct)
            // Keep the source as an offline backup. The mapping is saved with the outgoing queue.
            ap to at
        }

    internal suspend fun reorderLocalProjects(ordered: List<JSONObject>): JSONObject =
        serial.withLock {
            val state = current()
            saveLocalOrder(state, ordered) { save("local", it) }
            state
        }

    suspend fun patchProject(projectId: String, patch: JSONObject): JSONObject =
        network.withLock {
            val s = authorized()
            if (s.getString("id") != "local") {
                apiCall(s.getString("host"), "PATCH", "projects/$projectId", patch, s.getString("token"))
            }
            serial.withLock {
                val cur = current()
                if (cur.getString("id") != s.getString("id")) return@withLock cur
                val projs = cur.rows("projects").map { p ->
                    if (p.optString("id") == projectId) {
                        val copy = p.copyJson()
                        patch.keys().forEach { k -> copy.put(k, patch.get(k)) }
                        copy
                    } else p
                }
                cur.put("projects", JSONArray(projs))
                save(cur.getString("id"), cur)
                cur
            }
        }

    suspend fun deleteProject(projectId: String): JSONObject =
        network.withLock {
            val s = authorized()
            if (s.getString("id") != "local") {
                apiCall(s.getString("host"), "DELETE", "projects/$projectId", null, s.getString("token"))
            }
            serial.withLock {
                val cur = current()
                if (cur.getString("id") != s.getString("id")) return@withLock cur
                val allProjs = cur.rows("projects")
                val dropProjs = mutableSetOf(projectId)
                while (true) {
                    val before = dropProjs.size
                    allProjs.forEach { p ->
                        if (p.optNonNullString("parent") in dropProjs) dropProjs.add(p.optString("id"))
                    }
                    if (dropProjs.size == before) break
                }
                val group=uuid()
                fun mark(row:JSONObject):JSONObject {
                    if(row.optBoolean("deleted")) return row
                    row.put("deleted",true)
                    if(cur.getString("id")=="local") row.put("trashGroup",group)
                    return row
                }
                val projs =
                    allProjs.map { p ->
                        if (p.optString("id") in dropProjs) mark(p) else p
                    }
                val tasks =
                    cur.rows("tasks").map { t ->
                        if (t.optString("project") in dropProjs) mark(t) else t
                    }
                cur.put("projects", JSONArray(projs)).put("tasks", JSONArray(tasks))
                save(cur.getString("id"), cur)
                HinaWidgetProvider.refreshAll(ctx)
                cur
            }
        }

    suspend fun patchPreferences(patch: JSONObject): JSONObject =
        network.withLock {
            val s = authorized()
            if (s.getString("id") != "local") {
                apiCall(s.getString("host"), "PATCH", "preferences", patch, s.getString("token"))
            }
            serial.withLock {
                val cur = current()
                if (cur.getString("id") != s.getString("id")) return@withLock cur
                val prefs = cur.optJSONObject("preferences")?.copyJson() ?: JSONObject()
                patch.keys().forEach { k -> prefs.put(k, patch.get(k)) }
                cur.put("preferences", prefs)
                save(cur.getString("id"), cur)
                cur
            }
        }

    internal suspend fun reschedule(plan: Reschedule, undo: Boolean) =
        serial.withLock {
            val state = current()
            val start = state.getJSONArray("pending").length()
            val changed = applyDates(state, plan, undo)
            saveRows(plan.profile, state, changed, start, false)
            HinaWidgetProvider.refreshAll(ctx)
            state
        }

    suspend fun reorder(profile: String, ids: List<String>) =
        serial.withLock {
            val s = current()
            check(profile == s.getString("id"))
            val index = s.rows("tasks").associateBy { it.getString("id") }
            val changed = mutableListOf<JSONObject>()
            val start = s.getJSONArray("pending").length()
            ids.forEachIndexed { pos, id ->
                val t = index.getValue(id)
                val rank = pos.toString().padStart(6, '0')
                if (t.optString("sortOrder") != rank) {
                    val old = t.copyJson()
                    t.put("sortOrder", rank)
                    changed.add(t)
                    if (profile != "local")
                        s.getJSONArray("pending")
                            .put(
                                JSONObject().put("mutation", uuid()).put("base", old).put("body", t)
                            )
                }
            }
            saveRows(profile, s, changed, start, false)
            HinaWidgetProvider.refreshAll(ctx)
            s
        }

    internal suspend fun undoLocal(undo: TaskUndo) =
        serial.withLock {
            val s = current()
            val profile = s.getString("id")
            check(profile == "local")
            val id = undo.before.getString("id")
            val entries = s.optJSONObject("repeatUndo")
            val generated = entries?.rows(id).orEmpty().associateBy { it.getString("id") }
            val rows = s.rows("tasks")
            val latest = checkNotNull(rows.firstOrNull { it.optString("id") == id }) { "HTTP 409" }
            val prev = undo.applyTo(profile, latest)
            prev.remove("completedAt")
            val completed = entries?.optJSONObject("completed")
            if (completed != null)
                check(
                    completed.toString() ==
                        rows.firstOrNull { it.optString("id") == id }?.toString()
                ) {
                    "HTTP 409"
                }
            check(
                rows.count { it.getString("id") in generated } == generated.size &&
                    rows.all {
                        val expected = generated[it.getString("id")]
                        if (expected == null) it.optNonNullString("parent") !in generated
                        else expected.toString() == it.toString()
                    }
            ) {
                "HTTP 409"
            }
            entries?.remove(id)
            s.put(
                "tasks",
                JSONArray(
                    rows
                        .filterNot { it.getString("id") in generated }
                        .map { if (it.getString("id") == id) prev else it }
                ),
            )
            save(profile, s)
            HinaWidgetProvider.refreshAll(ctx)
            s
        }

    internal suspend fun edit(
        profile: String,
        body: JSONObject,
        project: Boolean = false,
        original: JSONObject? = null,
        children: List<JSONObject> = emptyList(),
        undo: TaskUndo? = null,
        notification: Boolean = false,
    ) =
        serial.withLock {
            val s = current()
            check(profile == s.getString("id"))
            val list = if (project) "projects" else "tasks"
            val start = s.getJSONArray("pending").length()
            var checkpoint = project || children.isNotEmpty()
            var rows = s.rows(list)
            val before = rows.firstOrNull { it["id"] == body["id"] }
            val item =
                if (notification)
                    notificationCompletion(s, profile, before) ?: return@withLock s
                else if (undo != null)
                    undo.applyTo(profile, checkNotNull(before) { "HTTP 409" })
                else if (original != null)
                    mergeEditor(original, body, checkNotNull(before) { "HTTP 409" })
                else body.copyJson()

            if (!project) {
                val parId = item.optNonNullString("parent")
                if (parId.isEmpty()) {
                    item.remove("parent")
                } else {
                    val parentRow = rows.firstOrNull { it.optString("id") == parId }
                    if (parentRow != null) {
                        if (
                            before?.optBoolean("deleted") == true &&
                                !item.optBoolean("deleted") &&
                                parentRow.optBoolean("deleted") &&
                                parentRow.optString("project") == item.optString("project")
                        ) {
                            item.remove("parent")
                        }
                    }
                }
                val movedProj =
                    before != null && before.optString("project") != item.optString("project")
                val trashedNow = item.optBoolean("deleted") && before?.optBoolean("deleted") != true
                val restoredNow =
                    before?.optBoolean("deleted") == true && !item.optBoolean("deleted")
                if (movedProj || trashedNow || restoredNow) {
                    checkpoint = true
                    if (restoredNow) item.remove("trashedBy")
                    val rootId = item.optString("id")
                    val origProj = before?.optString("project") ?: item.optString("project")
                    val kids = rows.groupBy { it.optNonNullString("parent") }
                    val stack = ArrayDeque<String>()
                    val seen = mutableSetOf(rootId)
                    val descIds = mutableSetOf<String>()
                    stack.addLast(rootId)
                    while (stack.isNotEmpty()) {
                        val cur = stack.removeLast()
                        kids[cur].orEmpty().forEach { r ->
                            if (r.optString("project") == origProj) {
                                val cid = r.optString("id")
                                if (seen.add(cid)) {
                                    descIds.add(cid)
                                    stack.addLast(cid)
                                }
                            }
                        }
                    }
                    rows =
                        rows.map { r ->
                            if (r.optString("id") in descIds) {

                                if (movedProj) r.put("project", item.optString("project"))
                                if (trashedNow && !r.optBoolean("deleted")) {
                                    r.put("deleted", true)
                                    if (profile == "local") r.put("trashedBy", rootId)
                                }
                                if (
                                    restoredNow &&
                                        (profile != "local" ||
                                            r.optNonNullString("trashedBy") == rootId)
                                ) {
                                    r.put("deleted", false).remove("trashedBy")
                                }
                            }
                            r
                        }
                }
            }

            val completed = java.time.ZonedDateTime.now()
            if (!project && item.optBoolean("done") != (before?.optBoolean("done") ?: false)) {
                if (item.optBoolean("done")) {
                    item.put("completedAt", completed.format(java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME))
                } else item.remove("completedAt")
            }
            if (
                profile == "local" &&
                    !project &&
                    item.optBoolean("daily") &&
                    !item.optBoolean("deleted") &&
                    item.optBoolean("done") &&
                    before?.optBoolean("done") != true &&
                    item.optNonNullString("day").isNotEmpty()
            ) {
                checkpoint = true
                s.remove("repeatUndo")
                val zone = runCatching { java.time.ZoneId.of(item.optNonNullString("zone")) }
                    .getOrDefault(completed.zone)
                val next = advanceRepeat(item, completed.withZoneSameInstant(zone).toLocalDateTime())
                if (next != null) {
                    val (nextDate, consumedCount) = next
                    val due = java.time.LocalDate.parse(item.optNonNullString("day"))
                    val anchor = item.optInt("anchorDay", due.dayOfMonth)
                    val succId = uuid()
                    val occurrence =
                        item
                            .copyJson()
                            .put("id", succId)
                            .put("day", nextDate.toString())
                            .put("done", false)
                            .put("anchorDay", anchor)
                    occurrence.remove("comments")
                    occurrence.remove("completedAt")
                    val prevTop = occurrence.optInt("completedCount", 0)
                    occurrence.put("completedCount", prevTop + 1)
                    occurrence.optJSONObject("recurrence")?.let { rec ->
                        val prevRec =
                            if (rec.has("completedCount") && !rec.isNull("completedCount"))
                                rec.optInt("completedCount", prevTop)
                            else prevTop
                        rec.put("completedCount", prevRec + 1)
                        rec.put("consumedCount", consumedCount)
                    }
                    // Clone non-deleted descendant child tasks onto the successor occurrence.
                    val origRoot = item.optString("id")
                    val idMap = mutableMapOf(origRoot to succId)
                    val q = ArrayDeque<String>()
                    q.addLast(origRoot)
                    val cloned = mutableListOf<JSONObject>()
                    val grouped =
                        rows
                            .filter {
                                !it.optBoolean("deleted") &&
                                    it.optString("project") == item.optString("project")
                            }
                            .groupBy { it.optNonNullString("parent") }
                    while (q.isNotEmpty()) {
                        val curPar = q.removeFirst()
                        val newPar = idMap[curPar] ?: continue
                        grouped[curPar].orEmpty().forEach { child ->
                            val oldCid = child.optString("id")
                            if (oldCid !in idMap) {
                                val newCid = uuid()
                                idMap[oldCid] = newCid
                                val copy =
                                    child
                                        .copyJson()
                                        .put("id", newCid)
                                        .put("parent", newPar)
                                        .put("project", item.optString("project"))
                                        .put("done", false)
                                copy.remove("comments")
                                copy.remove("completedAt")
                                copy.remove("icsUid")
                                cloned.add(copy)
                                q.addLast(oldCid)
                            }
                        }
                    }
                    val undo = JSONObject().also { s.put("repeatUndo", it) }
                    undo
                        .put(origRoot, JSONArray(listOf(occurrence) + cloned))
                        .put("completed", item)
                    rows = rows + occurrence + cloned
                    val defaultTime =
                        s.optJSONObject("preferences")
                            ?.optNonNullString("defaultReminderTime", "09:00")
                            ?.ifBlank { "09:00" } ?: "09:00"
                    for (t in listOf(occurrence) + cloned) {
                        if (hasReminders(t)) schedule(ctx, profile, t, defaultTime, cancelExisting = false)
                    }
                }
            }
            if (profile != "local") {
                if (project) s.getJSONArray("create").put(item)
                else {
                    // Server cascades move/trash/restore atomically; queueing separate child
                    // mutations causes 409.
                    val pend = s.getJSONArray("pending")
                    pend.put(
                        JSONObject()
                            .put("body", changeBody(before, item))
                            .put("base", before)
                            .put("mutation", uuid())
                    )
                }
            }
            val added =
                children.map { child ->
                    check(before == null && child.getString("parent") == item.getString("id"))
                    child.copyJson().put("project", item.getString("project"))
                }
            if (profile != "local")
                added.forEach {
                    s.getJSONArray("pending")
                        .put(JSONObject().put("mutation", uuid()).put("body", it))
                }
            s.put(list, JSONArray(listOf(item) + added + rows.filter { it["id"] != item["id"] }))
            if (checkpoint) save(profile, s) else saveRows(profile, s, listOf(item), start, true)
            if (notification) synchronizedProfiles.tryEmit(s)
            HinaWidgetProvider.refreshAll(ctx)
            s
        }

    fun countImportDuplicates(state: JSONObject, preview: Preview): Int {
        val existingIds = state.rows("tasks").map { it.optString("id") }.toSet()
        val existingUids =
            state.rows("tasks").mapNotNull { it.optNonNullString("icsUid").takeIf(String::isNotEmpty) }.toMutableSet()
        val profile = state.optString("id")
        val items = if (preview.lists.isNotEmpty()) preview.lists.flatMap { it.tasks } else preview.tasks
        var dups = 0
        for (item in items) {
            val detId = importedId(profile, item.uid)
            if (detId in existingIds || !existingUids.add(item.uid)) dups++
        }
        return dups
    }

    suspend fun importCalendar(profile: String, preview: Preview) =
        serial.withLock {
            val s = current()
            check(profile == s["id"])
            val existsIds = s.rows("tasks").map { it.getString("id") }.toMutableSet()
            val existsUids =
                s.rows("tasks").mapNotNull { it.optNonNullString("icsUid").takeIf(String::isNotEmpty) }.toMutableSet()
            check(privateImportAllowed(s)) { "HINA-MOB10" }
            val projectsByName = privateImportTargets(s).toMutableMap()
            val privateIds = projectsByName.values.toMutableSet()
            fun destination(name: String): String {
                val bound = s.optJSONObject("preferences")?.optNonNullString(name + "Project")
                if (bound != null && bound in privateIds) return bound
                return checkNotNull(projectsByName[name]) { "HINA-MOB11" }
            }
            val inboxId = destination("inbox")
            val dateId = destination("date")
            val tasksArr = s.getJSONArray("tasks")
            val pendingArr = s.getJSONArray("pending")
            val projectsArr = s.getJSONArray("projects")
            val createArr = s.getJSONArray("create")
            val projByTaskId =
                s.rows("tasks").associate { it.optString("id") to it.optString("project") }.toMutableMap()

            val added=mutableListOf<JSONObject>()
            fun appendTask(item: Candidate, targetProject: String) {
                val id = importedId(profile, item.uid)
                if (id in existsIds || !existsUids.add(item.uid)) return
                existsIds.add(id)
                val effPar = item.parentUid?.takeIf { it.isNotEmpty() }?.let { importedId(profile, it) }
                if (effPar != null && effPar in projByTaskId)
                    check(projByTaskId[effPar] in privateIds) { "HINA-MOB11" }
                val effProj =
                    when {
                        effPar != null && effPar in projByTaskId -> projByTaskId[effPar]!!
                        targetProject == inboxId && item.day.isNotEmpty() && dateId.isNotEmpty() -> dateId
                        else -> targetProject
                    }
                val body =
                    JSONObject()
                        .put("id", id)
                        .put("icsUid", item.uid)
                        .put("title", item.title)
                        .put("day", item.day)
                        .put("time", item.time)
                        .put("daily", item.daily)
                        .put("done", item.done)
                        .put("description", item.description)
                        .put("url", item.url)
                        .put("tags", item.tags)
                        .put("priority", item.priority)
                        .put("offset", item.offset)
                        .put("project", effProj)
                if (item.reminders.isNotEmpty()) body.put("reminders", JSONArray(item.reminders))
                if (item.zone.isNotEmpty()) body.put("zone", item.zone)
                if (item.completedAt.isNotEmpty()) body.put("completedAt", item.completedAt)
                if (item.anchorDay != null) body.put("anchorDay", item.anchorDay)
                if (effPar != null && effPar in projByTaskId) {
                    body.put("parent", effPar)
                }
                if (item.recurrence != null) {
                    body.put("recurrence", item.recurrence)
                    body.put("repeat", item.recurrence.optString("freq"))
                }
                val titleOk =
                    item.title.length <= 500 || item.title.toByteArray().size <= 2000
                val rawBody = if (titleOk) body.toString() else ""
                val bodyOk =
                    titleOk && (rawBody.length < 15_000 || rawBody.toByteArray().size < 60_000)
                require(bodyOk)
                projByTaskId[id] = effProj
                tasksArr.put(body)
                added.add(body)
                if (profile != "local")
                    pendingArr.put(JSONObject().put("mutation", uuid()).put("body", body).put("privateOnly", true))
            }

            if (preview.lists.isNotEmpty()) {
                for (list in preview.lists) {
                    if (list.tasks.isEmpty()) continue
                    val rawName = list.name.trim()
                    val norm = rawName.lowercase()
                    val targetProject =
                        if (norm.isEmpty() || norm == "inbox" || norm == "входящие" || norm == "date") {
                            inboxId
                        } else {
                            projectsByName.getOrPut(norm) {
                                val pid = uuid()
                                val proj =
                                    JSONObject()
                                        .put("id", pid)
                                        .put("name", rawName.take(200))
                                        .put("icon", "")
                                        .put("color", normalizeDavColor(list.color))
                                        .put("sortOrder", String.format(java.util.Locale.ROOT, "n%06d", projectsArr.length()))
                                privateIds.add(pid)
                                projectsArr.put(proj)
                                if (profile != "local") createArr.put(proj)
                                pid
                            }
                        }
                    list.tasks.forEach { appendTask(it, targetProject) }
                }
            } else {
                preview.tasks.forEach { item ->
                    val target = if (item.day.isEmpty()) inboxId else dateId
                    appendTask(item, target)
                }
            }
            save(profile, s)
            val defaultTime=s.optJSONObject("preferences")?.optNonNullString("defaultReminderTime").orEmpty().ifBlank {"09:00"}
            added.forEach {schedule(ctx,profile,it,defaultTime,false)}
            HinaWidgetProvider.refreshAll(ctx)
            s
        }

    suspend fun retryProject(profile: String, projectId: String) =
        serial.withLock {
            val s = current()
            check(profile == s.getString("id"))
            val drafts = s.getJSONArray("projectDrafts")
            val item = drafts.getJSONObject(0)
            check(item.getString("id") == projectId)
            drafts.remove(0)
            s.getJSONArray("create").put(item)
            s.getJSONArray("projects").put(item)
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
            val name = if (item.optNonNullString("day").isEmpty()) "inbox" else "date"
            val project = privateProject(s,name)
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
        if (result.has("serverId")) state.put("serverId", result.getString("serverId"))
        if (result.has("family")) state.put("family", result.getString("family"))
        if (result.has("serverProofKey")) {
            state.put("serverProofKey", result.getString("serverProofKey"))
        }
        state.put("renewAt", System.currentTimeMillis() + 720000L)
    }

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

    suspend fun picture(snapshot: JSONObject, path: String): ByteArray {
        val profile = snapshot.getString("id")
        val s =
            if ((snapshot.optLong("renewAt") - System.currentTimeMillis()) in 1..720000L) {
                check(serial.withLock { active() } == profile)
                snapshot
            } else network.withLock { authorized() }
        check(s.getString("id") == profile)
        return photoRequest(s, path)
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
                images.put(i, JSONObject().put("uploadId", ref.getString("uploadId")))
            }
        }
        return out
    }

    suspend fun share(
        profile: String,
        id: String,
        user: String,
        color: String = "",
        remove: Boolean = false,
    ) =
        network.withLock {
            val s = authorized()
            check(s["id"] == profile)
            val body = JSONObject().put("project", id).put("share", user)
            if (remove) body.put("remove", true)
            else if (color.isNotBlank()) body.put("color", color)
            post(s.getString("host"), "projects", body, s.getString("token"))
        }

    suspend fun awaitUpdate(): Boolean {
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
                    if (isExpiredSession(e.message)) load() else throw e
                }
            val id = s.getString("id")
            if (id != "local") {
                try {
                    post(s.getString("host"), "logout", JSONObject(), s.getString("token"))
                } catch (e: IllegalStateException) {
                    if (!isExpiredSession(e.message)) throw e
                }
                serial.withLock {
                    val stored = checkNotNull(read(id))
                    for (k in listOf("token", "refresh", "renewAt")) stored.remove(k)
                    save(id, stored)
                }
            }
            local()
        }

    suspend fun sync(): JSONObject {
        val before = revision.get()
        var latest = syncOneBatch(refreshWidget = false)
        while (latest.optString("id") != "local") {
            val remPending = latest.optJSONArray("pending")?.length() ?: 0
            val remCreate = latest.optJSONArray("create")?.length() ?: 0
            if (remPending == 0 && remCreate == 0) break
            val next = syncOneBatch(refreshWidget = false)
            val nextPending = next.optJSONArray("pending")?.length() ?: 0
            val nextCreate = next.optJSONArray("create")?.length() ?: 0
            latest = next
            if (nextPending >= remPending && nextCreate >= remCreate) break
        }
        if (before != revision.get()) {
            HinaWidgetProvider.refreshAll(ctx)
            synchronizedProfiles.tryEmit(latest)
        }
        return latest
    }

    private fun recordSync(reply: JSONObject) {
        ctx.getSharedPreferences("hina_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("last_sync_at", java.time.Instant.now().toString())
            .putBoolean("protocol_warning", reply.optInt("protocolVersion", 2) > 2)
            .apply()
    }

    private suspend fun syncOneBatch(refreshWidget: Boolean = true): JSONObject =
        network.withLock {
            val original = authorized()
            val profile = original.getString("id")
            if (profile == "local") return@withLock original
            val host = original.getString("host")
            val token = original.getString("token")
            val createQueue = original.rows("create")
            val pending = original.getJSONArray("pending")
            val rawPending = List(minOf(pending.length(), 100)) { pending.getJSONObject(it) }
            if (rawPending.any { it.optBoolean("privateOnly") }) {
                // A server can be rolled back while private edits are queued offline.
                val probe = JSONObject().put("changes", JSONArray()).put("ackOnly", true)
                check(post(host, "sync", probe, token).optBoolean("supportsPrivateOnly")) { "HINA-MOB10" }
            }
            val succeededCreates = mutableSetOf<String>()
            val failedCreates = mutableSetOf<String>()
            for (proj in createQueue) {
                try {
                    post(host, "projects", proj, token)
                    succeededCreates.add(proj.optString("id"))
                } catch (e: IllegalStateException) {
                    val msg = e.message.orEmpty()
                    if (
                        msg.startsWith("HTTP 400") ||
                            msg.startsWith("HTTP 403") ||
                            msg.startsWith("HTTP 409")
                    ) {
                        failedCreates.add(proj.optString("id"))
                    } else throw e
                }
            }
            var bytes = 0
            val commands = mutableListOf<JSONObject>()
            for (it in rawPending) {
                val sz = it.toString().toByteArray().size
                if (commands.isNotEmpty() && bytes + sz >= 950000) break
                bytes += sz
                commands.add(it)
            }
            val blocked = mutableSetOf<String>()
            val prepared = mutableListOf<JSONObject>()
            for (cmd in commands) {
                try {
                    prepared.add(prepare(original, cmd))
                } catch (e: Exception) {
                    val msg = e.message.orEmpty()
                    if (
                        e is java.io.FileNotFoundException ||
                            e is IllegalArgumentException ||
                            e is java.security.GeneralSecurityException ||
                            msg.startsWith("HTTP 400") ||
                            msg.startsWith("HTTP 403") ||
                            msg.startsWith("HTTP 413")
                    ) {
                        blocked.add(cmd.getJSONObject("body").getString("id"))
                    } else throw e
                }
            }
            fun send(
                changes: List<JSONObject>,
                delta: Boolean = false,
                ack: Boolean = false,
            ): JSONObject {
                val request =
                    JSONObject()
                        .put("changes", JSONArray(changes))
                        .put("versions", if (delta) original.optJSONObject("versions") else null)
                        .put("page", 0)
                        .put("includeTrash", true)
                        .put("ackOnly", ack)
                        .put("afterEvent", original.optLong("last", -1))
                val first = post(host, "sync", request, token)
                if (ack) return first
                var part = first
                while (part.optBoolean("moreTasks")) {
                    nextTasksPage(request, first)
                    part = post(host, "sync", request, token)
                    check(first.opt("versions").toString() == part.opt("versions").toString()) {
                        "Snapshot changed"
                    }
                    for (key in listOf("tasks", "removed")) part.rows(key).forEach {
                        first.getJSONArray(key).put(it)
                    }
                }
                part = first
                while (part.optBoolean("moreEvents")) {
                    val after = part.rows("events").maxOf { it.getLong("id") }
                    request.remove("acknowledgedIds")
                    request
                        .put("changes", JSONArray())
                        .put("ackOnly", true)
                        .put("afterEvent", after)
                    part = post(host, "sync", request, token)
                    part.rows("events").forEach { first.getJSONArray("events").put(it) }
                }
                first.rows("trashedProjects").forEach { first.getJSONArray("projects").put(it) }
                return first
            }
            prepared.removeAll { it.getJSONObject("body").getString("id") in blocked }
            val reply =
                try {
                    send(prepared, blocked.isEmpty())
                } catch (e: IllegalStateException) {
                    val msg = e.message.orEmpty()
                    if (
                        !msg.startsWith("HTTP 400") &&
                            !msg.startsWith("HTTP 403") &&
                            !msg.startsWith("HTTP 409")
                    )
                        throw e
                    for ((id, group) in
                        prepared.groupBy { it.getJSONObject("body").getString("id") }) {
                        try {
                            send(group, ack = true)
                        } catch (conflict: IllegalStateException) {
                            val cm = conflict.message.orEmpty()
                            if (
                                !cm.startsWith("HTTP 400") &&
                                    !cm.startsWith("HTTP 403") &&
                                    !cm.startsWith("HTTP 409")
                            )
                                throw conflict
                            blocked.add(id)
                        }
                    }
                    send(emptyList())
                }
            require(reply.has("projects") && reply.has("tasks"))
            serial.withLock {
                val s = snapshotForSync(original, active(), revision.get()) { current() }
                check(s["id"] == profile)
                val privateOnly = reply.optBoolean("supportsPrivateOnly")
                if (
                    privateOnly == s.optBoolean("supportsPrivateOnly") &&
                        commands.isEmpty() &&
                        createQueue.isEmpty() &&
                        reply.optBoolean("delta") &&
                        reply.rows("tasks").isEmpty() &&
                        reply.rows("removed").isEmpty() &&
                        reply.rows("events").isEmpty() &&
                        listOf("versions", "projects", "preferences", "cursor", "serverId").all {
                            s.opt(it).toString() == reply.opt(it).toString()
                        }
                ) {
                    recordSync(reply)
                    return@withLock s
                }
                s.put("supportsPrivateOnly", privateOnly)
                val drafts =
                    s.rows("drafts") + s.rows("tasks").filter { it.getString("id") in blocked }
                s.put("drafts", JSONArray(drafts))
                if (failedCreates.isNotEmpty())
                    s.put(
                        "projectDrafts",
                        JSONArray(
                            s.rows("projectDrafts") +
                                createQueue.filter { it.optString("id") in failedCreates }
                        ),
                    )
                val sent = commands.map { it.getString("mutation") }.toSet()
                val rest = s.rows("pending").filterNot { it.optString("mutation") in sent }
                val local =
                    s.rows("create").filterNot {
                        it.optString("id") in succeededCreates ||
                            it.optString("id") in failedCreates
                    }
                val prevDefaultTime =
                    s.optJSONObject("preferences")
                        ?.optNonNullString("defaultReminderTime", "09:00")
                        ?.ifBlank { "09:00" } ?: "09:00"
                val tasks = linkedMapOf<String, JSONObject>()
                if (reply.optBoolean("delta")) {
                    s.rows("tasks").forEach { tasks[it.getString("id")] = it }
                    reply.rows("removed").forEach { row ->
                        val id = row.getString("id")
                        if (tasks[id]?.optString("project") == row.getString("project"))
                            tasks.remove(id)
                    }
                }
                reply.rows("tasks").forEach { tasks[it.getString("id")] = it }
                s.put("versions", reply.optJSONObject("versions"))
                if (reply.has("preferences"))
                    s.put("preferences", reply.getJSONObject("preferences"))
                if (reply.has("serverId")) s.put("serverId", reply.getString("serverId"))
                rest.map { it.getJSONObject("body") }.forEach { tasks[it.getString("id")] = it }
                val previousSigs =
                    s.rows("tasks").associate { it.getString("id") to reminderSignature(it) }
                s.put("pending", JSONArray(rest))
                    .put("create", JSONArray(local))
                    .put("tasks", JSONArray(tasks.values))
                    .put("projects", JSONArray(local + reply.rows("projects")))
                s.put("cursor", reply.getLong("cursor"))
                migrateInlineSubtasks(s)
                val last = s.optLong("last", -1)
                val events = reply.rows("events")
                s.put("last", maxOf(last, events.maxOfOrNull { it.getLong("id") } ?: 0L))
                save(profile, s)
                recordSync(reply)
                if (refreshWidget) HinaWidgetProvider.refreshAll(ctx)
                val defaultTime =
                    s.optJSONObject("preferences")
                        ?.optNonNullString("defaultReminderTime", "09:00")
                        ?.ifBlank { "09:00" } ?: "09:00"
                val finalTaskList = s.rows("tasks")
                val finalIds = finalTaskList.map { it.getString("id") }.toSet()
                val work = WorkManager.getInstance(ctx)
                (previousSigs.keys - finalIds).forEach { removedId ->
                    runCatching {
                        work.cancelUniqueWork(profile + removedId)
                        work.cancelAllWorkByTag("rem|$profile|$removedId")
                    }
                }

                finalTaskList.forEach { t ->
                    val id = t.getString("id")
                    val prevSig = previousSigs[id]
                    val nextSig = reminderSignature(t)
                    val defChanged =
                        prevDefaultTime != defaultTime && t.optNonNullString("time").isEmpty()
                    if (defChanged || prevSig != nextSig) {
                        val hasOffsets =
                            (t.optJSONArray("reminders")?.length() ?: 0) > 0 ||
                                t.optNonNullString("offset").toLongOrNull() != null
                        if (prevSig != null || hasOffsets) {
                            schedule(ctx, profile, t, defaultTime, cancelExisting = prevSig != null)
                        }
                    }
                }
                if (last >= 0) {
                    val myLogin = s.optString("login")
                    val projectsById = s.rows("projects").associateBy { it.optString("id") }
                    events
                        .filter { it.getLong("id") > last }
                        .forEach {
                            val task =
                                tasks[it.optString("task")]
                                    ?: if (it.optString("action") == "invite")
                                        JSONObject()
                                            .put(
                                                "title",
                                                projectsById[it.optString("project")]
                                                    ?.optString("name")
                                                    .orEmpty(),
                                            )
                                    else return@forEach
                            val action = it.optString("action")
                            val prefKey =
                                when (action) {
                                    "create" -> "notifyCreate"
                                    "edit" -> "notifyEdit"
                                    "trash",
                                    "restore" -> "notifyDelete"
                                    "complete" -> "notifyComplete"
                                    "comment" -> "notifyComment"
                                    "invite" -> "notifyInvite"
                                    else -> null
                                }
                            if (prefKey != null && myLogin.isNotEmpty()) {
                                val proj = projectsById[it.optString("project")]
                                val muted =
                                    proj
                                        ?.rows("members")
                                        ?.firstOrNull { m -> m.optString("login") == myLogin }
                                        ?.optBoolean(prefKey, true) == false
                                if (muted) return@forEach
                            }
                            notify(
                                ctx,
                                1_000_000 + (it.getInt("id") and 0x0fffffff),
                                it.getString("actor") + " · " + action,
                                task.optString("title"),
                                profile,
                                task.optString("id"),
                            )
                        }
                }
                s
            }
        }


}

private fun notify(ctx: Context, id: Int, title: String, body: String, profile: String, taskId: String) {
    val manager = ctx.getSystemService(NotificationManager::class.java)
    if (!manager.areNotificationsEnabled()) return
    manager.createNotificationChannel(
        NotificationChannel("hina", "Hina", NotificationManager.IMPORTANCE_DEFAULT)
    )
    val open =
        PendingIntent.getActivity(
            ctx,
            id,
            Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    val builder =
        Notification.Builder(ctx, "hina")
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(open)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setAutoCancel(true)
    if (taskId.isNotBlank()) {
        val completeIntent =
            PendingIntent.getBroadcast(
                ctx,
                id,
                Intent(ctx, NotificationActionReceiver::class.java)
                    .setAction(NotificationActionReceiver.ACTION_COMPLETE)
                    .putExtra(NotificationActionReceiver.EXTRA_PROFILE, profile)
                    .putExtra(NotificationActionReceiver.EXTRA_TASK_ID, taskId)
                    .putExtra(NotificationActionReceiver.EXTRA_NOTIF_ID, id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        builder.addAction(
            Notification.Action.Builder(
                    null as android.graphics.drawable.Icon?,
                    text("Complete|Выполнить"),
                    completeIntent,
                )
                .build()
        )
    }
    manager.notify(id, builder.build())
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

internal fun reminderTag(profile: String, taskId: String) = "rem|$profile|$taskId"

internal fun hasReminders(task: JSONObject): Boolean =
    if (task.has("reminders") && !task.isNull("reminders"))
        (task.optJSONArray("reminders")?.length() ?: 0) > 0
    else task.optNonNullString("offset").toLongOrNull() != null

internal fun reminderFingerprint(task: JSONObject, defaultTime: String): String =
    reminderSignature(task) + "|" + task.optNonNullString("time").ifBlank { defaultTime } +
        "|" + task.optNonNullString("zone").ifBlank { java.time.ZoneId.systemDefault().id }

suspend fun rescheduleAll(ctx: Context) = withContext(Dispatchers.IO) {
    Store(ctx).replaceReminders()
}

fun schedule(
    ctx: Context,
    profile: String,
    task: JSONObject,
    defaultTime: String = "09:00",
    cancelExisting: Boolean = true,
): Boolean {
    val work = WorkManager.getInstance(ctx)
    val taskId = task.getString("id")
    val legacyKey = profile + taskId
    val tag = reminderTag(profile, taskId)
    if (cancelExisting) {
        runCatching {
            work.cancelUniqueWork(legacyKey)
            work.cancelAllWorkByTag(tag)
        }
    }
    if (task.optBoolean("done") || task.optBoolean("deleted")) return false
    val offsets = mutableListOf<Long>()
    val remArr = task.optJSONArray("reminders")
    if (remArr != null) {
        for (i in 0 until remArr.length()) {
            val v = remArr.optLong(i, -1L)
            if (v in 0L..5256000L && v !in offsets) offsets.add(v)
        }
    } else {
        task.optNonNullString("offset").toLongOrNull()?.takeIf { it in 0L..5256000L }?.let { offsets.add(it) }
    }
    if (offsets.isEmpty()) return false
    val time = task.optNonNullString("time").ifBlank { defaultTime.ifBlank { "09:00" } }
    val date =
        runCatching { java.time.LocalDateTime.parse(task.optNonNullString("day") + "T" + time) }
            .getOrNull() ?: return false
    val nowMs = System.currentTimeMillis()
    val zoneRaw = task.optNonNullString("zone").trim()
    val zoneId =
        if (zoneRaw.isNotEmpty()) {
            runCatching { java.time.ZoneId.of(zoneRaw) }
                .getOrElse { java.time.ZoneId.systemDefault() }
        } else {
            java.time.ZoneId.systemDefault()
        }
    var enqueued = false
    for (offset in offsets.take(20)) {
        val whenDue =
            date
                .minusMinutes(offset)
                .atZone(zoneId)
                .toInstant()
                .toEpochMilli()
        if (whenDue < nowMs) continue
        val key = "$profile|$taskId|$offset"
        val request =
            OneTimeWorkRequestBuilder<Reminder>()
                .addTag(tag)
                .setInitialDelay((whenDue - nowMs).coerceAtLeast(0L), TimeUnit.MILLISECONDS)
                .setInputData(workDataOf(
                    "profile" to profile,
                    "task" to taskId,
                    "schedule" to reminderFingerprint(task, defaultTime),
                ))
                .build()
        if (runCatching { work.enqueueUniqueWork(key, ExistingWorkPolicy.REPLACE, request) }.isSuccess) {
            enqueued = true
        }
    }
    return enqueued
}

class Reminder(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork() =
        withContext(Dispatchers.IO) {
            val s = Store(applicationContext).load()
            val expected = inputData.getString("schedule")
            val defaultTime = s.optJSONObject("preferences")
                ?.optNonNullString("defaultReminderTime").orEmpty().ifBlank { "09:00" }
            if (s["id"] == inputData.getString("profile"))
                s.rows("tasks")
                    .find {
                        it["id"] == inputData.getString("task") &&
                            hasReminders(it) &&
                            (expected == null || reminderFingerprint(it, defaultTime) == expected) &&
                            !it.optBoolean("done") &&
                            !it.optBoolean("deleted")
                    }
                    ?.let {
                        notify(
                            applicationContext,
                            2_000_000 + (it.getString("id").hashCode() and 0x0fffffff),
                            "Hina",
                            it.getString("title"),
                            s.getString("id"),
                            it.getString("id"),
                        )
                    }
            Result.success()
        }
}
