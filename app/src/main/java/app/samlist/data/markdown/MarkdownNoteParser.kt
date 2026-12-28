package app.samlist.data.markdown

import app.samlist.data.model.ListItem
import app.samlist.data.model.NoteCategory
import app.samlist.data.model.NoteColor
import app.samlist.data.model.NoteType
import app.samlist.data.model.ParsedNoteContent

/**
 * Parses and serializes single-type Samlist notes to and from Markdown (.md).
 *
 * Designed to be resilient against manual external edits in Google Drive or other text editors:
 * - Never throws on malformed user edits.
 * - Infers note type automatically if the metadata comment header is removed.
 * - Preserves optional card accent color (`color=sage`) and category (`category=grocery`).
 * - Accepts forgiving checkbox/bullet syntax (e.g. `* [X]`, `- [x]item`, `[] item`, `• item`).
 * - Preserves unexpected non-list lines in list notes while surfacing non-blocking warnings.
 * - Detects corrupted/binary content (e.g. NUL bytes) and flags read-only safe mode.
 */
object MarkdownNoteParser {

    private val HEADER_COMMENT_REGEX = Regex("""^\s*<!--\s*samlist:(.+?)\s*-->\s*$""")
    private val HEADER_LINES_REGEX = Regex("""^\s*<!--\s*samlist:.*?-->\s*$""", RegexOption.MULTILINE)
    private val ATTR_REGEX = Regex("""([a-zA-Z_-]+)=([a-zA-Z0-9_-]+)""")
    private val CHECKLIST_REGEX = Regex("""(?s)^\s*(?:[-*+•]\s*)?\[([ xX✓✔]?)]\s*(.*)$""")
    private val BULLET_REGEX = Regex("""(?s)^\s*[-*+•]\s+(.*)$""")

    /** Also the invisible ones some apps put in copied text: an item is always one line */
    val LINE_BREAKS = Regex("\r\n|[\n\r\u0085\u2028\u2029]")

    fun serialize(
        type: NoteType,
        plainText: String = "",
        items: List<ListItem> = emptyList(),
        color: NoteColor = NoteColor.DEFAULT,
        category: NoteCategory = NoteCategory.NONE,
        isArchived: Boolean = false,
        isPinned: Boolean = false
    ): String {
        val attrs = buildList {
            add("type=${type.markdownTag}")
            if (color != NoteColor.DEFAULT) add("color=${color.key}")
            if (category != NoteCategory.NONE) add("category=${category.key}")
            if (isArchived) add("archived=true")
            if (isPinned) add("pinned=true")
        }.joinToString(" ")
        val header = "<!-- samlist:$attrs -->"
        val body = when (type) {
            NoteType.TEXT -> plainText.replace("\r\n", "\n").trimEnd()
            NoteType.BULLET_LIST -> items
                .filter { it.text.isNotBlank() }
                .joinToString("\n") { itemLine(it.text, "- ") }
            NoteType.CHECKLIST -> items
                .filter { it.text.isNotBlank() }
                .joinToString("\n") { item ->
                    val mark = if (item.isChecked) "x" else " "
                    itemLine(item.text, "- [$mark] ")
                }
        }
        return if (body.isEmpty()) "$header\n" else "$header\n$body\n"
    }

    /** A group is a heading line in the file, everything else a list line */
    private fun itemLine(text: String, mark: String): String {
        val line = sanitizeSingleLine(text)
        return if (ListGroups.groupName(line) == null) mark + line else line
    }

    private fun groupItem(line: String): ListItem? =
        ListGroups.groupName(line)?.let { ListItem(text = ListGroups.groupText(it)) }

    /** What the person wrote, without the hidden settings line: a search for "list" must not find `type=checklist` */
    fun withoutHeader(rawMarkdown: String): String = rawMarkdown.replace(HEADER_LINES_REGEX, "")

