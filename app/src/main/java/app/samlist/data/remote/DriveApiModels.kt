package app.samlist.data.remote

import kotlinx.serialization.Serializable

@Serializable
data class DriveAboutResponse(
    val user: DriveUserDto? = null
)

@Serializable
data class DriveUserDto(
    val displayName: String? = null,
    val emailAddress: String? = null
)

@Serializable
data class DriveFilesListResponse(
    val nextPageToken: String? = null,
    val files: List<DriveFileDto> = emptyList()
)

@Serializable
data class DrivePermissionDto(
    val id: String? = null,
    val type: String? = null,
    val role: String? = null,
    val emailAddress: String? = null,
    val displayName: String? = null
)

@Serializable
data class DrivePermissionsListResponse(
    val permissions: List<DrivePermissionDto> = emptyList()
)

@Serializable
data class DriveCapabilitiesDto(
    val canEdit: Boolean = true
)

@Serializable
data class DriveFileDto(
    val id: String,
    val name: String = "",
    val mimeType: String? = null,
    val modifiedTime: String? = null,
    val createdTime: String? = null,
    val md5Checksum: String? = null,
    val ownedByMe: Boolean = true,
    val shared: Boolean = false,
    val trashed: Boolean = false,
    val parents: List<String> = emptyList(),
    val owners: List<DriveUserDto> = emptyList(),
    val permissions: List<DrivePermissionDto> = emptyList(),
    val properties: Map<String, String> = emptyMap(),
    val capabilities: DriveCapabilitiesDto? = null
)

@Serializable
data class DriveFileMetadataRequest(
    val name: String? = null,
    val mimeType: String? = null,
    val parents: List<String>? = null,
    val properties: Map<String, String>? = null,
    val trashed: Boolean? = null
)

@Serializable
data class DriveCreatePermissionRequest(
    val type: String = "user",
    val role: String = "writer",
    val emailAddress: String
)

/**
 * Clean interface for Google Drive REST API v3 operations,
 * enabling unit tests of [app.samlist.data.sync.DriveSyncEngine] without network calls.
 */
interface DriveRemoteClient {
    suspend fun getAboutUser(accessToken: String): DriveUserDto?

    /** App-private JSON file in the Samlist root (never listed as a note). Null if absent. */
    suspend fun readSidecarFile(accessToken: String, name: String): String? = null
    suspend fun writeSidecarFile(accessToken: String, name: String, content: String) = Unit
    fun clearRootFolderCache() = Unit
    suspend fun getOrCreateSamlistRootFolder(accessToken: String): String? = null
    suspend fun listSamlistFiles(accessToken: String): List<DriveFileDto>
    suspend fun listSamlistCollections(accessToken: String): List<DriveFileDto> = emptyList()
    suspend fun createCollectionFolder(
        accessToken: String,
        collectionId: String,
        title: String,
        colorKey: String
    ): DriveFileDto = throw UnsupportedOperationException("Not implemented")
    suspend fun updateCollectionFolder(
        accessToken: String,
        folderId: String,
        title: String,
        colorKey: String
    ): DriveFileDto = throw UnsupportedOperationException("Not implemented")
    suspend fun getFileMetadata(accessToken: String, fileId: String): DriveFileDto?
    suspend fun downloadFileContent(accessToken: String, fileId: String): String
    suspend fun createMarkdownFile(
        accessToken: String,
        noteId: String,
        title: String,
        rawMarkdown: String,
        parentFolderId: String? = null,
        collectionId: String? = null
    ): DriveFileDto
    suspend fun updateMarkdownFile(
        accessToken: String,
        fileId: String,
        title: String,
        rawMarkdown: String,
        /** The version this replaces; if the cloud can tell that it changed since, it refuses with a 409. Null: replace anyway */
        expectedChecksum: String?
    ): DriveFileDto
    suspend fun moveFileParents(
        accessToken: String,
        fileId: String,
        addParentId: String?,
        removeParentId: String?
    ) = Unit
    suspend fun moveFileParents(
        accessToken: String,
        fileId: String,
        addParentId: String?,
        removeParentId: String?,
        targetCollectionId: String?
    ) {
        moveFileParents(accessToken, fileId, addParentId, removeParentId)
    }
    suspend fun shareFileWithEmail(accessToken: String, fileId: String, email: String)
    suspend fun shareFileWithEmail(accessToken: String, fileId: String, email: String, role: String) {
        shareFileWithEmail(accessToken, fileId, email)
    }
    suspend fun revokeEmailAccess(accessToken: String, fileId: String, email: String)
    suspend fun trashFile(accessToken: String, fileId: String)
}
