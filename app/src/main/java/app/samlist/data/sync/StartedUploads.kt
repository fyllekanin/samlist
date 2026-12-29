package app.samlist.data.sync

import android.content.SharedPreferences
import app.samlist.data.remote.CloudFileNames
import app.samlist.data.remote.DriveFileDto
import app.samlist.data.remote.DriveRestClient
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * New lists and collections whose upload has started, until the cloud's answer is in. If it never comes (app closed,
 * connection lost), the file may be there all the same, and uploading again would give everyone the list twice.
 */
class StartedUploads(private val prefs: SharedPreferences? = null) {
    private val inMemory = ConcurrentHashMap<String, String>()

    /** [content] is null for a collection's folder. */
    fun start(id: String, title: String, content: String?) {
        val value = "${content?.let(::dropboxContentHash).orEmpty()}\n$title"
        if (prefs == null) inMemory[id] = value
        else prefs.edit().putString(id, value).commit() // on disk before the upload starts
    }

    fun done(id: String) {
        if (prefs == null) inMemory.remove(id) else prefs.edit().remove(id).apply()
    }

    fun has(id: String): Boolean = saved(id) != null

    /** What the upload of [id] left in the cloud, if anything. [known]: files that are another list here. */
    fun find(id: String, files: List<DriveFileDto>, known: Set<String>): DriveFileDto? {
        val (hash, title) = saved(id)?.split("\n", limit = 2) ?: return null
        val candidates = files.filterNot { it.id in known || it.trashed }
        // Drive's files carry our id. Dropbox's don't: those have the name (maybe numbered) and content that were sent
        val idKey = if (hash.isEmpty()) DriveRestClient.PROP_COLLECTION_ID_KEY else DriveRestClient.PROP_NOTE_ID_KEY
        candidates.firstOrNull { it.properties[idKey] == id }?.let { return it }
        val sent = if (hash.isNotEmpty() && title.isBlank()) "" else CloudFileNames.toTitle(CloudFileNames.fromTitle(title.ifBlank { "Collection" }))
        return candidates.firstOrNull { file ->
            val name = if (hash.isEmpty()) file.name else DriveRestClient.stripMarkdownExtension(file.name)
            file.properties.isEmpty() &&
                (name.equals(sent, ignoreCase = true) || name.replace(NUMBER, "").equals(sent, ignoreCase = true)) &&
                (hash.isEmpty() || file.md5Checksum == hash)
        }
    }

    private fun saved(id: String): String? = if (prefs == null) inMemory[id] else prefs.getString(id, null)

    companion object {
        private val NUMBER = Regex(""" \(\d+\)$""")
        private const val DROPBOX_BLOCK = 4 * 1024 * 1024

        /** Dropbox's `content_hash`: SHA-256 of the SHA-256 of every 4 MB (Web: `content-hash.util.ts`) */
        fun dropboxContentHash(text: String): String {
            val bytes = text.toByteArray()
            val all = MessageDigest.getInstance("SHA-256")
            for (from in bytes.indices step DROPBOX_BLOCK) {
                val block = bytes.copyOfRange(from, minOf(from + DROPBOX_BLOCK, bytes.size))
                all.update(MessageDigest.getInstance("SHA-256").digest(block))
            }
            return all.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