    fun parse(
        rawMarkdown: String,
        fallbackType: NoteType? = null,
        fallbackColor: NoteColor = NoteColor.DEFAULT,
        fallbackCategory: NoteCategory = NoteCategory.NONE
    ): ParsedNoteContent {
        if (containsBinaryCorruption(rawMarkdown)) {
            return ParsedNoteContent(
                type = fallbackType ?: NoteType.TEXT,
                color = fallbackColor,
                category = fallbackCategory,
                plainText = "",
                items = emptyList(),
                rawMarkdown = rawMarkdown,
                formatWarnings = listOf(
                    "File contains binary or corrupted characters. Opened in safe read-only mode so nothing is overwritten."
                ),
                isCorrupted = true
            )
        }

        val normalized = rawMarkdown.replace("\r\n", "\n").replace("\r", "\n")
        val allLines = normalized.split("\n")

        var explicitType: NoteType? = null
        var parsedColor: NoteColor = fallbackColor
        var parsedCategory: NoteCategory = fallbackCategory
        var parsedArchived = false
        var parsedPinned = false
        var bodyStartIndex = 0
        val warnings = mutableListOf<String>()

        val firstNonBlankIndex = allLines.indexOfFirst { it.isNotBlank() }
        if (firstNonBlankIndex >= 0) {
            val match = HEADER_COMMENT_REGEX.matchEntire(allLines[firstNonBlankIndex])
            if (match != null) {
                val attrs = ATTR_REGEX.findAll(match.groupValues[1])
                    .associate { it.groupValues[1].lowercase() to it.groupValues[2] }

                val rawTag = attrs["type"]
                if (rawTag != null) {
                    explicitType = NoteType.fromMarkdownTag(rawTag)
                    if (explicitType == null) {
                        warnings += "Unknown note type header 'type=$rawTag'. Auto-detecting format."
                    }
                }
                parsedColor = NoteColor.DEFAULT
                parsedCategory = NoteCategory.NONE
                attrs["color"]?.let { parsedColor = NoteColor.fromKey(it) }
                attrs["category"]?.let { parsedCategory = NoteCategory.fromKey(it) }
                attrs["archived"]?.let { parsedArchived = it.equals("true", ignoreCase = true) }
                attrs["pinned"]?.let { parsedPinned = it.equals("true", ignoreCase = true) }
                bodyStartIndex = firstNonBlankIndex + 1
            }
        }

        val bodyLines = allLines
            .drop(bodyStartIndex)
            .dropLastWhile { it.isEmpty() }

        val resolvedType = explicitType ?: inferType(bodyLines, fallbackType)

        return when (resolvedType) {
            NoteType.TEXT -> ParsedNoteContent(
                type = NoteType.TEXT,
                color = parsedColor,
                category = parsedCategory,
                isArchived = parsedArchived,
                isPinned = parsedPinned,
                plainText = bodyLines.joinToString("\n"),
                items = emptyList(),
                rawMarkdown = rawMarkdown,
                formatWarnings = warnings,
                isCorrupted = false
            )

            NoteType.CHECKLIST -> parseChecklist(
                bodyLines = bodyLines,
                color = parsedColor,
                category = parsedCategory,
                isArchived = parsedArchived,
                isPinned = parsedPinned,
                rawMarkdown = rawMarkdown,
                initialWarnings = warnings,
                lineOffset = bodyStartIndex
            )

            NoteType.BULLET_LIST -> parseBulletList(
                bodyLines = bodyLines,
                color = parsedColor,
                category = parsedCategory,
                isArchived = parsedArchived,
                isPinned = parsedPinned,
                rawMarkdown = rawMarkdown,
                initialWarnings = warnings,
                lineOffset = bodyStartIndex,
                explicitBullet = explicitType == NoteType.BULLET_LIST
            )
        }
    }

    private fun inferType(bodyLines: List<String>, fallbackType: NoteType?): NoteType {
        val nonBlank = bodyLines.filter { it.isNotBlank() }
        if (nonBlank.isEmpty()) return fallbackType ?: NoteType.TEXT

        val checklistCount = nonBlank.count { CHECKLIST_REGEX.matches(it) }
        if (checklistCount > 0 && checklistCount * 2 >= nonBlank.size) {
            return NoteType.CHECKLIST
        }

        val bulletCount = nonBlank.count { BULLET_REGEX.matches(it) && !CHECKLIST_REGEX.matches(it) }
        if (bulletCount > 0 && bulletCount * 2 >= nonBlank.size) {
            return NoteType.BULLET_LIST
        }

        return NoteType.TEXT
    }

