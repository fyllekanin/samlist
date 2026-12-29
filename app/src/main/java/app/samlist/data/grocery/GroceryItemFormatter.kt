package app.samlist.data.grocery

import java.util.Locale

data class GroceryItemDetails(
    val name: String,
    val quantity: String? = null,
    val note: String? = null
)

/**
 * Formats and parses structured grocery item details (name, quantity/unit, brand/comment)
 * cleanly inside plain Markdown list text so files stay 100% human-readable on Google Drive.
 *
 * Examples:
 * - "Mjölk"
 * - "Mjölk — 2 liter"
 * - "Nötfärs — 800 g (Ekologisk)"
 * - "Kaffe (Zoégas)"
 */
object GroceryItemFormatter {

    private val STRUCTURED_REGEX = Regex(
        """^\s*(.+?)(?:\s+[—–-]\s+([^()]+?))?(?:\s*\(([^)]+)\))?\s*$"""
    )

    /** As the app writes it: goes by the last long dash, so names with a hyphen stay whole */
    private val WRITTEN_REGEX = Regex("""^\s*(.+)\s+—\s+([^()—]+?)(?:\s*\(([^)]+)\))?\s*$""")

    /** In an ordinary checklist only a number counts as an amount: "Call mum — tomorrow" is just text */
    private val PLAIN_LIST_REGEX = Regex("""^\s*(.+)\s+—\s+(\d[^\s()—]*(?:\s+[^\s()—]+){0,2})(?:\s*\(([^)]+)\))?\s*$""")

    fun format(name: String, quantity: String? = null, note: String? = null): String {
        val cleanName = name.trim()
        val cleanQty = quantity?.trim()?.takeIf { it.isNotEmpty() }
        val cleanNote = note?.trim()?.takeIf { it.isNotEmpty() }
        return buildString {
            append(cleanName)
            if (cleanQty != null) {
                append(" — ")
                append(cleanQty)
            }
            if (cleanNote != null) {
                append(" (")
                append(cleanNote)
                append(")")
            }
        }
    }

    fun parseExisting(rawItemText: String): GroceryItemDetails {
        val trimmed = rawItemText.trim()
        if (trimmed.isEmpty()) return GroceryItemDetails(name = "")

        val match = WRITTEN_REGEX.matchEntire(trimmed) ?: STRUCTURED_REGEX.matchEntire(trimmed)
            ?: return GroceryItemDetails(name = trimmed)
        val baseName = match.groupValues[1].trim()
        val qty = match.groupValues[2].trim().takeIf { it.isNotEmpty() }
        val note = match.groupValues[3].trim().takeIf { it.isNotEmpty() }
        return GroceryItemDetails(
            name = baseName.ifEmpty { trimmed },
            quantity = qty,
            note = note
        )
    }

    /**
     * Parses natural quick-entry input such as:
     * - "2 liter mjölk" -> name="Mjölk", quantity="2 liter"
     * - "nötfärs 800g" -> name="Nötfärs", quantity="800 g"
     * - "3 paket bacon" -> name="Bacon", quantity="3 paket"
     * - "Mjölk — 2 liter (Arla)" -> preserves explicit formatting
     */
    fun parseQuickInput(input: String, lang: String = Locale.getDefault().language): GroceryItemDetails {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return GroceryItemDetails(name = "")

        // Already formatted with em-dash or parenthetical note
        if (trimmed.contains("—") || trimmed.contains("–") || trimmed.contains("(")) {
            return parseExisting(trimmed)
        }

        val found = Amounts.find(trimmed, lang) ?: return GroceryItemDetails(name = capitalizeFirst(trimmed))
        return GroceryItemDetails(name = capitalizeFirst(found.name.trim()), quantity = found.amount)
    }

    /** Name, amount and note of an item in an ordinary checklist */
    fun parsePlain(text: String): GroceryItemDetails {
        val m = PLAIN_LIST_REGEX.matchEntire(text)?.groupValues ?: return GroceryItemDetails(name = text)
        return GroceryItemDetails(name = m[1].trim(), quantity = m[2], note = m[3].trim().ifEmpty { null })
    }

    /** The item with another amount (empty = none); name and note stay */
    fun withAmount(text: String, amount: String, isGrocery: Boolean): String {
        val now = if (isGrocery) parseExisting(text) else parsePlain(text)
        return format(now.name, Amounts.clean(amount), now.note)
    }

    /** A comment is written between ( ), on one line */
    fun cleanNote(note: String): String = note.replace(Regex("""[()\s]+"""), " ").trim()

    fun normalizeName(nameOrFormatted: String): String {
        val core = parseExisting(nameOrFormatted).name
        return core.trim().lowercase().replace(Regex("""\s+"""), " ")
    }

    private fun capitalizeFirst(text: String): String {
        if (text.isEmpty()) return text
        return text.replaceFirstChar { ch ->
            if (ch.isLowerCase()) ch.titlecase() else ch.toString()
        }
    }
}
