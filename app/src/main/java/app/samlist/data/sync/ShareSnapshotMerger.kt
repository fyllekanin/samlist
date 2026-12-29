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

    /**
     * Both sides exist but not what they had in common (e.g. another of your devices just made the link): nothing either
     * side has is dropped, since what looks deleted may simply never have been here. Title, type and color: the newest.
     */
    fun mergeWithoutBase(local: ShareContent, remote: ShareContent, localIsNewer: Boolean): ShareContent {
        val older = if (localIsNewer) remote else local
        val p = MarkdownNoteParser.parse(older.rawMarkdown)
        val empty = MarkdownNoteParser.serialize(type = p.type, color = p.color, category = p.category)
        val both = merge(ShareContent(older.title, empty), local, remote)
        return both.copy(title = both.title.ifBlank { older.title }) // no title yet never replaces one
    }

    /**
     * A list changed here and on another device since both had the cloud's version [base]: one list with both changes.
     * Null for running text, where two versions of one line can't be put together: the person chooses.
     */
    fun mergeCloudCopies(base: ShareContent, local: ShareContent, remote: ShareContent): ShareContent? {
        if (listOf(local, remote).any { MarkdownNoteParser.parse(it.rawMarkdown).type == NoteType.TEXT }) return null
        fun shared(c: ShareContent) = shared(c.title, c.rawMarkdown)
        val both = merge(shared(base), shared(local), shared(remote))
        return both.copy(rawMarkdown = withOwnFlags(both.rawMarkdown, local.rawMarkdown, base.rawMarkdown, remote.rawMarkdown, unsaved = true))
    }

    /**
     * [raw] with this person's own pin and archive choice. Their devices share it through the cloud's copy, so that
     * decides, unless it was changed here (since [base], the cloud's version before that) and isn't saved yet.
     */
    fun withOwnFlags(raw: String, mine: String, base: String?, cloud: String, unsaved: Boolean): String {
        fun flags(from: String) = withPersonalFlagsFrom(raw, from)
        val changedHere = unsaved && (base == null || flags(mine) != flags(base))
        return flags(if (changedHere) mine else cloud)
    }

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

    /**
     * "Milk" -> "Milk 2 liters" is one item reworded; "Soap" -> "Eggs" is one removed and another added. Taking the
     * second for the first lost items: two people who both removed the last item and added one each kept only one.
     */
    private fun looksReworded(from: String, to: String): Boolean {
        val a = from.substringBeforeLast('#')
        val b = to.substringBeforeLast('#')
        val shortest = minOf(a.length, b.length)
        var start = 0
        while (start < shortest && a[start] == b[start]) start++
        var end = 0
        while (end < shortest - start && a[a.length - 1 - end] == b[b.length - 1 - end]) end++
        return (start + end) * 3 > shortest * 2
    }

    /**
     * Edits on one side: base entry -> its replacement. An edit is the classic diff "replace": exactly one base entry
     * disappeared and exactly one new entry appeared between the same two surviving neighbours, and they look alike.
     */
    private fun findEdits(bList: List<Pair<String, Entry>>, sList: List<Pair<String, Entry>>): Map<String, String> {
        val bIndex = bList.mapIndexed { i, (k, _) -> k to i }.toMap()
        val sKeys = sList.map { it.first }.toSet()
        val edits = LinkedHashMap<String, String>()
        var prevBase = -1
        val added = ArrayList<String>()
        fun flush(nextBase: Int) {
            val removed = bList.subList(prevBase + 1, nextBase).map { it.first }.filter { it !in sKeys }
            if (removed.size == 1 && added.size == 1 && looksReworded(removed[0], added[0])) edits[removed[0]] = added[0]
            added.clear()
        }
        for ((key, _) in sList) {
            val bi = bIndex[key]
            if (bi == null) {
                added.add(key)
            } else if (bi > prevBase) {
                flush(bi)
                prevBase = bi
            }
        }
        flush(bList.size)
        return edits
    }

    internal fun mergeEntries(base: List<Entry>, local: List<Entry>, remote: List<Entry>): List<Entry> {
        val bList = keyed(base)
        val lList = keyed(local)
        val rList = keyed(remote)
        val bMap = bList.toMap()
        val lMap = lList.toMap()
        val rMap = rList.toMap()

        // The same entry edited on both sides becomes one entry (local = latest edit wins), not two
        val lEdits = findEdits(bList, lList)
        val rEdits = findEdits(bList, rList)
        val droppedRemote = HashSet<String>()
        // Replacement key -> base key it edited (for carrying the other side's checkbox change over)
        val editedFrom = HashMap<String, String>()
        for ((baseKey, lKey) in lEdits) {
            editedFrom[lKey] = baseKey
            val rKey = rEdits[baseKey]
            if (rKey != null && rKey != lKey) droppedRemote.add(rKey)
        }
        for ((baseKey, rKey) in rEdits) {
            if (baseKey !in lEdits) editedFrom[rKey] = baseKey
        }

        val order = ArrayList<String>()
        for ((key, _) in lList) {
            val deletedRemotely = key in bMap && key !in rMap
            if (!deletedRemotely) order.add(key)
        }
        // A neighbour we edited locally still anchors the remote addition (via its new text)
        fun anchor(k: String): String? {
            if (k in order) return k
            val edited = lEdits[k]
            return if (edited != null && edited in order) edited else null
        }
        rList.forEachIndexed { i, (key, _) ->
            if (key in lMap) return@forEachIndexed
            if (key in bMap) return@forEachIndexed // deleted locally
            if (key in droppedRemote) return@forEachIndexed // remote edit of an entry we edited too
            // Added remotely: place after nearest preceding remote neighbour already in the result,
            // else before the nearest following one, else at the end.
            val prev = (i - 1 downTo 0).firstNotNullOfOrNull { anchor(rList[it].first) }
            if (prev != null) {
                order.add(order.indexOf(prev) + 1, key)
            } else {
                val next = (i + 1 until rList.size).firstNotNullOfOrNull { anchor(rList[it].first) }
                if (next != null) order.add(order.indexOf(next), key) else order.add(key)
            }
        }

        return order.map { key ->
            val b = bMap[key]
            val l = lMap[key]
            val r = rMap[key]
            var checked = when {
                l != null && r != null -> when {
                    b == null -> l.checked || r.checked
                    l.checked != b.checked -> l.checked
                    else -> r.checked
                }
                l != null -> l.checked
                else -> r!!.checked
            }
            if (l == null || r == null) {
                // An edited entry keeps the checkbox change the other side made to the original
                val fromKey = editedFrom[key]
                val original = fromKey?.let { bMap[it] }
                if (fromKey != null && original != null) {
                    val editSide = l ?: r!!
                    val otherVersion = if (l != null) {
                        rMap[fromKey] ?: rEdits[fromKey]?.let { rMap[it] }
                    } else {
                        lMap[fromKey]
                    }
                    if (editSide.checked == original.checked && otherVersion != null && otherVersion.checked != original.checked) {
                        checked = otherVersion.checked
                    }
                }
            }
            // Matched whatever the capitals: a change of only those on the other side counts too
            val text = if (b != null && l != null && r != null && l.text == b.text) r.text else (l ?: r!!).text
            Entry(text, checked)
        }
    }

    /*
     * Pinned / archived are personal choices: they stay in each person's own copy and never travel through a
     * share link. Type, color and category are list properties and are shared.
     * MUST stay behaviour-identical to Web `withoutPersonalFlags` / `withPersonalFlagsFrom` (share-merge.util.ts);
     * pinned by web/scripts/share-personal-flags.parity.cases.json.
     */
    private val SHARE_HEADER_REGEX = Regex("""^\s*<!--\s*samlist:.*-->\s*$""")
    private val PERSONAL_FLAG_REGEX = Regex("""\s+(?:pinned|archived)=[A-Za-z0-9_-]+""")
    private val HEADER_END_REGEX = Regex("""\s*-->\s*$""")

    private fun splitFirstLine(raw: String): Pair<String, String> {
        val nl = raw.indexOf('\n')
        return if (nl == -1) raw to "" else raw.substring(0, nl) to raw.substring(nl)
    }

    fun withoutPersonalFlags(raw: String): String {
        val (first, rest) = splitFirstLine(raw)
        if (!SHARE_HEADER_REGEX.matches(first)) return raw
        return first.replace(PERSONAL_FLAG_REGEX, "") + rest
    }

    /** [raw] (shared content) with the pinned/archived flags of [localRaw] (this device's copy). */
    fun withPersonalFlagsFrom(raw: String, localRaw: String): String {
        val stripped = withoutPersonalFlags(raw)
        val (localFirst, _) = splitFirstLine(localRaw)
        if (!SHARE_HEADER_REGEX.matches(localFirst)) return stripped
        val flags = listOf("archived", "pinned").filter { Regex("""\s$it=true(?=\s|-->)""").containsMatchIn(localFirst) }
        if (flags.isEmpty()) return stripped
        val (first, rest) = splitFirstLine(stripped)
        if (!SHARE_HEADER_REGEX.matches(first)) return stripped
        return first.replace(HEADER_END_REGEX, " ${flags.joinToString(" ") { "$it=true" }} -->") + rest
    }

    /** Share-link view of a list: its content without this device's personal flags. */
    fun shared(title: String, rawMarkdown: String): ShareContent = ShareContent(title, withoutPersonalFlags(rawMarkdown))
}