    private fun parseChecklist(
        bodyLines: List<String>,
        color: NoteColor,
        category: NoteCategory,
        isArchived: Boolean,
        isPinned: Boolean,
        rawMarkdown: String,
        initialWarnings: List<String>,
        lineOffset: Int
    ): ParsedNoteContent {
        val warnings = initialWarnings.toMutableList()
        val items = mutableListOf<ListItem>()
        var unexpectedLineCount = 0

        bodyLines.forEachIndexed { idx, line ->
            if (line.isBlank()) return@forEachIndexed
            groupItem(line)?.let { items += it; return@forEachIndexed }
            val lineNumber = lineOffset + idx + 1
            val checkMatch = CHECKLIST_REGEX.matchEntire(line)
            if (checkMatch != null) {
                val mark = checkMatch.groupValues[1]
                val isChecked = mark.equals("x", ignoreCase = true) || mark == "✓" || mark == "✔"
                val text = checkMatch.groupValues[2].trim()
                if (text.isNotEmpty()) {
                    items += groupItem(text) ?: ListItem(text = text, isChecked = isChecked)
                }
            } else {
                unexpectedLineCount++
                val bulletMatch = BULLET_REGEX.matchEntire(line)
                val recoveredText = (bulletMatch?.groupValues?.get(1) ?: line).trim()
                if (recoveredText.isNotEmpty()) {
                    items += ListItem(text = recoveredText, isChecked = false)
                }
                if (unexpectedLineCount <= 2) {
                    warnings += "Line $lineNumber wasn't formatted as a checklist item and was kept as an unchecked item."
                }
            }
        }

        if (unexpectedLineCount > 2) {
            warnings += "${unexpectedLineCount - 2} additional non-checklist line(s) were also preserved safely."
        }

        return ParsedNoteContent(
            type = NoteType.CHECKLIST,
            color = color,
            category = category,
            isArchived = isArchived,
            isPinned = isPinned,
            plainText = bodyLines.joinToString("\n"),
            items = items,
            rawMarkdown = rawMarkdown,
            formatWarnings = warnings
        )
    }

    private fun parseBulletList(
        bodyLines: List<String>,
        color: NoteColor,
        category: NoteCategory,
        isArchived: Boolean,
        isPinned: Boolean,
        rawMarkdown: String,
        initialWarnings: List<String>,
        lineOffset: Int,
        explicitBullet: Boolean = false
    ): ParsedNoteContent {
        val warnings = initialWarnings.toMutableList()
        val items = mutableListOf<ListItem>()
        var unexpectedLineCount = 0

        bodyLines.forEachIndexed { idx, line ->
            if (line.isBlank()) return@forEachIndexed
            groupItem(line)?.let { items += it; return@forEachIndexed }
            val lineNumber = lineOffset + idx + 1
            val checkMatch = if (explicitBullet) null else CHECKLIST_REGEX.matchEntire(line)
            val bulletMatch = BULLET_REGEX.matchEntire(line)

            when {
                checkMatch != null -> {
                    unexpectedLineCount++
                    val text = checkMatch.groupValues[2].trim()
                    if (text.isNotEmpty()) {
                        items += ListItem(text = text)
                    }
                    if (unexpectedLineCount <= 2) {
                        warnings += "Line $lineNumber looks like a checklist item inside a bullet list and was preserved."
                    }
                }

                bulletMatch != null -> {
                    val text = bulletMatch.groupValues[1].trim()
                    if (text.isNotEmpty()) {
                        items += ListItem(text = text)
                    }
                }

                else -> {
                    unexpectedLineCount++
                    items += ListItem(text = line.trim())
                    if (unexpectedLineCount <= 2) {
                        warnings += "Line $lineNumber wasn't formatted as a bullet item and was preserved safely."
                    }
                }
            }
        }

        if (unexpectedLineCount > 2) {
            warnings += "${unexpectedLineCount - 2} additional non-bullet line(s) were also preserved safely."
        }

        return ParsedNoteContent(
            type = NoteType.BULLET_LIST,
            color = color,
            category = category,
            isArchived = isArchived,
            isPinned = isPinned,
            plainText = bodyLines.joinToString("\n"),
            items = items,
            rawMarkdown = rawMarkdown,
            formatWarnings = warnings
        )
    }

    private fun sanitizeSingleLine(text: String): String {
        return text.replace(LINE_BREAKS, " ").trim()
    }

    private fun containsBinaryCorruption(text: String): Boolean {
        if (text.indexOf('\u0000') >= 0) return true
        val suspiciousControlChars = text.count { ch ->
            ch.code < 0x20 && ch != '\n' && ch != '\r' && ch != '\t'
        }
        return suspiciousControlChars > 3
    }
}
