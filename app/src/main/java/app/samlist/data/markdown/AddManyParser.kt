package app.samlist.data.markdown

import app.samlist.data.grocery.SpokenGroceries
import kotlin.math.abs
import kotlin.math.tan

/** [on]: ticked to begin with. Headings and chat around a list are shown, but not ticked. */
data class AddManyRow(val text: String, val on: Boolean)

/** A line of text found in a picture, with where it sits (pixels) */
data class PhotoLine(val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int)

/**
 * Turns pasted text, speech, a picture's text or an AI's answer into rows to choose from in "Add many".
 * [parse] must stay identical to the Web `utils/add-many.util.ts`; shared cases: `web/scripts/add-many.parity.cases.json`.
 */
object AddManyParser {

    private val MARKER = Regex(
        """^(?:[-*+–—•▪◦●○·]\s+|[-–—](?=\p{L})|[•▪◦●○]|\d{1,3}[.)]\s+|\[[ xX✓✔]?]\s*|[☐☑☒✓✔✅⬜]\uFE0F?\s*)"""
    )
    private val HEADING = Regex("""^#{1,6}\s+""")
    private val BOLD_LINE = Regex("""^(?:\*\*[^*]+\*\*|__[^_]+__):?$""")
    private val RULE = Regex("""^(?:[-*_=]\s*){3,}$""")
    private val LONE_MARKER = Regex("""^[-*+–—]$""")
    private val ODD_SPACES = Regex("[\u00a0\u2007\u202f]")
    private val INVISIBLE = Regex("[\u200b\u2060\ufeff]")

    private class Found(val text: String, val marked: Boolean, val title: Boolean)

    fun parse(raw: String, andWord: String): List<AddManyRow> {
        val lines = raw
            .replace(ODD_SPACES, " ")
            .replace(INVISIBLE, "")
            .split(MarkdownNoteParser.LINE_BREAKS)
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("```") && !RULE.matches(it) }

        val found = lines.map { line ->
            val heading = HEADING.containsMatchIn(line)
            var text = line.replaceFirst(HEADING, "")
            var marked = false
            repeat(2) {
                // "- " alone has lost its trailing space above
                val next = if (LONE_MARKER.matches(text)) "" else text.replaceFirst(MARKER, "").trim()
                if (next != text) marked = true
                text = next
            }
            val bold = !marked && BOLD_LINE.matches(text)
            text = withoutMarkdown(text)
            Found(text, marked, heading || bold || text.endsWith(":"))
        }.filter { it.text.isNotEmpty() }

        found.singleOrNull()?.takeIf { !it.marked && !it.title }?.let { only ->
            return unique(splitSentence(only.text, andWord).map { AddManyRow(it, true) })
        }
        val marked = found.count { it.marked }
        val isBulleted = marked >= 2 && marked * 2 >= found.count { !it.title }
        val rows = found.map { AddManyRow(it.text, !it.title && (!isBulleted || it.marked)) }
        return unique(if (rows.any { it.on }) rows else rows.map { it.copy(on = true) })
    }

    private fun withoutMarkdown(text: String): String = text
        .replace(Regex("""\[([^\]]+)]\([^)\s]+\)"""), "$1")
        .replace(Regex("""\*\*(.+?)\*\*"""), "$1")
        .replace(Regex("""__(.+?)__"""), "$1")
        .replace(Regex("""`(.+?)`"""), "$1")
        .replace(Regex("""(^|\s)\*(\S(?:[^*]*\S)?)\*(?=\s|$)"""), "$1$2")
        .trim()

    /** "milk, eggs and bread" → three things. Without a comma it is one thing ("salt and pepper"). */
    private fun splitSentence(text: String, andWord: String): List<String> {
        val parts = text.split(Regex("""[,;]\s+""")).map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size < 2) return listOf(text)
        val and = andWord.lowercase()
        var last = parts.last().removeSuffix(".")
        if (last.lowercase().startsWith("$and ")) last = last.drop(and.length + 1)
        val at = last.lowercase().indexOf(" $and ")
        val tail = if (at > 0) listOf(last.take(at), last.drop(at + and.length + 2)) else listOf(last)
        return (parts.dropLast(1) + tail).map { it.trim() }.filter { it.isNotEmpty() }
    }

    private fun unique(rows: List<AddManyRow>): List<AddManyRow> = rows.distinctBy { it.text.lowercase() }

    /** Speech has no line breaks and seldom commas: split at "and", and between groceries said in a row. One per line. */
    fun spokenToLines(spoken: String, andWord: String): String =
        SpokenGroceries.withoutFiller(spoken, andWord)
            // A full stop after a word, not after a short form ("st.")
            .split(Regex("""[,;]\s+|(?<=\p{L}{3})[.!?]\s+|\s+${Regex.escape(andWord)}\s+""", RegexOption.IGNORE_CASE))
            .map { it.trim().removeSuffix(".") }
            .filter { it.isNotEmpty() }
            .flatMap { SpokenGroceries.split(it, andWord) }
            .joinToString("\n")

    private val AMOUNT_ONLY = Regex("""^(?:ca\.?\s*)?[\d½¼¾⅓⅔][\d½¼¾⅓⅔.,/\-– ]*\s*\p{L}{0,4}\.?$""")

    /**
     * The lines of a picture as text, one per line, top to bottom. Recipes often have amounts in a column of their own:
     * "2 dl" and, further right on the same line, "milk" become one. Other columns stay apart.
     * [tilt]: how crooked the picture is, in degrees clockwise.
     */
    fun photoToText(lines: List<PhotoLine>, tilt: Double = 0.0): String {
        val slope = tan(Math.toRadians(tilt))
        // Heights as if the picture were straight
        fun middle(line: PhotoLine) = (line.top + line.bottom) / 2.0 - slope * (line.left + line.right) / 2.0

        val partners = mutableMapOf<Int, Int>()
        lines.forEachIndexed { i, amount ->
            if (!AMOUNT_ONLY.matches(amount.text.trim())) return@forEachIndexed
            val partner = lines.indices.filter { j ->
                val other = lines[j]
                other.left >= amount.right && j !in partners.values && !AMOUNT_ONLY.matches(other.text.trim()) &&
                    abs(middle(other) - middle(amount)) < (other.bottom - other.top) / 2.0
            }.minByOrNull { lines[it].left } ?: return@forEachIndexed
            partners[i] = partner
        }

        // The reader goes block by block, not always downwards: put a line above those it stands over
        val ordered = mutableListOf<PhotoLine>()
        lines.indices.filter { it !in partners.values }.forEach { i ->
            val other = partners[i]?.let { lines[it] }
            val line = lines[i]
            val whole = if (other == null) line else line.copy(text = "${line.text.trim()} ${other.text.trim()}", right = other.right)
            val height = middle(line)
            val before = ordered.indexOfFirst { middle(it) > height && it.left < whole.right && whole.left < it.right }
            ordered.add(if (before >= 0) before else ordered.size, whole)
        }
        return ordered.joinToString("\n") { it.text.trim() }
    }
}
