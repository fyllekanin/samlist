package app.samlist.data.markdown

import app.samlist.data.model.ListItem

/**
 * Items have no id in the file, so a list read anew (someone else changed it) gets new ones. On screen a row would then
 * be another row: the field being typed in loses the keyboard, a drag stops, the group being added to is forgotten.
 * So items that are still there keep the id they had: the same text, or one edited between the same neighbours.
 *
 * MUST stay behaviour-identical to Web `utils/row-ids.util.ts` (cases: web/scripts/row-ids.parity.cases.json).
 */
object RowIds {
    private val SPACES = Regex("""\s+""")

    /** One key per item: its text, and which one of them if the same thing is there twice */
    fun keys(items: List<ListItem>): List<String> {
        val seen = mutableMapOf<String, Int>()
        return items.map {
            val text = it.text.trim().replace(SPACES, " ").lowercase()
            val nth = seen.getOrDefault(text, 0)
            seen[text] = nth + 1
            "$text#$nth"
        }
    }

    fun keep(old: List<ListItem>, new: List<ListItem>): List<ListItem> {
        if (old.isEmpty() || new.isEmpty()) return new
        val oldAt = keys(old).withIndex().associate { it.value to it.index }
        val match = keys(new).map { oldAt[it] }.toMutableList()
        val taken = match.filterNotNull().toMutableSet()
        // A run of new texts between two known rows, as long as the run of old ones that is gone there: edited
        var start = 0
        while (start < match.size) {
            if (match[start] != null) { start++; continue }
            var end = start
            while (end < match.size && match[end] == null) end++
            val from = if (start == 0) 0 else match[start - 1]!! + 1
            val to = if (end == match.size) old.size else match[end]!!
            if (to - from == end - start && (from until to).none { it in taken }) {
                for (i in start until end) { match[i] = from + i - start; taken += from + i - start }
            }
            start = end
        }
        // Not twice: ids are what the screen tells rows apart by
        return new.mapIndexed { i, item -> match[i]?.let { item.copy(id = old[it].id) } ?: item }
    }
}
