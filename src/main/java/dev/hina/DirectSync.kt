package dev.hina

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

class DirectSync : Service() {
    companion object {
        val running = MutableStateFlow(false)
    }

    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") {
            stopSelf()
            return START_NOT_STICKY
        }
        if (running.value) return START_NOT_STICKY
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel("direct", "Hina · Sync", NotificationManager.IMPORTANCE_LOW)
        )
        val stop =
            PendingIntent.getService(
                this,
                0,
                Intent(this, DirectSync::class.java).setAction("stop"),
                PendingIntent.FLAG_IMMUTABLE,
            )
        val note =
            Notification.Builder(this, "direct")
                .setSmallIcon(android.R.drawable.ic_popup_sync)
                .setContentTitle("Hina")
                .setContentText(text("Direct sync active|Прямая синхронизация включена"))
                .setOngoing(true)
                .addAction(
                    Notification.Action.Builder(
                            null as android.graphics.drawable.Icon?,
                            text("Stop|Остановить"),
                            stop,
                        )
                        .build()
                )
                .build()
        try {
            startForeground(4701, note)
        } catch (e: SecurityException) {
            PushManager.setStatus(applicationContext, "error")
            stopSelf()
            return START_NOT_STICKY
        } catch (e: IllegalStateException) {
            PushManager.setStatus(applicationContext, "error")
            stopSelf()
            return START_NOT_STICKY
        }
        running.value = true
        PushManager.setStatus(applicationContext, "active")
        worker.launch {
            val store = Store(applicationContext)
            var lastCursor = -1L
            var remaining = 0
            var pause = 3000L
            try {
                while (isActive) {
                    try {
                        if (remaining <= 0 || store.awaitUpdate()) {
                            val state=store.sync()
                            if (state.optString("id") == "local") break
                            val cursor=state.optLong("cursor")
                            if(cursor==lastCursor) delay(3000L)
                            lastCursor=cursor
                            remaining = 5
                        } else remaining--
                        pause = 3000L
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (e: Exception) {
                        if (e.message?.substringBefore(" · ") == "HTTP 401") break
                        delay(pause)
                        pause = minOf(120000L, pause * 2)
                    }
                }
            } finally {
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    override fun onDestroy() {
        running.value = false
        worker.cancel()
        super.onDestroy()
    }
}
