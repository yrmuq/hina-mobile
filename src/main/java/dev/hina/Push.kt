package dev.hina

import android.content.Context
import android.content.Intent
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.unifiedpush.android.connector.FailedReason
import org.unifiedpush.android.connector.MessagingReceiver
import org.unifiedpush.android.connector.UnifiedPush
import org.unifiedpush.android.connector.data.PushEndpoint
import org.unifiedpush.android.connector.data.PushMessage

object PushManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun triggerImmediateSync(ctx: Context) {
        val req =
            OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                )
                .build()
        WorkManager.getInstance(ctx)
            .enqueueUniqueWork("hina-push-sync", ExistingWorkPolicy.KEEP, req)
    }

    fun setStatus(ctx: Context, status: String) {
        ctx.getSharedPreferences("hina_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("push_status", status)
            .apply()
    }

    fun applyTransport(ctx: Context, mode: String) {
        val prefs = ctx.getSharedPreferences("hina_prefs", Context.MODE_PRIVATE)
        prefs.edit().putString("push_mode", mode).apply()
        val directIntent = Intent(ctx, DirectSync::class.java)
        when (mode) {
            "direct" -> {
                runCatching { UnifiedPush.unregister(ctx) }
                scope.launch { runCatching { Store(ctx).registerPush("off", null) } }
                runCatching { ctx.startForegroundService(directIntent) }
                    .onFailure { setStatus(ctx, "error") }
            }
            "unifiedpush" -> {
                ctx.stopService(directIntent)
                val distributors = UnifiedPush.getDistributors(ctx)
                if (distributors.isNotEmpty()) {
                    setStatus(ctx, "registering")
                    UnifiedPush.saveDistributor(ctx, distributors.first())
                    UnifiedPush.register(ctx)
                } else {
                    setStatus(ctx, "no_distributor")
                }
            }
            "fcm" -> {
                ctx.stopService(directIntent)
                runCatching { UnifiedPush.unregister(ctx) }
                setStatus(ctx, "registering")
                scope.launch {
                    runCatching {
                        val store = Store(ctx)
                        val cfg = store.fetchPushConfig()
                        val fb = cfg.optJSONObject("firebase") ?: run {
                            setStatus(ctx, "not_configured")
                            return@runCatching
                        }
                        initFirebase(ctx, fb)
                        FirebaseMessaging.getInstance().token
                            .addOnSuccessListener { tok ->
                                scope.launch {
                                    runCatching { store.registerPush("fcm", tok) }
                                        .onSuccess { setStatus(ctx, "ok") }
                                        .onFailure { setStatus(ctx, "error") }
                                }
                            }
                            .addOnFailureListener { setStatus(ctx, "error") }
                    }.onFailure { setStatus(ctx, "error") }
                }
            }
            else -> {
                ctx.stopService(directIntent)
                runCatching { UnifiedPush.unregister(ctx) }
                scope.launch { runCatching { Store(ctx).registerPush("off", null) } }
                setStatus(ctx, "periodic")
            }
        }
    }

    private fun initFirebase(ctx: Context, fb: JSONObject) {
        val projectId = fb.getString("project")
        val existing = FirebaseApp.getApps(ctx).firstOrNull()
        if (existing != null && existing.options.projectId == projectId) return
        val options =
            FirebaseOptions.Builder()
                .setProjectId(projectId)
                .setApplicationId(fb.getString("appId"))
                .setGcmSenderId(fb.getString("sender"))
                .setApiKey(fb.getString("apiKey"))
                .build()
        if (existing != null) {
            runCatching { existing.delete() }
        }
        FirebaseApp.initializeApp(ctx, options)
    }
}

class HinaFirebaseService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        val ctx = applicationContext
        val mode = ctx.getSharedPreferences("hina_prefs", Context.MODE_PRIVATE).getString("push_mode", "periodic")
        if (mode == "fcm") {
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                runCatching { Store(ctx).registerPush("fcm", token) }
            }
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        PushManager.triggerImmediateSync(applicationContext)
    }
}

class HinaUnifiedPushReceiver : MessagingReceiver() {
    override fun onNewEndpoint(context: Context, endpoint: PushEndpoint, instance: String) {
        val appCtx = context.applicationContext
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                runCatching { Store(appCtx).registerPush("ntfy", endpoint.url) }
                    .onSuccess { PushManager.setStatus(appCtx, "ok") }
                    .onFailure { PushManager.setStatus(appCtx, "error") }
            } finally {
                pending.finish()
            }
        }
    }

    override fun onMessage(context: Context, message: PushMessage, instance: String) {
        PushManager.setStatus(context.applicationContext, "ok")
        PushManager.triggerImmediateSync(context.applicationContext)
    }

    override fun onUnregistered(context: Context, instance: String) {
        val appCtx = context.applicationContext
        PushManager.setStatus(appCtx, "unregistered")
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                runCatching { Store(appCtx).registerPush("off", null) }
            } finally {
                pending.finish()
            }
        }
    }

    override fun onRegistrationFailed(context: Context, reason: FailedReason, instance: String) {
        PushManager.setStatus(context.applicationContext, "error")
    }
}
