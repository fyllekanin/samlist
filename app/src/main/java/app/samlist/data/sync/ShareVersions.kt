package app.samlist.data.sync

import java.security.MessageDigest
import java.util.Base64

/**
 * A list with a link reaches a device two ways: through the person's cloud and through the link. A copy from the cloud
 * can be older than what the link says (someone removed an item while all your devices were off). Without knowing that,
 * what is in it looks added here, and goes out to everyone again. So each snapshot carries the ids of the versions that
 * led up to it (`versions`, oldest first): content found there is old news, not an edit. Entries are numbered ("12:<id>"), since a list
 * often gets back to what it was before (add something, remove it).
 *
 * MUST stay behaviour-identical to Web `utils/share-versions.util.ts` (cases: web/scripts/share-versions.parity.cases.json).
 */
object ShareVersions {
    private const val MAX_VERSIONS = 60

    /** Short id of a version (without personal flags), the same on every device */
    fun id(c: ShareContent): String {
        val bytes = "${c.title.trim()}\n${c.rawMarkdown.trimEnd()}".toByteArray(Charsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest.copyOf(9))
    }

    private fun idOf(entry: String) = entry.substringAfter(':')

    /** The versions with these ids added as the latest */
    fun with(versions: List<String>, ids: List<String>): List<String> {
        val next = versions.toMutableList()
        for (id in ids) {
            val last = next.lastOrNull()
            if (last != null && idOf(last) == id) continue
            next += "${(last?.substringBefore(':')?.toIntOrNull() ?: 0) + 1}:$id"
        }
        return next.takeLast(MAX_VERSIONS)
    }

    /** Whether the link has had this content after [since], the entry this device last synced (null, or no longer there: ever) */
    fun has(versions: List<String>, id: String, since: String?): Boolean {
        val from = if (since == null) -1 else versions.indexOf(since)
        return versions.withIndex().any { (i, entry) -> i > from && idOf(entry) == id }
    }

    /** The versions up to and including the latest with this content */
    fun upTo(versions: List<String>, id: String): List<String> =
        versions.take(versions.indexOfLast { idOf(it) == id } + 1)
}
