package app.samlist.data.sync

import app.samlist.data.model.ListItem

/**
 * Live messages between devices that have the same list open. They only make changes show up sooner: the list itself
 * is synced right after. So a message about an item that isn't here (yet, or any more) must do nothing. Falling back on
 * the row number would change some other item, for everyone.
 *
 * MUST stay behaviour-identical to Web `utils/live-op.util.ts` (cases: web/scripts/live-ops.parity.cases.json).
 */
object LiveListOps {

    /** Row of the item a message is about, or -1. The number is only a hint, used when the same text is there twice. */
    fun target(items: List<ListItem>, index: Int?, text: String?): Int {
        val wanted = text?.trim() ?: return -1 // versions up to 1.10.0 don't always say which item
        if (index != null && items.getOrNull(index)?.text?.trim() == wanted) return index
        return items.indexOfFirst { it.text.trim() == wanted }
    }

    /** The items after a message, or null if it changes nothing here */
    fun apply(items: List<ListItem>, op: LiveOp): List<ListItem>? {
        when (op.op) {
            "toggle" -> {
                val at = target(items, op.index, op.text)
                val checked = op.checked ?: return null
                if (at < 0 || items[at].isChecked == checked) return null
                return items.mapIndexed { i, item -> if (i == at) item.copy(isChecked = checked) else item }
            }
            "edit" -> {
                val at = target(items, op.index, op.was)
                val text = op.text ?: return null
                if (at < 0 || items[at].text == text) return null
                return items.mapIndexed { i, item -> if (i == at) item.copy(text = text) else item }
            }
            "add" -> {
                val text = op.text?.trim()
                // The sync can be quicker than the message: then it is here already
                if (text.isNullOrEmpty() || target(items, null, text) >= 0) return null
                return items + ListItem(text = text, isChecked = op.checked ?: false)
            }
            "delete" -> {
                val at = target(items, op.index, op.text)
                return if (at < 0) null else items.filterIndexed { i, _ -> i != at }
            }
            "reorder" -> {
                val from = target(items, op.from, op.text)
                val to = op.to ?: return null
                if (from < 0 || to !in items.indices || from == to) return null
                return items.toMutableList().apply { add(to, removeAt(from)) }
            }
            "replace_items" -> {
                val theirs = op.items ?: return null
                val mine = items.toMutableList()
                val next = theirs.map {
                    val at = target(mine, null, it.text)
                    if (at >= 0) mine.removeAt(at).copy(text = it.text, isChecked = it.checked) else ListItem(text = it.text, isChecked = it.checked)
                }
                // What the other one doesn't have may just not have reached them yet
                return next + mine
            }
            else -> return null
        }
    }
}
