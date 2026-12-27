package app.samlist.data.remote

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/**
 * Collection links: a whole collection shared through the relay, like a list link.
 *
 * The collection's room holds an encrypted snapshot like a list's; its `rawMarkdown` is the collection's index
 * ([Manifest]): every list in it, each with its own list link (room + key), so opening the collection link joins
 * every list, and lists anyone adds later.
 *
 * Each person's devices remember their collection links in `/Samlist/.samlist-collection-links.json` (separate from
 * the list-link records so older app versions never mistake a collection room for a list).
 *
 * MUST stay format- and behaviour-compatible with Web `web/src/app/utils/collection-links.util.ts`
 * (cases: `web/scripts/collection-links.parity.cases.json`).
 */
object CollectionLinks {
    const val MANIFEST_MARKER = "<!-- samlist:collection-link v1 -->"
    const val RECORDS_FILE_NAME = ".samlist-collection-links.json"
    private const val LINK_ON_ITS_WAY_MS = 2L * 60 * 1000
    private const val TOMBSTONE_TTL_MS = 180L * 24 * 60 * 60 * 1000
    private val URL_PATTERN = Regex("""/c/([A-Za-z0-9_-]{16,64})#([A-Za-z0-9_-]{32,128})""")

    data class Entry(
        /** List link room and key */
        val roomId: String,
        val key: String,
        /** The list's cloud file id at its owner: someone who already has the file (shared by email) skips joining */
        val fileId: String?,
        val addedAt: Long,
        /** The list's earlier link, stopped when it moved here: whoever still has that one drops it for this */
        val replaces: String? = null
    )

    data class Manifest(
        val color: String = "default",
        /** The owner's cloud folder of the collection: matches a copy shared by email */
        val folderId: String? = null,
        /** Name of the person who shared the collection, shown to everyone who joins */
        val ownerName: String? = null,
        val lists: List<Entry> = emptyList(),
        /** List roomId -> when it was taken out of the collection */
        val removed: Map<String, Long> = emptyMap()
    )

    data class Owned(
        val roomId: String,
        val key: String,
        val ownerToken: String,
        /** Cloud folder of the collection (stable across devices; local collection ids are not) */
        val folderId: String?,
        val collectionId: String,
        /** List-link rooms this collection created for the owner's own lists: stopped with the collection */
        val createdLists: List<String>,
        val changedAt: Long
    )

    data class Joined(
        val roomId: String,
        val key: String,
        /** Cloud folder this person keeps the collection in */
        val folderId: String?,
        val collectionId: String,
        val createdLists: List<String>,
        val revoked: Boolean,
        val changedAt: Long
    )

    data class RecordSet(
        val owned: List<Owned> = emptyList(),
        val joined: List<Joined> = emptyList(),
        val removed: Map<String, Long> = emptyMap()
    ) {
        /** Order-insensitive form, for "did anything change?" checks. */
        fun normalized(): RecordSet = RecordSet(
            owned = owned.sortedBy { it.roomId }.map { it.copy(createdLists = it.createdLists.distinct().sorted()) },
            joined = joined.sortedBy { it.roomId }.map { it.copy(createdLists = it.createdLists.distinct().sorted()) },
            removed = removed.toSortedMap()
        )
    }

    data class ParsedLink(val roomId: String, val key: String)

    private val json = Json { ignoreUnknownKeys = true }

    private fun JsonObject.str(name: String): String? =
        (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotEmpty() }

    private fun JsonObject.long(name: String): Long = (this[name] as? JsonPrimitive).asLong()

    private fun JsonPrimitive?.asLong(): Long =
        this?.longOrNull ?: this?.contentOrNull?.toDoubleOrNull()?.toLong() ?: 0L

    private fun JsonObject.strList(name: String): List<String> =
        (this[name] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.contentOrNull?.takeIf { s -> s.isNotEmpty() } }
            .distinct().sorted()

    private fun JsonObject.removedMap(): Map<String, Long> =
        (this["removed"] as? JsonObject).orEmpty().mapNotNull { (roomId, ts) ->
            val t = (ts as? JsonPrimitive).asLong()
            if (t > 0) roomId to t else null
        }.toMap()

    private fun str(v: String?) = v?.let { JsonPrimitive(it) } ?: JsonNull

    // ---- Index ----------------------------------------------------------------------------------------------------

    fun isManifest(raw: String?): Boolean = raw != null && raw.startsWith(MANIFEST_MARKER)

    fun parseManifest(raw: String?): Manifest {
        if (raw == null || !isManifest(raw)) return Manifest()
        return runCatching {
            val data = json.parseToJsonElement(raw.substring(MANIFEST_MARKER.length)).jsonObject
            val seen = HashSet<String>()
            Manifest(
                color = data.str("color") ?: "default",
                folderId = data.str("folderId"),
                ownerName = data.str("ownerName"),
                lists = (data["lists"] as? JsonArray).orEmpty().mapNotNull { el ->
                    val l = el as? JsonObject ?: return@mapNotNull null
                    val roomId = l.str("roomId") ?: return@mapNotNull null
                    val key = l.str("key") ?: return@mapNotNull null
                    if (!seen.add(roomId)) return@mapNotNull null
                    Entry(roomId, key, l.str("fileId"), l.long("addedAt"), l.str("replaces"))
                },
                removed = data.removedMap()
            )
        }.getOrDefault(Manifest())
    }

