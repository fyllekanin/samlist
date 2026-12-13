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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Interactive Android Home Screen Widget displaying your top pinned or grocery checklist
 * at a glance, with direct 1-tap check-off right on the home screen + quick-open header.
 */
class SamlistWidgetProvider : AppWidgetProvider() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_TOGGLE_ITEM) {
            val noteId = intent.getStringExtra(NotificationHelper.EXTRA_NOTE_ID)
            val position = intent.getIntExtra(EXTRA_UNCHECKED_POS, -1)
            if (!noteId.isNullOrBlank() && position >= 0) {
                val pendingResult = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val app = context.applicationContext as? SamlistApplication
                        app?.noteRepository?.toggleChecklistItemByTextOrIndex(noteId, position)
                        val manager = AppWidgetManager.getInstance(context.applicationContext)
                        val ids = manager.getAppWidgetIds(
                            ComponentName(context.applicationContext, SamlistWidgetProvider::class.java)
                        )
                        if (ids.isNotEmpty()) {
                            updateWidgetsInternal(context.applicationContext, manager, ids)
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
                return
            }
        }
        super.onReceive(context, intent)
    }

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
        const val ACTION_TOGGLE_ITEM = "app.samlist.widget.ACTION_TOGGLE_ITEM"
        private const val EXTRA_UNCHECKED_POS = "extra_unchecked_pos"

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
                runCatching { updateWidgetsInternal(appContext, manager, ids) }
            }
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
                            val unchecked = parsed.items.filterNot { it.isChecked }
                            val done = parsed.items.size - unchecked.size
                            views.setTextViewText(R.id.widget_count, "$done/${parsed.items.size}")

                            if (unchecked.isEmpty()) {
                                views.setViewVisibility(R.id.widget_footer, View.VISIBLE)
                                views.setTextViewText(R.id.widget_footer, context.getString(R.string.widget_all_done))
                            } else {
                                val visibleCount = minOf(unchecked.size, ITEM_VIEW_IDS.size)
                                for (i in 0 until visibleCount) {
                                    val viewId = ITEM_VIEW_IDS[i]
                                    views.setViewVisibility(viewId, View.VISIBLE)
                                    views.setTextViewText(viewId, "☐  ${unchecked[i].text}")

                                    val toggleIntent = Intent(context, SamlistWidgetProvider::class.java).apply {
                                        action = ACTION_TOGGLE_ITEM
                                        putExtra(NotificationHelper.EXTRA_NOTE_ID, featured.id)
                                        putExtra(EXTRA_UNCHECKED_POS, i)
                                    }
                                    val togglePending = PendingIntent.getBroadcast(
                                        context,
                                        widgetId * 100 + i + 1,
                                        toggleIntent,
                                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                                    )
                                    views.setOnClickPendingIntent(viewId, togglePending)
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
                            views.setTextViewText(R.id.widget_count, "${parsed.items.size}")
                            val visibleCount = minOf(parsed.items.size, ITEM_VIEW_IDS.size)
                            for (i in 0 until visibleCount) {
                                val viewId = ITEM_VIEW_IDS[i]
                                views.setViewVisibility(viewId, View.VISIBLE)
                                views.setTextViewText(viewId, "•  ${parsed.items[i].text}")
                                views.setOnClickPendingIntent(viewId, openPending)
                            }
                            if (parsed.items.isEmpty()) {
                                views.setViewVisibility(R.id.widget_footer, View.VISIBLE)
                                views.setTextViewText(R.id.widget_footer, context.getString(R.string.widget_empty))
                            } else if (parsed.items.size > ITEM_VIEW_IDS.size) {
                                views.setViewVisibility(R.id.widget_footer, View.VISIBLE)
                                views.setTextViewText(R.id.widget_footer, "+${parsed.items.size - ITEM_VIEW_IDS.size}…")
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
