package app.samlist.data.sync

import java.util.concurrent.ConcurrentHashMap

/**
 * What this device changed with its saves of the last moments. Google Drive can't refuse a save when the file has just
 * changed (and app versions up to 1.8.0 don't ask Dropbox to), so another device of the same person can save right over
 * them. What was changed here is then done again on what it saved: added, removed, ticked off.
 *
 * MUST stay behaviour-identical to Web `utils/recent-saves.util.ts` (cases: web/scripts/recent-saves.parity.cases.json).
 */
class RecentSaves {
    private data class Save(val at: Long, val start: ShareContent, val saved: ShareContent)

    private val saves = ConcurrentHashMap<String, List<Save>>()
    private val putBack = ConcurrentHashMap<String, ShareContent>()

    /** [saved] is in the cloud now; [start] is what the cloud had before those changes */
    fun saved(noteId: String, start: ShareContent, saved: ShareContent, now: Long = System.currentTimeMillis()) {
        // Only puts something back: counted as new, two devices that disagree would go on overruling each other
        if (putBack[noteId] == saved) return
        saves.merge(noteId, listOf(Save(now, start, saved))) { old, new -> old.filter { now - it.at < REMEMBER_MS } + new }
    }

    fun has(noteId: String, now: Long = System.currentTimeMillis()): Boolean = saves[noteId].orEmpty().any { now - it.at < REMEMBER_MS }

    /** What another device saved over them, with those changes in it again. Running text stays as it is. */
    fun putBack(noteId: String, cloud: ShareContent, now: Long = System.currentTimeMillis()): ShareContent {
        val recent = saves[noteId].orEmpty().filter { now - it.at < REMEMBER_MS }
        val both = recent.fold(cloud) { all, s -> ShareSnapshotMerger.mergeCloudCopies(s.start, s.saved, all) ?: all }
        if (both != cloud) putBack[noteId] = both
        return both
    }

    private companion object {
        const val REMEMBER_MS = 10_000L
    }
}
