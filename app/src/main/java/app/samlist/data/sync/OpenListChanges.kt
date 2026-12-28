package app.samlist.data.sync

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * What sync wrote into a list since the editor last read it ("as the editor has it" to "as it is now"). The editor's
 * next save is merged with it, so neither what others changed nor what was typed is lost.
 */
class OpenListChanges {
    private val _toReadAgain = MutableSharedFlow<String>(extraBufferCapacity = 16)

    /** Lists that were rewritten by a sync, once that is saved: an editor showing one reads it again */
    val listsToReadAgain: SharedFlow<String> = _toReadAgain.asSharedFlow()

    fun readAgain(noteId: String) {
        _toReadAgain.tryEmit(noteId)
    }

    private val changes = ConcurrentHashMap<String, Pair<ShareContent, ShareContent>>()

    fun rewritten(noteId: String, from: ShareContent, to: ShareContent) {
        changes.compute(noteId) { _, earlier ->
            // The editor hasn't read the earlier one either
            (earlier?.takeIf { it.second == from }?.first ?: from) to to
        }
    }

    /**
     * The editor shows [content] from now on. Without this, a list opened after a change would count that change as
     * unseen: an item someone just added, edited here, would become two, and one deleted here would come back.
     */
    fun shown(noteId: String, content: ShareContent) {
        changes.computeIfPresent(noteId) { _, change -> change.takeIf { it.second != content } }
    }

    /** What to save when the editor saves [mine] over [current]. */
    fun merge(noteId: String, current: ShareContent, mine: ShareContent): ShareContent {
        val (before, applied) = changes.remove(noteId) ?: return mine
        if (current != applied) return mine
        val both = ShareSnapshotMerger.merge(base = before, local = mine, remote = applied)
        // Someone who types on saves again before the editor has read this
        if (both != mine) changes[noteId] = mine to both
        return both
    }

    fun forget(noteId: String) {
        changes.remove(noteId)
    }
}
