package app.samlist.widget

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import app.samlist.SamlistApplication
import app.samlist.data.reminder.NotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Non-exported receiver for interactive checklist check-off taps from [SamlistWidgetProvider].
 * Keeping this receiver unexported prevents external apps from mutating user lists.
 */
class WidgetToggleReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_TOGGLE_ITEM) return
        val noteId = intent.getStringExtra(NotificationHelper.EXTRA_NOTE_ID)
        val itemText = intent.getStringExtra(EXTRA_ITEM_TEXT)
        val position = intent.getIntExtra(EXTRA_UNCHECKED_POS, -1)
        if (noteId.isNullOrBlank()) return

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as? SamlistApplication
                app?.noteRepository?.toggleChecklistItemByTextOrIndex(
                    noteId = noteId,
                    itemText = itemText,
                    uncheckedPosition = position
                )
                val manager = AppWidgetManager.getInstance(context.applicationContext)
                val ids = manager.getAppWidgetIds(
                    ComponentName(context.applicationContext, SamlistWidgetProvider::class.java)
                )
                if (ids.isNotEmpty()) {
                    SamlistWidgetProvider.requestRefresh(context.applicationContext)
                }
            } catch (_: Throwable) {
                // Guard BroadcastReceiver process
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_TOGGLE_ITEM = "app.samlist.widget.ACTION_TOGGLE_ITEM"
        const val EXTRA_ITEM_TEXT = "extra_item_text"
        const val EXTRA_UNCHECKED_POS = "extra_unchecked_pos"
    }
}
