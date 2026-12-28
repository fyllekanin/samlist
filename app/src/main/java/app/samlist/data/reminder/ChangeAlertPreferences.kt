package app.samlist.data.reminder

import android.content.Context
import app.samlist.data.markdown.MarkdownNoteParser
import app.samlist.data.model.NoteType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Per-device opt-in preference for receiving local notifications when a shared list
 * is updated remotely by a collaborator.
 */
class ChangeAlertPreferences(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _enabledNoteIds = MutableStateFlow(loadSet())
    val enabledNoteIds: StateFlow<Set<String>> = _enabledNoteIds.asStateFlow()

    fun isEnabled(noteId: String): Boolean = noteId in _enabledNoteIds.value

    fun setEnabled(noteId: String, enabled: Boolean) {
        val next = _enabledNoteIds.value.toMutableSet()
        if (enabled) next.add(noteId) else next.remove(noteId)
        val snapshot = next.toSet()
        _enabledNoteIds.value = snapshot
        prefs.edit().putStringSet(KEY_ENABLED_IDS, snapshot).apply()
    }

    private fun loadSet(): Set<String> {
        return prefs.getStringSet(KEY_ENABLED_IDS, emptySet())?.toSet().orEmpty()
    }

    companion object {
        private const val PREFS_NAME = "samlist_change_alerts"
        private const val KEY_ENABLED_IDS = "enabled_note_ids"
    }
}

data class NoteChangeDiff(
    val added: List<String> = emptyList(),
    val removed: List<String> = emptyList(),
    val checked: List<String> = emptyList(),
    val textChanged: Boolean = false
) {
    val hasMeaningfulChange: Boolean
        get() = added.isNotEmpty() || removed.isNotEmpty() || checked.isNotEmpty() || textChanged
}

object ChangeAlertDiff {
    fun compute(oldRaw: String, newRaw: String, type: NoteType): NoteChangeDiff {
        if (oldRaw.trim() == newRaw.trim()) return NoteChangeDiff()
        val oldParsed = MarkdownNoteParser.parse(oldRaw, fallbackType = type)
        val newParsed = MarkdownNoteParser.parse(newRaw, fallbackType = type)

        if (newParsed.type == NoteType.TEXT || oldParsed.type == NoteType.TEXT) {
            val changed = oldParsed.plainText.trim() != newParsed.plainText.trim()
            return NoteChangeDiff(textChanged = changed)
        }

        val oldByKey = oldParsed.things.associateBy { it.text.trim().lowercase() }
        val newByKey = newParsed.things.associateBy { it.text.trim().lowercase() }

        val added = newParsed.things
            .filter { it.text.trim().lowercase() !in oldByKey && it.text.isNotBlank() }
            .map { it.text.trim() }

        val removed = oldParsed.things
            .filter { it.text.trim().lowercase() !in newByKey && it.text.isNotBlank() }
            .map { it.text.trim() }

        val checked = newParsed.things
            .filter { item ->
                val prev = oldByKey[item.text.trim().lowercase()]
                prev != null && !prev.isChecked && item.isChecked
            }
            .map { it.text.trim() }

        return NoteChangeDiff(
            added = added,
            removed = removed,
            checked = checked,
            textChanged = false
        )
    }
}
