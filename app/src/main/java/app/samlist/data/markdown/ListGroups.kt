package app.samlist.data.markdown

import app.samlist.data.model.ListItem

/**
 * A person's own groups in a list ("Clothes", "Tent"). A group is a heading line in the file (`## Clothes`) and belongs
 * to everything below it, up to the next one. In memory it is an item whose text starts with "## ", so syncing, merging
 * and live messages treat it as any other line, and app versions that don't know groups keep it as an ordinary item.
 *
 * MUST stay behaviour-identical to Web `utils/groups.util.ts` (cases: web/scripts/groups.parity.cases.json).
 */
object ListGroups {
    private val GROUP_REGEX = Regex("""^##\s+(\S.*)$""")
    private val SPACES = Regex("""\s+""")

    /** The name of a group, or null for an ordinary item */
    fun groupName(text: String): String? = GROUP_REGEX.find(text.trim())?.groupValues?.get(1)?.trim()

    fun groupText(name: String): String = "## ${name.replace(SPACES, " ").trim()}"

    val ListItem.isGroup: Boolean get() = text.startsWith("##") && groupName(text) != null

    /** The things on the list, without the group headings: for counting, previews and "all done" */
    fun withoutGroups(items: List<ListItem>): List<ListItem> = items.filterNot { it.isGroup }

    /** Where the group that starts at [start] ends (the row after its last one) */
    private fun endOfGroup(items: List<ListItem>, start: Int): Int {
        var end = start + 1
        while (end < items.size && !items[end].isGroup) end++
        return end
    }

    /** Where something added to this group goes: last in it. Without a group (or one that is gone): last in the list. */
    fun addPosition(items: List<ListItem>, groupId: String?): Int {
        val start = if (groupId == null) -1 else items.indexOfFirst { it.id == groupId }
        return if (start < 0) items.size else endOfGroup(items, start)
    }

    fun itemsInGroup(items: List<ListItem>, groupId: String): List<ListItem> {
        val start = items.indexOfFirst { it.id == groupId }
        return if (start < 0) emptyList() else items.subList(start + 1, endOfGroup(items, start)).toList()
    }

    /**
     * What counts as "there already" when something is added: socks can be in two groups, so only the group it goes to
     * (without a chosen one that is the last). Null = the whole list.
     */
    fun idsInGroupAddedTo(items: List<ListItem>, groupId: String?): Set<String>? {
        val group = items.firstOrNull { it.id == groupId } ?: items.lastOrNull { it.isGroup } ?: return null
        return itemsInGroup(items, group.id).map { it.id }.toSet()
    }

    /**
     * Puts an item right before another one (null = last). A group takes everything in it along and never splits another
     * one; put above items in no group, it takes those in, as everything below a heading belongs to it.
     */
    fun moveBefore(items: List<ListItem>, id: String, beforeId: String?): List<ListItem> {
        val from = items.indexOfFirst { it.id == id }
        if (from < 0 || id == beforeId) return items
        val isGroup = items[from].isGroup
        val moved = items.subList(from, if (isGroup) endOfGroup(items, from) else from + 1).toList()
        if (moved.any { it.id == beforeId }) return items
        val movedIds = moved.map { it.id }.toSet()
        val rest = items.filterNot { it.id in movedIds }
        var to = if (beforeId == null) rest.size else rest.indexOfFirst { it.id == beforeId }
        if (to < 0) to = rest.size
        if (isGroup && rest.take(to).any { it.isGroup }) while (to < rest.size && !rest[to].isGroup) to++
        return rest.take(to) + moved + rest.drop(to)
    }

    /**
     * What a row was dropped in front of, from the order on screen ([shown]) when it was let go; null = last. A group let
     * go somewhere inside a group above it goes before that one, or it would jump back to where it was.
     */
    fun droppedBefore(items: List<ListItem>, shown: List<ListItem>, id: String): String? {
        val at = shown.indexOfFirst { it.id == id }
        val next = shown.getOrNull(at + 1)
        val isMovedUp = at < items.indexOfFirst { it.id == id }
        if (shown[at].isGroup && isMovedUp && next?.isGroup == false) {
            shown.subList(0, at).lastOrNull { it.isGroup }?.let { return it.id }
        }
        return next?.id
    }

    /** Sorted within each group; what is done goes last there */
    fun sortInGroups(items: List<ListItem>, comparator: Comparator<ListItem>): List<ListItem> {
        fun sorted(part: List<ListItem>) =
            part.filterNot { it.isChecked }.sortedWith(comparator) + part.filter { it.isChecked }.sortedWith(comparator)
        return buildList {
            var start = 0
            while (start < items.size) {
                val heading = items[start].isGroup
                val end = endOfGroup(items, if (heading) start else start - 1)
                if (heading) add(items[start])
                addAll(sorted(items.subList(if (heading) start + 1 else start, end)))
                start = end
            }
        }
    }
}
