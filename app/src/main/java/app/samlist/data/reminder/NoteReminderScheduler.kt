package app.samlist.data.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import app.samlist.SamlistApplication
import app.samlist.data.local.NoteDao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

interface ReminderScheduler {
    fun schedule(noteId: String, triggerAtMs: Long)
    fun cancel(noteId: String)
}

/**
 * After a restart (phone, app or update) alarms are gone: sets them again. A reminder that was due while the phone was
 * off is shown now, late rather than never (its time is cleared once it has been shown).
 */
suspend fun ReminderScheduler.rescheduleAll(noteDao: NoteDao, nowMs: Long = System.currentTimeMillis()) {
    for (note in noteDao.getNotesWithUpcomingReminders(0L)) {
        val reminderAt = note.reminderAt ?: continue
        if (!note.toDomain().isArchived) schedule(note.id, maxOf(reminderAt, nowMs + 3_000L))
    }
}

object NoOpReminderScheduler : ReminderScheduler {
    override fun schedule(noteId: String, triggerAtMs: Long) = Unit
    override fun cancel(noteId: String) = Unit
}

class NoteReminderScheduler(
    private val context: Context
) : ReminderScheduler {

    private val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    override fun schedule(noteId: String, triggerAtMs: Long) {
        if (triggerAtMs <= System.currentTimeMillis()) return
        val pendingIntent = buildPendingIntent(context, noteId)
        try {
            val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
            if (canExact) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pendingIntent)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pendingIntent)
            }
        } catch (_: SecurityException) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pendingIntent)
        }
    }

    override fun cancel(noteId: String) {
        alarmManager.cancel(buildPendingIntent(context, noteId))
    }

    companion object {
        const val EXTRA_ALARM_NOTE_ID = "alarm_note_id"

        fun buildPendingIntent(context: Context, noteId: String): PendingIntent {
            val intent = Intent(context, NoteReminderReceiver::class.java).apply {
                putExtra(EXTRA_ALARM_NOTE_ID, noteId)
            }
            return PendingIntent.getBroadcast(
                context,
                noteId.hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}

class NoteReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val noteId = intent.getStringExtra(NoteReminderScheduler.EXTRA_ALARM_NOTE_ID) ?: return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as? SamlistApplication ?: return@launch
                val entity = app.database.noteDao().getNoteById(noteId) ?: return@launch
                if (entity.isDeletedLocally) return@launch
                val note = entity.toDomain()
                if (note.isArchived) return@launch
                // Already shown (see rescheduleAll), removed, or moved to later
                if ((entity.reminderAt ?: Long.MAX_VALUE) > System.currentTimeMillis() + 60_000L) return@launch
                NotificationHelper.showTimeReminderNotification(context, note)
                // Clear fired one-shot reminder timestamp only if it hasn't been rescheduled into the future
                val latest = app.database.noteDao().getNoteById(noteId) ?: return@launch
                val firedReminder = latest.reminderAt
                if (firedReminder != null && firedReminder <= System.currentTimeMillis()) {
                    app.database.noteDao().upsert(latest.copy(reminderAt = null))
                }
            } catch (_: Throwable) {
                // Guard BroadcastReceiver process from unexpected errors
            } finally {
                pendingResult.finish()
            }
        }
    }
}

class BootRescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as? SamlistApplication ?: return@launch
                app.reminderScheduler.rescheduleAll(app.database.noteDao())
                app.storeGeofenceManager.refreshGeofences()
            } catch (_: Throwable) {
                // Guard BroadcastReceiver process from unexpected errors
            } finally {
                pendingResult.finish()
            }
        }
    }
}
