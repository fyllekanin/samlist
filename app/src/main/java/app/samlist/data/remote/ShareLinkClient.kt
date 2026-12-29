package app.samlist.data.remote

import app.samlist.util.quietly
import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.ConcurrentHashMap
import java.security.SecureRandom
import kotlinx.coroutines.flow.update
import app.samlist.data.sync.CheckMark
import app.samlist.data.sync.ShareContent
import app.samlist.data.sync.ShareSnapshotMerger
import app.samlist.data.sync.ShareVersions
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

@Serializable
data class ShareSnapshotPayload(
    val title: String,
    val rawMarkdown: String,
    val updatedAt: Long,
    val updatedBy: String,
    /** Versions that led up to this one (`ShareVersions`); empty from versions up to 1.10.0 */
    val versions: List<String> = emptyList(),
    /** Who ticked what off (`CheckMarks`); null from versions up to 1.11.0 */
    val checkedBy: Map<String, CheckMark>? = null
)

@Serializable
data class OwnedShareLink(
    val noteId: String,
    val roomId: String,
    val key: String,
    val ownerToken: String,
    val version: Int = 1,
    val updatedAt: Long = 0L,
    /** When this record last changed; used to merge records across devices. */
    val changedAt: Long = 0L,
    /** Cloud file id of the owned list: stable across devices/platforms, unlike local note ids. */
    val driveFileId: String? = null,
    /** You passed on this very link, so it isn't only there because of a shared collection */
    val direct: Boolean = false
)

@Serializable
data class JoinedShareLink(
    val noteId: String,
    val roomId: String,
    val key: String,
    val version: Int = 1,
    val updatedAt: Long = 0L,
    val revoked: Boolean = false,
    val changedAt: Long = 0L,
    /** Opened through the list's own link, not only got through a shared collection (then it leaves with it) */
    val direct: Boolean? = null
)

data class ParsedShareLink(
    val roomId: String,
    val key: String
)

sealed interface ShareFetchResult {
    data class Ok(val snapshot: ShareSnapshotPayload, val version: Int, val updatedAt: Long) : ShareFetchResult
    data object Revoked : ShareFetchResult
    data class Error(val message: String) : ShareFetchResult
}

sealed interface SharePushResult {
    data class Ok(val version: Int, val updatedAt: Long) : SharePushResult
    data object Revoked : SharePushResult
    /** Server snapshot moved past our baseVersion: fetch, 3-way merge, retry. */
    data class Conflict(val currentVersion: Int) : SharePushResult
    data class Error(val message: String) : SharePushResult
}

/** Why joining a share link failed, so the UI can show a translated message. */
class ShareJoinException(val reason: Reason, message: String) : Exception(message) {
    enum class Reason { INVALID_LINK, GONE, UNAVAILABLE }
}

/** Last snapshot this device synced for a list: the common ancestor for 3-way merges. Device-local. */
@Serializable
data class ShareSyncBase(
    val version: Int,
    val title: String,
    val rawMarkdown: String,
    /** The link it was synced through; a new link starts without one (null: saved by an older version) */
    val roomId: String? = null,
    /** The versions up to this one ([ShareVersions]) */
    val versions: List<String> = emptyList()
)

@Serializable
private data class ShareRoomGetDto(
    val iv: String? = null,
    val ct: String? = null,
    val version: Int = 1,
    val updatedAt: Long = 0L
)

@Serializable
private data class ShareRoomWriteDto(
    val version: Int = 1,
    val updatedAt: Long = 0L
)

/**
 * Pure Kotlin client for Universal E2E-Encrypted Share Links (`https://samlist.app/s/<roomId>#<key>`).
 * Wire-compatible with Web's `ShareLinkService` and `sync.samlist.app/share/:roomId`.
 */
