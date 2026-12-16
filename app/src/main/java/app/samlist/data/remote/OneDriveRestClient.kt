package app.samlist.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder

@Serializable
private data class GraphUserDto(
    val displayName: String? = null,
    val mail: String? = null,
    val userPrincipalName: String? = null
)

@Serializable
private data class GraphHashesDto(
    val quickXorHash: String? = null,
    val sha256Hash: String? = null
)

@Serializable
private data class GraphFileInfoDto(
    val mimeType: String? = null,
    val hashes: GraphHashesDto? = null
)

@Serializable
private data class GraphFolderInfoDto(
    val childCount: Int? = null
)

@Serializable
private data class GraphParentRefDto(
    val id: String? = null,
    val driveId: String? = null
)

@Serializable
private data class GraphSharedDto(
    val scope: String? = null
)

@Serializable
private data class GraphItemDto(
    val id: String = "",
    val name: String = "",
    val eTag: String? = null,
    val cTag: String? = null,
    val lastModifiedDateTime: String? = null,
    val folder: GraphFolderInfoDto? = null,
    val file: GraphFileInfoDto? = null,
    val parentReference: GraphParentRefDto? = null,
    val remoteItem: GraphItemDto? = null,
    val shared: GraphSharedDto? = null
)

@Serializable
private data class GraphListResponseDto(
    val value: List<GraphItemDto> = emptyList(),
    @SerialName("@odata.nextLink") val nextLink: String? = null
)

@Serializable
private data class GraphPermUserDto(val email: String? = null)

@Serializable
private data class GraphPermGrantedDto(val user: GraphPermUserDto? = null)

@Serializable
private data class GraphPermDto(
    val id: String = "",
    val grantedToV2: GraphPermGrantedDto? = null,
    val grantedTo: GraphPermGrantedDto? = null
)

@Serializable
private data class GraphPermListDto(val value: List<GraphPermDto> = emptyList())

/**
 * Microsoft Graph (OneDrive) implementation of [DriveRemoteClient] so [DriveSyncEngine]
 * syncs notes, collections, conflicts, and sharing seamlessly against `/Samlist` in OneDrive.
 */