    /** Deterministic text (sorted), so "did anything change?" is a string compare. */
    fun serializeManifest(m: Manifest): String {
        val obj = buildJsonObject {
            put("v", JsonPrimitive(1))
            put("color", JsonPrimitive(m.color))
            put("folderId", str(m.folderId))
            put("ownerName", str(m.ownerName))
            put("lists", JsonArray(m.lists.sortedBy { it.roomId }.map { l ->
                buildJsonObject {
                    put("roomId", JsonPrimitive(l.roomId))
                    put("key", JsonPrimitive(l.key))
                    put("fileId", str(l.fileId))
                    put("addedAt", JsonPrimitive(l.addedAt))
                    l.replaces?.let { put("replaces", JsonPrimitive(it)) }
                }
            }))
            put("removed", buildJsonObject { m.removed.toSortedMap().forEach { (k, v) -> put(k, JsonPrimitive(v)) } })
        }
        return MANIFEST_MARKER + obj.toString()
    }

    /**
     * Every list either side has, minus lists either side took out. Color: this device's if it changed since
     * [baseColor], else the relay's. Owner's folder id and name: the relay's first.
     */
    fun mergeManifests(local: Manifest, remote: Manifest, baseColor: String?, now: Long = System.currentTimeMillis()): Manifest {
        val removed = LinkedHashMap<String, Long>()
        for (src in listOf(remote.removed, local.removed)) {
            for ((roomId, ts) in src) {
                if (now - ts > TOMBSTONE_TTL_MS) continue
                removed[roomId] = maxOf(removed[roomId] ?: 0L, ts)
            }
        }
        val lists = LinkedHashMap<String, Entry>()
        for (entry in remote.lists + local.lists) {
            // A removal holds, unless the list was put back in after it
            if (entry.addedAt <= (removed[entry.roomId] ?: Long.MIN_VALUE)) continue
            val prev = lists[entry.roomId]
            lists[entry.roomId] = prev?.copy(
                fileId = prev.fileId ?: entry.fileId,
                addedAt = minOf(prev.addedAt, entry.addedAt),
                replaces = prev.replaces ?: entry.replaces
            ) ?: entry
        }
        removed.keys.removeAll(lists.keys)
        return Manifest(
            color = if (baseColor != null && local.color != baseColor) local.color else remote.color,
            folderId = remote.folderId ?: local.folderId,
            ownerName = remote.ownerName ?: local.ownerName,
            lists = lists.values.toList(),
            removed = removed
        )
    }

    // ---- Records of a person's collection links, shared by their devices ------------------------------------------

    fun parseRecords(raw: String?): RecordSet {
        if (raw.isNullOrBlank()) return RecordSet()
        return runCatching {
            val root = json.parseToJsonElement(raw).jsonObject
            RecordSet(
                owned = (root["owned"] as? JsonArray).orEmpty().mapNotNull { el ->
                    val o = el as? JsonObject ?: return@mapNotNull null
                    Owned(
                        roomId = o.str("roomId") ?: return@mapNotNull null,
                        key = o.str("key") ?: return@mapNotNull null,
                        ownerToken = o.str("ownerToken") ?: return@mapNotNull null,
                        folderId = o.str("folderId"),
                        collectionId = o.str("collectionId").orEmpty(),
                        createdLists = o.strList("createdLists"),
                        changedAt = o.long("changedAt")
                    )
                },
                joined = (root["joined"] as? JsonArray).orEmpty().mapNotNull { el ->
                    val j = el as? JsonObject ?: return@mapNotNull null
                    Joined(
                        roomId = j.str("roomId") ?: return@mapNotNull null,
                        key = j.str("key") ?: return@mapNotNull null,
                        folderId = j.str("folderId"),
                        collectionId = j.str("collectionId").orEmpty(),
                        createdLists = j.strList("createdLists"),
                        revoked = (j["revoked"] as? JsonPrimitive)?.booleanOrNull == true,
                        changedAt = j.long("changedAt")
                    )
                },
                removed = root.removedMap()
            )
        }.getOrDefault(RecordSet())
    }

