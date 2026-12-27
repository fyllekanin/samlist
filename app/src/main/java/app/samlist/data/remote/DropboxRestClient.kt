package app.samlist.data.remote

import app.samlist.util.quietly
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.ConcurrentHashMap

@Serializable
private data class DbxUserDto(
    val email: String? = null,
    val name: DbxNameDto? = null
)

@Serializable
private data class DbxNameDto(
    @SerialName("display_name") val displayName: String? = null
)

@Serializable
private data class DbxSharingInfoDto(
    @SerialName("read_only") val readOnly: Boolean? = null,
    @SerialName("parent_shared_folder_id") val parentSharedFolderId: String? = null,
    @SerialName("shared_folder_id") val sharedFolderId: String? = null
)

@Serializable
private data class DbxEntryDto(
    @SerialName(".tag") val tag: String = "",
    val id: String = "",
    val name: String = "",
    @SerialName("path_lower") val pathLower: String? = null,
    @SerialName("path_display") val pathDisplay: String? = null,
    @SerialName("server_modified") val serverModified: String? = null,
    @SerialName("content_hash") val contentHash: String? = null,
    val rev: String? = null,
    @SerialName("sharing_info") val sharingInfo: DbxSharingInfoDto? = null
)

@Serializable
private data class DbxListResponseDto(
    val entries: List<DbxEntryDto> = emptyList(),
    val cursor: String = "",
    @SerialName("has_more") val hasMore: Boolean = false
)

@Serializable
private data class DbxMetadataWrapperDto(
    val metadata: DbxEntryDto? = null
)

@Serializable
private data class DbxShareFolderRespDto(
    @SerialName("shared_folder_id") val sharedFolderId: String? = null
)

/**
 * Dropbox API v2 implementation of [DriveRemoteClient] so [DriveSyncEngine] syncs
 * notes, collections, conflicts, and sharing seamlessly against `/Samlist` in Dropbox.
 */
