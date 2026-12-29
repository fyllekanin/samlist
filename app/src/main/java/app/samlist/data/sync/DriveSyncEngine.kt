package app.samlist.data.sync

import app.samlist.util.quietly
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
import app.samlist.data.remote.DriveApiException
import app.samlist.data.remote.DriveFileDto
import app.samlist.data.remote.DriveRemoteClient
import app.samlist.data.remote.DriveRestClient
import app.samlist.data.remote.DriveSyncGateway
import app.samlist.data.remote.DriveTokenProvider
import app.samlist.data.remote.ShareLinkClient
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.util.UUID

/** What to do with the cloud's copy of a list that is also shared by link */
sealed interface CloudCopy {
    data object Wait : CloudCopy
    data class Keep(val content: ShareContent) : CloudCopy
}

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
    private val collectionDao: CollectionDao? = null,
    private val onDataChanged: () -> Unit = {},
    private val onRemoteNoteUpdated: (previous: NoteEntity, updated: NoteEntity) -> Unit = { _, _ -> },
    /** Deleted moments ago and can still be undone: its cloud file stays until then */
    private val canUndoDelete: (noteId: String) -> Boolean = { false },
    /** Shared by link, which the cloud knows nothing about */
    private val isSharedByLink: (noteId: String) -> Boolean = { false },
    private val onSavingToCloud: (NoteEntity) -> Unit = {},
    /** `ShareLinkClient.withoutRemovedHere` */
    private val withoutRemovedHere: (noteId: String, cloud: String, common: String?, mine: String) -> String = { _, cloud, _, _ -> cloud },
    private val openListChanges: OpenListChanges = OpenListChanges(),
    /** What an own list with a link should be, given the cloud's copy; null = as the cloud has it */
    private val withCloudCopy: suspend (noteId: String, title: String, rawMarkdown: String) -> CloudCopy? = { _, _, _ -> null },
    private val startedUploads: StartedUploads = StartedUploads(),
    /** What is unsaved in it came from its link, not from somebody writing here */
    private val isFromLink: (NoteEntity) -> Boolean = { false }
) : DriveSyncGateway {

    private val syncMutex = Mutex()

    override val accountState: StateFlow<DriveAccountState>
        get() = tokenProvider.accountState

    override fun clearCachedAccountState() {
        remoteClient.clearRootFolderCache()
    }

    override suspend fun syncAll(explicitAccessToken: String?, quiet: Boolean): Result<Unit> = syncMutex.withLock {
        val token = explicitAccessToken ?: tokenProvider.getSilentAccessToken()
        if (token.isNullOrBlank()) {
            return Result.failure(IllegalStateException("Google Drive is not connected or needs re-authorization."))
        }

        if (!quiet) tokenProvider.markSyncStarted()
        var result = syncAllWith(token)
        if (result.isAuthFailure()) {
            // Google Play services can keep handing out a token Google no longer accepts: drop it and retry once
            tokenProvider.invalidateAccessToken(token)
            val fresh = tokenProvider.getSilentAccessToken()
            if (!fresh.isNullOrBlank() && fresh != token) result = syncAllWith(fresh)
        }
        result.onFailure { err ->
            // No connection for a moment is nothing to show when nobody asked: the next look is a minute away
            val isPassing = err is java.io.IOException && (err as? DriveApiException)?.isTemporary != false
            if (!quiet || !isPassing) tokenProvider.markSyncFailed(err.message ?: "Google Drive sync failed.")
        }
        return result
    }

    private fun Result<*>.isAuthFailure(): Boolean =
        (exceptionOrNull() as? DriveApiException)?.statusCode == 401

    private suspend fun syncAllWith(token: String): Result<Unit> {
        return runCatching {
            val aboutUser = remoteClient.getAboutUser(token)
            val currentUserEmail = aboutUser?.emailAddress?.trim()?.lowercase()
            tokenProvider.updateAccountIdentity(
                email = currentUserEmail,
                displayName = aboutUser?.displayName
            )

            // 1. Sync Collections (Drive folders) FIRST so parent folder IDs are ready for notes
            val extraFolders = collectionDao?.let { syncCollectionsInternal(token, it, currentUserEmail) }.orEmpty()

            // Build lookup maps between Drive folder IDs and local collection IDs
            val collectionsSnapshot = collectionDao?.getAllSnapshot()?.filterNot { it.isDeletedLocally }.orEmpty()
            val collectionIdByDriveFolderId = extraFolders.filterValues { id -> collectionsSnapshot.any { it.id == id } } + collectionsSnapshot
                .filter { !it.driveFolderId.isNullOrBlank() }
                .associate { it.driveFolderId!! to it.id }
            val driveFolderIdByCollectionId = collectionsSnapshot
                .filter { !it.driveFolderId.isNullOrBlank() }
                .associate { it.id to it.driveFolderId!! }

            // 2. Push locally soft-deleted notes to Google Drive Trash (or remove self on shared_with_me)
            val initialSnapshot = noteDao.getAllNotesSnapshot()
            for (entity in initialSnapshot.filter { it.isDeletedLocally }) {
                if (canUndoDelete(entity.id)) continue
                if (!entity.driveFileId.isNullOrBlank()) {
                    // Not deleted in the cloud yet (offline, server error): stays marked here, so the next sync tries again
                    if (!deleteRemote(token, entity.driveFileId, entity.shareDirection, currentUserEmail)) continue
                }
                noteDao.deleteById(entity.id)
            }

            // 3. Fetch all Samlist .md files (owned by user + shared with user + inside shared collections)
            val remoteFiles = remoteClient.listSamlistFiles(token)
            takeOverStartedFiles(remoteFiles)
            val remoteById = remoteFiles.associateBy { it.id }

            // 4. Pull & reconcile remote files into local Room cache
            val (deletedLocal, activeLocal) = noteDao.getAllNotesSnapshot().partition { it.isDeletedLocally }
            val deletedDriveIds = deletedLocal.mapNotNull { it.driveFileId }.toSet()
            val localByDriveId = activeLocal
                .filter { !it.driveFileId.isNullOrBlank() }
                .associateBy { it.driveFileId!! }
            val localByNoteId = activeLocal.associateBy { it.id }

            for (remote in newestOfEach(remoteFiles)) {
                if (remote.id in deletedDriveIds) continue // deleted here, still waiting to be deleted in the cloud
                val propNoteId = remote.properties[DriveRestClient.PROP_NOTE_ID_KEY]
                val existingLocal = localByDriveId[remote.id]
                    ?: propNoteId?.let { localByNoteId[it] }

                val resolvedCollectionId = remote.parents
                    .firstNotNullOfOrNull { parentId -> collectionIdByDriveFolderId[parentId] }
                    ?: remote.properties[DriveRestClient.PROP_COLLECTION_ID_KEY]
                        ?.takeIf { id -> collectionsSnapshot.any { it.id == id } }

                val pullResult = runCatching {
                    reconcileRemoteFile(
                        token = token,
                        remote = remote,
                        existingLocal = existingLocal,
                        resolvedCollectionId = resolvedCollectionId,
                        currentUserEmail = currentUserEmail
                    )
                }
                val err = pullResult.exceptionOrNull()
                if (err is DriveApiException && err.statusCode == 401) throw err
            }

            // Remove local notes whose remote file was trashed/unshared (only if no unsynced local edits)
            for (local in activeLocal) {
                val driveId = local.driveFileId ?: continue
                if (driveId !in remoteById && local.syncStatus == SyncStatus.SYNCED.name && isGone(token, driveId)) {
                    val fresh = noteDao.getNoteById(local.id)
                    if (fresh != null && fresh.syncStatus == SyncStatus.SYNCED.name) {
                        noteDao.deleteById(local.id)
                    }
                }
            }

            // 5. Push local notes that need uploading (isolated per-file so one 403/404 never blocks others)
            val postPullLocal = noteDao.getAllNotesSnapshot().filterNot { it.isDeletedLocally }
            for (local in postPullLocal) {
                if (!local.canEdit) continue
                // Lists joined via share link sync only through the E2E relay, never into this user's cloud
                if (ShareLinkClient.isJoinedNoteId(local.id)) continue
                val needsPush = local.syncStatus != SyncStatus.CONFLICT.name && local.syncStatus != SyncStatus.FORMAT_ERROR.name &&
                    (local.driveFileId == null || local.syncStatus == SyncStatus.PENDING_UPLOAD.name || local.syncStatus == SyncStatus.LOCAL_ONLY.name)

                val parentFolderId = local.collectionId?.let { driveFolderIdByCollectionId[it] }
                // Also when its text is saved already (an open list saves itself, or somebody else's edit came in): the
                // move would never reach the cloud, and only this phone would show the list in its new place
                val needsMove = local.isMovePending && !local.driveFileId.isNullOrBlank() &&
                    (local.collectionId == null || parentFolderId != null)
                if (!needsPush && !needsMove) continue

                val pushResult = runCatching {
                    // Moved to another collection while offline: move the file too, or the next sync would move it back
                    if (needsMove) {
                        remoteClient.moveFileParents(
                            accessToken = token,
                            fileId = local.driveFileId.orEmpty(),
                            addParentId = parentFolderId ?: remoteClient.getOrCreateSamlistRootFolder(token),
                            removeParentId = null,
                            targetCollectionId = local.collectionId
                        )
                        noteDao.change(local.id) { note ->
                            note.takeIf { it.collectionId == local.collectionId }?.copy(isMovePending = false)
                        }
                    }
                    if (needsPush) pushLocalEntity(
                        token = token,
                        local = local,
                        parentFolderId = parentFolderId,
                        forceOverwrite = false
                    )
                }
                val err = pushResult.exceptionOrNull()
                if (err is DriveApiException) {
                    if (err.statusCode == 401) throw err
                    if (err.isPermissionDenied) {
                        noteDao.change(local.id) { it.copy(canEdit = false, syncStatus = SyncStatus.SYNCED.name) }
                    }
                }
            }

            onDataChanged()
            tokenProvider.markSyncSucceeded(System.currentTimeMillis())
        }
    }

    /**
     * Whether a file or folder missing from a listing really is deleted (or no longer shared with you). Google's listings can
     * lag behind something made or moved moments ago, so the file itself is asked; when that fails it stays for now.
     */
    private suspend fun isGone(token: String, fileId: String): Boolean {
        val result = runCatching { remoteClient.getFileMetadata(token, fileId) }
        val err = result.exceptionOrNull()
        if (err is DriveApiException) {
            if (err.statusCode == 401) throw err
            return err.isPermissionDenied || err.statusCode == 404
        }
        return result.isSuccess && result.getOrNull()?.trashed != false
    }

    /** Saves [next], worked out from [seen], unless the list changed meanwhile: then the next sync looks at it again */
    private suspend fun saveIfUntouched(seen: NoteEntity, next: NoteEntity): Boolean =
        rewrite(seen.id) { now -> next.takeIf { now == seen } } != null

    /** As `noteDao.change`, for changes that come from the cloud: a list open in the editor takes them in, instead of saving over them */
    private suspend fun rewrite(id: String, edit: (NoteEntity) -> NoteEntity?): NoteEntity? {
        var isRewritten = false
        val saved = noteDao.change(id) { now ->
            edit(now)?.also {
                val from = ShareContent(now.title, now.rawMarkdown)
                val to = ShareContent(it.title, it.rawMarkdown)
                isRewritten = from != to
                if (isRewritten) openListChanges.rewritten(id, from, to)
            }
        }
        if (isRewritten) openListChanges.readAgain(id)
        return saved
    }

    /** Deletes a file (or leaves one shared with you). False when it didn't work and should be tried again. */
    private suspend fun deleteRemote(token: String, fileId: String, shareDirection: String, currentUserEmail: String?): Boolean {
        val result = runCatching {
            if (shareDirection == ShareDirection.SHARED_WITH_ME.name) {
                if (!currentUserEmail.isNullOrBlank()) remoteClient.revokeEmailAccess(token, fileId, currentUserEmail)
            } else {
                remoteClient.trashFile(token, fileId)
            }
        }
        val err = result.exceptionOrNull()
        if (err is DriveApiException && err.statusCode == 401) throw err
        // No longer there (or no longer reachable for you): nothing left to delete
        return result.isSuccess || (err is DriveApiException && err.statusCode == 404)
    }

    /**
     * Deletes a collection's folder but never the lists in it: any still inside (a move that failed, or a list another
     * device just added) is moved out first. Throws when that fails, leaving the folder alone.
     */
    private suspend fun trashCollectionFolder(token: String, folderId: String) {
        val folders = remoteClient.listSamlistCollections(token)
        val id = folders.firstOrNull { it.id == folderId }?.collectionId
        val extras = folders.filter { it.id != folderId && it.ownedByMe && id != null && it.collectionId == id }.map { it.id }
        val all = extras + folderId
        val inside = remoteClient.listSamlistFiles(token).filter { file -> file.parents.any { it in all } }
        if (inside.isNotEmpty()) {
            val rootId = remoteClient.getOrCreateSamlistRootFolder(token)
            for (file in inside) {
                remoteClient.moveFileParents(
                    accessToken = token,
                    fileId = file.id,
                    addParentId = rootId,
                    removeParentId = file.parents.first { it in all },
                    targetCollectionId = null
                )
            }
        }
        all.forEach { remoteClient.trashFile(token, it) }
    }

    private val DriveFileDto.collectionId get() = properties[DriveRestClient.PROP_COLLECTION_ID_KEY]?.takeIf { it.isNotBlank() }

    /** Returns the folders that only double another one of the same collection, with the collection they belong to */
    private suspend fun syncCollectionsInternal(
        token: String,
        dao: CollectionDao,
        currentUserEmail: String?
    ): Map<String, String> {
        // Push locally deleted collections to Drive Trash (safely avoiding 403 deadlock on shared_with_me)
        for (entity in dao.getAllSnapshot().filter { it.isDeletedLocally }) {
            if (!entity.driveFolderId.isNullOrBlank()) {
                val deleted = if (entity.shareDirection == ShareDirection.SHARED_WITH_ME.name) {
                    deleteRemote(token, entity.driveFolderId, entity.shareDirection, currentUserEmail)
                } else {
                    val res = runCatching { trashCollectionFolder(token, entity.driveFolderId) }
                    val err = res.exceptionOrNull()
                    if (err is DriveApiException && err.statusCode == 401) throw err
                    res.isSuccess
                }
                if (!deleted) continue // stays marked here, so the next sync tries again
            }
            dao.deleteById(entity.id)
        }

        // Pull remote Samlist collection folders
        val remoteFolders = remoteClient.listSamlistCollections(token)
        takeOverStartedFolders(dao, remoteFolders)
        val remoteById = remoteFolders.associateBy { it.id }

        val (deletedLocal, activeLocal) = dao.getAllSnapshot().partition { it.isDeletedLocally }
        val deletedFolderIds = deletedLocal.mapNotNull { it.driveFolderId }.toSet()
        val localByFolderId = activeLocal
            .filter { !it.driveFolderId.isNullOrBlank() }
            .associateBy { it.driveFolderId!! }
        val localByCollectionId = activeLocal.associateBy { it.id }

        val deletedIds = deletedLocal.map { it.id }.toSet()
        // Two of your devices can each make a folder for a collection they joined: together they are one, by the same folder everywhere
        val extras = remoteFolders.filter { it.ownedByMe && it.collectionId != null }.groupBy { it.collectionId!! }
            .flatMap { (id, same) -> same.sortedBy { it.id }.drop(1).map { it.id to id } }.toMap()

        for (folder in remoteFolders) {
            if (folder.id in extras) continue
            val propCollectionId = folder.collectionId
            // Deleted here, still waiting to be deleted in the cloud
            if (folder.id in deletedFolderIds || propCollectionId in deletedIds) continue
            val existing = localByFolderId[folder.id] ?: propCollectionId?.let { localByCollectionId[it] }
            val (direction, ownerName, collaborators) = extractSharingInfo(folder, currentUserEmail)
            val remoteModifiedMs = parseIsoTimestamp(folder.modifiedTime) ?: System.currentTimeMillis()
            val rawColorProp = folder.properties[DriveRestClient.PROP_COLOR_KEY]
            val remoteColor = NoteColor.fromKey(rawColorProp)

            val remoteCanEdit = folder.capabilities?.canEdit ?: true
            if (existing == null) {
                val id = propCollectionId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
                dao.upsert(
                    CollectionEntity(
                        id = id,
                        title = folder.name.ifBlank { "Untitled Collection" },
                        colorKey = remoteColor.key,
                        isPinned = false,
                        canEdit = remoteCanEdit,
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
            } else {
                dao.change(existing.id) { now ->
                    val known = now.copy(
                        canEdit = remoteCanEdit,
                        shareDirection = direction.name,
                        ownerName = ownerName,
                        sharedWithCsv = collaborators.joinToString(","),
                        driveFolderId = folder.id
                    )
                    // A name given here that isn't in the cloud yet stays
                    if (now.syncStatus == SyncStatus.PENDING_UPLOAD.name) known else known.copy(
                        title = folder.name.ifBlank { now.title },
                        colorKey = rawColorProp?.let { NoteColor.fromKey(it).key } ?: now.colorKey,
                        syncStatus = SyncStatus.SYNCED.name,
                        updatedAt = maxOf(now.updatedAt, remoteModifiedMs)
                    )
                }
            }
        }

        // Remove synced local collections that disappeared remotely
        for (local in activeLocal) {
            val folderId = local.driveFolderId ?: continue
            if (folderId !in remoteById && local.syncStatus == SyncStatus.SYNCED.name && isGone(token, folderId)) {
                dao.deleteById(local.id)
            }
        }

        // Push local new/edited collections
        for (local in dao.getAllSnapshot().filterNot { it.isDeletedLocally }) {
            if (!local.canEdit) continue
            val needsPush = local.driveFolderId == null ||
                local.syncStatus == SyncStatus.PENDING_UPLOAD.name ||
                local.syncStatus == SyncStatus.LOCAL_ONLY.name
            if (!needsPush) continue
            val res = runCatching { pushCollectionEntity(token, dao, local) }
            val err = res.exceptionOrNull()
            if (err is DriveApiException && err.statusCode == 401) throw err
        }
        return extras
    }

    private suspend fun pushCollectionEntity(
        token: String,
        dao: CollectionDao,
        local: CollectionEntity,
        skipShareEmail: String? = null
    ): CollectionEntity = withContext(NonCancellable) { saveFolder(token, dao, local, skipShareEmail) }

    /** Runs to its end once started, as [pushLocalEntity] does: else one collection could get two folders */
    private suspend fun saveFolder(token: String, dao: CollectionDao, local: CollectionEntity, skipShareEmail: String?): CollectionEntity {
        if (local.driveFolderId.isNullOrBlank()) {
            if (startedUploads.has(local.id)) {
                takeOverStartedFolders(dao, remoteClient.listSamlistCollections(token))
                dao.getById(local.id)?.takeIf { !it.driveFolderId.isNullOrBlank() }?.let { return saveFolder(token, dao, it, skipShareEmail) }
            }
            startedUploads.start(local.id, local.title, content = null)
            val created = remoteClient.createCollectionFolder(
                accessToken = token,
                collectionId = local.id,
                title = local.title,
                colorKey = local.colorKey
            )
            val localCollaborators = local.sharedWithCsv
                .split(",")
                .map { it.trim() }
                .filter {
                    it.isNotEmpty() &&
                        !isPlaceholderEmail(it) &&
                        !it.equals(skipShareEmail?.trim(), ignoreCase = true)
                }
            for (email in localCollaborators) {
                quietly { remoteClient.shareFileWithEmail(token, created.id, email) }
            }
            val updated = dao.change(local.id) { it.saved(local).copy(driveFolderId = created.id) }
                ?: local.copy(driveFolderId = created.id).also { dao.upsert(it) }
            startedUploads.done(local.id)
            return updated
        }

        remoteClient.updateCollectionFolder(
            accessToken = token,
            folderId = local.driveFolderId,
            title = local.title,
            colorKey = local.colorKey
        )
        return dao.change(local.id) { it.saved(local) } ?: local
    }

    /** The cloud has [sent] now; what was changed here meanwhile still has to go there */
    private fun CollectionEntity.saved(sent: CollectionEntity) =
        if (title == sent.title && colorKey == sent.colorKey) copy(syncStatus = SyncStatus.SYNCED.name) else this

    override suspend fun pullSingleNote(noteId: String): Result<Boolean> = syncMutex.withLock {
        val token = tokenProvider.getSilentAccessToken()
            ?: return Result.success(false)
        val local = noteDao.getNoteById(noteId) ?: return Result.success(false)
        val driveFileId = local.driveFileId?.takeIf { it.isNotBlank() } ?: return Result.success(false)

        return runCatching {
            val remote = remoteClient.getFileMetadata(token, driveFileId) ?: return@runCatching false
            if (remote.trashed) return@runCatching false
            val remoteTitle = DriveRestClient.stripMarkdownExtension(remote.name)
            val titleChanged = remoteTitle.isNotBlank() && remoteTitle != local.title
            val checksumChanged = remote.md5Checksum != null && remote.md5Checksum != local.driveMd5Checksum
            val canEditChanged = (remote.capabilities?.canEdit ?: true) != local.canEdit
            if (!checksumChanged && !titleChanged && !canEditChanged) {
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
            onDataChanged()
            true
        }
    }

    override suspend fun isGoneFromCloud(fileId: String): Boolean {
        val token = tokenProvider.getSilentAccessToken() ?: return false
        return runCatching { isGone(token, fileId) }.getOrDefault(false)
    }

    override suspend fun readSidecarFile(name: String): Result<String?> {
        val token = tokenProvider.getSilentAccessToken()
            ?: return Result.failure(IllegalStateException("Cloud is not connected."))
        return runCatching { remoteClient.readSidecarFile(token, name) }
    }

    override suspend fun writeSidecarFile(name: String, content: String): Result<Unit> {
        val token = tokenProvider.getSilentAccessToken()
            ?: return Result.failure(IllegalStateException("Cloud is not connected."))
        return runCatching { remoteClient.writeSidecarFile(token, name, content) }
    }

    override suspend fun pushSingleNote(noteId: String, forceOverwrite: Boolean): Result<Unit> = syncMutex.withLock {
        val token = tokenProvider.getSilentAccessToken()
            ?: return Result.failure(IllegalStateException("Google Drive is not connected."))
        val local = noteDao.getNoteById(noteId) ?: return Result.success(Unit)
        if (local.isDeletedLocally || !local.canEdit) return Result.success(Unit)
        // Two versions waiting for the user to choose: uploading now would silently replace the other one
        if (!forceOverwrite && local.syncStatus == SyncStatus.CONFLICT.name) return Result.success(Unit)
        if (ShareLinkClient.isJoinedNoteId(local.id)) return Result.success(Unit)

        return runCatching {
            val parentFolderId = local.collectionId?.let { colId ->
                collectionDao?.getById(colId)?.driveFolderId
            }
            pushLocalEntity(token, local, parentFolderId = parentFolderId, forceOverwrite = forceOverwrite)
            tokenProvider.markSyncSucceeded(System.currentTimeMillis())
        }.onFailure { err ->
            if ((err as? DriveApiException)?.statusCode == 401) tokenProvider.invalidateAccessToken(token)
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
                val uploaded = pushLocalEntity(
                    token = token,
                    local = local,
                    parentFolderId = parentFolderId,
                    forceOverwrite = false,
                    skipShareEmail = email
                )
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
        val token = tokenProvider.getSilentAccessToken()
            ?: return Result.failure(IllegalStateException("Offline or Drive token unavailable."))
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
                    pushCollectionEntity(token, dao, local, skipShareEmail = email).driveFolderId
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
        val token = tokenProvider.getSilentAccessToken()
            ?: return Result.failure(IllegalStateException("Offline or Drive token unavailable."))
        return runCatching {
            trashCollectionFolder(token, driveFolderId)
        }
    }

    override suspend fun moveRemoteNoteToCollection(
        driveFileId: String,
        targetCollectionId: String?,
        previousCollectionId: String?
    ): Result<Unit> = syncMutex.withLock {
        val dao = collectionDao ?: return Result.success(Unit)
        val token = tokenProvider.getSilentAccessToken()
            ?: return Result.failure(IllegalStateException("Offline or Drive token unavailable."))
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
            remoteClient.moveFileParents(
                accessToken = token,
                fileId = driveFileId,
                addParentId = targetFolderId,
                removeParentId = previousFolderId,
                targetCollectionId = targetCollectionId
            )
        }
    }

    private val recentSaves = RecentSaves()

    /** Whether a version in the cloud was saved by another device right after this one saved: too soon to have seen that */
    private fun savedOver(mine: NoteEntity, modifiedMs: Long?): Boolean {
        val savedAt = mine.savedHereAt ?: return false
        return modifiedMs != null && modifiedMs - savedAt <= SAVED_AT_ONCE_MS
    }

    /**
     * Google Drive can't refuse a save when the file has just changed, and on Dropbox app versions up to 1.8.0 don't ask it
     * to. So when another device saved right after this one, too soon to have seen it, what this device saved is put back
     * in, next to what the other one wrote.
     * Null when there is nothing to put back.
     */
    private fun restoreOverwritten(mine: NoteEntity, title: String, content: String, modifiedMs: Long?): ShareContent? {
        if (!savedOver(mine, modifiedMs)) return null
        val theirs = ShareSnapshotMerger.shared(title, content)
        val ours = ShareSnapshotMerger.shared(mine.title, mine.rawMarkdown)
        // Closed and opened again since: what exactly was changed here is not known any more
        val both = if (recentSaves.has(mine.id)) recentSaves.putBack(mine.id, theirs) else ShareSnapshotMerger.mergeWithoutBase(ours, theirs, localIsNewer = false)
        if (both == theirs) return null
        return both.copy(rawMarkdown = ShareSnapshotMerger.withPersonalFlagsFrom(both.rawMarkdown, content))
    }

    /** Changed here and on another device since the version both had: one list with both changes, or null to ask the person */
    private fun mergedWithCloud(mine: NoteEntity, title: String, content: String, modifiedMs: Long?): NoteEntity? {
        if (mine.conflictRemoteMarkdown != null) return null
        val base = mine.cloudBase ?: return null
        val cloud = ShareContent(title, withoutRemovedHere(mine.id, content, base.rawMarkdown, mine.rawMarkdown))
        val theirs = if (savedOver(mine, modifiedMs)) recentSaves.putBack(mine.id, cloud) else cloud
        val both = ShareSnapshotMerger.mergeCloudCopies(base, ShareContent(mine.title, mine.rawMarkdown), theirs) ?: return null
        return mine.withContent(both).copy(
            syncStatus = SyncStatus.PENDING_UPLOAD.name,
            cloudBaseTitle = title,
            cloudBaseMarkdown = content,
            updatedAt = System.currentTimeMillis()
        )
    }

    private suspend fun reconcileRemoteFile(
        token: String,
        remote: DriveFileDto,
        existingLocal: NoteEntity?,
        resolvedCollectionId: String?,
        currentUserEmail: String?
    ) {
        val (cloudDirection, ownerName, collaborators) = extractSharingInfo(remote, currentUserEmail)
        val shareDirection = if (cloudDirection == ShareDirection.PERSONAL && existingLocal != null && isSharedByLink(existingLocal.id)) {
            ShareDirection.SHARED_BY_ME
        } else {
            cloudDirection
        }
        val remoteModifiedMs = parseIsoTimestamp(remote.modifiedTime)
        val remoteTitle = DriveRestClient.stripMarkdownExtension(remote.name)
        val remoteCanEdit = remote.capabilities?.canEdit ?: true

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
                    isPinned = parsed.isPinned,
                    canEdit = remoteCanEdit,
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

        // Re-read freshest Room row before mutating so concurrent local edits/pins/reminders aren't lost
        val freshLocal = noteDao.getNoteById(existingLocal.id) ?: return
        if (freshLocal.isDeletedLocally) return

        val hasLocalUnsyncedEdits = freshLocal.syncStatus == SyncStatus.PENDING_UPLOAD.name ||
            freshLocal.syncStatus == SyncStatus.CONFLICT.name ||
            freshLocal.syncStatus == SyncStatus.LOCAL_ONLY.name
        // An edit waiting to be uploaded says nothing about where the list is: only a move made here does, else editing
        // on one device would undo a move made on another
        val effectiveCollectionId =
            if (freshLocal.isMovePending || freshLocal.driveFileId.isNullOrBlank()) freshLocal.collectionId else resolvedCollectionId

        val remoteChecksumChanged = remote.md5Checksum != null &&
            remote.md5Checksum != freshLocal.driveMd5Checksum

        if (!remoteChecksumChanged) {
            saveIfUntouched(
                freshLocal,
                freshLocal.copy(
                    title = if (!hasLocalUnsyncedEdits && remoteTitle.isNotBlank()) remoteTitle else freshLocal.title,
                    canEdit = remoteCanEdit,
                    driveFileId = remote.id,
                    collectionId = effectiveCollectionId,
                    shareDirection = shareDirection.name,
                    ownerName = ownerName,
                    sharedWithCsv = collaborators.joinToString(","),
                    driveModifiedTime = remoteModifiedMs ?: freshLocal.driveModifiedTime,
                    driveMd5Checksum = remote.md5Checksum ?: freshLocal.driveMd5Checksum
                )
            )
            return
        }

        val remoteContent = remoteClient.downloadFileContent(token, remote.id)
        val latestAfterDownload = noteDao.getNoteById(freshLocal.id) ?: return
        if (latestAfterDownload.isDeletedLocally) return
        val stillHasUnsynced = latestAfterDownload.syncStatus == SyncStatus.PENDING_UPLOAD.name ||
            latestAfterDownload.syncStatus == SyncStatus.CONFLICT.name ||
            latestAfterDownload.syncStatus == SyncStatus.LOCAL_ONLY.name

        val keep = if (remoteCanEdit) withCloudCopy(latestAfterDownload.id, remoteTitle, remoteContent) else null
        if (keep is CloudCopy.Wait) return // the checksum stays the old one, so it is looked at again
        if (keep is CloudCopy.Keep && keep.content.rawMarkdown.trim() != remoteContent.trim()) {
            saveIfUntouched(
                latestAfterDownload,
                latestAfterDownload.withContent(keep.content).copy(
                    driveModifiedTime = remoteModifiedMs,
                    driveMd5Checksum = remote.md5Checksum,
                    collectionId = if (latestAfterDownload.isMovePending) latestAfterDownload.collectionId else effectiveCollectionId,
                    conflictRemoteMarkdown = null,
                    syncStatus = SyncStatus.PENDING_UPLOAD.name // saved over further on in this sync
                )
            )
            return
        }

        if (stillHasUnsynced && remoteContent.trim() != latestAfterDownload.rawMarkdown.trim()) {
            val both = if (remoteCanEdit) mergedWithCloud(latestAfterDownload, remoteTitle, remoteContent, remoteModifiedMs) else null
            if (both != null) {
                saveIfUntouched(
                    latestAfterDownload,
                    both.copy(
                        driveModifiedTime = remoteModifiedMs,
                        driveMd5Checksum = remote.md5Checksum,
                        collectionId = if (latestAfterDownload.isMovePending) latestAfterDownload.collectionId else effectiveCollectionId
                    )
                )
                return // saved over further on in this sync
            }
            saveIfUntouched(
                latestAfterDownload,
                latestAfterDownload.copy(
                    canEdit = remoteCanEdit,
                    driveFileId = remote.id,
                    collectionId = if (latestAfterDownload.isMovePending) latestAfterDownload.collectionId else effectiveCollectionId,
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

        val fallbackType = runCatching { NoteType.valueOf(latestAfterDownload.type) }.getOrDefault(NoteType.TEXT)
        val restored = restoreOverwritten(latestAfterDownload, remoteTitle, remoteContent, remoteModifiedMs)
            .takeIf { remoteCanEdit && !stillHasUnsynced }
        if (restored != null) {
            val both = MarkdownNoteParser.parse(restored.rawMarkdown, fallbackType = fallbackType)
            saveIfUntouched(
                latestAfterDownload,
                latestAfterDownload.copy(
                    title = restored.title,
                    type = both.type.name,
                    rawMarkdown = restored.rawMarkdown,
                    colorKey = both.color.key,
                    categoryKey = both.category.key,
                    isPinned = both.isPinned,
                    collectionId = if (latestAfterDownload.isMovePending) latestAfterDownload.collectionId else effectiveCollectionId,
                    driveModifiedTime = remoteModifiedMs,
                    driveMd5Checksum = remote.md5Checksum,
                    savedHereAt = null,
                    syncStatus = SyncStatus.PENDING_UPLOAD.name, // uploaded further on in this sync
                    updatedAt = System.currentTimeMillis()
                )
            )
            return
        }
        val parsed = MarkdownNoteParser.parse(remoteContent, fallbackType = fallbackType)
        val updatedEntity = latestAfterDownload.copy(
            title = remoteTitle.ifBlank { latestAfterDownload.title },
            type = parsed.type.name,
            rawMarkdown = remoteContent,
            colorKey = parsed.color.key,
            categoryKey = parsed.category.key,
            isPinned = parsed.isPinned,
            canEdit = remoteCanEdit,
            collectionId = if (latestAfterDownload.isMovePending) latestAfterDownload.collectionId else effectiveCollectionId,
            shareDirection = shareDirection.name,
            ownerName = ownerName,
            sharedWithCsv = collaborators.joinToString(","),
            driveFileId = remote.id,
            driveModifiedTime = remoteModifiedMs,
            driveMd5Checksum = remote.md5Checksum,
            syncStatus = if (parsed.isCorrupted) SyncStatus.FORMAT_ERROR.name else SyncStatus.SYNCED.name,
            conflictRemoteMarkdown = null,
            savedHereAt = null,
            updatedAt = remoteModifiedMs ?: System.currentTimeMillis()
        )
        if (!saveIfUntouched(latestAfterDownload, updatedEntity)) return
        if (remoteContent.trim() != latestAfterDownload.rawMarkdown.trim()) {
            onRemoteNoteUpdated(latestAfterDownload, updatedEntity)
        }
    }

    private fun NoteEntity.withContent(content: ShareContent): NoteEntity {
        val parsed = MarkdownNoteParser.parse(content.rawMarkdown, fallbackType = runCatching { NoteType.valueOf(type) }.getOrDefault(NoteType.TEXT))
        return copy(
            title = content.title,
            type = parsed.type.name,
            rawMarkdown = content.rawMarkdown,
            colorKey = parsed.color.key,
            categoryKey = parsed.category.key,
            isPinned = parsed.isPinned,
            updatedAt = System.currentTimeMillis()
        )
    }

    /**
     * Once started, a save runs to its end, also when the person types on or leaves the app (either cancels the caller).
     * Stopped halfway, a new list would have a file in the cloud nobody here knows of, and the next save would make a
     * second one: the list twice, for everyone.
     */
    private suspend fun pushLocalEntity(
        token: String,
        local: NoteEntity,
        parentFolderId: String?,
        forceOverwrite: Boolean,
        skipShareEmail: String? = null
    ): NoteEntity = withContext(NonCancellable) {
        // As it is now: it may have got its file while this save was waiting its turn
        val fileId = if (local.driveFileId.isNullOrBlank() && !forceOverwrite) noteDao.getNoteById(local.id)?.driveFileId else null
        if (fileId.isNullOrBlank()) saveToCloud(token, local, parentFolderId, forceOverwrite, skipShareEmail)
        else noteDao.getNoteById(local.id)?.let { saveToCloud(token, it, parentFolderId, forceOverwrite, skipShareEmail) } ?: local
    }

    private suspend fun saveToCloud(
        token: String,
        local: NoteEntity,
        parentFolderId: String?,
        forceOverwrite: Boolean,
        skipShareEmail: String?
    ): NoteEntity {
        if (local.driveFileId.isNullOrBlank()) {
            if (startedUploads.has(local.id)) {
                takeOverStartedFiles(remoteClient.listSamlistFiles(token))
                noteDao.getNoteById(local.id)?.takeIf { !it.driveFileId.isNullOrBlank() }?.let {
                    return saveToCloud(token, it, parentFolderId, forceOverwrite, skipShareEmail)
                }
            }
            startedUploads.start(local.id, local.title, local.rawMarkdown)
            onSavingToCloud(local)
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
                    .filter {
                        it.isNotEmpty() &&
                            !isPlaceholderEmail(it) &&
                            !it.equals(skipShareEmail?.trim(), ignoreCase = true)
                    }
                for (email in localCollaborators) {
                    quietly { remoteClient.shareFileWithEmail(token, created.id, email) }
                }
            }
            val updated = noteDao.change(local.id) { latest ->
                val editedDuringUpload = latest.rawMarkdown != local.rawMarkdown || latest.title != local.title
                latest.takeUnless { it.isDeletedLocally }?.copy(
                    driveFileId = created.id,
                    driveModifiedTime = parseIsoTimestamp(created.modifiedTime),
                    driveMd5Checksum = created.md5Checksum,
                    isMovePending = latest.collectionId != local.collectionId, // moved during the upload
                    // What was changed during the upload started from this
                    cloudBaseTitle = local.title.takeIf { editedDuringUpload },
                    cloudBaseMarkdown = local.rawMarkdown.takeIf { editedDuringUpload },
                    syncStatus = if (editedDuringUpload) SyncStatus.PENDING_UPLOAD.name else SyncStatus.SYNCED.name,
                    conflictRemoteMarkdown = null
                )
            }
            startedUploads.done(local.id)
            if (updated == null) quietly { remoteClient.trashFile(token, created.id) } // deleted here during the upload
            return updated ?: local
        }

        if (!forceOverwrite) {
            val latestRemote = remoteClient.getFileMetadata(token, local.driveFileId)
            // Remote file was deleted/unshared/trashed while we had local unsynced edits
            if (latestRemote == null || latestRemote.trashed) {
                val base = local.cloudBase
                val isOnlyMoved = base?.rawMarkdown == local.rawMarkdown && base.title == local.title
                if (local.shareDirection != ShareDirection.SHARED_WITH_ME.name && (isOnlyMoved || isFromLink(local))) {
                    // Deleted, and nobody wrote in it here. Only moved: that also happens by itself, when the news that it left a shared
                    // collection comes before the news that it was deleted. Uploaded again, it would be back for good
                    if (noteDao.getNoteById(local.id) == local) noteDao.deleteById(local.id)
                    return local
                }
                return if (local.shareDirection == ShareDirection.SHARED_WITH_ME.name) {
                    val detached = noteDao.change(local.id) {
                        it.copy(
                            driveFileId = null,
                            driveMd5Checksum = null,
                            shareDirection = ShareDirection.PERSONAL.name,
                            sharedWithCsv = "",
                            syncStatus = SyncStatus.PENDING_UPLOAD.name
                        )
                    } ?: return local
                    pushLocalEntity(token, detached, parentFolderId = parentFolderId, forceOverwrite = true)
                } else {
                    pushLocalEntity(
                        token = token,
                        local = local.copy(driveFileId = null, driveMd5Checksum = null),
                        parentFolderId = parentFolderId,
                        forceOverwrite = true,
                        skipShareEmail = skipShareEmail
                    )
                }
            }
            if (local.driveMd5Checksum != null &&
                latestRemote.md5Checksum != null &&
                latestRemote.md5Checksum != local.driveMd5Checksum
            ) {
                val remoteContent = remoteClient.downloadFileContent(token, local.driveFileId)
                val keep = withCloudCopy(local.id, DriveRestClient.stripMarkdownExtension(latestRemote.name), remoteContent)
                if (keep is CloudCopy.Wait) return local // still waiting to be uploaded
                if (keep is CloudCopy.Keep) {
                    // Shared by link: no need to ask which one to keep
                    val merged = rewrite(local.id) { fresh ->
                        if (fresh.rawMarkdown != local.rawMarkdown || fresh.title != local.title) return@rewrite null
                        fresh.withContent(keep.content).copy(driveMd5Checksum = latestRemote.md5Checksum, conflictRemoteMarkdown = null)
                    } ?: return local // edited meanwhile: the next sync takes it from there
                    return pushLocalEntity(token, merged, parentFolderId, forceOverwrite, skipShareEmail)
                }
                if (remoteContent.trim() != local.rawMarkdown.trim()) {
                    val remoteTitle = DriveRestClient.stripMarkdownExtension(latestRemote.name)
                    var isMerged = false
                    val merged = rewrite(local.id) { now ->
                        mergedWithCloud(now, remoteTitle, remoteContent, parseIsoTimestamp(latestRemote.modifiedTime))
                            ?.takeIf { now.driveMd5Checksum == local.driveMd5Checksum }
                            ?.copy(driveModifiedTime = parseIsoTimestamp(latestRemote.modifiedTime), driveMd5Checksum = latestRemote.md5Checksum)
                            ?.also { isMerged = true }
                    }
                    if (isMerged && merged != null) return pushLocalEntity(token, merged, parentFolderId, forceOverwrite, skipShareEmail)
                    return noteDao.change(local.id) {
                        it.takeIf { it.driveMd5Checksum == local.driveMd5Checksum }?.copy(
                            driveModifiedTime = parseIsoTimestamp(latestRemote.modifiedTime),
                            driveMd5Checksum = latestRemote.md5Checksum,
                            syncStatus = SyncStatus.CONFLICT.name,
                            conflictRemoteMarkdown = remoteContent
                        )
                    } ?: local // a sync took in another version meanwhile: the next one goes on from there
                }
            }
        }

        onSavingToCloud(local)
        val patched = remoteClient.updateMarkdownFile(
            accessToken = token,
            fileId = local.driveFileId,
            title = local.title,
            rawMarkdown = local.rawMarkdown,
            // A refusal (changed on another device just now) leaves it waiting: the next sync compares the two
            expectedChecksum = local.driveMd5Checksum.takeIf { !forceOverwrite }
        )
        local.cloudBase?.let { recentSaves.saved(local.id, it, ShareContent(local.title, local.rawMarkdown)) }
        return noteDao.change(local.id) { latest ->
            val editedDuringUpload = latest.rawMarkdown != local.rawMarkdown || latest.title != local.title
            latest.takeUnless { it.isDeletedLocally }?.copy(
                driveModifiedTime = parseIsoTimestamp(patched.modifiedTime),
                driveMd5Checksum = patched.md5Checksum,
                savedHereAt = parseIsoTimestamp(patched.modifiedTime),
                syncStatus = if (editedDuringUpload) SyncStatus.PENDING_UPLOAD.name else SyncStatus.SYNCED.name,
                conflictRemoteMarkdown = null,
                cloudBaseTitle = local.title.takeIf { editedDuringUpload },
                cloudBaseMarkdown = local.rawMarkdown.takeIf { editedDuringUpload }
            )
        } ?: local
    }

    /**
     * Versions up to 1.11.0 could upload a new list twice. Both files are the same list, and only the one saved last
     * counts, on every device (Web does the same): going from one to the other brought old content back at every sync.
     */
    private fun newestOfEach(files: List<DriveFileDto>): List<DriveFileDto> {
        val newest = files.groupBy { it.properties[DriveRestClient.PROP_NOTE_ID_KEY] ?: it.id }
            .mapValues { (_, same) -> same.maxBy { parseIsoTimestamp(it.modifiedTime) ?: 0L }.id }
        return files.filter { newest[it.properties[DriveRestClient.PROP_NOTE_ID_KEY] ?: it.id] == it.id }
    }

    /** Lists whose upload got no answer: the file it made after all is theirs, not a new list */
    private suspend fun takeOverStartedFiles(files: List<DriveFileDto>) {
        val all = noteDao.getAllNotesSnapshot()
        val known = all.mapNotNull { it.driveFileId }.toMutableSet()
        for (note in all.filter { it.driveFileId.isNullOrBlank() && startedUploads.has(it.id) }) {
            val file = startedUploads.find(note.id, files, known) ?: continue
            noteDao.change(note.id) {
                // Where it was put back then may not be where the list is now
                it.copy(driveFileId = file.id, driveMd5Checksum = file.md5Checksum, isMovePending = true, syncStatus = SyncStatus.PENDING_UPLOAD.name)
            }
            known += file.id
            startedUploads.done(note.id)
        }
    }

    private suspend fun takeOverStartedFolders(dao: CollectionDao, folders: List<DriveFileDto>) {
        val all = dao.getAllSnapshot()
        val known = all.mapNotNull { it.driveFolderId }.toMutableSet()
        for (col in all.filter { it.driveFolderId.isNullOrBlank() && startedUploads.has(it.id) }) {
            val folder = startedUploads.find(col.id, folders, known) ?: continue
            dao.change(col.id) { it.copy(driveFolderId = folder.id, syncStatus = SyncStatus.PENDING_UPLOAD.name) }
            known += folder.id
            startedUploads.done(col.id)
        }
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

/** Two saves closer than this were made without knowing of each other */
private const val SAVED_AT_ONCE_MS = 3_000L