    fun serializeRecords(set: RecordSet): String {
        val n = set.normalized()
        return buildJsonObject {
            put("v", JsonPrimitive(1))
            put("owned", JsonArray(n.owned.map { o ->
                buildJsonObject {
                    put("roomId", JsonPrimitive(o.roomId))
                    put("key", JsonPrimitive(o.key))
                    put("ownerToken", JsonPrimitive(o.ownerToken))
                    put("folderId", str(o.folderId))
                    put("collectionId", JsonPrimitive(o.collectionId))
                    put("createdLists", JsonArray(o.createdLists.map { JsonPrimitive(it) }))
                    put("changedAt", JsonPrimitive(o.changedAt))
                }
            }))
            put("joined", JsonArray(n.joined.map { j ->
                buildJsonObject {
                    put("roomId", JsonPrimitive(j.roomId))
                    put("key", JsonPrimitive(j.key))
                    put("folderId", str(j.folderId))
                    put("collectionId", JsonPrimitive(j.collectionId))
                    put("createdLists", JsonArray(j.createdLists.map { JsonPrimitive(it) }))
                    put("revoked", JsonPrimitive(j.revoked))
                    put("changedAt", JsonPrimitive(j.changedAt))
                }
            }))
            put("removed", buildJsonObject { n.removed.forEach { (k, v) -> put(k, JsonPrimitive(v)) } })
        }.toString()
    }

    /**
     * Union of two devices' records: the newest change per roomId wins, keeping the folder id and every list link
     * the collection created from both; tombstones beat older records; owning a room beats having joined it.
     */
    fun mergeRecords(a: RecordSet, b: RecordSet, now: Long = System.currentTimeMillis()): RecordSet {
        val removed = LinkedHashMap<String, Long>()
        for (src in listOf(a.removed, b.removed)) {
            for ((roomId, ts) in src) {
                if (now - ts > TOMBSTONE_TTL_MS) continue
                removed[roomId] = maxOf(removed[roomId] ?: 0L, ts)
            }
        }
        fun alive(roomId: String, changedAt: Long) = removed[roomId]?.let { changedAt > it } ?: true
        fun union(x: List<String>, y: List<String>) = (x + y).distinct().sorted()

        val owned = LinkedHashMap<String, Owned>()
        for (rec in a.owned + b.owned) {
            val prev = owned[rec.roomId]
            if (prev == null) {
                owned[rec.roomId] = rec.copy(createdLists = rec.createdLists.distinct().sorted())
                continue
            }
            val newer = if (rec.changedAt > prev.changedAt) rec else prev
            owned[rec.roomId] = newer.copy(
                folderId = newer.folderId ?: rec.folderId ?: prev.folderId,
                createdLists = union(prev.createdLists, rec.createdLists)
            )
        }
        val joined = LinkedHashMap<String, Joined>()
        for (rec in a.joined + b.joined) {
            val prev = joined[rec.roomId]
            if (prev == null) {
                joined[rec.roomId] = rec.copy(createdLists = rec.createdLists.distinct().sorted())
                continue
            }
            val newer = if (rec.changedAt > prev.changedAt) rec else prev
            joined[rec.roomId] = newer.copy(
                folderId = newer.folderId ?: rec.folderId ?: prev.folderId,
                createdLists = union(prev.createdLists, rec.createdLists)
            )
        }
        val liveOwned = owned.values.filter { alive(it.roomId, it.changedAt) }
        val ownedRooms = liveOwned.map { it.roomId }.toSet()
        return RecordSet(
            owned = liveOwned,
            joined = joined.values.filter { alive(it.roomId, it.changedAt) && it.roomId !in ownedRooms },
            removed = removed
        )
    }

    // ---- URLs -------------------------------------------------------------------------------------------------------

    /**
     * Whether another of your devices made this list's link moments ago (the index has its cloud file) but hasn't told
     * your devices yet: wait for it, as a second link would give everyone the list twice. After that, see [linkOfFile].
     */
    fun linkOnItsWay(manifest: Manifest, fileId: String?, now: Long): Boolean {
        if (fileId.isNullOrBlank()) return false
        return manifest.lists.any {
            it.fileId == fileId && it.roomId !in manifest.removed && kotlin.math.abs(now - it.addedAt) < LINK_ON_ITS_WAY_MS
        }
    }

    /**
     * The link a list of yours already has in this collection, by its cloud file (the newest, if there are several).
     * Another device made it but never got to tell your other devices, say because the app was closed: go on with that
     * one, never make a second.
     */
    fun linkOfFile(manifest: Manifest, fileId: String?): Entry? {
        if (fileId.isNullOrBlank()) return null
        return manifest.lists.filter { it.fileId == fileId && it.roomId !in manifest.removed }.maxWithOrNull(NEWEST_ENTRY)
    }

    /** Which of two links of the same list stays: the same answer on every device */
    fun isNewerEntry(a: Entry, b: Entry): Boolean = NEWEST_ENTRY.compare(a, b) > 0

    private val NEWEST_ENTRY = compareBy<Entry> { it.addedAt }.thenBy { it.roomId }

    fun parseUrl(raw: String): ParsedLink? =
        URL_PATTERN.find(raw.trim())?.let { ParsedLink(it.groupValues[1], it.groupValues[2]) }

    fun buildUrl(roomId: String, key: String): String = "https://samlist.app/c/$roomId#$key"
}
