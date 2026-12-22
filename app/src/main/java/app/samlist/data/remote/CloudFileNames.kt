package app.samlist.data.remote

/**
 * Titles as Dropbox file and folder names. Must stay identical to Web `utils/cloud-file-name.util.ts`
 * (shared cases: `web/scripts/cloud-file-names.parity.cases.json`).
 */
object CloudFileNames {
    /** Not allowed in file names (Dropbox, or Windows once synced), and the full-width lookalikes used instead */
    private const val FORBIDDEN = "/\\:*?\"<>|"
    private const val LOOKALIKES = "／＼：＊？＂＜＞｜"

    /** File systems stop at 255 bytes; leaves room for " (12).md" */
    private const val MAX_BYTES = 240

    fun fromTitle(title: String): String {
        val safe = translate(title.trim(), FORBIDDEN, LOOKALIKES)
        var bytes = 0
        var end = 0
        // By character, not UTF-16 unit: never cuts an emoji in half
        while (end < safe.length) {
            val next = end + Character.charCount(safe.codePointAt(end))
            bytes += safe.substring(end, next).toByteArray(Charsets.UTF_8).size
            if (bytes > MAX_BYTES) break
            end = next
        }
        return safe.substring(0, end).ifEmpty { "Untitled" }
    }

    fun toTitle(name: String): String = translate(name, LOOKALIKES, FORBIDDEN)

    private fun translate(text: String, from: String, to: String): String =
        String(CharArray(text.length) { i -> from.indexOf(text[i]).let { if (it >= 0) to[it] else text[i] } })
}
