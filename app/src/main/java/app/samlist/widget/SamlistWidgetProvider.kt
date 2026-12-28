package app.samlist.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import app.samlist.MainActivity
import app.samlist.R
import app.samlist.SamlistApplication
import app.samlist.data.model.Note
import app.samlist.data.model.NoteCategory
import app.samlist.data.model.NoteType
import app.samlist.data.reminder.NotificationHelper
import app.samlist.util.quietly
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Interactive Android Home Screen Widget displaying your top pinned or grocery checklist
 * at a glance, with direct 1-tap check-off via non-exported [WidgetToggleReceiver].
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
            } catch (_: Throwable) {
                // Guard BroadcastReceiver process
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private val ITEM_VIEW_IDS = intArrayOf(
            R.id.widget_item_0,
            R.id.widget_item_1,
            R.id.widget_item_2,
            R.id.widget_item_3,
            R.id.widget_item_4,
            R.id.widget_item_5
        )

        fun requestRefresh(context: Context) {
            val appContext = context.applicationContext
            val manager = AppWidgetManager.getInstance(appContext)
            val ids = manager.getAppWidgetIds(ComponentName(appContext, SamlistWidgetProvider::class.java))
            if (ids.isEmpty()) return
            CoroutineScope(Dispatchers.IO).launch {
                quietly { updateWidgetsInternal(appContext, manager, ids) }
            }
        }

        suspend fun refreshNow(context: Context) {
            val appContext = context.applicationContext
            val manager = AppWidgetManager.getInstance(appContext)
            val ids = manager.getAppWidgetIds(ComponentName(appContext, SamlistWidgetProvider::class.java))
            if (ids.isEmpty()) return
            quietly { updateWidgetsInternal(appContext, manager, ids) }
        }

        private suspend fun updateWidgetsInternal(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetIds: IntArray
        ) {
            val app = context.applicationContext as? SamlistApplication ?: return
            val notes = app.noteRepository.getSnapshotNotes().filterNot { it.isArchived }
            val featured = pickFeaturedNote(notes)

            for (widgetId in appWidgetIds) {
                val views = RemoteViews(context.packageName, R.layout.widget_samlist)
                val openIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    if (featured != null) {
                        putExtra(NotificationHelper.EXTRA_NOTE_ID, featured.id)
                    }
                }
                val openPending = PendingIntent.getActivity(
                    context,
                    widgetId,
                    openIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.widget_root, openPending)
                views.setOnClickPendingIntent(R.id.widget_header, openPending)
                views.setOnClickPendingIntent(R.id.widget_quick_add, openPending)

                ITEM_VIEW_IDS.forEach { id ->
                    views.setViewVisibility(id, View.GONE)
                }

                if (featured == null) {
                    views.setTextViewText(R.id.widget_title, context.getString(R.string.app_name))
                    views.setTextViewText(R.id.widget_count, "")
                    views.setViewVisibility(R.id.widget_footer, View.VISIBLE)
                    views.setTextViewText(R.id.widget_footer, context.getString(R.string.widget_empty))
                } else {
                    val title = featured.title.ifBlank { context.getString(R.string.app_name) }
                    views.setTextViewText(R.id.widget_title, title)
                    val parsed = featured.parsedContent
                    when (featured.type) {
                        NoteType.CHECKLIST -> {
                            val unchecked = parsed.things.filterNot { it.isChecked }
                            val done = parsed.things.size - unchecked.size
                            views.setTextViewText(R.id.widget_count, "$done/${parsed.things.size}")

                            if (unchecked.isEmpty()) {
                                views.setViewVisibility(R.id.widget_footer, View.VISIBLE)
                                views.setTextViewText(R.id.widget_footer, context.getString(R.string.widget_all_done))
                            } else {
                                val visibleCount = minOf(unchecked.size, ITEM_VIEW_IDS.size)
                                for (i in 0 until visibleCount) {
                                    val viewId = ITEM_VIEW_IDS[i]
                                    val item = unchecked[i]
                                    views.setViewVisibility(viewId, View.VISIBLE)
                                    views.setTextViewText(viewId, "☐  ${item.text}")

                                    if (featured.canEdit) {
                                        val toggleIntent = Intent(context, WidgetToggleReceiver::class.java).apply {
                                            action = WidgetToggleReceiver.ACTION_TOGGLE_ITEM
                                            putExtra(NotificationHelper.EXTRA_NOTE_ID, featured.id)
                                            putExtra(WidgetToggleReceiver.EXTRA_ITEM_TEXT, item.text)
                                            putExtra(WidgetToggleReceiver.EXTRA_UNCHECKED_POS, i)
                                        }
                                        val togglePending = PendingIntent.getBroadcast(
                                            context,
                                            widgetId * 100 + i + 1,
                                            toggleIntent,
                                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                                        )
                                        views.setOnClickPendingIntent(viewId, togglePending)
                                    } else {
                                        views.setOnClickPendingIntent(viewId, openPending)
                                    }
                                }
                                if (unchecked.size > ITEM_VIEW_IDS.size) {
                                    views.setViewVisibility(R.id.widget_footer, View.VISIBLE)
                                    views.setTextViewText(R.id.widget_footer, "+${unchecked.size - ITEM_VIEW_IDS.size}…")
                                } else {
                                    views.setViewVisibility(R.id.widget_footer, View.GONE)
                                }
                            }
                        }
                        NoteType.BULLET_LIST -> {
                            views.setTextViewText(R.id.widget_count, "${parsed.things.size}")
                            val visibleCount = minOf(parsed.things.size, ITEM_VIEW_IDS.size)
                            for (i in 0 until visibleCount) {
                                val viewId = ITEM_VIEW_IDS[i]
                                views.setViewVisibility(viewId, View.VISIBLE)
                                views.setTextViewText(viewId, "•  ${parsed.things[i].text}")
                                views.setOnClickPendingIntent(viewId, openPending)
                            }
                            if (parsed.things.isEmpty()) {
                                views.setViewVisibility(R.id.widget_footer, View.VISIBLE)
                                views.setTextViewText(R.id.widget_footer, context.getString(R.string.widget_empty))
                            } else if (parsed.things.size > ITEM_VIEW_IDS.size) {
                                views.setViewVisibility(R.id.widget_footer, View.VISIBLE)
                                views.setTextViewText(R.id.widget_footer, "+${parsed.things.size - ITEM_VIEW_IDS.size}…")
                            } else {
                                views.setViewVisibility(R.id.widget_footer, View.GONE)
                            }
                        }
                        NoteType.TEXT -> {
                            views.setTextViewText(R.id.widget_count, "")
                            views.setViewVisibility(R.id.widget_footer, View.VISIBLE)
                            views.setTextViewText(
                                R.id.widget_footer,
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
