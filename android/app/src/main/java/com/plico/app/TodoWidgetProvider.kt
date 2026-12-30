package com.plico.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat

/**
 * Lightweight interactive home-screen widget displaying up to 6 todos with direct
 * checkbox toggles and a quick "+" button to jump straight into creating a todo.
 */
class TodoWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        val pending = goAsync()
        Thread {
            try {
                val views = buildRemoteViews(context)
                appWidgetIds.forEach { id -> manager.updateAppWidget(id, views) }
            } finally {
                pending.finish()
            }
        }.start()
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_TOGGLE) {
            val todoId = intent.getStringExtra(EXTRA_TODO_ID)
            val nextDone = intent.getBooleanExtra(EXTRA_COMPLETED, true)
            if (!todoId.isNullOrBlank()) {
                val pending = goAsync()
                Thread {
                    try {
                        runCatching {
                            Core.call(context, "patch", obj("id" to todoId, "patch" to obj("completed" to nextDone)))
                            Reminders.schedule(context)
                        }
                        refreshSync(context)
                    } finally {
                        pending.finish()
                    }
                }.start()
            }
            return
        }
        super.onReceive(context, intent)
    }

    companion object {
        const val ACTION_TOGGLE = "com.plico.app.WIDGET_TOGGLE_TODO"
        const val EXTRA_TODO_ID = "todo_id"
        const val EXTRA_COMPLETED = "completed"
        const val EXTRA_ACTION = "plico_action"

        private val rowIds = intArrayOf(
            R.id.widget_row_0, R.id.widget_row_1, R.id.widget_row_2,
            R.id.widget_row_3, R.id.widget_row_4, R.id.widget_row_5,
        )
        private val checkIds = intArrayOf(
            R.id.widget_check_0, R.id.widget_check_1, R.id.widget_check_2,
            R.id.widget_check_3, R.id.widget_check_4, R.id.widget_check_5,
        )
        private val titleIds = intArrayOf(
            R.id.widget_title_0, R.id.widget_title_1, R.id.widget_title_2,
            R.id.widget_title_3, R.id.widget_title_4, R.id.widget_title_5,
        )

        fun refresh(context: Context) {
            val app = context.applicationContext
            val manager = AppWidgetManager.getInstance(app)
            val component = ComponentName(app, TodoWidgetProvider::class.java)
            if (manager.getAppWidgetIds(component).isEmpty()) return
            Thread { refreshSync(app) }.start()
        }

        private fun refreshSync(context: Context) {
            val app = context.applicationContext
            val manager = AppWidgetManager.getInstance(app)
            val component = ComponentName(app, TodoWidgetProvider::class.java)
            val ids = manager.getAppWidgetIds(component)
            if (ids.isEmpty()) return
            val views = buildRemoteViews(app)
            ids.forEach { id -> manager.updateAppWidget(id, views) }
        }

        private fun buildRemoteViews(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_todos)
            val allTodos = runCatching {
                Core.list(context).filter { it.kind == "todo" && !it.archived && it.trashedAt == null }
            }.getOrDefault(emptyList())
            val pendingCount = allTodos.count { !it.completed }
            val shown = allTodos.sortedWith(
                compareBy<Item> { it.completed }
                    .thenByDescending { it.created }
            ).take(rowIds.size)

            views.setTextViewText(R.id.widget_count, pendingCount.toString())

            val openTodosIntent = Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_ACTION, "open_todos")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val openPending = PendingIntent.getActivity(
                context, 1001, openTodosIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_header, openPending)

            val addIntent = Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_ACTION, "new_todo")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val addPending = PendingIntent.getActivity(
                context, 1002, addIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_add_btn, addPending)

            if (shown.isEmpty()) {
                views.setViewVisibility(R.id.widget_empty, View.VISIBLE)
                views.setViewVisibility(R.id.widget_rows_container, View.GONE)
                views.setOnClickPendingIntent(R.id.widget_empty, addPending)
                return views
            }

            views.setViewVisibility(R.id.widget_empty, View.GONE)
            views.setViewVisibility(R.id.widget_rows_container, View.VISIBLE)

            val textColor = ContextCompat.getColor(context, R.color.widget_text)
            val mutedColor = ContextCompat.getColor(context, R.color.widget_text_muted)

            for (i in rowIds.indices) {
                val todo = shown.getOrNull(i)
                if (todo == null) {
                    views.setViewVisibility(rowIds[i], View.GONE)
                    continue
                }
                views.setViewVisibility(rowIds[i], View.VISIBLE)
                views.setTextViewText(titleIds[i], todo.displayTitle)
                views.setTextColor(titleIds[i], if (todo.completed) mutedColor else textColor)
                views.setInt(
                    titleIds[i],
                    "setPaintFlags",
                    if (todo.completed) Paint.STRIKE_THRU_TEXT_FLAG or Paint.ANTI_ALIAS_FLAG
                    else Paint.ANTI_ALIAS_FLAG,
                )
                views.setImageViewResource(
                    checkIds[i],
                    if (todo.completed) R.drawable.widget_check_on else R.drawable.widget_check_off,
                )
                val toggleIntent = Intent(context, TodoWidgetProvider::class.java).apply {
                    action = ACTION_TOGGLE
                    putExtra(EXTRA_TODO_ID, todo.id)
                    putExtra(EXTRA_COMPLETED, !todo.completed)
                }
                val togglePending = PendingIntent.getBroadcast(
                    context,
                    2000 + i,
                    toggleIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                views.setOnClickPendingIntent(checkIds[i], togglePending)
                views.setOnClickPendingIntent(titleIds[i], openPending)
            }
            return views
        }
    }
}
