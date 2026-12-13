package app.samlist.data.sync

import app.samlist.data.local.CollectionDao
import app.samlist.data.local.CollectionEntity
import app.samlist.data.local.NoteDao
import app.samlist.data.local.NoteEntity
import app.samlist.data.markdown.MarkdownNoteParser
import app.samlist.data.model.DriveAccountState
import app.samlist.data.model.NoteCategory
import app.samlist.data.model.NoteColor
import app.samlist.data.model.NoteType
import app.samlist.data.model.ShareDirection
import app.samlist.data.model.SyncStatus
import app.samlist.data.remote.DriveFileDto
import app.samlist.data.remote.DriveRemoteClient
import app.samlist.data.remote.DriveRestClient
import app.samlist.data.remote.DriveSyncGateway
import app.samlist.data.remote.DriveTokenProvider
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.util.UUID

/**
 * Two-way offline-first Google Drive sync engine for individual Markdown (.md) notes
 * and shared Collection folders (`mimeType = application/vnd.google-apps.folder`).
 *
 * Guarantees:
 * - Collections sync first so Drive folder IDs exist before child `.md` notes are uploaded.
 * - Sharing a Collection folder automatically grants Drive access to every existing and future list inside it.
 * - Never silently overwrites remote edits: checks `md5Checksum` before uploading and flags
 *   [SyncStatus.CONFLICT] with the remote markdown preserved in `conflictRemoteMarkdown`.
 * - Never crashes or loses data on manual external edits: delegates to [MarkdownNoteParser].
 */
