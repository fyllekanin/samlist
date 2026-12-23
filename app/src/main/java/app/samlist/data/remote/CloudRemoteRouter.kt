package app.samlist.data.remote

/**
 * Delegates all [DriveRemoteClient] operations to the currently active [CloudProvider]
 * (Google Drive or Dropbox).
 */
class CloudRemoteRouter(
    private val googleDrive: DriveRestClient,
    private val dropbox: DropboxRestClient,
    private val activeProvider: () -> CloudProvider
) : DriveRemoteClient {

    private fun delegate(): DriveRemoteClient = when (activeProvider()) {
        CloudProvider.GOOGLE_DRIVE -> googleDrive
        CloudProvider.DROPBOX -> dropbox
    }

    override suspend fun getAboutUser(accessToken: String): DriveUserDto? =
        delegate().getAboutUser(accessToken)

    override suspend fun readSidecarFile(accessToken: String, name: String): String? =
        delegate().readSidecarFile(accessToken, name)

    override suspend fun writeSidecarFile(accessToken: String, name: String, content: String) =
        delegate().writeSidecarFile(accessToken, name, content)

    override fun clearRootFolderCache() {
        googleDrive.clearRootFolderCache()
        dropbox.clearRootFolderCache()
    }

    override suspend fun getOrCreateSamlistRootFolder(accessToken: String): String? =
        delegate().getOrCreateSamlistRootFolder(accessToken)

    override suspend fun listSamlistFiles(accessToken: String): List<DriveFileDto> =
        delegate().listSamlistFiles(accessToken)

    override suspend fun listSamlistCollections(accessToken: String): List<DriveFileDto> =
        delegate().listSamlistCollections(accessToken)

    override suspend fun createCollectionFolder(
        accessToken: String,
        collectionId: String,
        title: String,
        colorKey: String
    ): DriveFileDto = delegate().createCollectionFolder(accessToken, collectionId, title, colorKey)

    override suspend fun updateCollectionFolder(
        accessToken: String,
        folderId: String,
        title: String,
        colorKey: String
    ): DriveFileDto = delegate().updateCollectionFolder(accessToken, folderId, title, colorKey)

    override suspend fun getFileMetadata(accessToken: String, fileId: String): DriveFileDto? =
        delegate().getFileMetadata(accessToken, fileId)

    override suspend fun downloadFileContent(accessToken: String, fileId: String): String =
        delegate().downloadFileContent(accessToken, fileId)

    override suspend fun createMarkdownFile(
        accessToken: String,
        noteId: String,
        title: String,
        rawMarkdown: String,
        parentFolderId: String?,
        collectionId: String?
    ): DriveFileDto = delegate().createMarkdownFile(
        accessToken, noteId, title, rawMarkdown, parentFolderId, collectionId
    )

    override suspend fun updateMarkdownFile(
        accessToken: String,
        fileId: String,
        title: String,
        rawMarkdown: String,
        expectedChecksum: String?
    ): DriveFileDto = delegate().updateMarkdownFile(accessToken, fileId, title, rawMarkdown, expectedChecksum)

    override suspend fun moveFileParents(
        accessToken: String,
        fileId: String,
        addParentId: String?,
        removeParentId: String?
    ) = delegate().moveFileParents(accessToken, fileId, addParentId, removeParentId)

    override suspend fun moveFileParents(
        accessToken: String,
        fileId: String,
        addParentId: String?,
        removeParentId: String?,
        targetCollectionId: String?
    ) = delegate().moveFileParents(accessToken, fileId, addParentId, removeParentId, targetCollectionId)

    override suspend fun shareFileWithEmail(accessToken: String, fileId: String, email: String) =
        delegate().shareFileWithEmail(accessToken, fileId, email)

    override suspend fun shareFileWithEmail(
        accessToken: String,
        fileId: String,
        email: String,
        role: String
    ) = delegate().shareFileWithEmail(accessToken, fileId, email, role)

    override suspend fun revokeEmailAccess(accessToken: String, fileId: String, email: String) =
        delegate().revokeEmailAccess(accessToken, fileId, email)

    override suspend fun trashFile(accessToken: String, fileId: String) =
        delegate().trashFile(accessToken, fileId)
}
