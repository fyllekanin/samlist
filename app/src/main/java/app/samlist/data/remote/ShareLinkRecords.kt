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
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Share-link records synced between a user's devices through a small JSON file in their own cloud
 * (`/Samlist/.samlist-share-links.json`). Keyed by roomId: the only id identical on every device and
 * platform (local note ids differ; owned lists are matched by cloud `driveFileId`).
 *
 * MUST stay format- and behaviour-compatible with Web `web/src/app/utils/share-link-records.util.ts`.
 */
object ShareLinkRecords {
    const val FILE_NAME = ".samlist-share-links.json"
    private const val TOMBSTONE_TTL_MS = 180L * 24 * 60 * 60 * 1000

    data class Owned(
        val roomId: String,
        val key: String,
        val ownerToken: String,
        val driveFileId: String?,
        val noteId: String,
        val changedAt: Long,
        /** You passed on this very link, so it isn't only there because of a shared collection */
        val direct: Boolean = false
    )

    data class Joined(
        val roomId: String,
        val key: String,
        val revoked: Boolean,
        val changedAt: Long,
        /** Opened through the list's own link (true) or only got through a shared collection (false); null: not known */
        val direct: Boolean? = null
    )

    data class RecordSet(
        val owned: List<Owned> = emptyList(),
        val joined: List<Joined> = emptyList(),
        /** roomId -> time it was revoked / left. Drops any record not changed after that. */
        val removed: Map<String, Long> = emptyMap()
    ) {
        /** Order-insensitive form, for "did anything change?" checks. */
        fun normalized(): RecordSet = RecordSet(
            owned = owned.sortedBy { it.roomId },
            joined = joined.sortedBy { it.roomId },
            removed = removed.toSortedMap()
        )

        val isEmpty: Boolean get() = owned.isEmpty() && joined.isEmpty() && removed.isEmpty()
    }

    private val json = Json { ignoreUnknownKeys = true }

    private fun JsonObject.str(name: String): String? =
        (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotEmpty() }