class OneDriveRestClient(
    private val httpClient: OkHttpClient
) : DriveRemoteClient {

    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var cachedRootFolderId: String? = null

    override fun clearRootFolderCache() {
        cachedRootFolderId = null
    }

    override suspend fun getOrCreateSamlistRootFolder(accessToken: String): String = withContext(Dispatchers.IO) {
        cachedRootFolderId?.let { return@withContext it }
        val checkReq = Request.Builder()
            .url("$GRAPH_BASE/me/drive/root:/$ROOT_FOLDER_NAME")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        httpClient.newCall(checkReq).execute().use { res ->
            if (res.isSuccessful) {
                val item = json.decodeFromString<GraphItemDto>(res.body?.string().orEmpty())
                cachedRootFolderId = item.id
                return@withContext item.id
            }
        }
        val body = buildJsonObject {
            put("name", ROOT_FOLDER_NAME)
            put("folder", buildJsonObject {})
            put("@microsoft.graph.conflictBehavior", "rename")
        }.toString().toRequestBody(JSON_MEDIA)
        val createReq = Request.Builder()
            .url("$GRAPH_BASE/me/drive/root/children")
            .header("Authorization", "Bearer $accessToken")
            .post(body)
            .build()
        val created = json.decodeFromString<GraphItemDto>(executeForString(createReq))
        cachedRootFolderId = created.id
        created.id
    }

    override suspend fun getAboutUser(accessToken: String): DriveUserDto? = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("$GRAPH_BASE/me?\$select=displayName,mail,userPrincipalName")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        val dto = json.decodeFromString<GraphUserDto>(executeForString(req))
        DriveUserDto(
            displayName = dto.displayName ?: "OneDrive User",
            emailAddress = dto.mail ?: dto.userPrincipalName
        )
    }

    override suspend fun listSamlistCollections(accessToken: String): List<DriveFileDto> = withContext(Dispatchers.IO) {
        val rootId = getOrCreateSamlistRootFolder(accessToken)
        listChildren(accessToken, "/me/drive/items/$rootId/children")
            .filter { it.folder != null }
            .map { it.toDriveFileDto(DriveRestClient.FOLDER_MIME_TYPE) }
    }

    override suspend fun listSamlistFiles(accessToken: String): List<DriveFileDto> = withContext(Dispatchers.IO) {
        val rootId = getOrCreateSamlistRootFolder(accessToken)
        val out = mutableListOf<DriveFileDto>()
        val rootChildren = listChildren(accessToken, "/me/drive/items/$rootId/children")
        for (child in rootChildren) {
            if (child.folder != null) {
                val sub = listChildren(accessToken, "/me/drive/items/${child.id}/children")
                sub.filter { it.file != null && it.name.endsWith(".md", ignoreCase = true) }
                    .forEach { out += it.toDriveFileDto("text/markdown", parents = listOf(child.id)) }
            } else if (child.file != null && child.name.endsWith(".md", ignoreCase = true)) {
                out += child.toDriveFileDto("text/markdown")
            }
        }
        // Also discover shared `.md` files in OneDrive
        runCatching {
            val sharedReq = Request.Builder()
                .url("$GRAPH_BASE/me/drive/sharedWithMe")
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()
            val shared = json.decodeFromString<GraphListResponseDto>(executeForString(sharedReq))
            for (entry in shared.value) {
                val remote = entry.remoteItem ?: entry
                if (remote.file != null && remote.name.endsWith(".md", ignoreCase = true)) {
                    val driveId = remote.parentReference?.driveId
                    val storedId = if (!driveId.isNullOrBlank()) "$driveId::${remote.id}" else remote.id
                    if (out.none { it.id == storedId || it.id == remote.id }) {
                        out += remote.toDriveFileDto("text/markdown", overrideId = storedId, isSharedWithMe = true)
                    }
                }
            }
        }
        out
    }

    override suspend fun createCollectionFolder(
        accessToken: String,
        collectionId: String,
        title: String,
        colorKey: String
    ): DriveFileDto = withContext(Dispatchers.IO) {
        val rootId = getOrCreateSamlistRootFolder(accessToken)
        val body = buildJsonObject {
            put("name", sanitizeName(title.ifBlank { "Collection" }))
            put("folder", buildJsonObject {})
            put("@microsoft.graph.conflictBehavior", "rename")
        }.toString().toRequestBody(JSON_MEDIA)
        val req = Request.Builder()
            .url("$GRAPH_BASE/me/drive/items/$rootId/children")
            .header("Authorization", "Bearer $accessToken")
            .post(body)
            .build()
        json.decodeFromString<GraphItemDto>(executeForString(req)).toDriveFileDto(DriveRestClient.FOLDER_MIME_TYPE)
    }

    override suspend fun updateCollectionFolder(
        accessToken: String,
        folderId: String,
        title: String,
        colorKey: String
    ): DriveFileDto = withContext(Dispatchers.IO) {
        val body = buildJsonObject { put("name", sanitizeName(title.ifBlank { "Collection" })) }.toString().toRequestBody(JSON_MEDIA)
        val req = Request.Builder()
            .url("$GRAPH_BASE/me/drive/items/$folderId")
            .header("Authorization", "Bearer $accessToken")
            .patch(body)
            .build()
        json.decodeFromString<GraphItemDto>(executeForString(req)).toDriveFileDto(DriveRestClient.FOLDER_MIME_TYPE)
    }

    override suspend fun getFileMetadata(accessToken: String, fileId: String): DriveFileDto? = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(itemBaseUrl(fileId))
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        try {
            val item = json.decodeFromString<GraphItemDto>(executeForString(req))
            item.toDriveFileDto(
                mimeType = if (item.folder != null) DriveRestClient.FOLDER_MIME_TYPE else "text/markdown",
                overrideId = fileId
            )
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun downloadFileContent(accessToken: String, fileId: String): String = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("${itemBaseUrl(fileId)}/content")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        executeForString(req)
    }

    override suspend fun createMarkdownFile(
        accessToken: String,
        noteId: String,
        title: String,
        rawMarkdown: String,
        parentFolderId: String?,
        collectionId: String?
    ): DriveFileDto = withContext(Dispatchers.IO) {
        val parentId = parentFolderId ?: getOrCreateSamlistRootFolder(accessToken)
        val encodedName = URLEncoder.encode("${sanitizeName(title.ifBlank { "Untitled Note" })}.md", "UTF-8").replace("+", "%20")
        val req = Request.Builder()
            .url("$GRAPH_BASE/me/drive/items/$parentId:/$encodedName:/content")
            .header("Authorization", "Bearer $accessToken")
            .put(rawMarkdown.toByteArray(Charsets.UTF_8).toRequestBody(TEXT_MEDIA))
            .build()
        json.decodeFromString<GraphItemDto>(executeForString(req))
            .toDriveFileDto("text/markdown", parents = listOfNotNull(parentFolderId))
    }

    override suspend fun updateMarkdownFile(
        accessToken: String,
        fileId: String,
        title: String,
        rawMarkdown: String
    ): DriveFileDto = withContext(Dispatchers.IO) {
        val baseUrl = itemBaseUrl(fileId)
        val fileName = "${sanitizeName(title.ifBlank { "Untitled Note" })}.md"
        runCatching {
            val renameBody = buildJsonObject { put("name", fileName) }.toString().toRequestBody(JSON_MEDIA)
            executeForString(
                Request.Builder()
                    .url(baseUrl)
                    .header("Authorization", "Bearer $accessToken")
                    .patch(renameBody)
                    .build()
            )
        }
        val putReq = Request.Builder()
            .url("$baseUrl/content")
            .header("Authorization", "Bearer $accessToken")
            .put(rawMarkdown.toByteArray(Charsets.UTF_8).toRequestBody(TEXT_MEDIA))
            .build()
        json.decodeFromString<GraphItemDto>(executeForString(putReq))
            .toDriveFileDto("text/markdown", overrideId = fileId)
    }

    override suspend fun moveFileParents(
        accessToken: String,
        fileId: String,
        addParentId: String?,
        removeParentId: String?,
        targetCollectionId: String?
    ) = withContext(Dispatchers.IO) {
        if (fileId.contains("::")) return@withContext
        val targetParentId = addParentId ?: getOrCreateSamlistRootFolder(accessToken)
        val body = buildJsonObject {
            put("parentReference", buildJsonObject { put("id", targetParentId) })
        }.toString().toRequestBody(JSON_MEDIA)
        executeForString(
            Request.Builder()
                .url("$GRAPH_BASE/me/drive/items/$fileId")
                .header("Authorization", "Bearer $accessToken")
                .patch(body)
                .build()
        )
        Unit
    }

    override suspend fun shareFileWithEmail(accessToken: String, fileId: String, email: String) =
        shareFileWithEmail(accessToken, fileId, email, "writer")

    override suspend fun shareFileWithEmail(
        accessToken: String,
        fileId: String,
        email: String,
        role: String
    ) = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("requireSignIn", true)
            put("sendInvitation", true)
            put("roles", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(if (role == "reader") "read" else "write")) })
            put("recipients", buildJsonArray { add(buildJsonObject { put("email", email) }) })
            put("message", "Shared via Samlist")
        }.toString().toRequestBody(JSON_MEDIA)
        executeForString(
            Request.Builder()
                .url("${itemBaseUrl(fileId)}/invite")
                .header("Authorization", "Bearer $accessToken")
                .post(body)
                .build()
        )
        Unit
    }

    override suspend fun revokeEmailAccess(accessToken: String, fileId: String, email: String) = withContext(Dispatchers.IO) {
        val baseUrl = itemBaseUrl(fileId)
        val listReq = Request.Builder()
            .url("$baseUrl/permissions")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        val perms = runCatching { json.decodeFromString<GraphPermListDto>(executeForString(listReq)).value }.getOrDefault(emptyList())
        val target = perms.firstOrNull { p ->
            val addr = p.grantedToV2?.user?.email ?: p.grantedTo?.user?.email ?: ""
            addr.equals(email, ignoreCase = true)
        }
        if (target != null) {
            runCatching {
                executeForString(
                    Request.Builder()
                        .url("$baseUrl/permissions/${target.id}")
                        .header("Authorization", "Bearer $accessToken")
                        .delete()
                        .build()
                )
            }
        }
        Unit
    }

    override suspend fun trashFile(accessToken: String, fileId: String) = withContext(Dispatchers.IO) {
        if (fileId.contains("::")) return@withContext
        runCatching {
            executeForString(
                Request.Builder()
                    .url("$GRAPH_BASE/me/drive/items/$fileId")
                    .header("Authorization", "Bearer $accessToken")
                    .delete()
                    .build()
            )
        }
        Unit
    }

    private fun itemBaseUrl(storedId: String): String {
        val idx = storedId.indexOf("::")
        return if (idx > 0) {
            val driveId = storedId.substring(0, idx)
            val itemId = storedId.substring(idx + 2)
            "$GRAPH_BASE/drives/$driveId/items/$itemId"
        } else {
            "$GRAPH_BASE/me/drive/items/$storedId"
        }
    }

    private fun listChildren(accessToken: String, relativePath: String): List<GraphItemDto> {
        val out = mutableListOf<GraphItemDto>()
        var nextUrl: String? = "$GRAPH_BASE$relativePath?\$top=200"
        while (!nextUrl.isNullOrBlank()) {
            val req = Request.Builder()
                .url(nextUrl)
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()
            val page = json.decodeFromString<GraphListResponseDto>(executeForString(req))
            out += page.value
            nextUrl = page.nextLink
        }
        return out
    }

    private fun executeForString(request: Request): String {
        httpClient.newCall(request).execute().use { res ->
            val text = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                throw DriveApiException(res.code, "OneDrive HTTP ${res.code}: ${text.take(200)}")
            }
            return text
        }
    }

    private fun GraphItemDto.toDriveFileDto(
        mimeType: String,
        parents: List<String> = emptyList(),
        overrideId: String? = null,
        isSharedWithMe: Boolean = false
    ): DriveFileDto {
        val hash = file?.hashes?.quickXorHash ?: file?.hashes?.sha256Hash ?: cTag ?: eTag
        return DriveFileDto(
            id = overrideId ?: id,
            name = name,
            mimeType = mimeType,
            modifiedTime = lastModifiedDateTime,
            md5Checksum = hash,
            trashed = false,
            shared = isSharedWithMe || shared != null,
            parents = parents,
            capabilities = DriveCapabilitiesDto(canEdit = true)
        )
    }

    private fun sanitizeName(name: String): String {
        return name.trim().replace(Regex("""[/\\:*?"<>|]"""), "-").take(80).ifBlank { "Untitled" }
    }

    companion object {
        private const val GRAPH_BASE = "https://graph.microsoft.com/v1.0"
        private const val ROOT_FOLDER_NAME = "Samlist"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private val TEXT_MEDIA = "text/plain; charset=utf-8".toMediaType()
    }
}
