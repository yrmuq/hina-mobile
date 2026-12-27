package dev.hina

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner

internal enum class NetworkPrompt { GRANTED, EXPLAIN, REQUEST, SETTINGS }

internal fun networkPrompt(granted: Boolean, explained: Boolean, asked: Boolean, rationale: Boolean) =
    when {
        granted -> NetworkPrompt.GRANTED
        !explained -> NetworkPrompt.EXPLAIN
        !asked || rationale -> NetworkPrompt.REQUEST
        else -> NetworkPrompt.SETTINGS
    }

@Composable
internal fun LocalNetworkAccess(startup: Boolean): Boolean {
    val activity = LocalActivity.current ?: return true
    if (Build.VERSION.SDK_INT < 37 || activity.applicationInfo.targetSdkVersion < 37) return true
    val permission = Manifest.permission.ACCESS_LOCAL_NETWORK
    val prefs = remember { activity.getSharedPreferences("hina_prefs", 0) }
    fun status() = networkPrompt(
        activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED,
        prefs.getBoolean("network_explained", false),
        prefs.getBoolean("network_asked", false),
        activity.shouldShowRequestPermissionRationale(permission),
    )
    var mode by remember { mutableStateOf(status()) }
    var waiting by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        waiting = false
        mode = status()
    }
    fun ask() {
        prefs.edit().putBoolean("network_explained", true).putBoolean("network_asked", true).apply()
        waiting = true
        request.launch(permission)
    }
    DisposableEffect(activity) {
        val lifecycle = (activity as LifecycleOwner).lifecycle
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) mode = status()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val explanation = text(
        "Local access lets Hina reach your home server and calendars on Wi-Fi. Public servers still work without it. You can change this in Settings.|Доступ нужен для домашнего сервера и календарей по Wi-Fi. Публичные серверы работают и без него. Выбор можно изменить в настройках."
    )
    if (startup) {
        if (mode == NetworkPrompt.GRANTED && !prefs.getBoolean("network_explained", false)) {
            SideEffect { prefs.edit().putBoolean("network_explained", true).apply() }
        }
        if (mode == NetworkPrompt.EXPLAIN && !waiting) {
            fun skip() {
                prefs.edit().putBoolean("network_explained", true).apply()
                mode = status()
            }
            AlertDialog(
                onDismissRequest = ::skip,
                title = { Text(text("Local network|Локальная сеть")) },
                text = { Text(explanation) },
                confirmButton = { TextButton(onClick = ::ask) { Text(text("Continue|Продолжить")) } },
                dismissButton = { TextButton(onClick = ::skip) { Text(text("Skip|Пропустить")) } },
            )
        }
        return mode != NetworkPrompt.EXPLAIN && !waiting
    }
    if (mode == NetworkPrompt.GRANTED) Text(text("Local network access granted|Доступ к локальной сети есть"))
    else {
        Text(text("No local network access. |Нет доступа к локальной сети. ") + explanation)
        TextButton(
            enabled = !waiting,
            onClick = {
                if (mode == NetworkPrompt.SETTINGS) {
                    activity.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + activity.packageName))
                    )
                } else ask()
            }
        ) {
            Text(if (mode == NetworkPrompt.SETTINGS) text("Android settings|Настройки Android")
                else text("Allow local network access|Разрешить доступ к локальной сети"))
        }
    }
    return true
}