    private fun JsonObject.long(name: String): Long =
        (this[name] as? JsonPrimitive)?.longOrNull
            ?: (this[name] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toLong()
            ?: 0L

    fun parse(raw: String?): RecordSet {
        if (raw.isNullOrBlank()) return RecordSet()
        return runCatching {
            val root = json.parseToJsonElement(raw).jsonObject
            val owned = (root["owned"] as? JsonArray).orEmpty().mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                Owned(
                    roomId = o.str("roomId") ?: return@mapNotNull null,
                    key = o.str("key") ?: return@mapNotNull null,
                    ownerToken = o.str("ownerToken") ?: return@mapNotNull null,
                    driveFileId = o.str("driveFileId"),
                    noteId = o.str("noteId").orEmpty(),
                    changedAt = o.long("changedAt"),
                    direct = (o["direct"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == true
                )
            }
            val joined = (root["joined"] as? JsonArray).orEmpty().mapNotNull { el ->
                val j = el as? JsonObject ?: return@mapNotNull null
                Joined(
                    roomId = j.str("roomId") ?: return@mapNotNull null,
                    key = j.str("key") ?: return@mapNotNull null,
                    revoked = (j["revoked"] as? JsonPrimitive)?.booleanOrNull == true,
                    changedAt = j.long("changedAt"),
                    direct = (j["direct"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
                )
            }
            val removed = (root["removed"] as? JsonObject).orEmpty().mapNotNull { (roomId, ts) ->
                val t = (ts as? JsonPrimitive)?.longOrNull ?: (ts as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toLong()
                if (t != null && t > 0) roomId to t else null
            }.toMap()
            RecordSet(owned, joined, removed)
        }.getOrDefault(RecordSet())
    }

    fun RecordSet.withTokens(): RecordSet = copy(owned = owned.filter { it.ownerToken.isNotEmpty() })

    fun serialize(set: RecordSet): String {
        // A link taken over from a shared collection's index (no owner token) is only for this device
        val n = set.withTokens().normalized()
        val obj = buildJsonObject {
            put("v", JsonPrimitive(1))
            put("owned", JsonArray(n.owned.map { o ->
                buildJsonObject {
                    put("roomId", JsonPrimitive(o.roomId))
                    put("key", JsonPrimitive(o.key))
                    put("ownerToken", JsonPrimitive(o.ownerToken))
                    put("driveFileId", o.driveFileId?.let { JsonPrimitive(it) } ?: JsonNull)
                    put("noteId", JsonPrimitive(o.noteId))
                    put("changedAt", JsonPrimitive(o.changedAt))
                    if (o.direct) put("direct", JsonPrimitive(true))
                }
            }))
            put("joined", JsonArray(n.joined.map { j ->
                buildJsonObject {
                    put("roomId", JsonPrimitive(j.roomId))
                    put("key", JsonPrimitive(j.key))
                    put("revoked", JsonPrimitive(j.revoked))
                    put("changedAt", JsonPrimitive(j.changedAt))
                    j.direct?.let { put("direct", JsonPrimitive(it)) }
                }
            }))
            put("removed", buildJsonObject { n.removed.forEach { (k, v) -> put(k, JsonPrimitive(v)) } })
        }
        return obj.toString()
    }

    /**
     * Two of a person's devices can make a link for the same list at the same moment. Only the newest stays (as every
     * version of the app has always picked); the others are marked as gone, and returned so their rooms can be stopped.
     * A link taken over from a collection's index (no owner token) always gives way: only this device knows about it.
     */
    fun dropDuplicateOwned(set: RecordSet, now: Long = System.currentTimeMillis()): Pair<RecordSet, List<Owned>> {
        val winners = set.owned.filter { !it.driveFileId.isNullOrEmpty() }
            .groupBy { it.driveFileId }
            .mapValues { (_, recs) -> recs.maxWith(compareBy<Owned> { it.ownerToken.isNotEmpty() }.thenBy { it.changedAt }.thenBy { it.roomId }) }
        val dropped = set.owned.filter { !it.driveFileId.isNullOrEmpty() && winners[it.driveFileId] != it }
        if (dropped.isEmpty()) return set to dropped
        return set.copy(
            owned = set.owned - dropped.toSet(),
            removed = set.removed + dropped.associate { it.roomId to maxOf(now, it.changedAt) }
        ) to dropped
    }

    /** Union of two devices' views: newest change per roomId wins; tombstones beat older records. */
    fun merge(a: RecordSet, b: RecordSet, now: Long = System.currentTimeMillis()): RecordSet {
        val removed = HashMap<String, Long>()
        for (src in listOf(a.removed, b.removed)) {
            for ((roomId, ts) in src) {
                if (now - ts > TOMBSTONE_TTL_MS) continue
                removed[roomId] = maxOf(removed[roomId] ?: 0L, ts)
            }
        }
        fun alive(roomId: String, changedAt: Long) = removed[roomId]?.let { changedAt > it } ?: true

        val owned = LinkedHashMap<String, Owned>()
        for (rec in a.owned + b.owned) {
            val prev = owned[rec.roomId]
            if (prev == null) {
                owned[rec.roomId] = rec
                continue
            }
            val newer = if (rec.changedAt > prev.changedAt) rec else prev
            owned[rec.roomId] = newer.copy(
                ownerToken = newer.ownerToken.ifEmpty { rec.ownerToken.ifEmpty { prev.ownerToken } },
                driveFileId = newer.driveFileId ?: rec.driveFileId ?: prev.driveFileId,
                direct = rec.direct || prev.direct
            )
        }
        val joined = LinkedHashMap<String, Joined>()
        for (rec in a.joined + b.joined) {
            val prev = joined[rec.roomId]
            val newer = if (prev == null || rec.changedAt > prev.changedAt) rec else prev
            // Known on one device only: an older app version doesn't write it
            joined[rec.roomId] = newer.copy(direct = newer.direct ?: prev?.direct ?: rec.direct)
        }
        val liveOwned = owned.values.filter { alive(it.roomId, it.changedAt) }
        val ownedRooms = liveOwned.map { it.roomId }.toSet()
        return RecordSet(
            owned = liveOwned,
            // You can't be a guest in your own room: owned wins over a joined twin
            joined = joined.values.filter { alive(it.roomId, it.changedAt) && it.roomId !in ownedRooms },
            removed = removed
        )
    }
}
