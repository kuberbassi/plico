package com.plico.app

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.os.Binder
import android.util.TypedValue
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import androidx.core.content.ContextCompat

/**
 * RemoteViewsService backing the scrollable ListView inside Plico's home-screen Todo widget.
 * Supports unlimited todos (capped defensively at 200) and adapts row density when resized.
 */
class TodoWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory {
        val widgetId = intent.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        )
        return TodoListFactory(applicationContext, widgetId)
    }
}

private class TodoListFactory(
    private val context: Context,
    private val appWidgetId: Int,
) : RemoteViewsService.RemoteViewsFactory {

    @Volatile
    private var todos: List<Item> = emptyList()

    @Volatile
    private var compactHeight: Boolean = false

    @Volatile
    private var compactWidth: Boolean = false

    override fun onCreate() {
        // Initial data loaded in onDataSetChanged().
    }

    override fun onDataSetChanged() {
        val identity = Binder.clearCallingIdentity()
        try {
            val loaded = runCatching {
                Core.list(context)
                    .filter { it.kind == "todo" && !it.archived && it.trashedAt == null }
                    .sortedWith(
                        compareBy<Item> { it.completed }
                            .thenByDescending { it.created }
                    )
                    .take(MAX_WIDGET_TODOS)
            }.getOrDefault(emptyList())
            todos = loaded

            if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                val options = AppWidgetManager.getInstance(context).getAppWidgetOptions(appWidgetId)
                val minW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
                val minH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
                compactWidth = minW in 1..179
                compactHeight = minH in 1..135
            }
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    override fun onDestroy() {
        todos = emptyList()
    }

    override fun getCount(): Int = todos.size

    override fun getViewAt(position: Int): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_todo_item)
        val todo = todos.getOrNull(position) ?: return views

        val textColor = ContextCompat.getColor(context, R.color.widget_text)
        val mutedColor = ContextCompat.getColor(context, R.color.widget_text_muted)

        val density = context.resources.displayMetrics.density
        val padV = ((if (compactHeight) 5 else 7) * density).toInt()
        val padEnd = ((if (compactWidth) 8 else 10) * density).toInt()
        views.setViewPadding(R.id.widget_row_title, 0, padV, padEnd, padV)
        views.setTextViewTextSize(
            R.id.widget_row_title,
            TypedValue.COMPLEX_UNIT_SP,
            if (compactHeight || compactWidth) 12.5f else 13.5f,
        )

        views.setTextViewText(R.id.widget_row_title, todo.displayTitle)
        views.setTextColor(R.id.widget_row_title, if (todo.completed) mutedColor else textColor)
        views.setInt(
            R.id.widget_row_title,
            "setPaintFlags",
            if (todo.completed) Paint.STRIKE_THRU_TEXT_FLAG or Paint.ANTI_ALIAS_FLAG
            else Paint.ANTI_ALIAS_FLAG,
        )
        views.setImageViewResource(
            R.id.widget_row_check,
            if (todo.completed) R.drawable.widget_check_on else R.drawable.widget_check_off,
        )
        views.setContentDescription(
            R.id.widget_row_check,
            if (todo.completed) "Mark incomplete" else "Mark complete",
        )

        val toggleFill = Intent().apply {
            putExtra(TodoWidgetProvider.EXTRA_ROW_ACTION, TodoWidgetProvider.ROW_ACTION_TOGGLE)
            putExtra(TodoWidgetProvider.EXTRA_TODO_ID, todo.id)
            putExtra(TodoWidgetProvider.EXTRA_COMPLETED, !todo.completed)
        }
        views.setOnClickFillInIntent(R.id.widget_row_check, toggleFill)

        val openFill = Intent().apply {
            putExtra(TodoWidgetProvider.EXTRA_ROW_ACTION, TodoWidgetProvider.ROW_ACTION_OPEN)
            putExtra(TodoWidgetProvider.EXTRA_TODO_ID, todo.id)
        }
        views.setOnClickFillInIntent(R.id.widget_row_title, openFill)

        return views
    }

    override fun getLoadingView(): RemoteViews? = null

    override fun getViewTypeCount(): Int = 1

    override fun getItemId(position: Int): Long {
        val id = todos.getOrNull(position)?.id ?: return position.toLong()
        // Stable 64-bit FNV-1a hash avoids collisions between String IDs.
        var hash = -3750763034362895579L
        for (ch in id) {
            hash = hash xor ch.code.toLong()
            hash *= 1099511628211L
        }
        return hash
    }

    override fun hasStableIds(): Boolean = true

    companion object {
        private const val MAX_WIDGET_TODOS = 200
    }
}
