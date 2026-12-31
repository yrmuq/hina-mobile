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
        val profile = intent.getStringExtra(EXTRA_PROFILE) ?: return
        val taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: return
        val notifId = intent.getIntExtra(EXTRA_NOTIF_ID, 0)
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val store = Store(context.applicationContext)
                val state =
                    store.edit(
                        profile,
                        org.json.JSONObject().put("id", taskId),
                        notification = true,
                    )
                val done = state.rows("tasks").firstOrNull {
                    it.optString("id") == taskId && it.optBoolean("done")
                }
                if (notifId != 0) {
                    context.getSystemService(NotificationManager::class.java)?.cancel(notifId)
                }
                if (done != null) {
                    schedule(context.applicationContext, profile, done)
                    if (profile != "local") store.sync()
                }
            } catch (_: Exception) {
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        val ACTION_COMPLETE = "${BuildConfig.APPLICATION_ID}.ACTION_COMPLETE_TASK"
        const val EXTRA_PROFILE = "profile"
        const val EXTRA_TASK_ID = "task_id"
        const val EXTRA_NOTIF_ID = "notif_id"
    }
}
