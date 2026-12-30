package com.plico.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews

/**
 * Scrollable, resizable home-screen widget displaying todos with direct checkbox
 * toggles and a quick "+" button to jump straight into creating a todo.
 */
class TodoWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        val pending = goAsync()
        Thread {
            try {
                appWidgetIds.forEach { id ->
                    val options = manager.getAppWidgetOptions(id)
                    val views = buildRemoteViews(context, id, options)
                    manager.updateAppWidget(id, views)
                    manager.notifyAppWidgetViewDataChanged(id, R.id.widget_list)
                }
            } finally {
                pending.finish()
            }
        }.start()
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        manager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        val pending = goAsync()
        Thread {
            try {
                val views = buildRemoteViews(context, appWidgetId, newOptions)
                manager.updateAppWidget(appWidgetId, views)
                manager.notifyAppWidgetViewDataChanged(appWidgetId, R.id.widget_list)
            } finally {
                pending.finish()
            }
        }.start()
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_ITEM_CLICK -> {
                val rowAction = intent.getStringExtra(EXTRA_ROW_ACTION)
                if (rowAction == ROW_ACTION_OPEN) {
                    val openIntent = Intent(context, MainActivity::class.java)
                        .putExtra(EXTRA_ACTION, "open_todos")
                        .addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP
                        )
                    runCatching { context.startActivity(openIntent) }
                    return
                }
                if (rowAction == ROW_ACTION_TOGGLE) {
                    handleToggle(context, intent)
                    return
                }
            }
            ACTION_TOGGLE -> {
                handleToggle(context, intent)
                return
            }
        }
        super.onReceive(context, intent)
    }

    private fun handleToggle(context: Context, intent: Intent) {
        val todoId = intent.getStringExtra(EXTRA_TODO_ID)
        val nextDone = intent.getBooleanExtra(EXTRA_COMPLETED, true)
        if (todoId.isNullOrBlank()) return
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

    companion object {
        const val ACTION_ITEM_CLICK = "com.plico.app.WIDGET_ITEM_CLICK"
        const val ACTION_TOGGLE = "com.plico.app.WIDGET_TOGGLE_TODO"
        const val EXTRA_ROW_ACTION = "row_action"
        const val ROW_ACTION_TOGGLE = "toggle"
        const val ROW_ACTION_OPEN = "open"
        const val EXTRA_TODO_ID = "todo_id"
        const val EXTRA_COMPLETED = "completed"
        const val EXTRA_ACTION = "plico_action"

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
            ids.forEach { id ->
                val options = manager.getAppWidgetOptions(id)
                val views = buildRemoteViews(app, id, options)
                manager.updateAppWidget(id, views)
                manager.notifyAppWidgetViewDataChanged(id, R.id.widget_list)
            }
        }

        private fun buildRemoteViews(
            context: Context,
            appWidgetId: Int,
            options: Bundle?,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_todos)
            val minWidth = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0) ?: 0
            val minHeight = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0) ?: 0
            val isVeryNarrow = minWidth in 1..160
            val isNarrow = minWidth in 1..185
            val isShort = minHeight in 1..135

            val density = context.resources.displayMetrics.density
            val rootPadH = ((if (isNarrow) 10 else 14) * density).toInt()
            val rootPadV = ((if (isShort) 10 else 13) * density).toInt()
            views.setViewPadding(R.id.widget_root, rootPadH, rootPadV, rootPadH, rootPadV)

            val headerPadBottom = ((if (isShort) 6 else 9) * density).toInt()
            views.setViewPadding(R.id.widget_header, 0, 0, 0, headerPadBottom)
            views.setViewVisibility(R.id.widget_icon, if (isVeryNarrow) View.GONE else View.VISIBLE)
            views.setTextViewTextSize(
                R.id.widget_title,
                TypedValue.COMPLEX_UNIT_SP,
                if (isNarrow) 14f else 16f,
            )

            val pendingCount = runCatching {
                Core.list(context).count {
                    it.kind == "todo" && !it.archived && it.trashedAt == null && !it.completed
                }
            }.getOrDefault(0)
            views.setTextViewText(R.id.widget_count, pendingCount.toString())

            val openTodosIntent = Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_ACTION, "open_todos")
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
            val openPending = PendingIntent.getActivity(
                context, 1001, openTodosIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_header, openPending)

            val addIntent = Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_ACTION, "new_todo")
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
            val addPending = PendingIntent.getActivity(
                context, 1002, addIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_add_btn, addPending)
            views.setOnClickPendingIntent(R.id.widget_empty, addPending)

            // Bind scrollable RemoteViewsService adapter with a unique data URI per widget ID.
            val serviceIntent = Intent(context, TodoWidgetService::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
            }
            @Suppress("DEPRECATION")
            views.setRemoteAdapter(R.id.widget_list, serviceIntent)
            views.setEmptyView(R.id.widget_list, R.id.widget_empty)

            // Explicit broadcast template + FLAG_MUTABLE so fill-in intents merge safely on Android 12+.
            val itemTemplate = Intent(context, TodoWidgetProvider::class.java).apply {
                action = ACTION_ITEM_CLICK
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                data = Uri.parse("plico://widget/$appWidgetId/item")
            }
            val itemPending = PendingIntent.getBroadcast(
                context,
                3000 + appWidgetId,
                itemTemplate,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            views.setPendingIntentTemplate(R.id.widget_list, itemPending)

            return views
        }
    }
}
