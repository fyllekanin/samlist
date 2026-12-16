package app.samlist.data.sync

import app.samlist.data.markdown.MarkdownNoteParser
import app.samlist.data.model.ListItem
import app.samlist.data.model.NoteType

/** A share-link snapshot's user-visible content. */
data class ShareContent(val title: String, val rawMarkdown: String)

/**
 * Three-way merge for share-link snapshots (concurrent edits from different users / devices).
 *
 * MUST stay behaviour-identical to Web `web/src/app/utils/share-merge.util.ts`.
 *
 * Rules:
 * - Scalars (title, type, color, category, archived, pinned): local wins if it changed vs base, else remote.
 * - Items (checklist/bullet) and lines (text): matched by normalized text (+ occurrence index for duplicates).
 *   - Deleted on either side (present in base) -> deleted.
 *   - Added on either side -> kept; remote-only additions are placed next to their remote neighbour.
 *   - Checked state: local wins if it changed vs base, else remote.
 * - If the two sides disagree on the note type, no structural merge is possible: the side that changed type wins whole.
 */
object ShareSnapshotMerger {

    fun merge(base: ShareContent, local: ShareContent, remote: ShareContent): ShareContent {
        val title = pick(base.title, local.title, remote.title)
        val b = MarkdownNoteParser.parse(base.rawMarkdown)
        val l = MarkdownNoteParser.parse(local.rawMarkdown, fallbackType = b.type)
        val r = MarkdownNoteParser.parse(remote.rawMarkdown, fallbackType = b.type)

        if (l.type != r.type) {
            val raw = if (l.type != b.type) local.rawMarkdown else remote.rawMarkdown
            return ShareContent(title, raw)
        }
        val type = l.type
        val color = pick(b.color, l.color, r.color)
        val category = pick(b.category, l.category, r.category)
        val archived = pick(b.isArchived, l.isArchived, r.isArchived)
        val pinned = pick(b.isPinned, l.isPinned, r.isPinned)

        val raw = if (type == NoteType.TEXT) {
            val merged = mergeEntries(
                textEntries(if (b.type == NoteType.TEXT) b.plainText else ""),
                textEntries(l.plainText),
                textEntries(r.plainText)
            )
            MarkdownNoteParser.serialize(
                type = type,
                plainText = merged.joinToString("\n") { it.text },
                color = color,
                category = category,
                isArchived = archived,
                isPinned = pinned
            )
        } else {
            val baseItems = if (b.type == type) b.items else emptyList()
            val merged = mergeEntries(
                baseItems.map { Entry(it.text, it.isChecked) },
                l.items.map { Entry(it.text, it.isChecked) },
                r.items.map { Entry(it.text, it.isChecked) }
            )
            MarkdownNoteParser.serialize(
                type = type,
                items = merged.map { ListItem(text = it.text, isChecked = it.checked) },
                color = color,
                category = category,
                isArchived = archived,
                isPinned = pinned
            )
        }
        return ShareContent(title, raw)
    }

    internal data class Entry(val text: String, val checked: Boolean)

    private fun <T> pick(base: T, local: T, remote: T): T = if (local != base) local else remote

    private fun textEntries(text: String): List<Entry> =
        if (text.isEmpty()) emptyList() else text.replace("\r\n", "\n").split("\n").map { Entry(it, false) }

    internal fun normalize(text: String): String = text.trim().replace(Regex("\\s+"), " ").lowercase()

    /** Keys each entry by normalized text plus its occurrence index, so duplicates stay distinct. */
    private fun keyed(entries: List<Entry>): List<Pair<String, Entry>> {
        val seen = HashMap<String, Int>()
        return entries.map { e ->
            val n = normalize(e.text)
            val idx = seen.getOrDefault(n, 0)
            seen[n] = idx + 1
            "$n#$idx" to e
        }
    }

    internal fun mergeEntries(base: List<Entry>, local: List<Entry>, remote: List<Entry>): List<Entry> {
        val bList = keyed(base)
        val lList = keyed(local)
        val rList = keyed(remote)
        val bMap = bList.toMap()
        val lMap = lList.toMap()
        val rMap = rList.toMap()

        val order = ArrayList<String>()
        for ((key, _) in lList) {
            val deletedRemotely = key in bMap && key !in rMap
            if (!deletedRemotely) order.add(key)
        }
        rList.forEachIndexed { i, (key, _) ->
            if (key in lMap) return@forEachIndexed
            if (key in bMap) return@forEachIndexed // deleted locally
            // Added remotely: place after nearest preceding remote neighbour already in the result,
            // else before the nearest following one, else at the end.
            val prev = (i - 1 downTo 0).map { rList[it].first }.firstOrNull { it in order }
            if (prev != null) {
                order.add(order.indexOf(prev) + 1, key)
            } else {
                val next = (i + 1 until rList.size).map { rList[it].first }.firstOrNull { it in order }
                if (next != null) order.add(order.indexOf(next), key) else order.add(key)
            }
        }

        return order.map { key ->
            val b = bMap[key]
            val l = lMap[key]
            val r = rMap[key]
            val checked = when {
                l != null && r != null -> when {
                    b == null -> l.checked || r.checked
                    l.checked != b.checked -> l.checked
                    else -> r.checked
                }
                l != null -> l.checked
                else -> r!!.checked
            }
            Entry((l ?: r!!).text, checked)
        }
    }
}
