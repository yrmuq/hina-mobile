package dev.hina

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class ReminderRescheduler : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (
            action != Intent.ACTION_BOOT_COMPLETED &&
                action != Intent.ACTION_TIME_CHANGED &&
                action != Intent.ACTION_TIMEZONE_CHANGED
        ) {
            return
        }
        val appCtx = context.applicationContext
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                planSync(appCtx)
                rescheduleAll(appCtx)
            } catch (_: Exception) {
            } finally {
                pending.finish()
            }
        }
    }
}
