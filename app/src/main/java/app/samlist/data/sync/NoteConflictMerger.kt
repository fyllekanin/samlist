package app.samlist.data.sync

import app.samlist.data.markdown.MarkdownNoteParser
import app.samlist.data.model.ListItem
import app.samlist.data.model.NoteCategory
import app.samlist.data.model.NoteColor
import app.samlist.data.model.NoteType

/**
 * Merges conflicting local and remote Markdown versions cleanly so neither collaborator's
 * edits are silently lost when both edit offline.
 */
object NoteConflictMerger {

    fun merge(
        type: NoteType,
        localMarkdown: String,
        remoteMarkdown: String
    ): String {
        val localParsed = MarkdownNoteParser.parse(localMarkdown, fallbackType = type)
        val remoteParsed = MarkdownNoteParser.parse(remoteMarkdown, fallbackType = type)
        val mergedColor = if (localParsed.color != NoteColor.DEFAULT) localParsed.color else remoteParsed.color
        val mergedCategory = if (localParsed.category != NoteCategory.NONE) localParsed.category else remoteParsed.category
        val mergedArchived = localParsed.isArchived || remoteParsed.isArchived
        val mergedPinned = localParsed.isPinned || remoteParsed.isPinned

        return when (type) {
            NoteType.CHECKLIST -> {
                val mergedByKey = LinkedHashMap<String, ListItem>()
                for (item in localParsed.items) {
                    val key = normalizeKey(item.text)
                    mergedByKey[key] = item
                }
                for (remoteItem in remoteParsed.items) {
                    val key = normalizeKey(remoteItem.text)
                    val existing = mergedByKey[key]
                    if (existing == null) {
                        mergedByKey[key] = remoteItem
                    } else {
                        // Preserve checked progress from either collaborator
                        mergedByKey[key] = existing.copy(
                            isChecked = existing.isChecked || remoteItem.isChecked
                        )
                    }
                }
                MarkdownNoteParser.serialize(
                    type = NoteType.CHECKLIST,
                    items = mergedByKey.values.toList(),
                    color = mergedColor,
                    category = mergedCategory,
                    isArchived = mergedArchived,
                    isPinned = mergedPinned
                )
            }

            NoteType.BULLET_LIST -> {
                val mergedByKey = LinkedHashMap<String, ListItem>()
                for (item in localParsed.items + remoteParsed.items) {
                    val key = normalizeKey(item.text)
                    mergedByKey.putIfAbsent(key, item)
                }
                MarkdownNoteParser.serialize(
                    type = NoteType.BULLET_LIST,
                    items = mergedByKey.values.toList(),
                    color = mergedColor,
                    category = mergedCategory,
                    isArchived = mergedArchived,
                    isPinned = mergedPinned
                )
            }

            NoteType.TEXT -> {
                val localText = localParsed.plainText.trim()
                val remoteText = remoteParsed.plainText.trim()
                val combined = when {
                    localText == remoteText -> localText
                    localText.isEmpty() -> remoteText
                    remoteText.isEmpty() -> localText
                    else -> "$localText\n\n--- Remote edits ---\n\n$remoteText"
                }
                MarkdownNoteParser.serialize(
                    type = NoteType.TEXT,
                    plainText = combined,
                    color = mergedColor,
                    category = mergedCategory,
                    isArchived = mergedArchived,
                    isPinned = mergedPinned
                )
            }
        }
    }

    private fun normalizeKey(text: String): String {
        return text.trim().lowercase().replace(Regex("""\s+"""), " ")
    }
}
