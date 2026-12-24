package app.samlist.ui.editor

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Text shared to Samlist for one list (an AI's answer, a recipe), waiting for its "Add many" to show it. */
object AddManyInbox {

    data class Incoming(val noteId: String, val text: String)

    private val _incoming = MutableStateFlow<Incoming?>(null)
    val incoming: StateFlow<Incoming?> = _incoming.asStateFlow()

    /** The list, and the window (task) it is open in, whose "Add many" asked an AI */
    data class Waiting(val noteId: String, val taskId: Int)

    /** Text shared to Samlist while this is set is the AI's answer, and goes straight there */
    @Volatile
    var waiting: Waiting? = null

    fun put(noteId: String, text: String) {
        _incoming.value = Incoming(noteId, text)
    }

    fun take(noteId: String): String? {
        val now = _incoming.value?.takeIf { it.noteId == noteId } ?: return null
        _incoming.compareAndSet(now, null)
        return now.text
    }
}
