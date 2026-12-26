package dev.hina

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import java.io.*
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

private const val LIMIT = 8 * 1024 * 1024

private fun readBounded(stream: InputStream): ByteArray {
    val result = ByteArrayOutputStream()
    val buffer = ByteArray(16384)
    while (true) {
        val n = stream.read(buffer)
        if (n < 0) break
        require(result.size() + n <= LIMIT)
        result.write(buffer, 0, n)
    }
    return result.toByteArray()
}

internal fun photoRequest(s: JSONObject, path: String, bytes: ByteArray? = null): ByteArray {
    val url = URL(s.getString("host").trimEnd('/') + "/api/v1/" + path)
    require(url.protocol.equals("https", ignoreCase = true))
    val conn = url.openConnection() as HttpsURLConnection
    try {
        conn.instanceFollowRedirects = false
        conn.connectTimeout = 10000
        conn.readTimeout = 20000
        conn.setRequestProperty("Authorization", "Bearer " + s.getString("token"))
        if (bytes != null) {
            require(bytes.size <= LIMIT)
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.outputStream.use { it.write(bytes) }
        }
        val code = conn.responseCode
        if (code == 404) throw FileNotFoundException("HTTP 404")
        check(code == 200) { "HTTP $code" }
        return conn.inputStream.use(::readBounded)
    } finally {
        conn.disconnect()
    }
}