class ShareLinkClient(
    private val prefs: SharedPreferences,
    private val httpClient: OkHttpClient
) {
    constructor(context: Context, httpClient: OkHttpClient) :
        this(context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE), httpClient)

    private val json = Json { ignoreUnknownKeys = true }
    /** Persistent per-install id; sent with PUTs and used by [ShareRoomWatcher] so our own saves are not echoed back. */
    val clientId: String = prefs.getString(KEY_CLIENT_ID, null)
        ?: UUID.randomUUID().toString().also { prefs.edit().putString(KEY_CLIENT_ID, it).apply() }

    private val wsHttpClient: OkHttpClient by lazy {
        httpClient.newBuilder()
            .readTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS)
            .pingInterval(25, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }

    fun createRoomWatcher(): ShareRoomWatcher = ShareRoomWatcher(wsHttpClient, clientId)

    @Volatile
    private var bases: Map<String, ShareSyncBase> = loadBases()

    fun getBase(noteId: String, roomId: String): ShareSyncBase? =
        bases[noteId]?.takeIf { it.roomId == null || it.roomId == roomId }

    @Synchronized
    fun saveBase(noteId: String, base: ShareSyncBase) {
        bases = bases + (noteId to base)
        prefs.edit().putString(KEY_BASES, json.encodeToString(bases)).apply()
    }

    /** Who ticked what off, per list, as the link last said. Comes back with every sync, so it isn't stored here. */
    val checkedBy = kotlinx.coroutines.flow.MutableStateFlow<Map<String, Map<String, CheckMark>>>(emptyMap())

    fun setCheckedBy(noteId: String, marks: Map<String, CheckMark>) = checkedBy.update { it + (noteId to marks) }

    val goneItems = app.samlist.data.sync.GoneItems()

    /** Pushes without an answer: they may have arrived all the same */
    val unanswered = java.util.concurrent.ConcurrentHashMap<String, List<Unanswered>>()

    /** [after]: the link's latest version then */
    data class Unanswered(val sent: ShareContent, val after: String?)

    /** What each link last said, also while a sync is still working on it */
    val linkVersions = java.util.concurrent.ConcurrentHashMap<String, List<String>>()

    /** Versions this device put in the person's cloud that the link hasn't heard of yet (list id -> version ids) */
    private val savedToCloud = java.util.concurrent.ConcurrentHashMap<String, List<String>>()

    /**
     * Versions from the cloud that this device's changes started from (oldest first), for a link it hears of later: the
     * latest that link has had is what both sides have in common. Without one, removed items would come back.
     */
    private val startedFrom = java.util.concurrent.ConcurrentHashMap<String, List<ShareContent>>()

    /** Links that don't know (yet) what this device started from, and since when */
    val waitingForStart = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun startsOf(noteId: String, cloudBase: ShareContent?): List<ShareContent> =
        (startedFrom[noteId].orEmpty() + listOfNotNull(cloudBase?.let { ShareSnapshotMerger.shared(it.title, it.rawMarkdown) }))
            .filterIndexed { i, c -> i == 0 || c != startedFrom[noteId]?.getOrNull(i - 1) }
            .takeLast(20)

    fun noteSavedToCloud(noteId: String, title: String, rawMarkdown: String, cloudBase: ShareContent? = null) {
        if (cloudBase != null && getOwnedLink(noteId) == null) startedFrom[noteId] = startsOf(noteId, cloudBase)
        // Also without a link: another device may have made one that this one hears of later
        val id = ShareVersions.id(ShareSnapshotMerger.shared(title, rawMarkdown))
        savedToCloud.merge(noteId, listOf(id)) { old, new -> (old + new).takeLast(20) }
    }

    /** What another device put in the cloud, without what was just removed here and the cloud never had before ([common]) */
    fun withoutRemovedHere(noteId: String, cloud: String, common: String?, mine: String): String =
        goneItems.without(inCloud(noteId), cloud, common, mine)

    /** Own lists as their link brought them, while nothing written here was waiting for the cloud: that is unsaved, but nobody here wrote it */
    private val fromLink = java.util.concurrent.ConcurrentHashMap<String, ShareContent>()

    /** The link made [unsaved] (null: all was saved) into [now] */
    fun noteFromLink(noteId: String, unsaved: ShareContent?, now: ShareContent) {
        if (unsaved == null || fromLink[noteId] == unsaved) fromLink[noteId] = now else fromLink.remove(noteId)
    }

    fun isFromLink(noteId: String, title: String, rawMarkdown: String): Boolean = fromLink[noteId] == ShareContent(title, rawMarkdown)

    fun savedToCloud(noteId: String): List<String> = savedToCloud[noteId].orEmpty()

    /**
     * The versions a new link starts with: [content] and what led up to it in the cloud. Another of your devices can still
     * have one of those, and would otherwise put back for everyone what was removed just before the list was shared.
     */
    fun versionsForNewLink(noteId: String, cloudBase: ShareContent?, content: ShareContent): List<String> {
        val now = ShareVersions.id(content)
        val before = formerVersions[noteId].orEmpty() + startsOf(noteId, cloudBase).map(ShareVersions::id) + savedToCloud(noteId)
        return ShareVersions.with(emptyList(), before.distinct().filter { it != now } + now)
    }

    /** What a list's last link knew. Out of a shared collection and in again, a list has a new link, which has to know it too */
    private val formerVersions = java.util.concurrent.ConcurrentHashMap<String, List<String>>()

    fun rememberVersions(noteId: String) {
        bases[noteId]?.versions?.takeIf { it.isNotEmpty() }?.let { all -> formerVersions[noteId] = all.map { it.substringAfter(':') } }
    }

    fun forgetSavedToCloud(noteId: String, told: List<String>) {
        savedToCloud.computeIfPresent(noteId) { _, ids -> ids.filter { it !in told }.ifEmpty { null } }
    }

    @Synchronized
    fun removeBase(noteId: String) {
        if (noteId !in bases) return
        bases = bases - noteId
        prefs.edit().putString(KEY_BASES, json.encodeToString(bases)).apply()
    }

    private fun loadBases(): Map<String, ShareSyncBase> {
        val raw = prefs.getString(KEY_BASES, null) ?: return emptyMap()
        return runCatching { json.decodeFromString<Map<String, ShareSyncBase>>(raw) }.getOrDefault(emptyMap())
    }

    private val _ownedLinks = MutableStateFlow(loadOwnedLinks())
    val ownedLinks: StateFlow<Map<String, OwnedShareLink>> = _ownedLinks.asStateFlow()

    private val _joinedLinks = MutableStateFlow(loadJoinedLinks())
    val joinedLinks: StateFlow<Map<String, JoinedShareLink>> = _joinedLinks.asStateFlow()

    fun getOwnedLink(noteId: String): OwnedShareLink? = _ownedLinks.value[noteId]

    fun getJoinedLink(noteId: String): JoinedShareLink? = _joinedLinks.value[noteId]

    fun getShareUrlForNote(noteId: String): String? =
        _ownedLinks.value[noteId]?.let { buildShareLinkUrl(it.roomId, it.key) }

    @Synchronized
    fun saveOwnedLink(link: OwnedShareLink) {
        val next = _ownedLinks.value + (link.noteId to link)
        _ownedLinks.value = next
        prefs.edit().putString(KEY_OWNED, json.encodeToString(next)).apply()
    }

    @Synchronized
    fun removeOwnedLink(noteId: String) {
        val next = _ownedLinks.value - noteId
        _ownedLinks.value = next
        prefs.edit().putString(KEY_OWNED, json.encodeToString(next)).apply()
    }

    @Synchronized
    fun saveJoinedLink(link: JoinedShareLink) {
        val next = _joinedLinks.value + (link.noteId to link)
        _joinedLinks.value = next
        prefs.edit().putString(KEY_JOINED, json.encodeToString(next)).apply()
    }

    @Synchronized
    fun markJoinedRevoked(noteId: String) {
        val existing = _joinedLinks.value[noteId] ?: return
        // Not a user change: keep changedAt so a later revoke/leave tombstone still wins
        saveJoinedLink(existing.copy(revoked = true))
    }

    /** Everything the records file is about, at one moment */
    data class Links(val owned: Map<String, OwnedShareLink>, val joined: Map<String, JoinedShareLink>, val tombstones: Map<String, Long>)

    @Synchronized
    fun links() = Links(_ownedLinks.value, _joinedLinks.value, getTombstones())

    /**
     * Replaces all records at once (applying the merged cloud record set). False, and nothing done, when a link was made,
     * joined or stopped since [before]: it isn't in [next], and would be gone without anybody noticing.
     */
    @Synchronized
    fun replaceLinks(before: Links, next: Links): Boolean {
        if (links() != before) return false
        _ownedLinks.value = next.owned
        _joinedLinks.value = next.joined
        prefs.edit()
            .putString(KEY_OWNED, json.encodeToString(next.owned))
            .putString(KEY_JOINED, json.encodeToString(next.joined))
            .putString(KEY_TOMBSTONES, json.encodeToString(next.tombstones))
            .apply()
        return true
    }

    /** roomId -> when it was revoked / left on this device (propagated via the cloud records file). */
    fun getTombstones(): Map<String, Long> {
        val raw = prefs.getString(KEY_TOMBSTONES, null) ?: return emptyMap()
        return runCatching { json.decodeFromString<Map<String, Long>>(raw) }.getOrDefault(emptyMap())
    }

    private fun saveTombstones(map: Map<String, Long>) {
        prefs.edit().putString(KEY_TOMBSTONES, json.encodeToString(map)).apply()
    }

    @Synchronized
    fun addTombstone(roomId: String) {
        saveTombstones(getTombstones() + (roomId to System.currentTimeMillis()))
    }

    @Synchronized
    fun forgetTombstones(roomIds: Set<String>) = saveTombstones(getTombstones() - roomIds)

    @Synchronized
    fun removeJoinedLink(noteId: String) {
        val next = _joinedLinks.value - noteId
        _joinedLinks.value = next
        prefs.edit().putString(KEY_JOINED, json.encodeToString(next)).apply()
    }

    private fun loadOwnedLinks(): Map<String, OwnedShareLink> {
        val raw = prefs.getString(KEY_OWNED, null) ?: return emptyMap()
        return runCatching { json.decodeFromString<Map<String, OwnedShareLink>>(raw) }.getOrDefault(emptyMap())
    }

    private fun loadJoinedLinks(): Map<String, JoinedShareLink> {
        val raw = prefs.getString(KEY_JOINED, null) ?: return emptyMap()
        return runCatching { json.decodeFromString<Map<String, JoinedShareLink>>(raw) }.getOrDefault(emptyMap())
    }

    /** A new relay room holding [payload]: its id, key and owner token (the caller keeps them). */
    data class CreatedRoom(val roomId: String, val key: String, val ownerToken: String, val version: Int, val updatedAt: Long)

    suspend fun createRoom(payload: ShareSnapshotPayload): Result<CreatedRoom> = withContext(Dispatchers.IO) {
        runCatching {
            val roomId = randomBase64Url(18)
            val key = randomBase64Url(32)
            val ownerToken = randomBase64Url(32)
            val (iv, ct) = encryptSnapshot(key, payload)

            val body = buildJsonObject {
                put("iv", iv)
                put("ct", ct)
                put("updatedAt", payload.updatedAt)
            }.toString().toRequestBody(JSON_MEDIA)

            val req = Request.Builder()
                .url("$SYNC_HTTP_BASE/share/$roomId")
                .header("X-Owner-Token", ownerToken)
                .header("X-Write-Token", deriveWriteToken(key))
                .post(body)
                .build()

            val respText = httpClient.newCall(req).execute().use { res ->
                val text = res.body.string().orEmpty()
                if (!res.isSuccessful) {
                    throw IllegalStateException("Could not create share link (HTTP ${res.code}): ${text.take(120)}")
                }
                text
            }
            val parsed = runCatching { json.decodeFromString<ShareRoomWriteDto>(respText) }
                .getOrDefault(ShareRoomWriteDto(1, payload.updatedAt))
            CreatedRoom(roomId, key, ownerToken, parsed.version, parsed.updatedAt.takeIf { it > 0 } ?: payload.updatedAt)
        }
    }

    /** Stops a link. Offline or relay trouble: remembered and stopped at the next sync, so it never quietly lives on. */
    suspend fun deleteRoom(roomId: String, ownerToken: String): Boolean = withContext(Dispatchers.IO) {
        if (ownerToken.isEmpty()) return@withContext false // only the device that made the link can stop it
        queueRevoke(roomId, ownerToken)
        if (runCatching { beforeStop?.invoke(roomId) }.getOrNull() == false) return@withContext false
        runCatching {
            val req = Request.Builder()
                .url("$SYNC_HTTP_BASE/share/$roomId")
                .header("X-Owner-Token", ownerToken)
                .delete()
                .build()
            httpClient.newCall(req).execute().use { res ->
                if (res.code < 500 && res.code != 429 && res.code != 408) savePendingRevokes { it - roomId }
                res.isSuccessful || res.code == 404
            }
        }.getOrDefault(false)
    }

    /** Runs right before a link is really stopped, which can be long after the list let go of it (no connection). False: not now */
    @Volatile var beforeStop: (suspend (String) -> Boolean)? = null

    /** What is needed to look at a link once more before it stops for real. [taken]: whether this content is in the list already */
    @Serializable
    data class LastLook(val noteId: String, val key: String, val title: String, val rawMarkdown: String, val taken: Boolean = true)

    @Synchronized
    fun changeLastLooks(change: (Map<String, LastLook>) -> Map<String, LastLook> = { it }): Map<String, LastLook> {
        val before = prefs.getString(KEY_LAST_LOOKS, null)
            ?.let { raw -> runCatching { json.decodeFromString<Map<String, LastLook>>(raw) }.getOrNull() }
            .orEmpty()
        val next = change(before)
        if (next != before) prefs.edit().putString(KEY_LAST_LOOKS, json.encodeToString(next)).apply()
        return next
    }

    /** A link to stop once [flushRevokes] runs (e.g. after a shared collection has let go of the list) */
    fun queueRevoke(roomId: String, ownerToken: String) {
        if (ownerToken.isNotEmpty()) savePendingRevokes { it + (roomId to ownerToken) }
    }

    suspend fun flushRevokes() {
        for ((roomId, ownerToken) in pendingRevokes()) deleteRoom(roomId, ownerToken)
    }

    /** Links to stop that the relay hasn't confirmed yet: roomId -> owner token */
    private fun pendingRevokes(): Map<String, String> =
        prefs.getString(KEY_PENDING_REVOKES, null)
            ?.let { raw -> runCatching { json.decodeFromString<Map<String, String>>(raw) }.getOrNull() }
            .orEmpty()

    @Synchronized
    private fun savePendingRevokes(change: (Map<String, String>) -> Map<String, String>) {
        prefs.edit().putString(KEY_PENDING_REVOKES, json.encodeToString(change(pendingRevokes()))).apply()
    }

    // Lists whose link was stopped as they moved into a shared collection: noteId -> old room, until the collection has
    // told its people that the new link replaces it
    private fun replacedRooms(): Map<String, String> =
        prefs.getString(KEY_REPLACED, null)
            ?.let { raw -> runCatching { json.decodeFromString<Map<String, String>>(raw) }.getOrNull() }
            .orEmpty()

    fun replacedRoom(noteId: String): String? = replacedRooms()[noteId]

    @Synchronized
    fun saveReplacedRoom(noteId: String, roomId: String) {
        prefs.edit().putString(KEY_REPLACED, json.encodeToString(replacedRooms() + (noteId to roomId))).apply()
    }

    @Synchronized
    fun forgetReplacedRooms(told: Set<String>) {
        val rooms = replacedRooms()
        if (rooms.values.none { it in told }) return
        prefs.edit().putString(KEY_REPLACED, json.encodeToString(rooms.filterValues { it !in told })).apply()
    }

    // Lists whose link was stopped by another of your devices, which most likely took the list out of its shared
    // collection: that news and the move itself come a little later, and a new link would put the list back for everyone
    private val stoppedElsewhere = ConcurrentHashMap<String, String>()

    fun stoppedRoom(noteId: String): String? = stoppedElsewhere[noteId]

    fun saveStoppedRoom(noteId: String, roomId: String) {
        stoppedElsewhere[noteId] = roomId
    }

    @Serializable
    private data class MovedHere(val room: String, val at: Long)

    private fun movedHere(key: String): Map<String, MovedHere> =
        prefs.getString(key, null)
            ?.let { raw -> runCatching { json.decodeFromString<Map<String, MovedHere>>(raw) }.getOrNull() }
            .orEmpty()

    /**
     * When you took the list out of this shared collection here (0: not that we know). Another of your devices may have
     * put it in the index with a link of its own before that: such an entry is not a list that was just added.
     */
    fun takenOutAt(noteId: String, collectionRoom: String): Long =
        movedHere(KEY_TAKEN_OUT_HERE)[noteId]?.takeIf { it.room == collectionRoom }?.at ?: 0L

    /** When you put the list in this shared collection here (0: not that we know): what was said about it before is old news */
    fun putInAt(noteId: String, collectionRoom: String): Long =
        movedHere(KEY_PUT_IN_HERE)[noteId]?.takeIf { it.room == collectionRoom }?.at ?: 0L

    /** You moved the list, from and to these shared collections (null: not a shared one) */
    @Synchronized
    fun saveMovedHere(noteId: String, fromRoom: String?, toRoom: String?) {
        val now = System.currentTimeMillis()
        val edit = prefs.edit()
        for ((key, room) in listOf(KEY_TAKEN_OUT_HERE to fromRoom, KEY_PUT_IN_HERE to toRoom)) {
            val before = movedHere(key)
            if (room == null && noteId !in before) continue
            edit.putString(key, json.encodeToString(if (room == null) before - noteId else before + (noteId to MovedHere(room, now))))
        }
        edit.apply()
    }

    /** You moved the list yourself, so where it is now is what counts */
    fun forgetStoppedRoom(noteId: String) {
        stoppedElsewhere.remove(noteId)
    }

    suspend fun createShareRoom(
        noteId: String,
        payload: ShareSnapshotPayload,
        driveFileId: String? = null
    ): Result<Pair<OwnedShareLink, String>> = withContext(NonCancellable) { // to its end: a link nobody here knows of can't be stopped
        createRoom(payload).map { room ->
            val link = OwnedShareLink(
                noteId = noteId,
                roomId = room.roomId,
                key = room.key,
                ownerToken = room.ownerToken,
                version = room.version,
                updatedAt = room.updatedAt,
                changedAt = System.currentTimeMillis(),
                driveFileId = driveFileId
            )
            saveOwnedLink(link)
            link to buildShareLinkUrl(room.roomId, room.key)
        }
    }

    suspend fun fetchSnapshot(roomId: String, key: String): ShareFetchResult = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url("$SYNC_HTTP_BASE/share/$roomId")
                .get()
                .build()
            httpClient.newCall(req).execute().use { res ->
                if (res.code == 404) return@withContext ShareFetchResult.Revoked
                val text = res.body.string().orEmpty()
                if (!res.isSuccessful) {
                    return@withContext ShareFetchResult.Error("HTTP ${res.code}")
                }
                val dto = json.decodeFromString<ShareRoomGetDto>(text)
                if (dto.iv.isNullOrBlank() || dto.ct.isNullOrBlank()) {
                    return@withContext ShareFetchResult.Error("Malformed encrypted snapshot")
                }
                val snapshot = decryptSnapshot(key, dto.iv, dto.ct)
                ShareFetchResult.Ok(
                    snapshot = snapshot,
                    version = dto.version,
                    updatedAt = dto.updatedAt.takeIf { it > 0 } ?: snapshot.updatedAt
                )
            }
        } catch (e: Exception) {
            ShareFetchResult.Error(e.message ?: "Could not decrypt shared list")
        }
    }

    suspend fun pushSnapshot(
        roomId: String,
        key: String,
        payload: ShareSnapshotPayload,
        baseVersion: Int? = null
    ): SharePushResult = withContext(Dispatchers.IO) {
        try {
            val (iv, ct) = encryptSnapshot(key, payload)
            val body = buildJsonObject {
                put("iv", iv)
                put("ct", ct)
                put("updatedAt", payload.updatedAt)
                put("clientId", clientId)
                put("by", payload.updatedBy)
                if (baseVersion != null) put("baseVersion", baseVersion)
            }.toString().toRequestBody(JSON_MEDIA)

            val req = Request.Builder()
                .url("$SYNC_HTTP_BASE/share/$roomId")
                .header("X-Write-Token", deriveWriteToken(key))
                .put(body)
                .build()

            httpClient.newCall(req).execute().use { res ->
                if (res.code == 404) return@withContext SharePushResult.Revoked
                val text = res.body.string().orEmpty()
                if (res.code == 409) {
                    val current = runCatching { json.decodeFromString<ShareRoomWriteDto>(text).version }.getOrDefault(0)
                    return@withContext SharePushResult.Conflict(current)
                }
                if (!res.isSuccessful) return@withContext SharePushResult.Error("HTTP ${res.code}")
                val dto = runCatching { json.decodeFromString<ShareRoomWriteDto>(text) }
                    .getOrDefault(ShareRoomWriteDto(1, payload.updatedAt))
                SharePushResult.Ok(dto.version, dto.updatedAt.takeIf { it > 0 } ?: payload.updatedAt)
            }
        } catch (e: Exception) {
            SharePushResult.Error(e.message ?: "Push failed")
        }
    }

    companion object {
        /** Under which [goneItems] keeps what was removed from a list, whether or not it has a link */
        fun inCloud(noteId: String) = "cloud:$noteId"

        private val SYNC_HTTP_BASE: String = app.samlist.BuildConfig.SYNC_URL
        /** WebSocket base of the relay (`wss://…`, or `ws://…` for a local http relay). */
        val SYNC_WS_BASE: String = SYNC_HTTP_BASE.replaceFirst(Regex("^http"), "ws")
        private const val PREFS_NAME = "samlist_share_links"
        private const val KEY_CLIENT_ID = "client_id"
        private const val KEY_OWNED = "owned_links_v1"
        private const val KEY_JOINED = "joined_links_v1"
        private const val KEY_BASES = "sync_bases_v1"
        private const val KEY_TOMBSTONES = "tombstones_v1"
        private const val KEY_LAST_LOOKS = "last_looks_v1"
        private const val KEY_PENDING_REVOKES = "pending_revokes_v1"
        private const val KEY_REPLACED = "replaced_links_v1"
        private const val KEY_TAKEN_OUT_HERE = "taken_out_here_v1"
        private const val KEY_PUT_IN_HERE = "put_in_here_v1"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private val LINK_REGEX = Regex("""/s/([A-Za-z0-9_-]{16,64})#([A-Za-z0-9_-]{32,128})""")
        private val cryptoJson = Json { ignoreUnknownKeys = true }

        /** Local note-id prefix for lists joined via link; these live only in the relay, never in the user's cloud. */
        const val JOINED_NOTE_ID_PREFIX = "slink_"

        fun isJoinedNoteId(noteId: String): Boolean = noteId.startsWith(JOINED_NOTE_ID_PREFIX)

        fun parseShareLinkUrl(raw: String): ParsedShareLink? {
            val match = LINK_REGEX.find(raw.trim()) ?: return null
            return ParsedShareLink(match.groupValues[1], match.groupValues[2])
        }

        fun buildShareLinkUrl(roomId: String, key: String): String =
            "https://samlist.app/s/$roomId#$key"

        /** Must match Web: base64url(SHA-256("samlist-share-write:" + key)). */
        fun deriveWriteToken(keyB64Url: String): String {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
                .digest("samlist-share-write:$keyB64Url".toByteArray(Charsets.UTF_8))
            return encodeBase64Url(digest)
        }

        fun encryptSnapshot(keyB64Url: String, payload: ShareSnapshotPayload): Pair<String, String> {
            val keyBytes = decodeBase64Url(keyB64Url)
            val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
            val plaintext = cryptoJson.encodeToString(payload).toByteArray(Charsets.UTF_8)
            val ct = cipher.doFinal(plaintext)
            return encodeBase64(iv) to encodeBase64(ct)
        }

        fun decryptSnapshot(keyB64Url: String, ivB64: String, ctB64: String): ShareSnapshotPayload {
            val keyBytes = decodeBase64Url(keyB64Url)
            val iv = decodeBase64(ivB64)
            val ct = decodeBase64(ctB64)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
            val plain = cipher.doFinal(ct).toString(Charsets.UTF_8)
            return cryptoJson.decodeFromString(plain)
        }

        private fun randomBase64Url(byteLen: Int): String {
            val buf = ByteArray(byteLen).also { SecureRandom().nextBytes(it) }
            return encodeBase64Url(buf)
        }

        private fun encodeBase64(bytes: ByteArray): String =
            java.util.Base64.getEncoder().encodeToString(bytes)

        private fun decodeBase64(str: String): ByteArray =
            java.util.Base64.getDecoder().decode(str)

        private fun encodeBase64Url(bytes: ByteArray): String =
            java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

        private fun decodeBase64Url(str: String): ByteArray =
            java.util.Base64.getUrlDecoder().decode(str)
    }
}
