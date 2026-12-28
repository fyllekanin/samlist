package app.samlist.data.markdown

import app.samlist.data.model.ListItem
import app.samlist.data.model.NoteType

/**
 * Splits pasted multi-line text (e.g. recipes from ICA.se, Köket.se, or WhatsApp messages)
 * into clean individual list items, and formats notes as clean shareable plain text.
 */
object ListInputParser {

    private val LEADING_MARKER = Regex("""^\s*(?:[-*•–—+]\s+|(?:\[\s*[xX ]?\s*]\s+)|(?:\d+[.)]\s+)|(?:☐|☑|✓|✔)\s*)""")
    private val URL_REGEX = Regex("""https?://[^\s<>()\[\]"']+""")

    fun extractUrls(text: String): List<String> {
        return URL_REGEX.findAll(text)
            .map { it.value.trimEnd('.', ',', ';', ':', '!', '?') }
            .distinct()
            .toList()
    }

    fun splitPastedItems(rawInput: String): List<String> {
        return rawInput
            .replace(MarkdownNoteParser.LINE_BREAKS, "\n")
            .split("\n")
            .map { line ->
                var cleaned = line.trim()
                // Strip up to two nested markers (e.g. "- [ ] Milk")
                repeat(2) {
                    cleaned = cleaned.replaceFirst(LEADING_MARKER, "").trim()
                }
                cleaned
            }
            .filter { it.isNotEmpty() }
    }

    fun formatShareableText(
        title: String,
        type: NoteType,
        plainText: String,
        items: List<ListItem>
    ): String {
        val sb = StringBuilder()
        val cleanTitle = title.trim()
        if (cleanTitle.isNotEmpty()) {
            sb.append(cleanTitle).append("\n")
        }
        when (type) {
            NoteType.CHECKLIST -> {
                val active = items.filterNot { it.isChecked }
                val done = items.filter { it.isChecked }
                active.forEach { sb.append(ListGroups.groupName(it.text)?.let { name -> "\n$name:" } ?: "☐ ${it.text}").append("\n") }
                done.forEach { sb.append("☑ ").append(it.text).append("\n") }
            }
            NoteType.BULLET_LIST -> {
                items.forEach { sb.append(ListGroups.groupName(it.text)?.let { name -> "\n$name:" } ?: "• ${it.text}").append("\n") }
            }
            NoteType.TEXT -> {
                if (plainText.isNotBlank()) {
                    sb.append(plainText.trim()).append("\n")
                }
            }
        }
        return sb.toString().trimEnd()
    }
}
