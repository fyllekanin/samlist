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

    private const val UNIT_PATTERN =
        """st|styck|stycken|paket|pkt|förp|g|gram|hg|kg|kilo|ml|cl|dl|l|liter|burk|burkar|flaska|flaskor|påse|påsar|pack|pcs|lb|oz"""

    private val LEADING_QTY_REGEX = Regex(
        """^\s*(\d+(?:[.,]\d+)?)\s*($UNIT_PATTERN)?\s+(.+)$""",
        RegexOption.IGNORE_CASE
    )

    private val TRAILING_QTY_REGEX = Regex(
        """^\s*(.+?)\s+(\d+(?:[.,]\d+)?)\s*($UNIT_PATTERN)\s*$""",
        RegexOption.IGNORE_CASE
    )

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

        val match = STRUCTURED_REGEX.matchEntire(trimmed) ?: return GroceryItemDetails(name = trimmed)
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

        val leading = LEADING_QTY_REGEX.matchEntire(trimmed)
        if (leading != null) {
            val number = leading.groupValues[1]
            val unit = normalizeUnit(leading.groupValues[2])
            val itemName = capitalizeFirst(leading.groupValues[3].trim())
            val qty = if (unit.isEmpty()) "$number${countUnit(lang)}" else "$number $unit"
            return GroceryItemDetails(name = itemName, quantity = qty)
        }

        val trailing = TRAILING_QTY_REGEX.matchEntire(trimmed)
        if (trailing != null) {
            val itemName = capitalizeFirst(trailing.groupValues[1].trim())
            val number = trailing.groupValues[2]
            val unit = normalizeUnit(trailing.groupValues[3])
            return GroceryItemDetails(name = itemName, quantity = "$number $unit")
        }

        return GroceryItemDetails(name = capitalizeFirst(trimmed))
    }

    /** What a bare count is written with ("3 äpplen" → "3 st"); most languages just use the number. Same as Web. */
    private fun countUnit(lang: String): String = when (lang) {
        "sv" -> " st"
        "da", "nb", "no" -> " stk"
        else -> ""
    }

    fun normalizeName(nameOrFormatted: String): String {
        val core = parseExisting(nameOrFormatted).name
        return core.trim().lowercase().replace(Regex("""\s+"""), " ")
    }

    private fun normalizeUnit(raw: String): String {
        return when (raw.trim().lowercase()) {
            "" -> ""
            "l", "liter" -> "liter"
            "pkt", "paket" -> "paket"
            "g", "gram" -> "g"
            "kg", "kilo" -> "kg"
            "st", "styck", "stycken" -> "st"
            else -> raw.trim().lowercase()
        }
    }

    private fun capitalizeFirst(text: String): String {
        if (text.isEmpty()) return text
        return text.replaceFirstChar { ch ->
            if (ch.isLowerCase()) ch.titlecase() else ch.toString()
        }
    }
}
