package app.samlist.data.sync

import app.samlist.data.markdown.MarkdownNoteParser
import app.samlist.data.markdown.RowIds
import java.util.concurrent.ConcurrentHashMap

/**
 * Items that were added and removed (or renamed) here before the link had heard of them. Others may have got them as a
 * live message and tell the link about them later, as something new: without this they come back.
 *
 * MUST stay behaviour-identical to Web `utils/gone-items.util.ts` (cases: web/scripts/gone-items.parity.cases.json).
 */
class GoneItems {
    private val lists = ConcurrentHashMap<String, Map<String, Long>>()

    private fun keysOf(raw: String?): List<String> = raw?.let { RowIds.keys(MarkdownNoteParser.parse(it).items) }.orEmpty()

    /** The person changed the list of this link; [known] is what the link was last known to have */
    fun changed(roomId: String, before: String, after: String, known: String?, now: Long = System.currentTimeMillis()) {
        val still = keysOf(after).toSet()
        val left = keysOf(before) - still - keysOf(known).toSet()
        lists.compute(roomId) { _, gone ->
            (gone.orEmpty() - still + left.associateWith { now }).filterValues { now - it <= REMEMBER_MS }
        }
    }

    /** What the link has, without those: not when it had them before ([common]), or they are back on the list here */
    fun without(roomId: String, remote: String, common: String?, local: String, now: Long = System.currentTimeMillis()): String {
        val gone = lists[roomId]?.takeIf { it.isNotEmpty() } ?: return remote
        val fine = (keysOf(common) + keysOf(local)).toSet()
        val parsed = MarkdownNoteParser.parse(remote)
        val keys = RowIds.keys(parsed.items)
        val items = parsed.items.filterIndexed { i, _ -> keys[i] in fine || gone[keys[i]].let { it == null || now - it > REMEMBER_MS } }
        if (items.size == keys.size) return remote
        return MarkdownNoteParser.serialize(
            type = parsed.type,
            plainText = parsed.plainText,
            items = items,
            color = parsed.color,
            category = parsed.category,
            isArchived = parsed.isArchived,
            isPinned = parsed.isPinned
        )
    }

    private companion object {
        /** Long enough for everyone's sync to have come through, short enough that adding the same thing again later just works */
        const val REMEMBER_MS = 60_000L
    }
}
