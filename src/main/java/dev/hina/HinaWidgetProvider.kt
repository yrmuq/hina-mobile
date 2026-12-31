package dev.hina

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class HinaWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val pending = goAsync()
        val ticket = updates.begin()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val state = Store(context.applicationContext).load()
                val prefs = context.getSharedPreferences("hina_prefs", Context.MODE_PRIVATE)
                val dark =
                    when (prefs.getString("theme", "auto")) {
                        "dark" -> true
                        "light" -> false
                        else ->
                            context.resources.configuration.uiMode and
                                android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
                                android.content.res.Configuration.UI_MODE_NIGHT_YES
                    }
                val today = LocalDate.now().toString()
                val allTasks = state.rows("tasks")
                val delAnc = deletedAncestorIds(allTasks)
                val due =
                    allTasks
                        .filter { t ->
                            !t.optBoolean("deleted") &&
                                t.optString("id") !in delAnc &&
                                !t.optBoolean("done") &&
                                t.optNonNullString("day").let { it.isNotEmpty() && it <= today }
                        }
                        .sortedWith(
                            compareBy({ it.optString("day") }, { it.optInt("priority", 4) })
                        )
                val summary =
                    if (due.isEmpty()) text("No tasks for today|На сегодня задач нет")
                    else
                        due.take(6).joinToString("\n") { t ->
                            val mark = if (t.optString("day") < today) "!" else "•"
                            "$mark ${t.optString("title")}"
                        }
                val openIntent =
                    PendingIntent.getActivity(
                        context,
                        0,
                        Intent(context, MainActivity::class.java),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    )
                updates.publish(ticket) {
                    val views = RemoteViews(context.packageName, R.layout.hina_widget)
                    views.setInt(
                        R.id.widget_root,
                        "setBackgroundColor",
                        if (dark) 0xff202020.toInt() else 0xfffafafa.toInt(),
                    )
                    views.setTextColor(
                        R.id.widget_title,
                        if (dark) 0xff33d17a.toInt() else 0xff107b43.toInt(),
                    )
                    views.setTextColor(
                        R.id.widget_body,
                        if (dark) android.graphics.Color.WHITE else 0xff333333.toInt(),
                    )
                    views.setTextViewText(
                        R.id.widget_title,
                        "${appName()} · ${text("Today|Сегодня")} (${due.size})",
                    )
                    views.setTextViewText(R.id.widget_body, summary)
                    views.setOnClickPendingIntent(R.id.widget_root, openIntent)
                    appWidgetManager.updateAppWidget(appWidgetIds, views)
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private val updates = WidgetUpdates()

        fun refreshAll(context: Context, clear: Boolean = false) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, HinaWidgetProvider::class.java))
            if (ids.isNotEmpty()) {
                if (clear) updates.clear {
                    val empty = RemoteViews(context.packageName, R.layout.hina_widget)
                    empty.setTextViewText(R.id.widget_title, appName())
                    empty.setTextViewText(R.id.widget_body, "")
                    mgr.updateAppWidget(ids, empty)
                }
                val intent =
                    Intent(context, HinaWidgetProvider::class.java).apply {
                        action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                        putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                    }
                context.sendBroadcast(intent)
            }
        }
    }
}
