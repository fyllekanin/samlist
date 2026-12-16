package app.samlist.data.remote

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.Dispatchers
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
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

@Serializable
data class ShareSnapshotPayload(
    val title: String,
    val rawMarkdown: String,
    val updatedAt: Long,
    val updatedBy: String
)

@Serializable
data class OwnedShareLink(
    val noteId: String,
    val roomId: String,
    val key: String,
    val ownerToken: String,
    val version: Int = 1,
    val updatedAt: Long = 0L
)

@Serializable
data class JoinedShareLink(
    val noteId: String,
    val roomId: String,
    val key: String,
    val version: Int = 1,
    val updatedAt: Long = 0L,
    val revoked: Boolean = false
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
    data class Error(val message: String) : SharePushResult
}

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
    context: Context,
    private val httpClient: OkHttpClient
) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val clientId: String = prefs.getString(KEY_CLIENT_ID, null)
        ?: UUID.randomUUID().toString().also { prefs.edit().putString(KEY_CLIENT_ID, it).apply() }

    private val _ownedLinks = MutableStateFlow(loadOwnedLinks())
    val ownedLinks: StateFlow<Map<String, OwnedShareLink>> = _ownedLinks.asStateFlow()

    private val _joinedLinks = MutableStateFlow(loadJoinedLinks())
    val joinedLinks: StateFlow<Map<String, JoinedShareLink>> = _joinedLinks.asStateFlow()

    fun getOwnedLink(noteId: String): OwnedShareLink? = _ownedLinks.value[noteId]

    fun getJoinedLink(noteId: String): JoinedShareLink? = _joinedLinks.value[noteId]

    fun getShareUrlForNote(noteId: String): String? =
        _ownedLinks.value[noteId]?.let { buildShareLinkUrl(it.roomId, it.key) }

    fun saveOwnedLink(link: OwnedShareLink) {
        val next = _ownedLinks.value + (link.noteId to link)
        _ownedLinks.value = next
        prefs.edit().putString(KEY_OWNED, json.encodeToString(next)).apply()
    }

    fun removeOwnedLink(noteId: String) {
        val next = _ownedLinks.value - noteId
        _ownedLinks.value = next
        prefs.edit().putString(KEY_OWNED, json.encodeToString(next)).apply()
    }

    fun saveJoinedLink(link: JoinedShareLink) {
        val next = _joinedLinks.value + (link.noteId to link)
        _joinedLinks.value = next
        prefs.edit().putString(KEY_JOINED, json.encodeToString(next)).apply()
    }

    fun markJoinedRevoked(noteId: String) {
        val existing = _joinedLinks.value[noteId] ?: return
        saveJoinedLink(existing.copy(revoked = true))
    }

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

    suspend fun createShareRoom(
        noteId: String,
        payload: ShareSnapshotPayload
    ): Result<Pair<OwnedShareLink, String>> = withContext(Dispatchers.IO) {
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
                .post(body)
                .build()

            val respText = httpClient.newCall(req).execute().use { res ->
                val text = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    throw IllegalStateException("Could not create share link (HTTP ${res.code}): ${text.take(120)}")
                }
                text
            }
            val parsed = runCatching { json.decodeFromString<ShareRoomWriteDto>(respText) }
                .getOrDefault(ShareRoomWriteDto(1, payload.updatedAt))
            val link = OwnedShareLink(
                noteId = noteId,
                roomId = roomId,
                key = key,
                ownerToken = ownerToken,
                version = parsed.version,
                updatedAt = parsed.updatedAt.takeIf { it > 0 } ?: payload.updatedAt
            )
            saveOwnedLink(link)
            link to buildShareLinkUrl(roomId, key)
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
                val text = res.body?.string().orEmpty()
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
        payload: ShareSnapshotPayload
    ): SharePushResult = withContext(Dispatchers.IO) {
        try {
            val (iv, ct) = encryptSnapshot(key, payload)
            val body = buildJsonObject {
                put("iv", iv)
                put("ct", ct)
                put("updatedAt", payload.updatedAt)
                put("clientId", clientId)
                put("by", payload.updatedBy)
            }.toString().toRequestBody(JSON_MEDIA)

            val req = Request.Builder()
                .url("$SYNC_HTTP_BASE/share/$roomId")
                .put(body)
                .build()

            httpClient.newCall(req).execute().use { res ->
                if (res.code == 404) return@withContext SharePushResult.Revoked
                val text = res.body?.string().orEmpty()
                if (!res.isSuccessful) return@withContext SharePushResult.Error("HTTP ${res.code}")
                val dto = runCatching { json.decodeFromString<ShareRoomWriteDto>(text) }
                    .getOrDefault(ShareRoomWriteDto(1, payload.updatedAt))
                SharePushResult.Ok(dto.version, dto.updatedAt.takeIf { it > 0 } ?: payload.updatedAt)
            }
        } catch (e: Exception) {
            SharePushResult.Error(e.message ?: "Push failed")
        }
    }

    suspend fun revokeShareRoom(noteId: String): Boolean = withContext(Dispatchers.IO) {
        val existing = _ownedLinks.value[noteId] ?: return@withContext true
        val ok = runCatching {
            val req = Request.Builder()
                .url("$SYNC_HTTP_BASE/share/${existing.roomId}")
                .header("X-Owner-Token", existing.ownerToken)
                .delete()
                .build()
            httpClient.newCall(req).execute().use { res ->
                res.isSuccessful || res.code == 404
            }
        }.getOrDefault(false)
        removeOwnedLink(noteId)
        ok
    }

    companion object {
        private const val SYNC_HTTP_BASE = "https://sync.samlist.app"
        private const val PREFS_NAME = "samlist_share_links"
        private const val KEY_CLIENT_ID = "client_id"
        private const val KEY_OWNED = "owned_links_v1"
        private const val KEY_JOINED = "joined_links_v1"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private val LINK_REGEX = Regex("""/s/([A-Za-z0-9_-]{16,64})#([A-Za-z0-9_-]{32,128})""")
        private val cryptoJson = Json { ignoreUnknownKeys = true }

        fun parseShareLinkUrl(raw: String): ParsedShareLink? {
            val match = LINK_REGEX.find(raw.trim()) ?: return null
            return ParsedShareLink(match.groupValues[1], match.groupValues[2])
        }

        fun buildShareLinkUrl(roomId: String, key: String): String =
            "https://samlist.app/s/$roomId#$key"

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
