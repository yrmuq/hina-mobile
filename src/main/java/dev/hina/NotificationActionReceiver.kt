package dev.hina

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_COMPLETE) return
        val taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: return
        val notifId = intent.getIntExtra(EXTRA_NOTIF_ID, 0)
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val store = Store(context.applicationContext)
                val state = store.load()
                val profile = state.optString("id")
                val task = state.rows("tasks").firstOrNull { it.optString("id") == taskId }
                if (task != null && !task.optBoolean("done") && !task.optBoolean("deleted")) {
                    val updated = task.copyJson().put("done", true)
                    store.edit(profile, updated, original = task)
                    val defTime =
                        state.optJSONObject("preferences")?.optNonNullString("defaultReminderTime", "09:00")?.ifBlank { "09:00" }
                            ?: "09:00"
                    schedule(context.applicationContext, profile, updated, defTime)
                    if (profile != "local") {
                        runCatching { store.sync() }
                    }
                    HinaWidgetProvider.refreshAll(context.applicationContext)
                }
                if (notifId != 0) {
                    context.getSystemService(NotificationManager::class.java)?.cancel(notifId)
                }
            } catch (_: Exception) {
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        val ACTION_COMPLETE = "${BuildConfig.APPLICATION_ID}.ACTION_COMPLETE_TASK"
        const val EXTRA_TASK_ID = "task_id"
        const val EXTRA_NOTIF_ID = "notif_id"
    }
}
