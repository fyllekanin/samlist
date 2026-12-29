package app.samlist.data.remote

import app.samlist.util.quietly
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class DriveApiException(val statusCode: Int, message: String) : IOException(message) {
    /** Google also answers 403 for "too many requests" and "storage full": that says nothing about permissions */
    private val isRateLimit = statusCode == 403 && Regex("rate ?limit|usageLimits", RegexOption.IGNORE_CASE).containsMatchIn(message)
    private val isQuota = statusCode == 403 && message.contains("quota", ignoreCase = true)

    /** Worth trying again (server trouble, too many requests), as opposed to a refusal */
    val isTemporary: Boolean = statusCode == 408 || statusCode == 429 || statusCode >= 500 || isRateLimit
    val isPermissionDenied: Boolean = statusCode == 403 && !isRateLimit && !isQuota
}

/**
 * Lightweight OkHttp client for Google Drive REST API v3.
 * Stores each Samlist note as an individual `.md` file tagged with `properties.samlist_app = "true"`
 * so both personal and individually shared files are discovered cleanly without folders.
 */
class DriveRestClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
) : DriveRemoteClient {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    @Volatile
    private var cachedRootFolderId: String? = null

    override fun clearRootFolderCache() {
        cachedRootFolderId = null
    }

    override suspend fun getOrCreateSamlistRootFolder(accessToken: String): String = withContext(Dispatchers.IO) {
        cachedRootFolderId?.let { cached ->
            val existing = getFileMetadata(accessToken, cached)
            if (existing != null && !existing.trashed) {
                return@withContext cached
            }
            cachedRootFolderId = null
        }

        val found = listFilesByQuery(
            accessToken = accessToken,
            query = "mimeType = '$FOLDER_MIME_TYPE' and properties has { key='$PROP_ROOT_KEY' and value='$PROP_APP_VALUE' } and trashed = false"
        ).firstOrNull()
        if (found != null) {
            cachedRootFolderId = found.id
            return@withContext found.id
        }

        val metadata = DriveFileMetadataRequest(
            name = SAMLIST_ROOT_FOLDER_NAME,
            mimeType = FOLDER_MIME_TYPE,
            properties = mapOf(PROP_ROOT_KEY to PROP_APP_VALUE)
        )
        val url = "$DRIVE_BASE_URL/files".toHttpUrl().newBuilder()
            .addQueryParameter("fields", FILE_FIELDS)
            .build()
        val responseBody = executeForString(
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $accessToken")
                .post(json.encodeToString(metadata).toRequestBody(JSON_MEDIA_TYPE))
                .build()
        )
        val created = json.decodeFromString<DriveFileDto>(responseBody)
        cachedRootFolderId = created.id
        created.id
    }

    override suspend fun getAboutUser(accessToken: String): DriveUserDto? = withContext(Dispatchers.IO) {
        val url = "$DRIVE_BASE_URL/about".toHttpUrl().newBuilder()
            .addQueryParameter("fields", "user(displayName,emailAddress)")
            .build()
        val body = executeForString(
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()
        )
        json.decodeFromString<DriveAboutResponse>(body).user
    }

    override suspend fun listSamlistFiles(accessToken: String): List<DriveFileDto> = withContext(Dispatchers.IO) {
        listFilesByQuery(
            accessToken = accessToken,
            query = "properties has { key='$PROP_APP_KEY' and value='$PROP_APP_VALUE' } and trashed = false"
        )
    }

    override suspend fun listSamlistCollections(accessToken: String): List<DriveFileDto> = withContext(Dispatchers.IO) {
        listFilesByQuery(
            accessToken = accessToken,
            query = "mimeType = '$FOLDER_MIME_TYPE' and properties has { key='$PROP_COLLECTION_KEY' and value='$PROP_APP_VALUE' } and trashed = false"
        )
    }

    private fun listFilesByQuery(accessToken: String, query: String): List<DriveFileDto> {
        val results = mutableListOf<DriveFileDto>()
        var pageToken: String? = null

        do {
            val urlBuilder = "$DRIVE_BASE_URL/files".toHttpUrl().newBuilder()
                .addQueryParameter("q", query)
                .addQueryParameter("spaces", "drive")
                .addQueryParameter("pageSize", "100")
                .addQueryParameter("fields", "nextPageToken,files($FILE_FIELDS)")

            if (!pageToken.isNullOrBlank()) {
                urlBuilder.addQueryParameter("pageToken", pageToken)
            }

            val body = executeForString(
                Request.Builder()
                    .url(urlBuilder.build())
                    .header("Authorization", "Bearer $accessToken")
                    .get()
                    .build()
            )
            val page = json.decodeFromString<DriveFilesListResponse>(body)
            results += page.files
            pageToken = page.nextPageToken
        } while (!pageToken.isNullOrBlank())

        return results
    }

    override suspend fun createCollectionFolder(
        accessToken: String,
        collectionId: String,
        title: String,
        colorKey: String
    ): DriveFileDto = withContext(Dispatchers.IO) {
        val rootFolderId = getOrCreateSamlistRootFolder(accessToken)
        val metadata = DriveFileMetadataRequest(
            name = title.trim().ifBlank { "Untitled Collection" },
            mimeType = FOLDER_MIME_TYPE,
            parents = listOf(rootFolderId),
            properties = mapOf(
                PROP_COLLECTION_KEY to PROP_APP_VALUE,
                PROP_COLLECTION_ID_KEY to collectionId,
                PROP_COLOR_KEY to colorKey
            )
        )
        val url = "$DRIVE_BASE_URL/files".toHttpUrl().newBuilder()
            .addQueryParameter("fields", FILE_FIELDS)
            .build()
        val responseBody = executeForString(
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $accessToken")
                .post(json.encodeToString(metadata).toRequestBody(JSON_MEDIA_TYPE))
                .build()
        )
        json.decodeFromString<DriveFileDto>(responseBody)
    }

    override suspend fun updateCollectionFolder(
        accessToken: String,
        folderId: String,
        title: String,
        colorKey: String
    ): DriveFileDto = withContext(Dispatchers.IO) {
        val metadata = DriveFileMetadataRequest(
            name = title.trim().ifBlank { "Untitled Collection" },
            properties = mapOf(
                PROP_COLOR_KEY to colorKey
            )
        )
        val url = "$DRIVE_BASE_URL/files/$folderId".toHttpUrl().newBuilder()
            .addQueryParameter("fields", FILE_FIELDS)
            .build()
        val responseBody = executeForString(
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $accessToken")
                .patch(json.encodeToString(metadata).toRequestBody(JSON_MEDIA_TYPE))
                .build()
        )
        json.decodeFromString<DriveFileDto>(responseBody)
    }

    override suspend fun getFileMetadata(accessToken: String, fileId: String): DriveFileDto? =
        withContext(Dispatchers.IO) {
            val url = "$DRIVE_BASE_URL/files/$fileId".toHttpUrl().newBuilder()
                .addQueryParameter("fields", FILE_FIELDS)
                .build()
            try {
                val body = executeForString(
                    Request.Builder()
                        .url(url)
                        .header("Authorization", "Bearer $accessToken")
                        .get()
                        .build()
                )
                json.decodeFromString<DriveFileDto>(body)
            } catch (e: DriveApiException) {
                if (e.statusCode == 404) null else throw e
            }
        }

    override suspend fun downloadFileContent(accessToken: String, fileId: String): String =
        withContext(Dispatchers.IO) {
            val url = "$DRIVE_BASE_URL/files/$fileId".toHttpUrl().newBuilder()
                .addQueryParameter("alt", "media")
                .build()
            executeForString(
                Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $accessToken")
                    .get()
                    .build()
            )
        }

    override suspend fun createMarkdownFile(
        accessToken: String,
        noteId: String,
        title: String,
        rawMarkdown: String,
        parentFolderId: String?,
        collectionId: String?
    ): DriveFileDto = withContext(Dispatchers.IO) {
        val props = buildMap {
            put(PROP_APP_KEY, PROP_APP_VALUE)
            put(PROP_NOTE_ID_KEY, noteId)
            if (!collectionId.isNullOrBlank()) {
                put(PROP_COLLECTION_ID_KEY, collectionId)
            }
        }
        val resolvedParentId = parentFolderId?.takeIf { it.isNotBlank() }
            ?: getOrCreateSamlistRootFolder(accessToken)
        val metadata = DriveFileMetadataRequest(
            name = toMarkdownFilename(title),
            mimeType = "text/markdown",
            parents = listOf(resolvedParentId),
            properties = props
        )
        val url = "$DRIVE_UPLOAD_URL/files".toHttpUrl().newBuilder()
            .addQueryParameter("uploadType", "multipart")
            .addQueryParameter("fields", FILE_FIELDS)
            .build()

        val body = buildMultipartRelatedBody(
            metadataJson = json.encodeToString(metadata),
            markdownContent = rawMarkdown
        )
        val responseBody = executeForString(
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $accessToken")
                .post(body)
                .build()
        )
        json.decodeFromString<DriveFileDto>(responseBody)
    }

    override suspend fun moveFileParents(
        accessToken: String,
        fileId: String,
        addParentId: String?,
        removeParentId: String?
    ) = moveFileParents(accessToken, fileId, addParentId, removeParentId, null)

    override suspend fun moveFileParents(
        accessToken: String,
        fileId: String,
        addParentId: String?,
        removeParentId: String?,
        targetCollectionId: String?
    ) = withContext(Dispatchers.IO) {
        // Must be known: Drive refuses a second parent, so the move has to name the one it leaves
        val currentMeta = getFileMetadata(accessToken, fileId)
        val actualRemoveParents = currentMeta?.parents
            ?.filter { it != addParentId }
            ?.takeIf { it.isNotEmpty() }
            ?.joinToString(",")
            ?: removeParentId?.takeIf { it.isNotBlank() && it != addParentId }

        val urlBuilder = "$DRIVE_BASE_URL/files/$fileId".toHttpUrl().newBuilder()
            .addQueryParameter("fields", "id,parents,properties")
        if (!addParentId.isNullOrBlank() && (currentMeta == null || addParentId !in currentMeta.parents)) {
            urlBuilder.addQueryParameter("addParents", addParentId)
        }
        if (!actualRemoveParents.isNullOrBlank()) {
            urlBuilder.addQueryParameter("removeParents", actualRemoveParents)
        }
        val bodyJson = buildJsonObject {
            put(
                "properties",
                buildJsonObject {
                    put(
                        PROP_COLLECTION_ID_KEY,
                        if (targetCollectionId.isNullOrBlank()) JsonNull else JsonPrimitive(targetCollectionId)
                    )
                }
            )
        }.toString()
        executeForString(
            Request.Builder()
                .url(urlBuilder.build())
                .header("Authorization", "Bearer $accessToken")
                .patch(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
                .build()
        )
        Unit
    }

    override suspend fun updateMarkdownFile(
        accessToken: String,
        fileId: String,
        title: String,
        rawMarkdown: String,
        expectedChecksum: String? // Drive can't check it while saving: see DriveSyncEngine.restoreOverwritten
    ): DriveFileDto = withContext(Dispatchers.IO) {
        val metadata = DriveFileMetadataRequest(
            name = toMarkdownFilename(title),
            mimeType = "text/markdown"
        )
        val url = "$DRIVE_UPLOAD_URL/files/$fileId".toHttpUrl().newBuilder()
            .addQueryParameter("uploadType", "multipart")
            .addQueryParameter("fields", FILE_FIELDS)
            .build()

        val body = buildMultipartRelatedBody(
            metadataJson = json.encodeToString(metadata),
            markdownContent = rawMarkdown
        )
        val responseBody = executeForString(
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $accessToken")
                .patch(body)
                .build()
        )
        json.decodeFromString<DriveFileDto>(responseBody)
    }

    override suspend fun shareFileWithEmail(accessToken: String, fileId: String, email: String) =
        shareFileWithEmail(accessToken, fileId, email, "writer")

    override suspend fun shareFileWithEmail(accessToken: String, fileId: String, email: String, role: String) =
        withContext(Dispatchers.IO) {
            val safeRole = if (role == "reader") "reader" else "writer"
            val url = "$DRIVE_BASE_URL/files/$fileId/permissions".toHttpUrl().newBuilder()
                .addQueryParameter("sendNotificationEmail", "true")
                .build()
            val payload = json.encodeToString(
                DriveCreatePermissionRequest(
                    type = "user",
                    role = safeRole,
                    emailAddress = email.trim()
                )
            )
            executeForString(
                Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $accessToken")
                    .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                    .build()
            )
            Unit
        }

    override suspend fun revokeEmailAccess(accessToken: String, fileId: String, email: String) =
        withContext(Dispatchers.IO) {
            val listUrl = "$DRIVE_BASE_URL/files/$fileId/permissions".toHttpUrl().newBuilder()
                .addQueryParameter("fields", "permissions(id,emailAddress,role)")
                .build()
            val listBody = executeForString(
                Request.Builder()
                    .url(listUrl)
                    .header("Authorization", "Bearer $accessToken")
                    .get()
                    .build()
            )
            val permissions = json.decodeFromString<DrivePermissionsListResponse>(listBody).permissions
            val targetPermission = permissions.firstOrNull {
                it.emailAddress.equals(email.trim(), ignoreCase = true) && it.role != "owner"
            } ?: return@withContext

            val permId = targetPermission.id ?: return@withContext
            val deleteUrl = "$DRIVE_BASE_URL/files/$fileId/permissions/$permId".toHttpUrl()
            executeForString(
                Request.Builder()
                    .url(deleteUrl)
                    .header("Authorization", "Bearer $accessToken")
                    .delete()
                    .build()
            )
            Unit
        }

    override suspend fun trashFile(accessToken: String, fileId: String) = withContext(Dispatchers.IO) {
        try {
            val deleted = trash(accessToken, fileId)
            quietly { trashTwins(accessToken, json.decodeFromString<DriveFileDto>(deleted)) }
        } catch (e: DriveApiException) {
            // Already deleted, unshared, or not owner (403 on shared_with_me)
            if (e.statusCode != 404 && !e.isPermissionDenied) throw e
        }
        Unit
    }

    private fun trash(accessToken: String, fileId: String): String = executeForString(
        Request.Builder()
            .url("$DRIVE_BASE_URL/files/$fileId".toHttpUrl().newBuilder().addQueryParameter("fields", TWIN_FIELDS).build())
            .header("Authorization", "Bearer $accessToken")
            .patch(json.encodeToString(DriveFileMetadataRequest(trashed = true)).toRequestBody(JSON_MEDIA_TYPE))
            .build()
    )

    /**
     * Versions up to 1.11.0 could upload a new list twice, seconds apart. Only the newest of the two is shown, so the
     * other goes along when the list is deleted, or it would show up in its place.
     */
    private fun trashTwins(accessToken: String, deleted: DriveFileDto) {
        val noteId = deleted.properties[PROP_NOTE_ID_KEY] ?: return
        if (deleted.mimeType == FOLDER_MIME_TYPE) return
        val query = "properties has { key='$PROP_NOTE_ID_KEY' and value='$noteId' } and 'me' in owners and trashed = false"
        for (twin in listFilesByQuery(accessToken, query)) {
            if (twin.id == deleted.id || twin.mimeType == FOLDER_MIME_TYPE) continue
            val created = listOf(twin, deleted).map { file -> file.createdTime?.let { Instant.parse(it).toEpochMilli() } ?: return }
            if (abs(created[0] - created[1]) <= TWIN_MS) trash(accessToken, twin.id) // else a copy made in Drive
        }
    }

    private fun findSidecarFileId(accessToken: String, name: String): String? {
        val query = "name = '$name' and properties has { key='$PROP_SIDECAR_KEY' and value='true' } " +
            "and 'me' in owners and trashed = false"
        val url = "$DRIVE_BASE_URL/files".toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("spaces", "drive")
            .addQueryParameter("pageSize", "1")
            .addQueryParameter("fields", "files(id)")
            .build()
        val text = executeForString(
            Request.Builder().url(url).header("Authorization", "Bearer $accessToken").get().build()
        )
        return json.parseToJsonElement(text).jsonObject["files"]?.jsonArray?.firstOrNull()
            ?.jsonObject?.get("id")?.jsonPrimitive?.contentOrNull
    }

    override suspend fun readSidecarFile(accessToken: String, name: String): String? = withContext(Dispatchers.IO) {
        val id = findSidecarFileId(accessToken, name) ?: return@withContext null
        val url = "$DRIVE_BASE_URL/files/$id".toHttpUrl().newBuilder().addQueryParameter("alt", "media").build()
        executeForString(Request.Builder().url(url).header("Authorization", "Bearer $accessToken").get().build())
    }

    override suspend fun writeSidecarFile(accessToken: String, name: String, content: String) = withContext(Dispatchers.IO) {
        val id = findSidecarFileId(accessToken, name)
        if (id != null) {
            val url = "$DRIVE_UPLOAD_URL/files/$id".toHttpUrl().newBuilder()
                .addQueryParameter("uploadType", "media")
                .build()
            executeForString(
                Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $accessToken")
                    .patch(content.toRequestBody("application/json; charset=UTF-8".toMediaType()))
                    .build()
            )
        } else {
            val rootId = getOrCreateSamlistRootFolder(accessToken)
            val metadata = buildJsonObject {
                put("name", JsonPrimitive(name))
                put("mimeType", JsonPrimitive("application/json"))
                if (!rootId.isNullOrBlank()) put("parents", JsonArray(listOf(JsonPrimitive(rootId))))
                put("properties", buildJsonObject { put(PROP_SIDECAR_KEY, JsonPrimitive("true")) })
            }
            val url = "$DRIVE_UPLOAD_URL/files".toHttpUrl().newBuilder()
                .addQueryParameter("uploadType", "multipart")
                .addQueryParameter("fields", "id")
                .build()
            executeForString(
                Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $accessToken")
                    .post(buildMultipartRelatedBody(metadata.toString(), content))
                    .build()
            )
        }
        Unit
    }

    private fun buildMultipartRelatedBody(
        metadataJson: String,
        markdownContent: String
    ): okhttp3.RequestBody {
        val boundary = "samlist_boundary_${UUID.randomUUID()}"
        val payload = buildString {
            append("--").append(boundary).append("\r\n")
            append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
            append(metadataJson).append("\r\n")
            append("--").append(boundary).append("\r\n")
            append("Content-Type: text/markdown; charset=UTF-8\r\n\r\n")
            append(markdownContent).append("\r\n")
            append("--").append(boundary).append("--")
        }
        return payload.toRequestBody("multipart/related; boundary=$boundary".toMediaType())
    }

    private fun executeForString(request: Request): String {
        var attempt = 0
        while (true) {
            attempt++
            httpClient.newCall(request).execute().use { response ->
                val responseText = response.body.string().orEmpty()
                if (response.isSuccessful) {
                    return responseText
                }
                val error = DriveApiException(response.code, "Google Drive HTTP ${response.code}: ${responseText.take(500)}")
                if (error.isTemporary && attempt < 3) {
                    val retryAfterSec = response.header("Retry-After")?.toLongOrNull()
                    val sleepMs = if (retryAfterSec != null && retryAfterSec in 1L..10L) {
                        retryAfterSec * 1000L
                    } else {
                        500L * attempt
                    }
                    try {
                        Thread.sleep(sleepMs)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        throw error
                    }
                } else {
                    throw error
                }
            }
        }
    }

    companion object {
        const val SAMLIST_ROOT_FOLDER_NAME = "Samlist"
        const val PROP_ROOT_KEY = "samlist_root"
        const val PROP_APP_KEY = "samlist_app"
        const val PROP_SIDECAR_KEY = "samlist_sidecar"
        const val PROP_APP_VALUE = "true"
        const val PROP_NOTE_ID_KEY = "samlist_note_id"
        const val PROP_COLLECTION_KEY = "samlist_collection"
        const val PROP_COLLECTION_ID_KEY = "samlist_collection_id"
        const val PROP_COLOR_KEY = "samlist_color"
        const val FOLDER_MIME_TYPE = "application/vnd.google-apps.folder"

        private const val DRIVE_BASE_URL = "https://www.googleapis.com/drive/v3"
        private const val DRIVE_UPLOAD_URL = "https://www.googleapis.com/upload/drive/v3"
        private const val TWIN_FIELDS = "id,mimeType,createdTime,properties"
        private const val TWIN_MS = 10 * 60_000L
        private const val FILE_FIELDS =
            "id,name,mimeType,modifiedTime,createdTime,md5Checksum,ownedByMe,shared,trashed,parents,owners(displayName,emailAddress),permissions(id,emailAddress,displayName,role,type),properties,capabilities(canEdit)"

        private val JSON_MEDIA_TYPE = "application/json; charset=UTF-8".toMediaType()

        fun toMarkdownFilename(title: String): String {
            return "${title.trim().ifBlank { "Untitled Note" }}.md" // Drive allows any character in a name
        }

        /** The title of a list from its file's name. A list without one is saved as "Untitled Note": that is no title. */
        fun stripMarkdownExtension(filename: String): String {
            val title = filename.replace(Regex("""\.md$""", RegexOption.IGNORE_CASE), "").trim()
            return if (NO_TITLE.matches(title)) "" else title
        }

        private val NO_TITLE = Regex("""Untitled Note( \(\d+\))?""", RegexOption.IGNORE_CASE)
    }
}