class DropboxRestClient(
    private val httpClient: OkHttpClient
) : DriveRemoteClient {

    private val json = Json { ignoreUnknownKeys = true }
    private val pathById = ConcurrentHashMap<String, String>()

    override fun clearRootFolderCache() {
        pathById.clear()
    }

    override suspend fun getOrCreateSamlistRootFolder(accessToken: String): String = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("path", ROOT_PATH)
            put("autorename", false)
        }.toString().toRequestBody(JSON_MEDIA)
        val req = Request.Builder()
            .url("$DBX_API/files/create_folder_v2")
            .header("Authorization", "Bearer $accessToken")
            .post(body)
            .build()
        httpClient.newCall(req).execute().use { res ->
            if (!res.isSuccessful && res.code != 409) {
                throw DriveApiException(res.code, "Dropbox folder init failed (HTTP ${res.code})")
            }
        }
        ROOT_PATH
    }

    override suspend fun getAboutUser(accessToken: String): DriveUserDto? = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("$DBX_API/users/get_current_account")
            .header("Authorization", "Bearer $accessToken")
            .post("".toRequestBody(null))
            .build()
        val body = executeForString(req)
        val dto = json.decodeFromString<DbxUserDto>(body)
        DriveUserDto(displayName = dto.name?.displayName ?: "Dropbox User", emailAddress = dto.email)
    }

    override suspend fun listSamlistCollections(accessToken: String): List<DriveFileDto> = withContext(Dispatchers.IO) {
        getOrCreateSamlistRootFolder(accessToken)
        listRecursive(accessToken).filter { entry ->
            val lower = entry.pathLower.orEmpty()
            entry.tag == "folder" &&
                lower.startsWith("${ROOT_PATH.lowercase()}/") &&
                !lower.removePrefix("${ROOT_PATH.lowercase()}/").contains("/")
        }.map { entry ->
            entry.pathDisplay?.let { pathById[entry.id] = it }
            entry.toDriveFileDto(mimeType = DriveRestClient.FOLDER_MIME_TYPE)
        }
    }

    override suspend fun listSamlistFiles(accessToken: String): List<DriveFileDto> = withContext(Dispatchers.IO) {
        getOrCreateSamlistRootFolder(accessToken)
        val all = listRecursive(accessToken)
        val folderPathToId = all
            .filter { it.tag == "folder" && !it.pathLower.isNullOrBlank() }
            .associate { it.pathLower!! to it.id }
        all.filter { it.tag == "file" && it.name.endsWith(".md", ignoreCase = true) }.map { entry ->
            entry.pathDisplay?.let { pathById[entry.id] = it }
            val parentDir = entry.pathLower?.substringBeforeLast("/", "").orEmpty()
            val parentId = folderPathToId[parentDir]
            entry.toDriveFileDto(
                mimeType = "text/markdown",
                parents = listOfNotNull(parentId)
            )
        }
    }

    override suspend fun createCollectionFolder(
        accessToken: String,
        collectionId: String,
        title: String,
        colorKey: String
    ): DriveFileDto = withContext(Dispatchers.IO) {
        getOrCreateSamlistRootFolder(accessToken)
        val path = "$ROOT_PATH/${CloudFileNames.fromTitle(title.ifBlank { "Collection" })}"
        val body = buildJsonObject {
            put("path", path)
            put("autorename", true)
        }.toString().toRequestBody(JSON_MEDIA)
        val req = Request.Builder()
            .url("$DBX_API/files/create_folder_v2")
            .header("Authorization", "Bearer $accessToken")
            .post(body)
            .build()
        val resp = json.decodeFromString<DbxMetadataWrapperDto>(executeForString(req)).metadata
            ?: throw DriveApiException(500, "Empty Dropbox folder response")
        resp.pathDisplay?.let { pathById[resp.id] = it }
        resp.toDriveFileDto(mimeType = DriveRestClient.FOLDER_MIME_TYPE)
    }

    override suspend fun updateCollectionFolder(
        accessToken: String,
        folderId: String,
        title: String,
        colorKey: String
    ): DriveFileDto = withContext(Dispatchers.IO) {
        val meta = fetchEntry(accessToken, folderId) ?: throw DriveApiException(404, "Dropbox folder not found")
        val targetPath = "$ROOT_PATH/${CloudFileNames.fromTitle(title.ifBlank { "Collection" })}"
        val moved = meta.pathDisplay?.takeIf { it.isNotBlank() }?.let { renamePath(accessToken, it, targetPath) } ?: meta
        moved.pathDisplay?.let { pathById[moved.id] = it }
        moved.toDriveFileDto(mimeType = DriveRestClient.FOLDER_MIME_TYPE)
    }

    override suspend fun getFileMetadata(accessToken: String, fileId: String): DriveFileDto? = withContext(Dispatchers.IO) {
        val entry = fetchEntry(accessToken, fileId) ?: return@withContext null
        entry.pathDisplay?.let { pathById[entry.id] = it }
        entry.toDriveFileDto(
            mimeType = if (entry.tag == "folder") DriveRestClient.FOLDER_MIME_TYPE else "text/markdown"
        )
    }

    override suspend fun downloadFileContent(accessToken: String, fileId: String): String = withContext(Dispatchers.IO) {
        val arg = apiArg(buildJsonObject { put("path", fileId) })
        val req = Request.Builder()
            .url("$DBX_CONTENT/files/download")
            .header("Authorization", "Bearer $accessToken")
            .header("Dropbox-API-Arg", arg)
            .post("".toRequestBody(null))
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
        getOrCreateSamlistRootFolder(accessToken)
        val parentPath = parentFolderId?.let { pathById[it] ?: fetchEntry(accessToken, it)?.pathDisplay } ?: ROOT_PATH
        val fileName = "${CloudFileNames.fromTitle(title.ifBlank { "Untitled Note" })}.md"
        // A new list never replaces a file that already has its name: Dropbox then picks "Name (1).md"
        val uploaded = uploadContent(accessToken, "$parentPath/$fileName", rawMarkdown, isNew = true)
        uploaded.pathDisplay?.let { pathById[uploaded.id] = it }
        uploaded.toDriveFileDto(mimeType = "text/markdown", parents = listOfNotNull(parentFolderId))
    }

    override suspend fun updateMarkdownFile(
        accessToken: String,
        fileId: String,
        title: String,
        rawMarkdown: String,
        expectedChecksum: String?
    ): DriveFileDto = withContext(Dispatchers.IO) {
        val existing = fetchEntry(accessToken, fileId)
        val currentPath = existing?.pathDisplay ?: throw DriveApiException(404, "Dropbox file not found")
        if (expectedChecksum != null && existing.contentHash != null && existing.contentHash != expectedChecksum) {
            throw DriveApiException(409, "Changed on another device")
        }
        val parentDir = currentPath.substringBeforeLast("/", ROOT_PATH)
        val desiredPath = "$parentDir/${CloudFileNames.fromTitle(title.ifBlank { "Untitled Note" })}.md"
        // "Name (1).md" is what Dropbox called a second list named "Name": leave it while "Name.md" is taken
        val isNumbered = currentPath.replace(NUMBERED_NAME, ".md").equals(desiredPath, ignoreCase = true)
        val renamed = renamePath(accessToken, currentPath, desiredPath, autorename = !isNumbered)
        // By id, not path: the list may have been moved meanwhile (here or on another device), and writing to the old
        // path would leave a second file there. And only over the version checked above: another device can save at the
        // same moment, and its edits must not be replaced unseen
        val rev = (renamed?.rev ?: existing.rev).takeIf { expectedChecksum != null }
        val uploaded = try {
            uploadContent(accessToken, existing.id, rawMarkdown, replacesRev = rev)
        } catch (e: DriveApiException) {
            // Deleted just now. (409 also stands for other refusals, such as a full Dropbox)
            val gone = e.statusCode == 409 && "not_found" in e.message.orEmpty()
            throw if (gone) DriveApiException(404, "Dropbox file not found") else e
        }
        uploaded.pathDisplay?.let { pathById[uploaded.id] = it }
        uploaded.toDriveFileDto(mimeType = "text/markdown")
    }

    override suspend fun moveFileParents(
        accessToken: String,
        fileId: String,
        addParentId: String?,
        removeParentId: String?,
        targetCollectionId: String?
    ) = withContext(Dispatchers.IO) {
        val meta = fetchEntry(accessToken, fileId) ?: return@withContext
        val fromPath = meta.pathDisplay ?: return@withContext
        val targetDir = addParentId?.let { pathById[it] ?: fetchEntry(accessToken, it)?.pathDisplay } ?: ROOT_PATH
        val toPath = "$targetDir/${meta.name}"
        if (!meta.pathLower.equals(toPath, ignoreCase = true)) {
            val moved = movePath(accessToken, fromPath, toPath) ?: throw DriveApiException(409, "Dropbox could not move the list")
            moved.pathDisplay?.let { pathById[moved.id] = it }
        }
    }

    override suspend fun shareFileWithEmail(accessToken: String, fileId: String, email: String) =
        shareFileWithEmail(accessToken, fileId, email, "writer")

    override suspend fun shareFileWithEmail(
        accessToken: String,
        fileId: String,
        email: String,
        role: String
    ) = withContext(Dispatchers.IO) {
        val meta = fetchEntry(accessToken, fileId) ?: throw DriveApiException(404, "Item not found on Dropbox")
        val accessLevel = if (role == "reader") "viewer" else "editor"
        if (meta.tag == "folder") {
            var sharedId = meta.sharingInfo?.sharedFolderId
            if (sharedId.isNullOrBlank()) {
                val shareBody = buildJsonObject { put("path", meta.pathDisplay.orEmpty()) }.toString().toRequestBody(JSON_MEDIA)
                val shareReq = Request.Builder()
                    .url("$DBX_API/sharing/share_folder")
                    .header("Authorization", "Bearer $accessToken")
                    .post(shareBody)
                    .build()
                sharedId = json.decodeFromString<DbxShareFolderRespDto>(executeForString(shareReq)).sharedFolderId
            }
            if (sharedId.isNullOrBlank()) throw DriveApiException(500, "Dropbox folder sharing is still initializing.")
            val addBody = buildJsonObject {
                put("shared_folder_id", sharedId)
                put("members", buildJsonArray {
                    add(buildJsonObject {
                        put("member", buildJsonObject { put(".tag", "email"); put("email", email) })
                        put("access_level", buildJsonObject { put(".tag", accessLevel) })
                    })
                })
            }.toString().toRequestBody(JSON_MEDIA)
            executeForString(
                Request.Builder()
                    .url("$DBX_API/sharing/add_folder_member")
                    .header("Authorization", "Bearer $accessToken")
                    .post(addBody)
                    .build()
            )
        } else {
            val addBody = buildJsonObject {
                put("file", fileId)
                put("members", buildJsonArray {
                    add(buildJsonObject { put(".tag", "email"); put("email", email) })
                })
                put("access_level", buildJsonObject { put(".tag", accessLevel) })
            }.toString().toRequestBody(JSON_MEDIA)
            executeForString(
                Request.Builder()
                    .url("$DBX_API/sharing/add_file_member")
                    .header("Authorization", "Bearer $accessToken")
                    .post(addBody)
                    .build()
            )
        }
        Unit
    }

    override suspend fun revokeEmailAccess(accessToken: String, fileId: String, email: String) = withContext(Dispatchers.IO) {
        val meta = fetchEntry(accessToken, fileId) ?: return@withContext
        if (meta.tag == "folder" && !meta.sharingInfo?.sharedFolderId.isNullOrBlank()) {
            val body = buildJsonObject {
                put("shared_folder_id", meta.sharingInfo.sharedFolderId)
                put("member", buildJsonObject { put(".tag", "email"); put("email", email) })
                put("leave_a_copy", false)
            }.toString().toRequestBody(JSON_MEDIA)
            quietly {
                executeForString(
                    Request.Builder()
                        .url("$DBX_API/sharing/remove_folder_member")
                        .header("Authorization", "Bearer $accessToken")
                        .post(body)
                        .build()
                )
            }
        } else {
            val body = buildJsonObject {
                put("file", fileId)
                put("member", buildJsonObject { put(".tag", "email"); put("email", email) })
            }.toString().toRequestBody(JSON_MEDIA)
            quietly {
                executeForString(
                    Request.Builder()
                        .url("$DBX_API/sharing/remove_file_member_2")
                        .header("Authorization", "Bearer $accessToken")
                        .post(body)
                        .build()
                )
            }
        }
        Unit
    }

    override suspend fun trashFile(accessToken: String, fileId: String) = withContext(Dispatchers.IO) {
        // Always its current path: a remembered one may belong to another file by now
        val path = fetchEntry(accessToken, fileId)?.pathDisplay ?: return@withContext
        val body = buildJsonObject { put("path", path) }.toString().toRequestBody(JSON_MEDIA)
        try {
            executeForString(
                Request.Builder()
                    .url("$DBX_API/files/delete_v2")
                    .header("Authorization", "Bearer $accessToken")
                    .post(body)
                    .build()
            )
        } catch (e: DriveApiException) {
            if (!e.isNotFound()) throw e
        }
        pathById.remove(fileId)
        Unit
    }

    private fun listRecursive(accessToken: String): List<DbxEntryDto> {
        val out = mutableListOf<DbxEntryDto>()
        val body = buildJsonObject {
            put("path", ROOT_PATH)
            put("recursive", true)
            put("include_deleted", false)
        }.toString().toRequestBody(JSON_MEDIA)
        val firstReq = Request.Builder()
            .url("$DBX_API/files/list_folder")
            .header("Authorization", "Bearer $accessToken")
            .post(body)
            .build()
        var page = json.decodeFromString<DbxListResponseDto>(executeForString(firstReq))
        out += page.entries
        while (page.hasMore && page.cursor.isNotBlank()) {
            val contBody = buildJsonObject { put("cursor", page.cursor) }.toString().toRequestBody(JSON_MEDIA)
            val contReq = Request.Builder()
                .url("$DBX_API/files/list_folder/continue")
                .header("Authorization", "Bearer $accessToken")
                .post(contBody)
                .build()
            page = json.decodeFromString<DbxListResponseDto>(executeForString(contReq))
            out += page.entries
        }
        return out
    }

    /** The entry, or null when it doesn't exist. Anything else (offline, rate limit, …) throws: it says nothing about the file. */
    private fun fetchEntry(accessToken: String, pathOrId: String): DbxEntryDto? {
        val body = buildJsonObject { put("path", pathOrId) }.toString().toRequestBody(JSON_MEDIA)
        val req = Request.Builder()
            .url("$DBX_API/files/get_metadata")
            .header("Authorization", "Bearer $accessToken")
            .post(body)
            .build()
        return try {
            json.decodeFromString<DbxEntryDto>(executeForString(req))
        } catch (e: DriveApiException) {
            if (e.isNotFound()) null else throw e
        }
    }

    override suspend fun readSidecarFile(accessToken: String, name: String): String? = withContext(Dispatchers.IO) {
        val arg = apiArg(buildJsonObject { put("path", "$ROOT_PATH/$name") })
        val req = Request.Builder()
            .url("$DBX_CONTENT/files/download")
            .header("Authorization", "Bearer $accessToken")
            .header("Dropbox-API-Arg", arg)
            .post(ByteArray(0).toRequestBody(null))
            .build()
        httpClient.newCall(req).execute().use { res ->
            if (res.code == 409) return@withContext null // path/not_found
            val text = res.body.string().orEmpty()
            if (!res.isSuccessful) throw DriveApiException(res.code, "Dropbox HTTP ${res.code}: ${text.take(200)}")
            text
        }
    }

    override suspend fun writeSidecarFile(accessToken: String, name: String, content: String) = withContext(Dispatchers.IO) {
        getOrCreateSamlistRootFolder(accessToken)
        uploadContent(accessToken, "$ROOT_PATH/$name", content)
        Unit
    }

    private fun uploadContent(accessToken: String, path: String, content: String, isNew: Boolean = false, replacesRev: String? = null): DbxEntryDto {
        val arg = apiArg(buildJsonObject {
            put("path", path)
            if (replacesRev != null) put("mode", buildJsonObject { put(".tag", "update"); put("update", replacesRev) })
            else put("mode", if (isNew) "add" else "overwrite")
            put("autorename", isNew)
            put("mute", false)
        })
        val req = Request.Builder()
            .url("$DBX_CONTENT/files/upload")
            .header("Authorization", "Bearer $accessToken")
            .header("Dropbox-API-Arg", arg)
            .post(content.toByteArray(Charsets.UTF_8).toRequestBody(OCTET_MEDIA))
            .build()
        return json.decodeFromString<DbxEntryDto>(executeForString(req))
    }

    /** Moves or renames unless it already has that name; null when nothing moved (see [movePath]). */
    private fun renamePath(accessToken: String, fromPath: String, toPath: String, autorename: Boolean = true): DbxEntryDto? {
        if (!fromPath.equals(toPath, ignoreCase = true)) return movePath(accessToken, fromPath, toPath, autorename)
        if (fromPath.substringAfterLast('/') == toPath.substringAfterLast('/')) return null
        // Only upper/lower case differs, which Dropbox can't do in one move: go by "Name (1)"
        val extension = if (toPath.endsWith(".md")) ".md" else ""
        val between = movePath(accessToken, fromPath, "${toPath.removeSuffix(extension)} (1)$extension")?.pathDisplay ?: return null
        return movePath(accessToken, between, toPath, autorename = false)
            ?: throw DriveApiException(409, "Dropbox could not rename the list") // retried, which finishes the rename
    }

    /** The moved entry, or null when Dropbox refuses the move (409: name taken, source gone). Other failures throw. */
    private fun movePath(accessToken: String, fromPath: String, toPath: String, autorename: Boolean = true): DbxEntryDto? {
        val body = buildJsonObject {
            put("from_path", fromPath)
            put("to_path", toPath)
            put("autorename", autorename)
        }.toString().toRequestBody(JSON_MEDIA)
        val req = Request.Builder()
            .url("$DBX_API/files/move_v2")
            .header("Authorization", "Bearer $accessToken")
            .post(body)
            .build()
        return try {
            json.decodeFromString<DbxMetadataWrapperDto>(executeForString(req)).metadata
        } catch (e: DriveApiException) {
            if (e.statusCode == 409) null else throw e
        }
    }

    /** Dropbox answers "no such file" with 409 and a `…/not_found/…` summary */
    private fun DriveApiException.isNotFound(): Boolean = statusCode == 409 && message.orEmpty().contains("not_found")

    /** Dropbox-API-Arg must be plain ASCII (HTTP header): "ö" or an emoji in a name goes as \uXXXX */
    private fun apiArg(arg: JsonObject): String = buildString {
        for (c in arg.toString()) {
            if (c.code in 0x20..0x7e) append(c) else append("\\u").append(c.code.toString(16).padStart(4, '0'))
        }
    }

    private fun executeForString(request: Request): String {
        httpClient.newCall(request).execute().use { res ->
            val text = res.body.string().orEmpty()
            if (!res.isSuccessful) {
                throw DriveApiException(res.code, "Dropbox HTTP ${res.code}: ${text.take(200)}")
            }
            return text
        }
    }

    private fun DbxEntryDto.toDriveFileDto(mimeType: String, parents: List<String> = emptyList()): DriveFileDto {
        val isShared = !sharingInfo?.sharedFolderId.isNullOrBlank() || !sharingInfo?.parentSharedFolderId.isNullOrBlank()
        return DriveFileDto(
            id = id,
            name = CloudFileNames.toTitle(name),
            mimeType = mimeType,
            modifiedTime = serverModified,
            md5Checksum = contentHash,
            trashed = false,
            shared = isShared,
            parents = parents,
            capabilities = DriveCapabilitiesDto(canEdit = sharingInfo?.readOnly != true)
        )
    }

    companion object {
        private const val DBX_API = "https://api.dropboxapi.com/2"
        private const val DBX_CONTENT = "https://content.dropboxapi.com/2"
        private const val ROOT_PATH = "/Samlist"
        private val NUMBERED_NAME = Regex(""" \(\d+\)\.md$""", RegexOption.IGNORE_CASE)
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private val OCTET_MEDIA = "application/octet-stream".toMediaType()
    }
}
