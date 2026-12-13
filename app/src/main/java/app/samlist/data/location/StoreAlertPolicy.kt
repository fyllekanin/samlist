package app.samlist.data.location

import android.content.Context
import app.samlist.data.model.Note
import app.samlist.data.model.NoteCategory
import app.samlist.data.model.SavedPlace
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

data class StoreAlertSettings(
    val activeHoursEnabled: Boolean = true,
    val activeStartHour: Int = 8,
    val activeEndHour: Int = 21
) {
    fun formatHour(hour: Int): String = String.format(Locale.getDefault(), "%02d:00", hour.coerceIn(0, 23))
}

/**
 * Pure, testable rules for smart store arrival alerts:
 * - Dwell delay (2 minutes) + speed filter (> 3.5 m/s ≈ 12.6 km/h ignored) prevent drive-by triggers.
 * - Active hours (default 08:00–21:00) prevent early-morning workplace triggers (e.g. 5 AM shifts).
 * - Per-store exclusion keeps a workplace store permanently muted.
 * - Supports both category-wide matching and specific-store targeting per note.
 */
object StoreAlertPolicy {

    /** 2 minutes inside the store radius before Android fires a DWELL event (filters drive-bys). */
    const val DWELL_DELAY_MS = 120_000

    /** Speeds above 3.5 m/s (~12.6 km/h) indicate driving or cycling past, not shopping on foot. */
    const val MAX_WALKING_SPEED_MPS = 3.5f

    /** Minimum 2 hours between notifications for the same store. */
    const val COOLDOWN_MS = 2L * 60L * 60L * 1000L

    fun isWithinActiveHours(hourOfDay: Int, settings: StoreAlertSettings): Boolean {
        if (!settings.activeHoursEnabled) return true
        val start = settings.activeStartHour.coerceIn(0, 23)
        val end = settings.activeEndHour.coerceIn(0, 23)
        return when {
            start == end -> true
            start < end -> hourOfDay in start until end
            else -> hourOfDay >= start || hourOfDay < end
        }
    }

    fun isMovingTooFast(hasSpeed: Boolean, speedMps: Float): Boolean {
        return hasSpeed && speedMps > MAX_WALKING_SPEED_MPS
    }

    fun isOnCooldown(lastTriggeredAt: Long?, nowMs: Long): Boolean {
        return lastTriggeredAt != null && (nowMs - lastTriggeredAt) < COOLDOWN_MS
    }

    fun doesNoteMatchPlace(note: Note, place: SavedPlace): Boolean {
        if (!place.isEnabled || place.isExcluded) return false
        if (!note.locationAlertEnabled) return false
        if (!note.hasActionableItems) return false

        val specificTarget = note.targetPlaceId
        if (!specificTarget.isNullOrBlank()) {
            return specificTarget == place.id
        }

        return note.category != NoteCategory.NONE && note.category == place.category
    }
}

class StoreAlertPreferences(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<StoreAlertSettings> = _settings.asStateFlow()

    private fun load(): StoreAlertSettings {
        return StoreAlertSettings(
            activeHoursEnabled = prefs.getBoolean(KEY_ACTIVE_HOURS_ENABLED, true),
            activeStartHour = prefs.getInt(KEY_START_HOUR, 8),
            activeEndHour = prefs.getInt(KEY_END_HOUR, 21)
        )
    }

    fun update(transform: (StoreAlertSettings) -> StoreAlertSettings) {
        val next = transform(_settings.value)
        prefs.edit()
            .putBoolean(KEY_ACTIVE_HOURS_ENABLED, next.activeHoursEnabled)
            .putInt(KEY_START_HOUR, next.activeStartHour.coerceIn(0, 23))
            .putInt(KEY_END_HOUR, next.activeEndHour.coerceIn(0, 23))
            .apply()
        _settings.value = next
    }

    companion object {
        private const val PREFS_NAME = "samlist_store_alert_prefs"
        private const val KEY_ACTIVE_HOURS_ENABLED = "active_hours_enabled"
        private const val KEY_START_HOUR = "active_start_hour"
        private const val KEY_END_HOUR = "active_end_hour"
    }
}
