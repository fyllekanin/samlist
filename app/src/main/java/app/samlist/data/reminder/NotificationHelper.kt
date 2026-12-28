package app.samlist.data.reminder

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.samlist.MainActivity
import app.samlist.R
import app.samlist.data.model.Note
import app.samlist.data.model.NoteType

object NotificationHelper {

    const val EXTRA_NOTE_ID = "extra_note_id"
    const val CHANNEL_REMINDERS = "samlist_reminders"
    const val CHANNEL_STORE_ALERTS = "samlist_store_alerts"
    private const val LEGACY_CHANNEL_SHARED_UPDATES = "samlist_shared_updates"
    const val CHANNEL_SHARED_UPDATES = "samlist_shared_updates_v2"

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val reminderChannel = NotificationChannel(
            CHANNEL_REMINDERS,
            context.getString(R.string.notif_channel_reminders_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.notif_channel_reminders_desc)
            enableVibration(true)
            lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
        }

        val storeChannel = NotificationChannel(
            CHANNEL_STORE_ALERTS,
            context.getString(R.string.notif_channel_stores_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.notif_channel_stores_desc)
            enableVibration(true)
            lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
        }

        val sharedUpdatesChannel = NotificationChannel(
            CHANNEL_SHARED_UPDATES,
            context.getString(R.string.notif_channel_shared_updates_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.notif_channel_shared_updates_desc)
            enableVibration(true)
            lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
        }

        manager.deleteNotificationChannel(LEGACY_CHANNEL_SHARED_UPDATES)
        manager.createNotificationChannel(reminderChannel)
        manager.createNotificationChannel(storeChannel)
        manager.createNotificationChannel(sharedUpdatesChannel)
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun showTimeReminderNotification(context: Context, note: Note): Boolean {
        if (!hasNotificationPermission(context)) return false
        ensureChannels(context)

        val noteTitle = note.title.ifBlank { context.getString(R.string.app_name) }
        val title = context.getString(R.string.notif_reminder_title, noteTitle)
        val body = buildNoteSummaryBody(context, note)

        val notification = NotificationCompat.Builder(context, CHANNEL_REMINDERS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setLocalOnly(false)
            .setAutoCancel(true)
            .setContentIntent(createOpenNotePendingIntent(context, note.id))
            .build()

        return post(context, ("reminder_" + note.id).hashCode(), notification)
    }

    fun showStoreArrivalNotification(
        context: Context,
        placeName: String?,
        note: Note
    ): Boolean {
        if (!hasNotificationPermission(context)) return false
        ensureChannels(context)

        val noteTitle = note.title.ifBlank { context.getString(R.string.app_name) }
        val title = if (!placeName.isNullOrBlank()) {
            context.getString(R.string.notif_store_title_at_place, placeName, noteTitle)
        } else {
            context.getString(R.string.notif_store_title, noteTitle)
        }
        val body = buildNoteSummaryBody(context, note)

        val notification = NotificationCompat.Builder(context, CHANNEL_STORE_ALERTS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setLocalOnly(false)
            .setAutoCancel(true)
            .setContentIntent(createOpenNotePendingIntent(context, note.id))
            .build()

        return post(context, ("store_" + note.id).hashCode(), notification)
    }

    fun showSharedListChangedNotification(
        context: Context,
        note: Note,
        diff: NoteChangeDiff
    ): Boolean {
        if (!hasNotificationPermission(context)) return false
        if (!diff.hasMeaningfulChange) return false
        ensureChannels(context)

        val noteTitle = note.title.ifBlank { context.getString(R.string.app_name) }
        val title = context.getString(R.string.notif_shared_update_title, noteTitle)
        val parts = buildList {
            if (diff.added.isNotEmpty()) {
                val preview = diff.added.take(3).joinToString(", ")
                val extra = if (diff.added.size > 3) " +${diff.added.size - 3}" else ""
                add("+ $preview$extra")
            }
            if (diff.removed.isNotEmpty()) {
                val preview = diff.removed.take(2).joinToString(", ")
                val extra = if (diff.removed.size > 2) " +${diff.removed.size - 2}" else ""
                add("− $preview$extra")
            }
            if (diff.checked.isNotEmpty()) {
                val preview = diff.checked.take(2).joinToString(", ")
                val extra = if (diff.checked.size > 2) " +${diff.checked.size - 2}" else ""
                add("✓ $preview$extra")
            }
        }
        val body = if (parts.isNotEmpty()) {
            parts.joinToString(" · ")
        } else {
            context.getString(R.string.notif_shared_update_generic)
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_SHARED_UPDATES)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setLocalOnly(false)
            .setAutoCancel(true)
            .setContentIntent(createOpenNotePendingIntent(context, note.id))
            .build()

        return post(context, ("shared_update_" + note.id).hashCode(), notification)
    }

    /** False when the person took the permission away just now. */
    private fun post(context: Context, id: Int, notification: Notification): Boolean = try {
        NotificationManagerCompat.from(context).notify(id, notification)
        true
    } catch (_: SecurityException) {
        false
    }

    private fun buildNoteSummaryBody(context: Context, note: Note): String {
        return when (note.type) {
            NoteType.CHECKLIST -> {
                val remaining = note.parsedContent.things.filterNot { it.isChecked }
                if (remaining.isEmpty()) {
                    context.getString(R.string.notif_open_list_fallback)
                } else {
                    val preview = remaining.take(4).joinToString(", ") { it.text }
                    context.getString(R.string.notif_items_left, remaining.size, preview)
                }
            }

            NoteType.BULLET_LIST -> {
                val items = note.parsedContent.things
                if (items.isEmpty()) {
                    context.getString(R.string.notif_open_list_fallback)
                } else {
                    val preview = items.take(4).joinToString(", ") { it.text }
                    context.getString(R.string.notif_items_left, items.size, preview)
                }
            }

            NoteType.TEXT -> {
                note.parsedContent.plainText
                    .trim()
                    .take(120)
                    .ifBlank { context.getString(R.string.notif_open_list_fallback) }
            }
        }
    }

    private fun createOpenNotePendingIntent(context: Context, noteId: String): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_NOTE_ID, noteId)
        }
        return PendingIntent.getActivity(
            context,
            noteId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