class DriveSyncEngine(
    private val noteDao: NoteDao,
    private val remoteClient: DriveRemoteClient,
    private val tokenProvider: DriveTokenProvider,
    private val collectionDao: CollectionDao? = null
) : DriveSyncGateway {

    private val syncMutex = Mutex()

    override val accountState: StateFlow<DriveAccountState>
        get() = tokenProvider.accountState

    override suspend fun syncAll(explicitAccessToken: String?): Result<Unit> = syncMutex.withLock {
        val token = explicitAccessToken ?: tokenProvider.getSilentAccessToken()
        if (token.isNullOrBlank()) {
            return Result.failure(IllegalStateException("Google Drive is not connected or needs re-authorization."))
        }

        tokenProvider.markSyncStarted()
        return runCatching {
            val aboutUser = remoteClient.getAboutUser(token)
            val currentUserEmail = aboutUser?.emailAddress?.trim()?.lowercase()
            tokenProvider.updateAccountIdentity(
                email = currentUserEmail,
                displayName = aboutUser?.displayName
            )

            // 1. Sync Collections (Drive folders) FIRST so parent folder IDs are ready for notes
            if (collectionDao != null) {
                syncCollectionsInternal(token, collectionDao, currentUserEmail)
            }

            // Build lookup maps between Drive folder IDs and local collection IDs
            val collectionsSnapshot = collectionDao?.getAllSnapshot()?.filterNot { it.isDeletedLocally }.orEmpty()
            val collectionIdByDriveFolderId = collectionsSnapshot
                .filter { !it.driveFolderId.isNullOrBlank() }
                .associate { it.driveFolderId!! to it.id }
            val driveFolderIdByCollectionId = collectionsSnapshot
                .filter { !it.driveFolderId.isNullOrBlank() }
                .associate { it.id to it.driveFolderId!! }

            // 2. Push locally soft-deleted notes to Google Drive Trash
            val initialSnapshot = noteDao.getAllNotesSnapshot()
            for (entity in initialSnapshot.filter { it.isDeletedLocally }) {
                if (!entity.driveFileId.isNullOrBlank()) {
                    remoteClient.trashFile(token, entity.driveFileId)
                }
                noteDao.deleteById(entity.id)
            }

            // 3. Fetch all Samlist .md files (owned by user + shared with user + inside shared collections)
            val remoteFiles = remoteClient.listSamlistFiles(token)
            val remoteById = remoteFiles.associateBy { it.id }

            // 4. Pull & reconcile remote files into local Room cache
            val activeLocal = noteDao.getAllNotesSnapshot().filterNot { it.isDeletedLocally }
            val localByDriveId = activeLocal
                .filter { !it.driveFileId.isNullOrBlank() }
                .associateBy { it.driveFileId!! }
            val localByNoteId = activeLocal.associateBy { it.id }

            for (remote in remoteFiles) {
                val propNoteId = remote.properties[DriveRestClient.PROP_NOTE_ID_KEY]
                val existingLocal = localByDriveId[remote.id]
                    ?: propNoteId?.let { localByNoteId[it] }

                val resolvedCollectionId = remote.parents
                    .firstNotNullOfOrNull { parentId -> collectionIdByDriveFolderId[parentId] }
                    ?: remote.properties[DriveRestClient.PROP_COLLECTION_ID_KEY]
                        ?.takeIf { id -> collectionsSnapshot.any { it.id == id } }

                reconcileRemoteFile(
                    token = token,
                    remote = remote,
                    existingLocal = existingLocal,
                    resolvedCollectionId = resolvedCollectionId,
                    currentUserEmail = currentUserEmail
                )
            }

            // Remove local notes whose remote file was trashed/unshared (only if no unsynced local edits)
            for (local in activeLocal) {
                val driveId = local.driveFileId ?: continue
                if (driveId !in remoteById && local.syncStatus == SyncStatus.SYNCED.name) {
                    noteDao.deleteById(local.id)
                }
            }

            // 5. Push local notes that need uploading
            val postPullLocal = noteDao.getAllNotesSnapshot().filterNot { it.isDeletedLocally }
            for (local in postPullLocal) {
                val needsPush = local.driveFileId == null ||
                    local.syncStatus == SyncStatus.PENDING_UPLOAD.name ||
                    local.syncStatus == SyncStatus.LOCAL_ONLY.name

                if (!needsPush) continue
                if (local.syncStatus == SyncStatus.CONFLICT.name || local.syncStatus == SyncStatus.FORMAT_ERROR.name) {
                    continue
                }

                val parentFolderId = local.collectionId?.let { driveFolderIdByCollectionId[it] }
                pushLocalEntity(
                    token = token,
                    local = local,
                    parentFolderId = parentFolderId,
                    forceOverwrite = false
                )
            }

            tokenProvider.markSyncSucceeded(System.currentTimeMillis())
        }.onFailure { err ->
            tokenProvider.markSyncFailed(err.message ?: "Google Drive sync failed.")
        }
    }

    private suspend fun syncCollectionsInternal(
        token: String,
        dao: CollectionDao,
        currentUserEmail: String?
    ) {
        // Push locally deleted collections to Drive Trash
        for (entity in dao.getAllSnapshot().filter { it.isDeletedLocally }) {
            if (!entity.driveFolderId.isNullOrBlank()) {
                remoteClient.trashFile(token, entity.driveFolderId)
            }
            dao.deleteById(entity.id)
        }

        // Pull remote Samlist collection folders
        val remoteFolders = remoteClient.listSamlistCollections(token)
        val remoteById = remoteFolders.associateBy { it.id }

        val activeLocal = dao.getAllSnapshot().filterNot { it.isDeletedLocally }
        val localByFolderId = activeLocal
            .filter { !it.driveFolderId.isNullOrBlank() }
            .associateBy { it.driveFolderId!! }
        val localByCollectionId = activeLocal.associateBy { it.id }

        for (folder in remoteFolders) {
            val propCollectionId = folder.properties[DriveRestClient.PROP_COLLECTION_ID_KEY]
            val existing = localByFolderId[folder.id] ?: propCollectionId?.let { localByCollectionId[it] }
            val (direction, ownerName, collaborators) = extractSharingInfo(folder, currentUserEmail)
            val remoteModifiedMs = parseIsoTimestamp(folder.modifiedTime) ?: System.currentTimeMillis()
            val rawColorProp = folder.properties[DriveRestClient.PROP_COLOR_KEY]
            val remoteColor = NoteColor.fromKey(rawColorProp)

            if (existing == null) {
                val id = propCollectionId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
                dao.upsert(
                    CollectionEntity(
                        id = id,
                        title = folder.name.ifBlank { "Untitled Collection" },
                        colorKey = remoteColor.key,
                        isPinned = false,
                        shareDirection = direction.name,
                        ownerName = ownerName,
                        sharedWithCsv = collaborators.joinToString(","),
                        driveFolderId = folder.id,
                        syncStatus = SyncStatus.SYNCED.name,
                        isDeletedLocally = false,
                        createdAt = remoteModifiedMs,
                        updatedAt = remoteModifiedMs
                    )
                )
            } else if (existing.syncStatus != SyncStatus.PENDING_UPLOAD.name) {
                dao.upsert(
                    existing.copy(
                        title = folder.name.ifBlank { existing.title },
                        colorKey = rawColorProp?.let { NoteColor.fromKey(it).key }
                            ?: existing.colorKey,
                        shareDirection = direction.name,
                        ownerName = ownerName,
                        sharedWithCsv = collaborators.joinToString(","),
                        driveFolderId = folder.id,
                        syncStatus = SyncStatus.SYNCED.name,
                        updatedAt = maxOf(existing.updatedAt, remoteModifiedMs)
                    )
                )
            } else {
                dao.upsert(
                    existing.copy(
                        driveFolderId = folder.id,
                        shareDirection = direction.name,
                        ownerName = ownerName,
                        sharedWithCsv = collaborators.joinToString(",")
                    )
                )
            }
        }

        // Remove synced local collections that disappeared remotely
        for (local in activeLocal) {
            val folderId = local.driveFolderId ?: continue
            if (folderId !in remoteById && local.syncStatus == SyncStatus.SYNCED.name) {
                dao.deleteById(local.id)
            }
        }

        // Push local new/edited collections
        for (local in dao.getAllSnapshot().filterNot { it.isDeletedLocally }) {
            val needsPush = local.driveFolderId == null ||
                local.syncStatus == SyncStatus.PENDING_UPLOAD.name ||
                local.syncStatus == SyncStatus.LOCAL_ONLY.name
            if (!needsPush) continue
            pushCollectionEntity(token, dao, local)
        }
    }

    private suspend fun pushCollectionEntity(
        token: String,
        dao: CollectionDao,
        local: CollectionEntity
    ): CollectionEntity {
        if (local.driveFolderId.isNullOrBlank()) {
            val created = remoteClient.createCollectionFolder(
                accessToken = token,
                collectionId = local.id,
                title = local.title,
                colorKey = local.colorKey
            )
            val localCollaborators = local.sharedWithCsv
                .split(",")
                .map { it.trim() }
                .filter { it.isNotEmpty() && !isPlaceholderEmail(it) }
            for (email in localCollaborators) {
                runCatching { remoteClient.shareFileWithEmail(token, created.id, email) }
            }
            val updated = local.copy(
                driveFolderId = created.id,
                syncStatus = SyncStatus.SYNCED.name
            )
            dao.upsert(updated)
            return updated
        }

        remoteClient.updateCollectionFolder(
            accessToken = token,
            folderId = local.driveFolderId,
            title = local.title,
            colorKey = local.colorKey
        )
        val synced = local.copy(syncStatus = SyncStatus.SYNCED.name)
        dao.upsert(synced)
        return synced
    }

    override suspend fun pullSingleNote(noteId: String): Result<Boolean> = syncMutex.withLock {
        val token = tokenProvider.getSilentAccessToken()
            ?: return Result.success(false)
        val local = noteDao.getNoteById(noteId) ?: return Result.success(false)
        val driveFileId = local.driveFileId?.takeIf { it.isNotBlank() } ?: return Result.success(false)

        return runCatching {
            val remote = remoteClient.getFileMetadata(token, driveFileId) ?: return@runCatching false
            if (remote.trashed) return@runCatching false
            if (remote.md5Checksum != null && remote.md5Checksum == local.driveMd5Checksum) {
                return@runCatching false
            }
            val currentUserEmail = tokenProvider.accountState.value.email?.trim()?.lowercase()
            reconcileRemoteFile(
                token = token,
                remote = remote,
                existingLocal = local,
                resolvedCollectionId = local.collectionId,
                currentUserEmail = currentUserEmail
            )
            true
        }
    }

    override suspend fun pushSingleNote(noteId: String, forceOverwrite: Boolean): Result<Unit> = syncMutex.withLock {
        val token = tokenProvider.getSilentAccessToken()
            ?: return Result.failure(IllegalStateException("Google Drive is not connected."))
        val local = noteDao.getNoteById(noteId) ?: return Result.success(Unit)
        if (local.isDeletedLocally) return Result.success(Unit)

        return runCatching {
            val parentFolderId = local.collectionId?.let { colId ->
                collectionDao?.getById(colId)?.driveFolderId
            }
            pushLocalEntity(token, local, parentFolderId = parentFolderId, forceOverwrite = forceOverwrite)
            tokenProvider.markSyncSucceeded(System.currentTimeMillis())
        }.onFailure { err ->
            tokenProvider.markSyncFailed(err.message ?: "Failed to sync note.")
        }
    }

    override suspend fun shareNoteWithEmail(noteId: String, email: String): Result<Unit> =
        shareNoteWithEmail(noteId, email, "writer")

    override suspend fun shareNoteWithEmail(noteId: String, email: String, role: String): Result<Unit> = syncMutex.withLock {
        if (isPlaceholderEmail(email)) {
            return Result.failure(IllegalArgumentException("Cannot share with placeholder address '$email'."))
        }
        val token = tokenProvider.getSilentAccessToken()
            ?: return Result.failure(IllegalStateException("Connect Google Drive to share with collaborators."))
        val local = noteDao.getNoteById(noteId)
            ?: return Result.failure(IllegalArgumentException("Note not found."))

        return runCatching {
            val driveFileId = if (local.driveFileId.isNullOrBlank()) {
                val parentFolderId = local.collectionId?.let { collectionDao?.getById(it)?.driveFolderId }
                val uploaded = pushLocalEntity(token, local, parentFolderId = parentFolderId, forceOverwrite = false)
                uploaded.driveFileId
                    ?: throw IllegalStateException("Could not create file in Google Drive before sharing.")
            } else {
                local.driveFileId
            }
            remoteClient.shareFileWithEmail(token, driveFileId, email, role)
        }
    }

    override suspend fun revokeShare(noteId: String, email: String): Result<Unit> = syncMutex.withLock {
        val token = tokenProvider.getSilentAccessToken()
            ?: return Result.failure(IllegalStateException("Connect Google Drive to update sharing."))
        val local = noteDao.getNoteById(noteId) ?: return Result.success(Unit)
        val driveFileId = local.driveFileId ?: return Result.success(Unit)

        return runCatching {
            remoteClient.revokeEmailAccess(token, driveFileId, email)
        }
    }

    override suspend fun deleteRemoteNote(driveFileId: String): Result<Unit> = syncMutex.withLock {
        val token = tokenProvider.getSilentAccessToken() ?: return Result.success(Unit)
        return runCatching {
            remoteClient.trashFile(token, driveFileId)
        }
    }

    override suspend fun shareCollectionWithEmail(collectionId: String, email: String): Result<Unit> =
        shareCollectionWithEmail(collectionId, email, "writer")

    override suspend fun shareCollectionWithEmail(collectionId: String, email: String, role: String): Result<Unit> =
        syncMutex.withLock {
            if (isPlaceholderEmail(email)) {
                return Result.failure(IllegalArgumentException("Cannot share with placeholder address '$email'."))
            }
            val dao = collectionDao ?: return Result.success(Unit)
            val token = tokenProvider.getSilentAccessToken()
                ?: return Result.failure(IllegalStateException("Connect Google Drive to share this collection."))
            val local = dao.getById(collectionId)
                ?: return Result.failure(IllegalArgumentException("Collection not found."))

            return runCatching {
                val folderId = if (local.driveFolderId.isNullOrBlank()) {
                    pushCollectionEntity(token, dao, local).driveFolderId
                        ?: throw IllegalStateException("Could not create collection folder in Google Drive.")
                } else {
                    local.driveFolderId
                }
                remoteClient.shareFileWithEmail(token, folderId, email, role)
            }
        }

    override suspend fun revokeCollectionShare(collectionId: String, email: String): Result<Unit> =
        syncMutex.withLock {
            val dao = collectionDao ?: return Result.success(Unit)
            val token = tokenProvider.getSilentAccessToken()
                ?: return Result.failure(IllegalStateException("Connect Google Drive to update sharing."))
            val local = dao.getById(collectionId) ?: return Result.success(Unit)
            val folderId = local.driveFolderId ?: return Result.success(Unit)

            return runCatching {
                remoteClient.revokeEmailAccess(token, folderId, email)
            }
        }

    override suspend fun deleteRemoteCollection(driveFolderId: String): Result<Unit> = syncMutex.withLock {
        val token = tokenProvider.getSilentAccessToken() ?: return Result.success(Unit)
        return runCatching {
            remoteClient.trashFile(token, driveFolderId)
        }
    }

    override suspend fun moveRemoteNoteToCollection(
        driveFileId: String,
        targetCollectionId: String?,
        previousCollectionId: String?
    ): Result<Unit> = syncMutex.withLock {
        val dao = collectionDao ?: return Result.success(Unit)
        val token = tokenProvider.getSilentAccessToken() ?: return Result.success(Unit)
        return runCatching {
            val rootFolderId = remoteClient.getOrCreateSamlistRootFolder(token)
            val targetFolderId = targetCollectionId?.let { colId ->
                val col = dao.getById(colId) ?: return@let null
                if (col.driveFolderId.isNullOrBlank()) {
                    pushCollectionEntity(token, dao, col).driveFolderId
                } else {
                    col.driveFolderId
                }
            } ?: rootFolderId
            val previousFolderId = previousCollectionId?.let { dao.getById(it)?.driveFolderId } ?: rootFolderId
            if (targetFolderId != previousFolderId) {
                remoteClient.moveFileParents(
                    accessToken = token,
                    fileId = driveFileId,
                    addParentId = targetFolderId,
                    removeParentId = previousFolderId
                )
            }
        }
    }

    private suspend fun reconcileRemoteFile(
        token: String,
        remote: DriveFileDto,
        existingLocal: NoteEntity?,
        resolvedCollectionId: String?,
        currentUserEmail: String?
    ) {
        val (shareDirection, ownerName, collaborators) = extractSharingInfo(remote, currentUserEmail)
        val remoteModifiedMs = parseIsoTimestamp(remote.modifiedTime)
        val remoteTitle = DriveRestClient.stripMarkdownExtension(remote.name)

        if (existingLocal == null) {
            val content = remoteClient.downloadFileContent(token, remote.id)
            val parsed = MarkdownNoteParser.parse(content)
            val noteId = remote.properties[DriveRestClient.PROP_NOTE_ID_KEY]
                ?.takeIf { it.isNotBlank() }
                ?: UUID.randomUUID().toString()
            val now = System.currentTimeMillis()
            noteDao.upsert(
                NoteEntity(
                    id = noteId,
                    title = remoteTitle,
                    type = parsed.type.name,
                    rawMarkdown = content,
                    colorKey = parsed.color.key,
                    categoryKey = parsed.category.key,
                    collectionId = resolvedCollectionId,
                    locationAlertEnabled = parsed.category != NoteCategory.NONE,
                    isPinned = false,
                    shareDirection = shareDirection.name,
                    ownerName = ownerName,
                    sharedWithCsv = collaborators.joinToString(","),
                    driveFileId = remote.id,
                    driveModifiedTime = remoteModifiedMs,
                    driveMd5Checksum = remote.md5Checksum,
                    syncStatus = if (parsed.isCorrupted) SyncStatus.FORMAT_ERROR.name else SyncStatus.SYNCED.name,
                    conflictRemoteMarkdown = null,
                    isDeletedLocally = false,
                    createdAt = remoteModifiedMs ?: now,
                    updatedAt = remoteModifiedMs ?: now
                )
            )
            return
        }

        val effectiveCollectionId = resolvedCollectionId ?: existingLocal.collectionId

        val remoteChecksumChanged = remote.md5Checksum != null &&
            remote.md5Checksum != existingLocal.driveMd5Checksum

        val hasLocalUnsyncedEdits = existingLocal.syncStatus == SyncStatus.PENDING_UPLOAD.name

        if (!remoteChecksumChanged) {
            noteDao.upsert(
                existingLocal.copy(
                    driveFileId = remote.id,
                    collectionId = effectiveCollectionId,
                    shareDirection = shareDirection.name,
                    ownerName = ownerName,
                    sharedWithCsv = collaborators.joinToString(","),
                    driveModifiedTime = remoteModifiedMs ?: existingLocal.driveModifiedTime,
                    driveMd5Checksum = remote.md5Checksum ?: existingLocal.driveMd5Checksum
                )
            )
            return
        }

        val remoteContent = remoteClient.downloadFileContent(token, remote.id)

        if (hasLocalUnsyncedEdits && remoteContent.trim() != existingLocal.rawMarkdown.trim()) {
            noteDao.upsert(
                existingLocal.copy(
                    driveFileId = remote.id,
                    collectionId = effectiveCollectionId,
                    shareDirection = shareDirection.name,
                    ownerName = ownerName,
                    sharedWithCsv = collaborators.joinToString(","),
                    driveModifiedTime = remoteModifiedMs,
                    driveMd5Checksum = remote.md5Checksum,
                    syncStatus = SyncStatus.CONFLICT.name,
                    conflictRemoteMarkdown = remoteContent
                )
            )
            return
        }

        val fallbackType = runCatching { NoteType.valueOf(existingLocal.type) }.getOrDefault(NoteType.TEXT)
        val parsed = MarkdownNoteParser.parse(remoteContent, fallbackType = fallbackType)
        noteDao.upsert(
            existingLocal.copy(
                title = remoteTitle.ifBlank { existingLocal.title },
                type = parsed.type.name,
                rawMarkdown = remoteContent,
                colorKey = parsed.color.key,
                categoryKey = parsed.category.key,
                collectionId = effectiveCollectionId,
                shareDirection = shareDirection.name,
                ownerName = ownerName,
                sharedWithCsv = collaborators.joinToString(","),
                driveFileId = remote.id,
                driveModifiedTime = remoteModifiedMs,
                driveMd5Checksum = remote.md5Checksum,
                syncStatus = if (parsed.isCorrupted) SyncStatus.FORMAT_ERROR.name else SyncStatus.SYNCED.name,
                conflictRemoteMarkdown = null,
                updatedAt = remoteModifiedMs ?: System.currentTimeMillis()
            )
        )
    }

    private suspend fun pushLocalEntity(
        token: String,
        local: NoteEntity,
        parentFolderId: String?,
        forceOverwrite: Boolean
    ): NoteEntity {
        if (local.driveFileId.isNullOrBlank()) {
            val created = remoteClient.createMarkdownFile(
                accessToken = token,
                noteId = local.id,
                title = local.title,
                rawMarkdown = local.rawMarkdown,
                parentFolderId = parentFolderId,
                collectionId = local.collectionId
            )
            // Only share individually if the note isn't already inheriting sharing from a Collection folder
            if (parentFolderId.isNullOrBlank()) {
                val localCollaborators = local.sharedWithCsv
                    .split(",")
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && !isPlaceholderEmail(it) }
                for (email in localCollaborators) {
                    runCatching { remoteClient.shareFileWithEmail(token, created.id, email) }
                }
            }
            val updated = local.copy(
                driveFileId = created.id,
                driveModifiedTime = parseIsoTimestamp(created.modifiedTime),
                driveMd5Checksum = created.md5Checksum,
                syncStatus = SyncStatus.SYNCED.name,
                conflictRemoteMarkdown = null
            )
            noteDao.upsert(updated)
            return updated
        }

        if (!forceOverwrite && local.driveMd5Checksum != null) {
            val latestRemote = remoteClient.getFileMetadata(token, local.driveFileId)
            if (latestRemote != null &&
                !latestRemote.trashed &&
                latestRemote.md5Checksum != null &&
                latestRemote.md5Checksum != local.driveMd5Checksum
            ) {
                val remoteContent = remoteClient.downloadFileContent(token, local.driveFileId)
                if (remoteContent.trim() != local.rawMarkdown.trim()) {
                    val conflicted = local.copy(
                        driveModifiedTime = parseIsoTimestamp(latestRemote.modifiedTime),
                        driveMd5Checksum = latestRemote.md5Checksum,
                        syncStatus = SyncStatus.CONFLICT.name,
                        conflictRemoteMarkdown = remoteContent
                    )
                    noteDao.upsert(conflicted)
                    return conflicted
                }
            }
        }

        val patched = remoteClient.updateMarkdownFile(
            accessToken = token,
            fileId = local.driveFileId,
            title = local.title,
            rawMarkdown = local.rawMarkdown
        )
        val synced = local.copy(
            driveModifiedTime = parseIsoTimestamp(patched.modifiedTime),
            driveMd5Checksum = patched.md5Checksum,
            syncStatus = SyncStatus.SYNCED.name,
            conflictRemoteMarkdown = null
        )
        noteDao.upsert(synced)
        return synced
    }

    private fun extractSharingInfo(
        remote: DriveFileDto,
        currentUserEmail: String?
    ): Triple<ShareDirection, String?, List<String>> {
        val owner = remote.owners.firstOrNull()
        val ownerName = owner?.displayName?.takeIf { it.isNotBlank() }
            ?: owner?.emailAddress

        val otherUsers = remote.permissions
            .asSequence()
            .filter { it.type == "user" && !it.emailAddress.isNullOrBlank() }
            .map { it.emailAddress!!.trim().lowercase() }
            .filter { email ->
                val isCurrentUser = currentUserEmail != null && email == currentUserEmail
                val isOwnerEmail = owner?.emailAddress?.trim()?.lowercase() == email
                !isCurrentUser && !isOwnerEmail
            }
            .distinct()
            .toList()

        val direction = when {
            !remote.ownedByMe -> ShareDirection.SHARED_WITH_ME
            otherUsers.isNotEmpty() || remote.shared -> ShareDirection.SHARED_BY_ME
            else -> ShareDirection.PERSONAL
        }

        val displayCollaborators = if (direction == ShareDirection.SHARED_WITH_ME) {
            val ownerEmail = owner?.emailAddress?.trim()?.lowercase()
            (listOfNotNull(ownerEmail) + otherUsers).distinct()
        } else {
            otherUsers
        }

        return Triple(direction, if (remote.ownedByMe) "You" else ownerName, displayCollaborators)
    }

    private fun parseIsoTimestamp(iso: String?): Long? {
        if (iso.isNullOrBlank()) return null
        return runCatching { Instant.parse(iso).toEpochMilli() }.getOrNull()
    }

    private fun isPlaceholderEmail(email: String): Boolean {
        val lower = email.trim().lowercase()
        return lower.endsWith("@example.com") ||
            lower.endsWith("@example.org") ||
            lower.endsWith("@example.net")
    }
}