@Composable
fun Images(state: JSONObject, task: JSONObject, change: (JSONArray) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { Store(ctx.applicationContext) }
    val profile = state.getString("id")
    val taskId = task.optString("id")
    val list = task.rows("images")
    val local = state.optString("id") == "local"
    var message by remember(profile, taskId) { mutableStateOf("") }
    var link by remember(profile, taskId) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var fullViewUploadId by remember(profile, taskId) { mutableStateOf<String?>(null) }
    val directory = File(ctx.filesDir, "pictures")
    fun import(read: () -> ByteArray) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val entry =
                    withContext(Dispatchers.IO) {
                        val bytes = read()
                        check(bytes.size <= LIMIT)
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                        require(
                            bounds.outMimeType in setOf("image/jpeg", "image/png", "image/webp") &&
                                bounds.outWidth in 1..8192 &&
                                bounds.outHeight in 1..8192 &&
                                bounds.outWidth.toLong() * bounds.outHeight <= 16000000
                        )
                        JSONObject().put("staged", store.stage(profile, bytes))
                    }
                change(JSONArray(list + entry))
                message = ""
            } catch (e: Exception) {
                message =
                    text(
                        "Upload failed · JPEG, PNG or WebP up to 8 MiB|Не удалось добавить · JPEG, PNG или WebP до 8 МиБ"
                    )
            } finally {
                busy = false
            }
        }
    }
    val gallery =
        rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            if (uri != null)
                import {
                    require(uri.scheme == "content")
                    ctx.contentResolver.openInputStream(uri)!!.use(::readBounded)
                }
        }
    val cameraDir = File(ctx.cacheDir, "hina-camera")
    val cameraFile = File(cameraDir, "capture.jpg")
    val camera =
        rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
            if (ok)
                import {
                    try {
                        cameraFile.inputStream().use(::readBounded)
                    } finally {
                        cameraFile.delete()
                    }
                }
            else cameraFile.delete()
        }
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        TextButton({ gallery.launch("image/*") }, enabled = !busy) {
            Text(text("+ Gallery|+ Галерея"))
        }
        TextButton(
            {
                runCatching {
                        cameraDir.mkdirs()
                        cameraFile.delete()
                        camera.launch(
                            androidx.core.content.FileProvider.getUriForFile(
                                ctx,
                                ctx.packageName + ".camera",
                                cameraFile,
                            )
                        )
                    }
                    .onFailure { message = text("Camera unavailable|Камера недоступна") }
            },
            enabled = !busy,
        ) {
            Text(text("Camera|Камера"))
        }
        if (busy) CircularProgressIndicator()
    }
    if (message != "") Text(message)
    val trimmedLink = link.trim()
    val validLink =
        runCatching {
                val u = java.net.URI(trimmedLink)
                u.scheme.equals("https", ignoreCase = true) && !u.host.isNullOrBlank() && u.userInfo == null
            }
            .getOrDefault(false)
    OutlinedTextField(
        link,
        { link = it },
        label = { Text(text("Image URL|Ссылка на изображение")) },
        singleLine = true,
        trailingIcon = {
            TextButton(
                {
                    change(JSONArray(list + JSONObject().put("url", trimmedLink)))
                    link = ""
                },
                enabled = !busy && validLink,
            ) {
                Text("+")
            }
        },
    )
    val cache = remember(profile) {
        object : android.util.LruCache<String,Bitmap>(8*1024*1024) {
            override fun sizeOf(key:String,value:Bitmap) = value.allocationByteCount
        }
    }
    LazyRow {
        itemsIndexed(list) { i, p ->
            Column(Modifier.width(150.dp)) {
                val image by
                    produceState<Bitmap?>(null, profile, local, p.toString()) {
                        val key = p.toString()
                        value = cache.get(key)
                        if (value != null) return@produceState
                        value =
                            withContext(Dispatchers.IO) {
                                runCatching {
                                        val bytes =
                                            when {
                                                p.has("staged") ->
                                                    store.staged(profile, p.getString("staged"))
                                                local && p.has("local") ->
                                                    File(
                                                            directory,
                                                            java.util.UUID.fromString(
                                                                    p.getString("local")
                                                                )
                                                                .toString(),
                                                        )
                                                        .inputStream()
                                                        .use(::readBounded)
                                                !local && p.has("uploadId") -> {
                                                    val uid =
                                                        java.util.UUID.fromString(
                                                                p.getString("uploadId")
                                                            )
                                                            .toString()
                                                    try {
                                                        store.picture(
                                                            profile,
                                                            "images/$uid?thumb=1",
                                                        )
                                                    } catch (_: FileNotFoundException) {
                                                        store.picture(profile, "images/$uid")
                                                    }
                                                }
                                                else -> return@runCatching null
                                            }
                                        val opts =
                                            BitmapFactory.Options().apply {
                                                inJustDecodeBounds = true
                                            }
                                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                                        require(
                                            opts.outWidth.toLong() * opts.outHeight in 1..64000000L
                                        )
                                        opts.inJustDecodeBounds = false
                                        opts.inSampleSize =
                                            maxOf(1, opts.outWidth / 400, opts.outHeight / 400)
                                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.also {cache.put(key,it)}
                                    }
                                    .getOrNull()
                            }
                    }
                val remoteId =
                    if (!local && p.has("uploadId")) {
                        runCatching {
                                java.util.UUID.fromString(p.getString("uploadId")).toString()
                            }
                            .getOrNull()
                    } else null
                image?.let {
                    Image(
                        it.asImageBitmap(),
                        null,
                        Modifier.size(138.dp).let { m ->
                            if (remoteId != null) m.clickable { fullViewUploadId = remoteId }
                            else m
                        },
                    )
                } ?: Text(p.optString("url", "…"), maxLines = 3)
                TextButton(
                    { change(JSONArray(list.filterIndexed { j, _ -> i != j })) },
                    enabled = !busy,
                ) {
                    Text(text("Remove|Убрать"))
                }
            }
        }
    }
    val previewId = fullViewUploadId
    if (previewId != null) {
        val fullResult by
            produceState<Pair<Boolean, Bitmap?>>(false to null, profile, previewId) {
                value =
                    withContext(Dispatchers.IO) {
                        val bmp =
                            runCatching {
                                    val bytes = store.picture(profile, "images/$previewId")
                                    val opts =
                                        BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                                    require(opts.outWidth.toLong() * opts.outHeight in 1..64000000L)
                                    opts.inJustDecodeBounds = false
                                    opts.inSampleSize =
                                        maxOf(1, opts.outWidth / 1600, opts.outHeight / 1600)
                                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                                }
                                .getOrNull()
                        true to bmp
                    }
            }
        Dialog(onDismissRequest = { fullViewUploadId = null }) {
            Surface(shape = MaterialTheme.shapes.medium) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val (loaded, bmp) = fullResult
                    if (bmp != null) {
                        Image(
                            bmp.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
                        )
                    } else if (!loaded) {
                        Box(
                            modifier = Modifier.fillMaxWidth().height(180.dp),
                            contentAlignment = androidx.compose.ui.Alignment.Center,
                        ) { CircularProgressIndicator() }
                    } else {
                        Box(
                            modifier = Modifier.fillMaxWidth().height(120.dp),
                            contentAlignment = androidx.compose.ui.Alignment.Center,
                        ) {
                            Text(
                                text("Failed to load image|Не удалось загрузить изображение"),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = { fullViewUploadId = null }) {
                            Text(text("Close|Закрыть"))
                        }
                    }
                }
            }
        }
    }
}
