package app.samlist.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import app.samlist.MainActivity
import app.samlist.R
import app.samlist.SamlistApplication
import app.samlist.data.model.Note
import app.samlist.data.model.NoteCategory
import app.samlist.data.model.NoteType
import app.samlist.data.reminder.NotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Lightweight Android Home Screen Widget displaying your top pinned or grocery checklist
 * at a glance, with 1-tap deep-link directly into that list.
 */
class SamlistWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                updateWidgetsInternal(context, appWidgetManager, appWidgetIds)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        fun requestRefresh(context: Context) {
            val appContext = context.applicationContext
            val manager = AppWidgetManager.getInstance(appContext)
            val ids = manager.getAppWidgetIds(ComponentName(appContext, SamlistWidgetProvider::class.java))
            if (ids.isEmpty()) return
            CoroutineScope(Dispatchers.IO).launch {
                runCatching { updateWidgetsInternal(appContext, manager, ids) }
            }
        }

        private suspend fun updateWidgetsInternal(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetIds: IntArray
        ) {
            val app = context.applicationContext as? SamlistApplication ?: return
            val notes = app.noteRepository.getSnapshotNotes()
            val featured = pickFeaturedNote(notes)

            for (widgetId in appWidgetIds) {
                val views = RemoteViews(context.packageName, R.layout.widget_samlist)
                val openIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    if (featured != null) {
                        putExtra(NotificationHelper.EXTRA_NOTE_ID, featured.id)
                    }
                }
                val pendingIntent = PendingIntent.getActivity(
                    context,
                    widgetId,
                    openIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.widget_root, pendingIntent)

                if (featured == null) {
                    views.setTextViewText(R.id.widget_title, context.getString(R.string.app_name))
                    views.setTextViewText(R.id.widget_count, "")
                    views.setTextViewText(R.id.widget_items, context.getString(R.string.widget_empty))
                } else {
                    val title = featured.title.ifBlank { context.getString(R.string.app_name) }
                    views.setTextViewText(R.id.widget_title, title)
                    val parsed = featured.parsedContent
                    when (featured.type) {
                        NoteType.CHECKLIST -> {
                            val unchecked = parsed.items.filterNot { it.isChecked }
                            val done = parsed.items.size - unchecked.size
                            views.setTextViewText(R.id.widget_count, "$done/${parsed.items.size}")
                            val body = if (unchecked.isEmpty()) {
                                context.getString(R.string.widget_all_done)
                            } else {
                                val shown = unchecked.take(6).joinToString("\n") { "☐ ${it.text}" }
                                if (unchecked.size > 6) "$shown\n+${unchecked.size - 6}…" else shown
                            }
                            views.setTextViewText(R.id.widget_items, body)
                        }
                        NoteType.BULLET_LIST -> {
                            views.setTextViewText(R.id.widget_count, "${parsed.items.size}")
                            val body = parsed.items.take(6).joinToString("\n") { "• ${it.text}" }
                                .ifBlank { context.getString(R.string.widget_empty) }
                            views.setTextViewText(R.id.widget_items, body)
                        }
                        NoteType.TEXT -> {
                            views.setTextViewText(R.id.widget_count, "")
                            views.setTextViewText(
                                R.id.widget_items,
                                parsed.plainText.trim().ifBlank { context.getString(R.string.widget_empty) }
                            )
                        }
                    }
                }
                appWidgetManager.updateAppWidget(widgetId, views)
            }
        }

        private fun pickFeaturedNote(notes: List<Note>): Note? {
            if (notes.isEmpty()) return null
            return notes.sortedWith(
                compareByDescending<Note> { it.isPinned && it.category == NoteCategory.GROCERY }
                    .thenByDescending { it.category == NoteCategory.GROCERY && it.type == NoteType.CHECKLIST }
                    .thenByDescending { it.isPinned }
                    .thenByDescending { it.type == NoteType.CHECKLIST }
                    .thenByDescending { it.updatedAt }
            ).firstOrNull()
        }
    }
}
