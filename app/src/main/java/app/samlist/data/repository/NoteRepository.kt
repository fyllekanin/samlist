package app.samlist.data.repository

import app.samlist.util.quietly
import app.samlist.data.grocery.GroceryAisle
import app.samlist.data.grocery.GroceryItemFormatter
import app.samlist.data.local.CollectionDao
import app.samlist.data.local.CollectionEntity
import app.samlist.data.local.GroceryHistoryDao
import app.samlist.data.local.GroceryHistoryEntity
import app.samlist.data.local.GroceryHistoryItem
import app.samlist.data.local.NoteDao
import app.samlist.data.local.NoteEntity
import app.samlist.data.local.SavedPlaceDao
import app.samlist.data.local.SavedPlaceEntity
import app.samlist.data.location.GeofenceSyncController
import app.samlist.data.location.NearbyStoreFinder
import app.samlist.data.location.NoOpGeofenceSyncController
import app.samlist.data.location.StoreAlertPolicy
import app.samlist.data.markdown.ListGroups
import app.samlist.data.markdown.ListsBackup
import app.samlist.data.markdown.MarkdownNoteParser
import app.samlist.data.model.DriveAccountState
import app.samlist.data.model.ListItem
import app.samlist.data.model.Note
import app.samlist.data.model.NoteCategory
import app.samlist.data.model.NoteCollection
import app.samlist.data.model.NoteColor
import app.samlist.data.model.NoteType
import app.samlist.data.model.SavedPlace
import app.samlist.data.model.ShareDirection
import app.samlist.data.model.SyncStatus
import app.samlist.data.reminder.NoOpReminderScheduler
import app.samlist.data.reminder.ReminderScheduler
import app.samlist.data.remote.DriveSyncGateway
import app.samlist.data.remote.JoinedShareLink
import app.samlist.data.remote.ShareFetchResult
import app.samlist.data.remote.ShareJoinException
import app.samlist.data.remote.ShareLinkClient
import app.samlist.data.remote.ShareLinkRecords
import app.samlist.data.remote.CollectionLinkStore
import app.samlist.data.remote.SharePushResult
import app.samlist.data.remote.ShareRoomWatcher
import app.samlist.data.remote.ShareSnapshotPayload
import app.samlist.data.remote.ShareSyncBase
import app.samlist.data.sync.NoteConflictMerger
import app.samlist.data.sync.OpenListChanges
import app.samlist.data.sync.ShareContent
import app.samlist.data.sync.CloudCopy
import app.samlist.data.sync.CheckMark
import app.samlist.data.sync.CheckMarks
import app.samlist.data.sync.ShareSnapshotMerger
import app.samlist.data.sync.ShareVersions
import android.util.Log
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.UUID

class NoteRepository(
    private val noteDao: NoteDao,
    private val driveSyncGateway: DriveSyncGateway,
    private val savedPlaceDao: SavedPlaceDao? = null,
    private val groceryHistoryDao: GroceryHistoryDao? = null,
    private val collectionDao: CollectionDao? = null,
    private val reminderScheduler: ReminderScheduler = NoOpReminderScheduler,
    private val geofenceController: GeofenceSyncController = NoOpGeofenceSyncController,
    private val shareLinkClient: ShareLinkClient? = null,
    collectionLinkStore: CollectionLinkStore? = null,
    private val onLocalChangeTriggerSync: () -> Unit = {},
    private val onNotesChanged: () -> Unit = {},
    /** Someone else's change arrived through a share link (previous → updated), e.g. for change notifications. */
    private val onRemoteShareUpdate: (previous: NoteEntity, updated: NoteEntity) -> Unit = { _, _ -> },
    /** Where lists are turned from Markdown into what screens show: never on the thread that draws */
    private val parsing: CoroutineDispatcher = Dispatchers.Default,
    /** The same one as the cloud sync has: what either writes into an open list, the editor's next save is merged with */
    private val openListChanges: OpenListChanges = OpenListChanges(),
    /** How long a deleted list can be brought back (shorter in tests) */
    private val undoDeleteMs: Long = UNDO_DELETE_MS
) {
    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + logFailures)
    private val widgetToggleMutex = Mutex()
    private val deletedCollectionChildren = mutableMapOf<String, List<String>>()

    /** Collections shared by link (null in tests / without share-link support) */
    val collectionLinks: CollectionLinkManager? =
        if (collectionLinkStore != null && shareLinkClient != null && collectionDao != null) {
            CollectionLinkManager(this, collectionLinkStore, shareLinkClient, noteDao, collectionDao, driveSyncGateway, repoScope)
        } else {
            null
        }

    init {
        shareLinkClient?.beforeStop = ::lookBeforeStop
    }

    internal fun notifyChanged() = onNotesChanged()

    internal fun triggerSync() = triggerBackgroundSyncIfConnected()

    /** A list with a share link deleted moments ago (its undo window still open) */
    internal fun isDeletePending(noteId: String): Boolean =
        recentlyDeletedAt[noteId]?.let { System.currentTimeMillis() - it < undoDeleteMs } == true

    /** Whether this device has loaded the connected cloud at least once */
    internal suspend fun hasCloudData(): Boolean =
        collectionDao?.getAllSnapshot()?.any { !it.driveFolderId.isNullOrBlank() } == true ||
            noteDao.getAllNotesSnapshot().any { !it.driveFileId.isNullOrBlank() }

    fun launchNonCancellable(block: suspend () -> Unit) {
        repoScope.launch {
            quietly { block() }
        }
    }

    /**
     * Sync status after a local change. A list with an unresolved conflict stays in conflict: marking it for upload
     * would replace the other version before the user has chosen.
     */
    private fun statusAfterEdit(note: NoteEntity): String = when {
        !driveSyncGateway.isConnected -> SyncStatus.LOCAL_ONLY.name
        note.syncStatus == SyncStatus.CONFLICT.name && note.conflictRemoteMarkdown != null -> SyncStatus.CONFLICT.name
        else -> SyncStatus.PENDING_UPLOAD.name
    }

    suspend fun clearDriveMetadataOnDisconnect() {
        driveSyncGateway.clearCachedAccountState()
        for (note in noteDao.getAllNotesSnapshot()) {
            if (!note.driveFileId.isNullOrBlank()) {
                noteDao.change(note.id) {
                    it.copy(
                        driveFileId = null,
                        driveModifiedTime = null,
                        driveMd5Checksum = null,
                        syncStatus = SyncStatus.LOCAL_ONLY.name
                    )
                }
            }
        }
        collectionDao?.getAllSnapshot()?.forEach { col ->
            if (!col.driveFolderId.isNullOrBlank()) {
                collectionDao.upsert(
                    col.copy(
                        driveFolderId = null,
                        syncStatus = SyncStatus.LOCAL_ONLY.name
                    )
                )
            }
        }
    }
    val accountState: StateFlow<DriveAccountState>
        get() = driveSyncGateway.accountState

    val isDriveConnected: Boolean
        get() = driveSyncGateway.isConnected

    fun observeAllNotes(): Flow<List<Note>> {
        return noteDao.observeAllNotes().map { entities ->
            parsed.of(entities)
        }.flowOn(parsing)
    }

    private val parsed = ParsedNotes()

    fun observeNotesInCollection(collectionId: String): Flow<List<Note>> {
        return noteDao.observeNotesInCollection(collectionId).map { entities ->
            parsed.of(entities)
        }.flowOn(parsing)
    }

    fun observeAllCollections(): Flow<List<NoteCollection>> {
        return collectionDao?.observeAll()?.map { list -> list.map { it.toDomain() } } ?: emptyFlow()
    }

    fun observeCollection(id: String): Flow<NoteCollection?> {
        return collectionDao?.observeById(id)?.map { it?.toDomain() } ?: emptyFlow()
    }

    suspend fun getCollection(id: String): NoteCollection? {
        return collectionDao?.getById(id)?.takeUnless { it.isDeletedLocally }?.toDomain()
    }

    suspend fun createCollection(
        title: String,
        color: NoteColor = NoteColor.DEFAULT
    ): NoteCollection {
        val now = System.currentTimeMillis()
        val entity = CollectionEntity(
            id = UUID.randomUUID().toString(),
            title = title.trim().ifBlank { "Untitled Collection" },
            colorKey = color.key,
            isPinned = false,
            shareDirection = ShareDirection.PERSONAL.name,
            ownerName = "You",
            sharedWithCsv = "",
            syncStatus = if (driveSyncGateway.isConnected) SyncStatus.PENDING_UPLOAD.name else SyncStatus.LOCAL_ONLY.name,
            createdAt = now,
            updatedAt = now
        )
        collectionDao?.upsert(entity)
        triggerBackgroundSyncIfConnected()
        return entity.toDomain()
    }

    suspend fun renameCollection(collectionId: String, newTitle: String) {
        val cleaned = newTitle.trim()
        if (cleaned.isEmpty()) return
        collectionLinks?.lookChosenHere(collectionId)
        setCollectionLook(collectionId) { it.copy(title = cleaned) }
    }

    /** Name and color; what comes from a shared collection is saved with this too, without counting as chosen here */
    internal suspend fun setCollectionLook(collectionId: String, look: (CollectionEntity) -> CollectionEntity) {
        collectionDao?.change(collectionId) { now ->
            look(now).takeIf { it != now }?.copy(
                syncStatus = if (driveSyncGateway.isConnected) SyncStatus.PENDING_UPLOAD.name else SyncStatus.LOCAL_ONLY.name,
                updatedAt = System.currentTimeMillis()
            )
        } ?: return
        triggerBackgroundSyncIfConnected()
        collectionLinks?.scheduleSync()
    }

    suspend fun updateCollectionColor(collectionId: String, color: NoteColor) {
        collectionLinks?.lookChosenHere(collectionId)
        setCollectionLook(collectionId) { it.copy(colorKey = color.key) }
    }

    suspend fun toggleCollectionPin(collectionId: String) {
        collectionDao?.change(collectionId) { it.copy(isPinned = !it.isPinned, updatedAt = System.currentTimeMillis()) }
    }

    suspend fun addCollectionCollaborator(
        collectionId: String,
        email: String,
        role: String = "writer"
    ): Result<Unit> {
        val cleanEmail = email.trim().lowercase()
        if (cleanEmail.isBlank()) return Result.success(Unit)
        val dao = collectionDao ?: return Result.success(Unit)
        val existing = dao.getById(collectionId) ?: return Result.success(Unit)
        val current = existing.sharedWithCsv
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toMutableSet()
        current.add(cleanEmail)
        val newDirection = if (existing.shareDirection == ShareDirection.SHARED_WITH_ME.name) {
            ShareDirection.SHARED_WITH_ME.name
        } else {
            ShareDirection.SHARED_BY_ME.name
        }
        dao.upsert(
            existing.copy(
                shareDirection = newDirection,
                sharedWithCsv = current.joinToString(","),
                updatedAt = System.currentTimeMillis()
            )
        )
        return if (driveSyncGateway.isConnected) {
            val result = driveSyncGateway.shareCollectionWithEmail(collectionId, cleanEmail, role)
            if (result.isFailure) {
                val latest = dao.getById(collectionId) ?: existing
                dao.upsert(
                    latest.copy(
                        shareDirection = existing.shareDirection,
                        sharedWithCsv = existing.sharedWithCsv
                    )
                )
            }
            result
        } else {
            Result.success(Unit)
        }
    }

    suspend fun removeCollectionCollaborator(collectionId: String, email: String): Result<Unit> {
        val dao = collectionDao ?: return Result.success(Unit)
        val existing = dao.getById(collectionId) ?: return Result.success(Unit)
        val remaining = existing.sharedWithCsv
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.equals(email.trim(), ignoreCase = true) }
        val newDirection = when {
            existing.shareDirection == ShareDirection.SHARED_WITH_ME.name -> ShareDirection.SHARED_WITH_ME.name
            remaining.isEmpty() -> ShareDirection.PERSONAL.name
            else -> ShareDirection.SHARED_BY_ME.name
        }
        dao.upsert(
            existing.copy(
                shareDirection = newDirection,
                sharedWithCsv = remaining.joinToString(","),
                updatedAt = System.currentTimeMillis()
            )
        )
        return if (driveSyncGateway.isConnected) {
            val result = driveSyncGateway.revokeCollectionShare(collectionId, email)
            if (result.isFailure) {
                val latest = dao.getById(collectionId) ?: existing
                dao.upsert(
                    latest.copy(
                        shareDirection = existing.shareDirection,
                        sharedWithCsv = existing.sharedWithCsv
                    )
                )
            }
            result
        } else {
            Result.success(Unit)
        }
    }

    suspend fun deleteCollection(collectionId: String): NoteCollection? {
        val dao = collectionDao ?: return null
        val existing = dao.getById(collectionId) ?: return null
        val snapshot = existing.toDomain()
        // A collection you share by link: stop the link (its lists stay yours)
        if (collectionLinks?.linkFor(existing) is CollectionLinkManager.Link.Owner) collectionLinks.stopSharing(collectionId)

        // Detach child notes to standalone AND move them out of the Drive folder BEFORE trashing
        // so Google Drive does not trash every list inside the collection
        val childNotes = noteDao.getAllNotesSnapshot().filter { it.collectionId == collectionId }
        deletedCollectionChildren[collectionId] = childNotes.map { it.id }
        var allChildMovesSucceeded = true
        for (old in childNotes) {
            // Moving the ones before it took time: it may have been edited since
            val child = noteDao.change(old.id) {
                it.copy(
                    collectionId = null,
                    isMovePending = !it.driveFileId.isNullOrBlank(),
                    syncStatus = statusAfterEdit(it)
                )
            } ?: continue
            if (!child.driveFileId.isNullOrBlank() && driveSyncGateway.isConnected) {
                val moveResult = driveSyncGateway.moveRemoteNoteToCollection(
                    driveFileId = child.driveFileId,
                    targetCollectionId = null,
                    previousCollectionId = collectionId
                )
                if (moveResult.isFailure) {
                    allChildMovesSucceeded = false
                } else {
                    moveConfirmed(child.id, null)
                }
            }
        }

        if (!existing.driveFolderId.isNullOrBlank() && driveSyncGateway.isConnected) {
            dao.upsert(existing.copy(isDeletedLocally = true))
            if (existing.shareDirection == ShareDirection.SHARED_WITH_ME.name) {
                triggerBackgroundSyncIfConnected()
            } else if (allChildMovesSucceeded) {
                val result = driveSyncGateway.deleteRemoteCollection(existing.driveFolderId)
                if (result.isSuccess) {
                    dao.deleteById(collectionId)
                } else {
                    triggerBackgroundSyncIfConnected()
                }
            } else {
                // Keep soft-deleted so sync retries moving remaining children before trashing folder
                triggerBackgroundSyncIfConnected()
            }
        } else {
            dao.deleteById(collectionId)
        }
        onNotesChanged()
        return snapshot
    }

    suspend fun restoreCollection(collection: NoteCollection) {
        val undeleted = collectionDao?.getById(collection.id)?.takeIf { it.isDeletedLocally }
        val entity = CollectionEntity.fromDomain(collection).copy(
            driveFolderId = undeleted?.driveFolderId,
            syncStatus = if (driveSyncGateway.isConnected) SyncStatus.PENDING_UPLOAD.name else SyncStatus.LOCAL_ONLY.name,
            updatedAt = System.currentTimeMillis()
        )
        collectionDao?.upsert(entity)
        val childIds = deletedCollectionChildren.remove(collection.id).orEmpty()
        for (childId in childIds) {
            val child = noteDao.getNoteById(childId) ?: continue
            if (!child.isDeletedLocally) {
                noteDao.change(child.id) {
                    it.copy(
                        collectionId = collection.id,
                        isMovePending = true,
                        syncStatus = statusAfterEdit(child)
                    )
                }
            }
        }
        triggerBackgroundSyncIfConnected()
    }

    /** The cloud has the list in this collection now (unless it was moved again meanwhile) */
    private suspend fun moveConfirmed(noteId: String, collectionId: String?) {
        noteDao.change(noteId) { note ->
            note.takeIf { it.isMovePending && it.collectionId == collectionId }?.copy(isMovePending = false)
        }
    }

    suspend fun moveNoteToCollection(noteId: String, targetCollectionId: String?) {
        var previousCollectionId: String? = null
        val existing = noteDao.change(noteId) { note ->
            previousCollectionId = note.collectionId
            note.takeIf { it.collectionId != targetCollectionId }?.copy(
                collectionId = targetCollectionId,
                isMovePending = !note.driveFileId.isNullOrBlank(),
                syncStatus = statusAfterEdit(note),
                updatedAt = System.currentTimeMillis()
            )
        } ?: return
        if (!existing.driveFileId.isNullOrBlank() && driveSyncGateway.isConnected) {
            val moved = driveSyncGateway.moveRemoteNoteToCollection(
                driveFileId = existing.driveFileId,
                targetCollectionId = targetCollectionId,
                previousCollectionId = previousCollectionId
            )
            if (moved.isSuccess) moveConfirmed(noteId, targetCollectionId)
        }
        collectionLinks?.scheduleSync()
        triggerBackgroundSyncIfConnected()
    }

    // ---- Moving lists, with what it means for who can see them (Web: `store/move-lists.feature.ts`) ----------------

    private suspend fun describeMove(note: NoteEntity): MovePlan.MovingList {
        val from = note.collectionId?.let { collectionDao?.getById(it) }
        val room = shareLinkClient?.getOwnedLink(note.id)?.roomId
        val fromShared = collectionLinks?.hasLiveLink(from) == true
        val theirs = ShareLinkClient.isJoinedNoteId(note.id)
        val direct = !fromShared || shareLinkClient?.getJoinedLink(note.id)?.direct == true
        return MovePlan.MovingList(
            theirs = theirs,
            link = when {
                theirs -> if (direct) MovePlan.LinkKind.OWN else MovePlan.LinkKind.COLLECTION
                room == null -> MovePlan.LinkKind.NONE
                collectionLinks?.createdByCollection(from, room) == true -> MovePlan.LinkKind.COLLECTION
                else -> MovePlan.LinkKind.OWN
            },
            fromShared = fromShared
        )
    }

    /** False for someone else's list you only have through its collection: you can only take it out, for everyone */
    suspend fun canMove(noteId: String): Boolean {
        if (!ShareLinkClient.isJoinedNoteId(noteId)) return true
        return MovePlan.canMove(describeMove(noteDao.getNoteById(noteId) ?: return false))
    }

    private suspend fun isSharedCollection(collectionId: String?): Boolean =
        collectionLinks?.isShared(collectionId?.let { collectionDao?.getById(it) }) == true

    /** What moving these lists would change; `plan.confirm` false: nobody's access changes, just move */
    suspend fun moveQuestion(noteIds: List<String>, targetId: String?): MoveQuestion {
        val notes = noteIds.mapNotNull { noteDao.getNoteById(it) }
            .filter { it.canEdit && it.collectionId != targetId && canMove(it.id) }
        val lists = notes.map { describeMove(it) }
        val leaving = notes.filterIndexed { i, _ -> lists[i].fromShared }
            .mapNotNull { n -> n.collectionId?.let { collectionDao?.getById(it)?.title } }
        val toShared = isSharedCollection(targetId)
        return MoveQuestion(
            noteIds = notes.map { it.id },
            targetId = targetId,
            title = notes.singleOrNull()?.title,
            type = notes.singleOrNull()?.let { n -> NoteType.entries.firstOrNull { it.name == n.type } },
            targetTitle = targetId?.let { collectionDao?.getById(it)?.title },
            toShared = toShared,
            leaving = leaving.distinct(),
            plan = MovePlan.of(lists, toShared)
        )
    }

    private val moveMutex = Mutex()

    /** Moves lists; [stopLinks] is the person's choice for share links that could go either way (see [MovePlan]) */
    suspend fun moveNotes(noteIds: List<String>, targetId: String?, stopLinks: Boolean) = moveMutex.withLock {
        val toShared = isSharedCollection(targetId)
        var sharingChanged = toShared
        for (id in noteIds) {
            val note = noteDao.getNoteById(id)?.takeIf { it.canEdit && it.collectionId != targetId } ?: continue
            val list = describeMove(note)
            val from = note.collectionId?.let { collectionDao?.getById(it) }
            val room = shareLinkClient?.getOwnedLink(id)?.roomId
            if (list.fromShared) sharingChanged = true
            shareLinkClient?.forgetStoppedRoom(id)
            val target = targetId?.let { collectionDao?.getById(it) }
            shareLinkClient?.saveMovedHere(id, collectionLinks?.linkFor(from)?.roomId, collectionLinks?.linkFor(target)?.roomId)
            if (MovePlan.stopsLink(list, stopLinks)) {
                takeLastChanges(id)
                // Stopped further down, once the old collection has let go of it: its people then just see it leave
                detachShareLink(id)?.let {
                    shareLinkClient?.queueRevoke(it.roomId, it.ownerToken)
                    if (toShared) shareLinkClient?.saveReplacedRoom(id, it.roomId)
                }
            }
            if (room != null) collectionLinks?.forgetCreated(from, room)
            moveNoteToCollection(id, targetId)
        }
        if (sharingChanged) {
            repoScope.launch {
                quietly { syncShareLinkRecords() } // first, so your other devices can tell that it was you
                quietly { collectionLinks?.syncAll() }
                shareLinkClient?.flushRevokes()
            }
        }
    }

    fun observeNote(id: String): Flow<Note?> {
        return noteDao.observeNoteById(id).map { it?.toDomain() }
    }

    fun observeSavedPlaces(): Flow<List<SavedPlace>> {
        return savedPlaceDao?.observeAll()?.map { list -> list.map { it.toDomain() } } ?: emptyFlow()
    }

    fun observeGroceryHistory(): Flow<List<GroceryHistoryItem>> {
        return groceryHistoryDao?.observeAll()?.map { list -> list.map { it.toDomain() } } ?: emptyFlow()
    }

    suspend fun recordGroceryItemAdded(rawText: String) {
        val dao = groceryHistoryDao ?: return
        val details = GroceryItemFormatter.parseExisting(rawText)
        val normalized = GroceryItemFormatter.normalizeName(details.name)
        if (normalized.isBlank()) return
        val now = System.currentTimeMillis()
        val existing = dao.getByNormalizedName(normalized)
        val updated = if (existing != null) {
            existing.copy(
                displayName = details.name,
                defaultQuantity = details.quantity ?: existing.defaultQuantity,
                defaultNote = details.note ?: existing.defaultNote,
                purchaseCount = existing.purchaseCount + 1,
                lastAddedAt = now
            )
        } else {
            GroceryHistoryEntity(
                normalizedName = normalized,
                displayName = details.name,
                defaultQuantity = details.quantity,
                defaultNote = details.note,
                purchaseCount = 1,
                lastAddedAt = now
            )
        }
        dao.upsert(updated)
    }

    suspend fun recordGroceryItemChecked(rawText: String) {
        val dao = groceryHistoryDao ?: return
        val details = GroceryItemFormatter.parseExisting(rawText)
        val normalized = GroceryItemFormatter.normalizeName(details.name)
        if (normalized.isBlank()) return
        val now = System.currentTimeMillis()
        val existing = dao.getByNormalizedName(normalized)
        val updated = if (existing != null) {
            existing.copy(
                displayName = details.name,
                lastCheckedAt = now
            )
        } else {
            GroceryHistoryEntity(
                normalizedName = normalized,
                displayName = details.name,
                defaultQuantity = details.quantity,
                defaultNote = details.note,
                purchaseCount = 1,
                lastAddedAt = now,
                lastCheckedAt = now
            )
        }
        dao.upsert(updated)
    }

    suspend fun updateGroceryItemPreferences(
        name: String,
        defaultQuantity: String?,
        defaultNote: String?,
        customAisle: GroceryAisle?,
        isFavorite: Boolean,
        recurrenceDays: Int?
    ) {
        val dao = groceryHistoryDao ?: return
        val normalized = GroceryItemFormatter.normalizeName(name)
        if (normalized.isBlank()) return
        val now = System.currentTimeMillis()
        val existing = dao.getByNormalizedName(normalized)
        val updated = (existing ?: GroceryHistoryEntity(
            normalizedName = normalized,
            displayName = name.trim(),
            purchaseCount = 1,
            lastAddedAt = now
        )).copy(
            displayName = name.trim(),
            defaultQuantity = defaultQuantity?.trim()?.takeIf { it.isNotEmpty() },
            defaultNote = defaultNote?.trim()?.takeIf { it.isNotEmpty() },
            aisleKey = customAisle?.key,
            isFavorite = isFavorite,
            recurrenceDays = recurrenceDays
        )
        dao.upsert(updated)
    }

    suspend fun getNote(id: String): Note? {
        return noteDao.getNoteById(id)?.takeUnless { it.isDeletedLocally }?.toDomain()
    }

    suspend fun getActionableNotesForPlace(place: SavedPlace): List<Note> {
        return noteDao.getAllNotesSnapshot()
            .filterNot { it.isDeletedLocally }
            .map { it.toDomain() }
            .filter { StoreAlertPolicy.doesNoteMatchPlace(it, place) }
    }

    /** Edits, new lists or deletes on this device that haven't reached the cloud */
    suspend fun hasPendingCloudChanges(): Boolean = noteDao.getAllNotesSnapshot().any {
        !ShareLinkClient.isJoinedNoteId(it.id) &&
            (it.isDeletedLocally || it.driveFileId == null || it.syncStatus == SyncStatus.PENDING_UPLOAD.name)
    }

    suspend fun syncNow(explicitAccessToken: String? = null, quiet: Boolean = false): Result<Unit> {
        val result = driveSyncGateway.syncAll(explicitAccessToken, quiet).onSuccess {
            onNotesChanged()
        }
        syncShareLinkRecords()
        syncAllShareLinks()
        return result
    }

    suspend fun pushSingleNote(noteId: String): Result<Unit> {
        if (!driveSyncGateway.isConnected) return Result.success(Unit)
        return driveSyncGateway.pushSingleNote(noteId, forceOverwrite = false)
    }

    suspend fun pullSingleNote(noteId: String): Result<Boolean> {
        if (!driveSyncGateway.isConnected) return Result.success(false)
        return driveSyncGateway.pullSingleNote(noteId).onSuccess { changed ->
            if (changed) onNotesChanged()
        }
    }

    suspend fun applyRemoteLiveSnapshot(
        noteId: String,
        title: String,
        type: NoteType,
        color: NoteColor,
        category: NoteCategory,
        rawMarkdown: String
    ) {
        val existing = noteDao.getNoteById(noteId) ?: return
        if (existing.isDeletedLocally) return
        noteDao.change(existing.id) {
            it.copy(
                title = title,
                type = type.name,
                colorKey = color.key,
                categoryKey = category.key,
                rawMarkdown = rawMarkdown,
                updatedAt = System.currentTimeMillis()
            )
        }
        onNotesChanged()
    }

    suspend fun createNote(
        type: NoteType,
        title: String = "",
        color: NoteColor = NoteColor.DEFAULT,
        category: NoteCategory = NoteCategory.NONE,
        collectionId: String? = null,
        initialSharedWith: List<String> = emptyList()
    ): Note {
        val now = System.currentTimeMillis()
        val rawMarkdown = MarkdownNoteParser.serialize(type = type, color = color, category = category)
        val parentCollection = collectionId?.let { collectionDao?.getById(it)?.toDomain() }
        val effectiveSharedWith = if (initialSharedWith.isNotEmpty()) {
            initialSharedWith
        } else {
            parentCollection?.sharedWith.orEmpty()
        }
        val parentEntity = collectionId?.let { collectionDao?.getById(it) }
        val inLinkedCollection = collectionLinks?.linkFor(parentEntity) != null
        val direction = when {
            // Your own list in a collection shared by link: you share it with everyone in it
            inLinkedCollection -> ShareDirection.SHARED_BY_ME
            parentCollection != null -> parentCollection.shareDirection
            effectiveSharedWith.isNotEmpty() -> ShareDirection.SHARED_BY_ME
            else -> ShareDirection.PERSONAL
        }
        val entity = NoteEntity(
            id = UUID.randomUUID().toString(),
            title = title,
            type = type.name,
            rawMarkdown = rawMarkdown,
            colorKey = color.key,
            categoryKey = category.key,
            collectionId = collectionId,
            locationAlertEnabled = category != NoteCategory.NONE,
            isPinned = false,
            shareDirection = direction.name,
            ownerName = if (inLinkedCollection) "You" else parentCollection?.ownerName ?: "You",
            sharedWithCsv = effectiveSharedWith.joinToString(","),
            syncStatus = if (driveSyncGateway.isConnected) SyncStatus.PENDING_UPLOAD.name else SyncStatus.LOCAL_ONLY.name,
            createdAt = now,
            updatedAt = now
        )
        noteDao.upsert(entity)
        if (inLinkedCollection) collectionLinks.scheduleSync()
        triggerBackgroundSyncIfConnected()
        return entity.toDomain()
    }

    suspend fun saveStructuredNote(
        noteId: String,
        title: String,
        type: NoteType,
        color: NoteColor,
        category: NoteCategory,
        plainText: String,
        items: List<ListItem>,
        isArchived: Boolean? = null,
        /** Starts from what the editor last read, which others may have changed since */
        fromEditor: Boolean = false,
        /** What the change was made to: the list may have changed since */
        startedFrom: ShareContent? = null
    ) {
        val existing = noteDao.getNoteById(noteId) ?: return
        if (isJoinedShareLinkRevoked(noteId)) return // read-only copy: the owner stopped sharing
        val archivedFlag = isArchived ?: existing.toDomain().isArchived
        val rawMarkdown = MarkdownNoteParser.serialize(
            type = type,
            plainText = plainText,
            items = items,
            color = color,
            category = category,
            isArchived = archivedFlag,
            isPinned = existing.isPinned
        )
        var before = existing.rawMarkdown
        val updated = noteDao.change(noteId) { fresh ->
            before = fresh.rawMarkdown
            val mine = ShareContent(title, rawMarkdown)
            val now = ShareContent(fresh.title, fresh.rawMarkdown)
            val reconciled = when {
                fromEditor -> openListChanges.merge(noteId, now, mine)
                startedFrom != null && startedFrom != now -> ShareSnapshotMerger.merge(startedFrom, mine, now)
                else -> mine
            }
            if (reconciled.rawMarkdown == rawMarkdown && reconciled.title == title) {
                fresh.copy(
                    title = title,
                    type = type.name,
                    colorKey = color.key,
                    categoryKey = category.key,
                    rawMarkdown = rawMarkdown,
                    syncStatus = statusAfterEdit(fresh),
                    updatedAt = System.currentTimeMillis()
                )
            } else {
                // Share sync changed this list under the editor: keep both sides' edits
                val merged = MarkdownNoteParser.parse(reconciled.rawMarkdown, fallbackType = type)
                fresh.copy(
                    title = reconciled.title,
                    type = merged.type.name,
                    colorKey = merged.color.key,
                    categoryKey = merged.category.key,
                    rawMarkdown = reconciled.rawMarkdown,
                    syncStatus = statusAfterEdit(fresh),
                    updatedAt = System.currentTimeMillis()
                )
            }
        } ?: return
        changedHere(noteId, before, updated.rawMarkdown)
        if (updated.rawMarkdown != rawMarkdown || updated.title != title) openListChanges.readAgain(noteId)
        triggerBackgroundSyncIfConnected()
        pushShareLinkAsync(updated)
    }

    private fun changedHere(noteId: String, before: String, after: String) {
        val client = shareLinkClient ?: return
        if (before == after) return
        client.goneItems.changed(ShareLinkClient.inCloud(noteId), before, after, null)
        val roomId = liveRoom(client, noteId) ?: return
        client.goneItems.changed(roomId, before, after, client.getBase(noteId, roomId)?.rawMarkdown)
    }

    suspend fun saveRawMarkdown(
        noteId: String,
        title: String,
        rawMarkdown: String
    ) {
        val existing = noteDao.getNoteById(noteId) ?: return
        if (isJoinedShareLinkRevoked(noteId)) return // read-only copy: the owner stopped sharing
        val reconciled = openListChanges.merge(noteId, ShareContent(existing.title, existing.rawMarkdown), ShareContent(title, rawMarkdown))
        if (reconciled.rawMarkdown != rawMarkdown || reconciled.title != title) openListChanges.readAgain(noteId)
        saveRawMarkdownInternal(existing, reconciled.title, reconciled.rawMarkdown)
    }

    private suspend fun saveRawMarkdownInternal(existing: NoteEntity, title: String, rawMarkdown: String) {
        val fallbackType = runCatching { NoteType.valueOf(existing.type) }.getOrDefault(NoteType.TEXT)
        val fallbackColor = NoteColor.fromKey(existing.colorKey)
        val fallbackCategory = NoteCategory.fromKey(existing.categoryKey)
        val parsed = MarkdownNoteParser.parse(
            rawMarkdown = rawMarkdown,
            fallbackType = fallbackType,
            fallbackColor = fallbackColor,
            fallbackCategory = fallbackCategory
        )
        val updated = noteDao.change(existing.id) { it.copy(
            title = title,
            type = parsed.type.name,
            colorKey = parsed.color.key,
            categoryKey = parsed.category.key,
            rawMarkdown = rawMarkdown,
            syncStatus = when {
                parsed.isCorrupted -> SyncStatus.FORMAT_ERROR.name
                else -> statusAfterEdit(existing)
            },
            updatedAt = System.currentTimeMillis()
        ) } ?: return
        if (!parsed.isCorrupted) {
            changedHere(existing.id, existing.rawMarkdown, rawMarkdown)
            triggerBackgroundSyncIfConnected()
            pushShareLinkAsync(updated)
        }
    }

    suspend fun updateReminder(noteId: String, reminderAtMs: Long?) {
        val existing = noteDao.getNoteById(noteId) ?: return
        noteDao.change(noteId) { it.copy(reminderAt = reminderAtMs) }
        if (reminderAtMs != null) {
            reminderScheduler.schedule(noteId, reminderAtMs)
        } else {
            reminderScheduler.cancel(noteId)
        }
    }

    suspend fun updateCategoryAndLocationAlert(
        noteId: String,
        category: NoteCategory,
        locationAlertEnabled: Boolean,
        targetPlaceId: String? = null
    ) {
        val existing = noteDao.getNoteById(noteId) ?: return
        val domain = existing.toDomain()
        val effectiveLocationEnabled = category != NoteCategory.NONE && locationAlertEnabled
        val effectiveTargetPlaceId = if (effectiveLocationEnabled) targetPlaceId else null
        val rawMarkdown = if (domain.parsedContent.isCorrupted) {
            existing.rawMarkdown
        } else {
            MarkdownNoteParser.serialize(
                type = domain.type,
                plainText = domain.parsedContent.plainText,
                items = domain.parsedContent.items,
                color = domain.color,
                category = category,
                isArchived = domain.isArchived,
                isPinned = existing.isPinned
            )
        }
        noteDao.change(existing.id) {
            it.copy(
                categoryKey = category.key,
                locationAlertEnabled = effectiveLocationEnabled,
                targetPlaceId = effectiveTargetPlaceId,
                rawMarkdown = rawMarkdown,
                syncStatus = statusAfterEdit(existing),
                updatedAt = System.currentTimeMillis()
            )
        }
        triggerBackgroundSyncIfConnected()
    }

    suspend fun savePlace(place: SavedPlace) {
        savedPlaceDao?.upsert(SavedPlaceEntity.fromDomain(place))
        geofenceController.refreshGeofences()
    }

    suspend fun savePlaces(places: List<SavedPlace>) {
        if (places.isEmpty()) return
        val dao = savedPlaceDao ?: return
        val existing = dao.getAllSnapshot()
        // Never overwrite or re-enable a store already saved or excluded (e.g. workplace)
        val filtered = places.filter { candidate ->
            existing.none { saved ->
                val dist = NearbyStoreFinder.haversineMeters(
                    saved.latitude,
                    saved.longitude,
                    candidate.latitude,
                    candidate.longitude
                )
                (saved.isExcluded && dist < 60) ||
                    (saved.name.equals(candidate.name, ignoreCase = true) && dist < 150)
            }
        }
        if (filtered.isEmpty()) return
        dao.upsertAll(filtered.map { SavedPlaceEntity.fromDomain(it) })
        geofenceController.refreshGeofences()
    }

    suspend fun togglePlaceEnabled(placeId: String) {
        val dao = savedPlaceDao ?: return
        val existing = dao.getById(placeId) ?: return
        dao.upsert(existing.copy(isEnabled = !existing.isEnabled))
        geofenceController.refreshGeofences()
    }

    suspend fun togglePlaceExcluded(placeId: String) {
        val dao = savedPlaceDao ?: return
        val existing = dao.getById(placeId) ?: return
        val nowExcluded = !existing.isExcluded
        dao.upsert(
            existing.copy(
                isExcluded = nowExcluded,
                isEnabled = if (nowExcluded) false else true
            )
        )
        geofenceController.refreshGeofences()
    }

    suspend fun deletePlace(placeId: String) {
        savedPlaceDao?.deleteById(placeId)
        geofenceController.refreshGeofences()
    }

    suspend fun resolveConflictKeepMine(noteId: String): Result<Unit> {
        val existing = noteDao.getNoteById(noteId) ?: return Result.success(Unit)
        noteDao.change(existing.id) {
            it.copy(
                syncStatus = SyncStatus.PENDING_UPLOAD.name,
                conflictRemoteMarkdown = null,
                updatedAt = System.currentTimeMillis()
            )
        }
        return if (driveSyncGateway.isConnected) {
            driveSyncGateway.pushSingleNote(noteId, forceOverwrite = true)
        } else {
            Result.success(Unit)
        }
    }

    suspend fun resolveConflictKeepRemote(noteId: String): Result<Unit> {
        val existing = noteDao.getNoteById(noteId) ?: return Result.success(Unit)
        val remoteMd = existing.conflictRemoteMarkdown ?: return Result.success(Unit)
        val fallbackType = runCatching { NoteType.valueOf(existing.type) }.getOrDefault(NoteType.TEXT)
        val parsed = MarkdownNoteParser.parse(remoteMd, fallbackType = fallbackType)
        noteDao.change(existing.id) {
            it.copy(
                type = parsed.type.name,
                colorKey = parsed.color.key,
                categoryKey = parsed.category.key,
                rawMarkdown = remoteMd,
                syncStatus = if (parsed.isCorrupted) SyncStatus.FORMAT_ERROR.name else SyncStatus.SYNCED.name,
                conflictRemoteMarkdown = null,
                updatedAt = System.currentTimeMillis()
            )
        }
        return Result.success(Unit)
    }

    suspend fun resolveConflictMergeBoth(noteId: String): Result<Unit> {
        val existing = noteDao.getNoteById(noteId) ?: return Result.success(Unit)
        val remoteMd = existing.conflictRemoteMarkdown ?: return Result.success(Unit)
        val noteType = runCatching { NoteType.valueOf(existing.type) }.getOrDefault(NoteType.TEXT)
        val mergedMd = NoteConflictMerger.merge(
            type = noteType,
            localMarkdown = existing.rawMarkdown,
            remoteMarkdown = remoteMd
        )
        val mergedParsed = MarkdownNoteParser.parse(mergedMd, fallbackType = noteType)
        noteDao.change(existing.id) {
            it.copy(
                rawMarkdown = mergedMd,
                colorKey = mergedParsed.color.key,
                categoryKey = mergedParsed.category.key,
                syncStatus = if (driveSyncGateway.isConnected) SyncStatus.PENDING_UPLOAD.name else SyncStatus.LOCAL_ONLY.name,
                conflictRemoteMarkdown = null,
                updatedAt = System.currentTimeMillis()
            )
        }
        onNotesChanged()
        return if (driveSyncGateway.isConnected) {
            driveSyncGateway.pushSingleNote(noteId, forceOverwrite = true)
        } else {
            Result.success(Unit)
        }
    }

    suspend fun togglePin(noteId: String) {
        val changed = noteDao.change(noteId) { existing ->
            val domain = existing.toDomain()
            val nextPinned = !existing.isPinned
            val raw = if (!domain.parsedContent.isCorrupted) {
                MarkdownNoteParser.serialize(
                    type = domain.type,
                    plainText = domain.parsedContent.plainText,
                    items = domain.parsedContent.items,
                    color = domain.color,
                    category = domain.category,
                    isArchived = domain.isArchived,
                    isPinned = nextPinned
                )
            } else {
                existing.rawMarkdown
            }
            val nextSyncStatus = if (domain.canEdit && driveSyncGateway.isConnected) {
                statusAfterEdit(existing)
            } else {
                existing.syncStatus
            }
            existing.copy(
                isPinned = nextPinned,
                rawMarkdown = raw,
                syncStatus = nextSyncStatus
            )
        } ?: return
        if (changed.canEdit) {
            triggerBackgroundSyncIfConnected()
        }
        onNotesChanged()
    }

    suspend fun addCollaborator(noteId: String, email: String, role: String = "writer"): Result<Unit> {
        val cleanEmail = email.trim().lowercase()
        if (cleanEmail.isBlank()) return Result.success(Unit)
        val existing = noteDao.getNoteById(noteId) ?: return Result.success(Unit)
        val current = existing.sharedWithCsv
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toMutableSet()
        current.add(cleanEmail)
        val newDirection = if (existing.shareDirection == ShareDirection.SHARED_WITH_ME.name) {
            ShareDirection.SHARED_WITH_ME.name
        } else {
            ShareDirection.SHARED_BY_ME.name
        }
        noteDao.change(existing.id) {
            it.copy(
                shareDirection = newDirection,
                sharedWithCsv = current.joinToString(","),
                updatedAt = System.currentTimeMillis()
            )
        }
        return if (driveSyncGateway.isConnected) {
            val result = driveSyncGateway.shareNoteWithEmail(noteId, cleanEmail, role)
            if (result.isFailure) {
                val latest = noteDao.getNoteById(noteId) ?: existing
                noteDao.change(latest.id) {
                    it.copy(
                        shareDirection = existing.shareDirection,
                        sharedWithCsv = existing.sharedWithCsv
                    )
                }
            }
            result
        } else {
            Result.success(Unit)
        }
    }

    suspend fun removeCollaborator(noteId: String, email: String): Result<Unit> {
        val existing = noteDao.getNoteById(noteId) ?: return Result.success(Unit)
        val remaining = existing.sharedWithCsv
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.equals(email.trim(), ignoreCase = true) }
        val newDirection = when {
            existing.shareDirection == ShareDirection.SHARED_WITH_ME.name -> ShareDirection.SHARED_WITH_ME.name
            remaining.isEmpty() -> ShareDirection.PERSONAL.name
            else -> ShareDirection.SHARED_BY_ME.name
        }
        noteDao.change(existing.id) {
            it.copy(
                shareDirection = newDirection,
                sharedWithCsv = remaining.joinToString(","),
                updatedAt = System.currentTimeMillis()
            )
        }
        return if (driveSyncGateway.isConnected) {
            val result = driveSyncGateway.revokeShare(noteId, email)
            if (result.isFailure) {
                val latest = noteDao.getNoteById(noteId) ?: existing
                noteDao.change(latest.id) {
                    it.copy(
                        shareDirection = existing.shareDirection,
                        sharedWithCsv = existing.sharedWithCsv
                    )
                }
            }
            result
        } else {
            Result.success(Unit)
        }
    }

    /** What deleting a list does to others who have it */
    enum class DeleteEffect { ONLY_MINE, ENDS_SHARING, LEAVES_COLLECTION, REMOVES_FOR_EVERYONE, LEAVES_LIST }

    data class DeleteQuestion(val noteId: String, val title: String, val type: NoteType, val effect: DeleteEffect, val collectionTitle: String?)

    suspend fun deleteQuestion(noteId: String): DeleteQuestion? {
        val note = getNote(noteId) ?: return null
        val collection = note.collectionId?.let { collectionDao?.getById(it) }?.takeIf { collectionLinks?.hasLiveLink(it) == true }
        val isJoined = ShareLinkClient.isJoinedNoteId(noteId)
        val effect = when {
            isJoined && collection != null -> DeleteEffect.REMOVES_FOR_EVERYONE
            isJoined -> DeleteEffect.LEAVES_LIST
            collection != null -> DeleteEffect.LEAVES_COLLECTION
            note.isShared || shareLinkClient?.getOwnedLink(noteId) != null -> DeleteEffect.ENDS_SHARING
            else -> DeleteEffect.ONLY_MINE
        }
        return DeleteQuestion(noteId, note.title, note.type, effect, collection?.title)
    }

    suspend fun backupText(): String =
        ListsBackup.text(noteDao.getAllNotesSnapshot().filterNot { it.isDeletedLocally }.map { it.toDomain() }.sortedByDescending { it.updatedAt })

    /** Whether the list is (still) here */
    fun observeExists(noteId: String): Flow<Boolean> = noteDao.observeNoteById(noteId).map { it != null }.distinctUntilChanged()

    suspend fun deleteNote(noteId: String): Note? {
        val existing = noteDao.getNoteById(noteId) ?: return null
        val snapshot = existing.toDomain()
        if (ShareLinkClient.isJoinedNoteId(noteId)) {
            // Not ours to trash: deleting a joined list = leaving it (else share sync would re-create it)
            reminderScheduler.cancel(noteId)
            sendBeforeLeaving(noteId)
            leaveJoinedShareLink(noteId)
            return snapshot
        }
        reminderScheduler.cancel(noteId)
        val inCloud = !existing.driveFileId.isNullOrBlank() && driveSyncGateway.isConnected
        if (inCloud || shareLinkClient?.getOwnedLink(noteId) != null) {
            // Its cloud file and its share link go once the undo window has passed: undo then needs nothing back
            recentlyDeletedAt[noteId] = System.currentTimeMillis()
            repoScope.launch {
                delay(undoDeleteMs + 100)
                if (isDeletePending(noteId)) return@launch // undone and deleted again: that delete has its own timer
                finishDelete(noteId)
                revokeOrphanedOwnedLinks()
            }
        }
        if (inCloud && existing.shareDirection != ShareDirection.SHARED_WITH_ME.name) {
            noteDao.change(noteId) { it.copy(isDeletedLocally = true) }
        } else if (!existing.driveFileId.isNullOrBlank() &&
            driveSyncGateway.isConnected &&
            existing.shareDirection == ShareDirection.SHARED_WITH_ME.name
        ) {
            noteDao.change(noteId) { it.copy(isDeletedLocally = true) }
            triggerBackgroundSyncIfConnected()
        } else {
            noteDao.deleteById(noteId)
        }
        if (existing.collectionId != null) collectionLinks?.scheduleSync()
        onNotesChanged()
        return snapshot
    }

    /** Deletes the cloud file of a deleted list. If that fails (or the app is closed first), the next sync does it. */
    internal suspend fun finishDelete(noteId: String) {
        val note = noteDao.getNoteById(noteId)?.takeIf { it.isDeletedLocally } ?: return
        val fileId = note.driveFileId ?: return
        if (note.shareDirection == ShareDirection.SHARED_WITH_ME.name) return // left at the next sync
        if (driveSyncGateway.deleteRemoteNote(fileId).isFailure) return triggerBackgroundSyncIfConnected()
        if (noteDao.getNoteById(noteId)?.isDeletedLocally == true) noteDao.deleteById(noteId)
        if (note.collectionId != null) collectionLinks?.scheduleSync()
    }

    suspend fun restoreNote(note: Note) {
        recentlyDeletedAt.remove(note.id)
        // Not deleted in the cloud yet: keep its file instead of uploading a second one
        // and what this phone knows of it, or its old text would go over what another device wrote in it meanwhile
        val undeleted = noteDao.getNoteById(note.id)?.isDeletedLocally == true &&
            noteDao.change(note.id) { it.copy(isDeletedLocally = false) } != null
        if (!undeleted) noteDao.upsert(NoteEntity.fromDomain(note).copy(
            driveFileId = null,
            driveMd5Checksum = null,
            isMovePending = false,
            syncStatus = if (driveSyncGateway.isConnected) SyncStatus.PENDING_UPLOAD.name else SyncStatus.LOCAL_ONLY.name,
            updatedAt = System.currentTimeMillis()
        ))
        note.reminderAt?.takeIf { it > System.currentTimeMillis() }?.let {
            reminderScheduler.schedule(note.id, it)
        }
        triggerBackgroundSyncIfConnected()
        if (note.collectionId != null) collectionLinks?.scheduleSync()
    }

    suspend fun duplicateNote(sourceNoteId: String, copySuffix: String): Note? {
        val source = noteDao.getNoteById(sourceNoteId)?.takeUnless { it.isDeletedLocally }?.toDomain()
            ?: return null
        val now = System.currentTimeMillis()
        val uncheckedItems = source.parsedContent.items.map { it.copy(id = UUID.randomUUID().toString(), isChecked = false) }
        val newTitle = buildString {
            append(source.title.trim().ifBlank { copySuffix })
            if (source.title.isNotBlank()) {
                append(" (")
                append(copySuffix)
                append(")")
            }
        }
        val rawMarkdown = if (source.parsedContent.isCorrupted) {
            source.rawMarkdown
        } else {
            MarkdownNoteParser.serialize(
                type = source.type,
                plainText = source.parsedContent.plainText,
                items = uncheckedItems,
                color = source.color,
                category = source.category
            )
        }
        val parentCol = source.collectionId?.let { collectionDao?.getById(it)?.toDomain() }
        val safeCollectionId = if (parentCol != null && parentCol.canEdit && parentCol.shareDirection != ShareDirection.SHARED_WITH_ME) {
            source.collectionId
        } else {
            null
        }
        val entity = NoteEntity(
            id = UUID.randomUUID().toString(),
            title = newTitle,
            type = source.type.name,
            rawMarkdown = rawMarkdown,
            colorKey = source.color.key,
            categoryKey = source.category.key,
            collectionId = safeCollectionId,
            locationAlertEnabled = source.locationAlertEnabled,
            targetPlaceId = source.targetPlaceId,
            isPinned = false,
            canEdit = true,
            shareDirection = ShareDirection.PERSONAL.name,
            ownerName = "You",
            sharedWithCsv = "",
            syncStatus = if (driveSyncGateway.isConnected) SyncStatus.PENDING_UPLOAD.name else SyncStatus.LOCAL_ONLY.name,
            createdAt = now,
            updatedAt = now
        )
        noteDao.upsert(entity)
        triggerBackgroundSyncIfConnected()
        return entity.toDomain()
    }

    data class AppendItemsResult(
        val addedCount: Int = 0,
        val reUncheckedName: String? = null,
        val duplicateName: String? = null
    )

    suspend fun appendItemsToNote(noteId: String, rawLines: List<String>): AppendItemsResult {
        val cleaned = rawLines.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleaned.isEmpty()) return AppendItemsResult()
        val existing = noteDao.getNoteById(noteId)?.takeUnless { it.isDeletedLocally } ?: return AppendItemsResult()
        val domain = existing.toDomain()
        if (!domain.canEdit || domain.parsedContent.isCorrupted) return AppendItemsResult()
        val isGrocery = domain.type == NoteType.CHECKLIST && domain.category == NoteCategory.GROCERY

        val formattedLines = cleaned.map { line ->
            if (isGrocery) {
                val parsed = GroceryItemFormatter.parseQuickInput(line)
                GroceryItemFormatter.format(parsed.name, parsed.quantity, parsed.note)
            } else {
                line
            }
        }

        if (domain.type == NoteType.TEXT) {
            val combined = buildString {
                val prev = domain.parsedContent.plainText.trimEnd()
                if (prev.isNotEmpty()) append(prev).append("\n\n")
                append(formattedLines.joinToString("\n"))
            }
            saveStructuredNote(
                noteId = noteId,
                title = domain.title,
                type = NoteType.TEXT,
                color = domain.color,
                category = domain.category,
                plainText = combined,
                items = emptyList(),
                isArchived = domain.isArchived,
                startedFrom = ShareContent(existing.title, existing.rawMarkdown)
            )
            return AppendItemsResult(addedCount = formattedLines.size)
        }

        val currentItems = domain.parsedContent.items.toMutableList()
        val normKey: (String) -> String = { text ->
            if (isGrocery) GroceryItemFormatter.normalizeName(text) else text.trim().lowercase()
        }
        val addedForHistory = mutableListOf<String>()
        var reUncheckedName: String? = null
        var duplicateName: String? = null
        val inGroup = if (isGrocery) null else ListGroups.idsInGroupAddedTo(currentItems, null)?.toMutableSet()
        for (line in formattedLines) {
            val norm = normKey(line)
            val same = { it: ListItem -> (inGroup == null || it.id in inGroup) && normKey(it.text) == norm }
            val checkedIdx = currentItems.indexOfFirst { it.isChecked && same(it) }
            val alreadyActive = currentItems.any { !it.isChecked && same(it) }
            when {
                checkedIdx >= 0 -> {
                    currentItems[checkedIdx] = currentItems[checkedIdx].copy(text = line, isChecked = false)
                    addedForHistory += line
                    reUncheckedName = line
                }
                !alreadyActive -> {
                    val item = ListItem(text = line, isChecked = false)
                    currentItems += item
                    inGroup?.add(item.id)
                    addedForHistory += line
                }
                else -> {
                    duplicateName = line
                }
            }
        }
        if (addedForHistory.isNotEmpty()) {
            saveStructuredNote(
                noteId = noteId,
                title = domain.title,
                type = domain.type,
                color = domain.color,
                category = domain.category,
                plainText = "",
                items = currentItems,
                isArchived = domain.isArchived,
                startedFrom = ShareContent(existing.title, existing.rawMarkdown)
            )
            if (isGrocery) {
                addedForHistory.forEach { recordGroceryItemAdded(it) }
            }
        }
        return AppendItemsResult(
            addedCount = addedForHistory.size,
            reUncheckedName = reUncheckedName,
            duplicateName = duplicateName
        )
    }

    /** A list archived from inside it, with what archiving took away, so the screen you land on can offer to undo it */
    data class JustArchived(val noteId: String, val wasPinned: Boolean, val reminderAt: Long?)

    private val _justArchived = MutableStateFlow<JustArchived?>(null)
    val justArchived: StateFlow<JustArchived?> = _justArchived

    fun archivedMessageShown() {
        _justArchived.value = null
    }

    suspend fun undoArchive(archived: JustArchived) {
        val note = noteDao.getNoteById(archived.noteId)?.takeUnless { it.isDeletedLocally } ?: return
        if (!note.toDomain().isArchived) return
        toggleArchive(archived.noteId)
        if (archived.wasPinned) togglePin(archived.noteId)
        archived.reminderAt?.takeIf { it > System.currentTimeMillis() }?.let { updateReminder(archived.noteId, it) }
    }

    suspend fun toggleArchive(noteId: String): Boolean {
        val existing = noteDao.getNoteById(noteId)?.takeUnless { it.isDeletedLocally } ?: return false
        val domain = existing.toDomain()
        if (!domain.canEdit || domain.parsedContent.isCorrupted) return domain.isArchived
        val nextArchived = !domain.isArchived
        val raw = MarkdownNoteParser.serialize(
            type = domain.type,
            plainText = domain.parsedContent.plainText,
            items = domain.parsedContent.items,
            color = domain.color,
            category = domain.category,
            isArchived = nextArchived
        )
        if (nextArchived) {
            reminderScheduler.cancel(noteId)
        }
        noteDao.change(existing.id) {
            it.copy(
                rawMarkdown = raw,
                isPinned = if (nextArchived) false else existing.isPinned,
                reminderAt = if (nextArchived) null else existing.reminderAt,
                syncStatus = statusAfterEdit(existing),
                updatedAt = System.currentTimeMillis()
            )
        }
        triggerBackgroundSyncIfConnected()
        _justArchived.value =
            if (nextArchived) JustArchived(noteId, existing.isPinned, existing.reminderAt) else null
        return nextArchived
    }

    suspend fun toggleChecklistItemByTextOrIndex(
        noteId: String,
        itemText: String? = null,
        uncheckedPosition: Int = -1
    ) = widgetToggleMutex.withLock {
        val existing = noteDao.getNoteById(noteId)?.takeUnless { it.isDeletedLocally } ?: return@withLock
        val domain = existing.toDomain()
        if (domain.type != NoteType.CHECKLIST || !domain.canEdit) return@withLock
        val items = domain.parsedContent.items.toMutableList()
        val targetIdx = if (!itemText.isNullOrBlank()) {
            // Never fall back to positional index when itemText is known (prevents double-tap checking off the next item)
            items.indexOfFirst { !it.isChecked && it.text == itemText }.takeIf { it >= 0 } ?: return@withLock
        } else {
            val uncheckedIndices = items.indices.filter { !items[it].isChecked && ListGroups.groupName(items[it].text) == null }
            uncheckedIndices.getOrNull(uncheckedPosition) ?: return@withLock
        }
        val toggled = items[targetIdx].copy(isChecked = true)
        items[targetIdx] = toggled
        saveStructuredNote(
            noteId = noteId,
            title = domain.title,
            type = domain.type,
            color = domain.color,
            category = domain.category,
            plainText = "",
            items = items,
            isArchived = domain.isArchived,
            startedFrom = ShareContent(existing.title, existing.rawMarkdown)
        )
        if (domain.category == NoteCategory.GROCERY) {
            recordGroceryItemChecked(toggled.text)
        }
    }

    suspend fun getSnapshotNotes(): List<Note> {
        return noteDao.getAllNotesSnapshot()
            .filterNot { it.isDeletedLocally }
            .map { it.toDomain() }
    }

    suspend fun findFeaturedGroceryOrPinnedNoteId(): String? {
        return getSnapshotNotes()
            .filterNot { it.isArchived }
            .sortedWith(
                compareByDescending<Note> { it.isPinned && it.category == NoteCategory.GROCERY }
                    .thenByDescending { it.category == NoteCategory.GROCERY && it.type == NoteType.CHECKLIST }
                    .thenByDescending { it.isPinned }
                    .thenByDescending { it.type == NoteType.CHECKLIST }
                    .thenByDescending { it.updatedAt }
            )
            .firstOrNull()
            ?.id
    }

    // -------------------------------------------------------------------------
    // Universal E2E Share Links (Google Drive <-> Dropbox <-> Guests)
    //
    // Each list's relay snapshot is synced by [syncShareNote]: fetch -> compare against the device-local
    // base (last synced version) -> pull / push / 3-way merge -> versioned PUT (409 => retry).
    // -------------------------------------------------------------------------

    /** One lock per list (as on Web): a slow list never holds up syncing the others. */
    private val shareSyncMutexes = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
    private val sharePushQueued: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** The editor has read this list and shows it as it is in [note]. */
    fun shownInEditor(note: Note) = openListChanges.shown(note.id, ShareContent(note.title, note.rawMarkdown))


    /** Emits a noteId whenever share sync changed that list's local content (editor should reload). */
    val shareContentChanged: SharedFlow<String> get() = openListChanges.listsToReadAgain

    fun getShareLinkUrl(noteId: String): String? = shareLinkClient?.getShareUrlForNote(noteId)

    fun isJoinedShareLink(noteId: String): Boolean = shareLinkClient?.getJoinedLink(noteId) != null

    /** True when the owner stopped sharing a list you joined (you keep a read-only copy). */
    fun isJoinedShareLinkRevoked(noteId: String): Boolean = shareLinkClient?.getJoinedLink(noteId)?.revoked == true

    /** Relay room of a live (non-revoked) share link for this list, or null. */
    fun shareLinkRoomId(noteId: String): String? {
        val client = shareLinkClient ?: return null
        client.getOwnedLink(noteId)?.let { return it.roomId }
        return client.getJoinedLink(noteId)?.takeIf { !it.revoked }?.roomId
    }

    fun createShareRoomWatcher(): ShareRoomWatcher? = shareLinkClient?.createRoomWatcher()

    /** Who ticked what off in a list shared by link (`RowIds.keys` -> who) */
    fun observeCheckedBy(noteId: String): Flow<Map<String, CheckMark>> =
        shareLinkClient?.checkedBy?.map { it[noteId].orEmpty() }?.distinctUntilChanged() ?: flowOf(emptyMap())

    fun myCheckMark(): CheckMark = CheckMark(myShareName(""), shareLinkClient?.clientId.orEmpty().take(8))

    internal fun myShareName(fallback: String): String =
        driveSyncGateway.accountState.value.displayName?.takeIf { it.isNotBlank() }
            ?: driveSyncGateway.accountState.value.email?.substringBefore("@")?.takeIf { it.isNotBlank() }
            ?: fallback

    suspend fun createOrGetShareLink(noteId: String): Result<String> {
        val client = shareLinkClient ?: return Result.failure(IllegalStateException("Share links unavailable"))
        client.getShareUrlForNote(noteId)?.let { return Result.success(it) }
        // Another of your devices may have shared this list since the last sync: reuse its link
        if (driveSyncGateway.isConnected) {
            quietly { syncShareLinkRecords() }
            client.getShareUrlForNote(noteId)?.let { return Result.success(it) }
        }
        val existing = noteDao.getNoteById(noteId) ?: return Result.failure(IllegalStateException("List not found"))
        val content = ShareSnapshotMerger.shared(existing.title, existing.rawMarkdown)
        val saved = client.savedToCloud(noteId)
        val versions = client.versionsForNewLink(noteId, existing.cloudBase, content)
        val res = client.createShareRoom(
            noteId = noteId,
            payload = ShareSnapshotPayload(
                title = content.title,
                rawMarkdown = content.rawMarkdown,
                updatedAt = existing.updatedAt,
                updatedBy = myShareName("Owner"),
                versions = versions
            ),
            driveFileId = existing.driveFileId
        )
        return res.map { (link, url) ->
            client.saveBase(noteId, ShareSyncBase(link.version, content.title, content.rawMarkdown, link.roomId, versions = versions))
            client.forgetSavedToCloud(noteId, saved) // the link has them; told again later, they would look newer than they are
            // As it is now: it may have been edited while the link was being made
            noteDao.change(noteId) { now ->
                now.takeIf { it.shareDirection == ShareDirection.PERSONAL.name }?.copy(shareDirection = ShareDirection.SHARED_BY_ME.name)
            }?.let { onNotesChanged() }
            onShareLinksChanged()
            url
        }
    }

    suspend fun resetShareLink(noteId: String): Result<String> {
        revokeShareLink(noteId)
        return createOrGetShareLink(noteId)
    }

    private val recentlyDeletedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * Revokes share links of lists that no longer exist (deleted here, on another device or in the cloud), so guests
     * see "owner stopped sharing" instead of a live list nobody owns. Lists deleted moments ago are left alone until
     * their undo window has passed.
     */
    suspend fun revokeOrphanedOwnedLinks() {
        val client = shareLinkClient ?: return
        val now = System.currentTimeMillis()
        for (link in client.ownedLinks.value.values.toList()) {
            val note = noteDao.getNoteById(link.noteId)
            if (note != null && !note.isDeletedLocally) {
                recentlyDeletedAt.remove(link.noteId)
                continue
            }
            val deletedAt = recentlyDeletedAt[link.noteId]
            if (deletedAt != null && now - deletedAt < undoDeleteMs) continue
            quietly { revokeShareLink(link.noteId) }
            recentlyDeletedAt.remove(link.noteId)
        }
    }

    suspend fun revokeShareLink(noteId: String): Boolean {
        val client = shareLinkClient ?: return false
        takeLastChanges(noteId)
        val link = detachShareLink(noteId) ?: return true
        return client.deleteRoom(link.roomId, link.ownerToken)
    }

    /** Before a link stops: what others changed until now, or things they removed come back and what they wrote is gone */
    private suspend fun takeLastChanges(noteId: String) {
        if (shareLinkClient?.getOwnedLink(noteId) == null) return
        quietly { withTimeoutOrNull(LAST_CHANGES_MS) { syncShareNote(noteId) } }
    }

    /** Links stopped on this phone. A sync still under way must not join them: your own list would be there twice */
    internal val stoppedHere: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /**
     * Others can go on writing until the link really stops, which without a connection takes a while: that comes along.
     * False when it couldn't be looked at: then it is not to be stopped yet either.
     */
    private suspend fun lookBeforeStop(roomId: String): Boolean {
        val client = shareLinkClient ?: return true
        val look = client.changeLastLooks()[roomId] ?: return true
        if (!look.taken) {
            val isHere = noteDao.getNoteById(look.noteId)?.isDeletedLocally == false
            if (isHere && !rescueFromLink(look.noteId, roomId, look.key)) return false
            client.changeLastLooks { it - roomId }
            return true
        }
        val res = client.fetchSnapshot(roomId, look.key)
        if (res is ShareFetchResult.Error) return false
        val base = ShareSnapshotMerger.shared(look.title, look.rawMarkdown)
        if (res is ShareFetchResult.Ok) {
            val theirs = ShareSnapshotMerger.shared(res.snapshot.title, res.snapshot.rawMarkdown)
            repeat(MAX_SHARE_SYNC_ATTEMPTS) {
                val note = noteDao.getNoteById(look.noteId)?.takeIf { !it.isDeletedLocally && it.canEdit } ?: return@repeat
                val mine = ShareSnapshotMerger.shared(note.title, note.rawMarkdown)
                val both = ShareSnapshotMerger.merge(base, mine, theirs)
                if (theirs == base || both == mine || saveMerged(note, both)) {
                    client.changeLastLooks { it - roomId }
                    return true
                }
            }
        }
        client.changeLastLooks { it - roomId }
        return true
    }

    /** One of two links this list got goes; [content] has been [taken] along from it so far */
    private fun lookAgainAt(noteId: String, roomId: String, key: String, content: ShareContent, taken: Boolean) {
        shareLinkClient?.changeLastLooks { it + (roomId to ShareLinkClient.LastLook(noteId, key, content.title, content.rawMarkdown, taken)) }
    }

    /** The list stops using its link here; the caller stops the link itself (`deleteRoom` / `queueRevoke`) */
    private suspend fun detachShareLink(noteId: String): app.samlist.data.remote.OwnedShareLink? {
        val client = shareLinkClient ?: return null
        val link = client.getOwnedLink(noteId)
        if (link != null) {
            client.getBase(noteId, link.roomId)?.let { base ->
                client.changeLastLooks { it + (link.roomId to ShareLinkClient.LastLook(noteId, link.key, base.title, base.rawMarkdown)) }
            }
            stoppedHere.add(link.roomId)
            client.rememberVersions(noteId)
            client.addTombstone(link.roomId)
            client.removeOwnedLink(noteId)
            removeJoinedTwins(setOf(link.roomId))
        }
        client.removeBase(noteId)
        openListChanges.forget(noteId)
        val existing = noteDao.getNoteById(noteId)
        if (existing != null && existing.sharedWithCsv.isBlank() && existing.shareDirection == ShareDirection.SHARED_BY_ME.name) {
            noteDao.change(noteId) { it.copy(shareDirection = ShareDirection.PERSONAL.name) }
            onNotesChanged()
        }
        onShareLinksChanged()
        return link
    }

    suspend fun joinShareLink(rawUrl: String): Result<String> {
        val client = shareLinkClient
            ?: return Result.failure(ShareJoinException(ShareJoinException.Reason.UNAVAILABLE, "Share links unavailable"))
        val parsed = ShareLinkClient.parseShareLinkUrl(rawUrl)
            ?: return Result.failure(ShareJoinException(ShareJoinException.Reason.INVALID_LINK, "Invalid share link"))
        // Your own link: open your list instead of joining it as a second copy
        client.ownedLinks.value.values.firstOrNull { it.roomId == parsed.roomId }?.let { owned ->
            if (noteDao.getNoteById(owned.noteId) != null) return Result.success(owned.noteId)
        }
        return joinShareRoom(parsed.roomId, parsed.key, collectionId = null)
    }

    /** Joins a list room (from a list link, or a list in a shared collection: then it goes into [collectionId]). */
    suspend fun joinShareRoom(roomId: String, key: String, collectionId: String?): Result<String> {
        val client = shareLinkClient
            ?: return Result.failure(ShareJoinException(ShareJoinException.Reason.UNAVAILABLE, "Share links unavailable"))
        val parsed = app.samlist.data.remote.ParsedShareLink(roomId, key)
        return when (val fetched = client.fetchSnapshot(parsed.roomId, parsed.key)) {
            is ShareFetchResult.Revoked -> Result.failure(ShareJoinException(ShareJoinException.Reason.GONE, "This shared list is no longer available."))
            is ShareFetchResult.Error -> Result.failure(IllegalStateException(fetched.message))
            is ShareFetchResult.Ok -> {
                val noteId = "${ShareLinkClient.JOINED_NOTE_ID_PREFIX}${parsed.roomId}"
                val previous = noteDao.getNoteById(noteId)
                val direct = collectionId == null || client.getJoinedLink(noteId)?.direct == true
                noteDao.upsert(buildJoinedEntity(noteId, fetched, previous).let { if (collectionId != null) it.copy(collectionId = collectionId) else it })
                client.saveJoinedLink(
                    JoinedShareLink(
                        noteId = noteId,
                        roomId = parsed.roomId,
                        key = parsed.key,
                        version = fetched.version,
                        updatedAt = System.currentTimeMillis(),
                        revoked = false,
                        changedAt = System.currentTimeMillis(),
                        direct = direct
                    )
                )
                client.saveBase(noteId, ShareSyncBase(fetched.version, fetched.snapshot.title, ShareSnapshotMerger.withoutPersonalFlags(fetched.snapshot.rawMarkdown), roomId))
                onNotesChanged()
                onShareLinksChanged()
                Result.success(noteId)
            }
        }
    }

    /** What was written here and not sent yet reaches the others before the list goes away here (if there is a connection) */
    internal suspend fun sendBeforeLeaving(noteId: String) {
        val link = shareLinkClient?.getJoinedLink(noteId)?.takeIf { !it.revoked } ?: return
        val note = noteDao.getNoteById(noteId) ?: return
        val base = shareLinkClient.getBase(noteId, link.roomId) ?: return
        if (ShareSnapshotMerger.shared(note.title, note.rawMarkdown) == ShareSnapshotMerger.shared(base.title, base.rawMarkdown)) return
        quietly { withTimeoutOrNull(LAST_CHANGES_MS) { syncShareNote(noteId) } }
    }

    /** [byOthers]: the link was stopped or replaced, the person didn't choose to leave */
    suspend fun leaveJoinedShareLink(noteId: String, byOthers: Boolean = false) {
        if (byOthers) shareLinkClient?.let { client -> client.getJoinedLink(noteId)?.let { takeOverUnsent(client, it) } }
        shareLinkClient?.getJoinedLink(noteId)?.let { shareLinkClient.addTombstone(it.roomId) }
        shareLinkClient?.removeJoinedLink(noteId)
        shareLinkClient?.removeBase(noteId)
        openListChanges.forget(noteId)
        noteDao.deleteById(noteId)
        onNotesChanged()
        onShareLinksChanged()
        collectionLinks?.scheduleSync()
    }

    private fun buildJoinedEntity(noteId: String, fetched: ShareFetchResult.Ok, existing: NoteEntity?): NoteEntity {
        val rawMarkdown = ShareSnapshotMerger.withoutPersonalFlags(fetched.snapshot.rawMarkdown)
        val parsedMd = MarkdownNoteParser.parse(rawMarkdown)
        val now = System.currentTimeMillis()
        return NoteEntity(
            id = noteId,
            title = fetched.snapshot.title,
            type = parsedMd.type.name,
            colorKey = parsedMd.color.key,
            categoryKey = parsedMd.category.key,
            rawMarkdown = rawMarkdown,
            isPinned = existing?.isPinned ?: false,
            canEdit = true,
            collectionId = existing?.collectionId,
            shareDirection = ShareDirection.SHARED_WITH_ME.name,
            ownerName = fetched.snapshot.updatedBy.ifBlank { "Shared link" },
            sharedWithCsv = "",
            driveFileId = null,
            driveModifiedTime = null,
            syncStatus = SyncStatus.LOCAL_ONLY.name,
            isDeletedLocally = false,
            createdAt = existing?.createdAt ?: now,
            updatedAt = fetched.updatedAt
        )
    }

    /** Called after every local save: coalesces into one background sync per list. */
    private fun pushShareLinkAsync(entity: NoteEntity) {
        val client = shareLinkClient ?: return
        if (client.getOwnedLink(entity.id) == null && client.getJoinedLink(entity.id)?.revoked != false) return
        if (!sharePushQueued.add(entity.id)) return // a queued sync will read the latest DB state anyway
        repoScope.launch { syncShareNote(entity.id) }
    }

    /** Syncs one share-linked list with its relay snapshot. Returns true if local content changed. */
    suspend fun syncShareNote(noteId: String): Boolean =
        shareSyncMutexes.computeIfAbsent(noteId) { Mutex() }.withLock { syncShareNoteLocked(noteId) }

    /**
     * The cloud's copy of an own list with a link. The link decides what is in the list, for everyone; the cloud's copy
     * may be older, or saved by another of your devices that hasn't told the link yet. So one the link knows is
     * ignored. Any other is left alone for a moment ([CloudCopy.Wait]), as the link mostly hears of it within seconds.
     * After that it can only add to what is here: something missing from it may just not have reached it.
     * When this phone is the one behind, its own version mustn't go to the cloud either: the link brings it up to date first.
     * Null when the cloud's copy is to be used as it is.
     */
    suspend fun withCloudCopy(noteId: String, title: String, rawMarkdown: String): CloudCopy? {
        val client = shareLinkClient ?: return null
        val owned = client.getOwnedLink(noteId) ?: return null
        val cloud = ShareSnapshotMerger.shared(title, rawMarkdown)
        val before = noteDao.getNoteById(noteId) ?: return null
        if (ShareSnapshotMerger.shared(before.title, before.rawMarkdown) == cloud) return null
        val res = client.fetchSnapshot(owned.roomId, owned.key)
        when (res) {
            is ShareFetchResult.Revoked -> return null
            is ShareFetchResult.Ok -> {
                val now = ShareVersions.id(ShareSnapshotMerger.shared(res.snapshot.title, res.snapshot.rawMarkdown))
                client.linkVersions[noteId] = ShareVersions.with(res.snapshot.versions, listOf(now))
            }
            is ShareFetchResult.Error -> Unit
        }
        val versions = client.linkVersions[noteId] ?: client.getBase(noteId, owned.roomId)?.versions.orEmpty()
        val id = ShareVersions.id(cloud)
        val known = ShareVersions.has(versions, id, since = null)
        val mine = noteDao.getNoteById(noteId) ?: return null
        fun own(raw: String) = ShareSnapshotMerger.withOwnFlags(
            raw, mine.rawMarkdown, mine.cloudBaseMarkdown, rawMarkdown, unsaved = mine.syncStatus != SyncStatus.SYNCED.name
        )
        if (known) {
            unknownCopies.remove(noteId)
            val synced = client.getBase(noteId, owned.roomId)?.versions?.lastOrNull()
            if (synced == null) {
                // This phone has only just heard of the link, so what it has can be older than either: never over the cloud's copy
                if (mine.syncStatus == SyncStatus.SYNCED.name) return null
                val here = ShareSnapshotMerger.shared(mine.title, mine.rawMarkdown)
                fun latest(version: String) = versions.indexOfLast { it.substringAfter(':') == version }
                val latestHere = latest(ShareVersions.id(here))
                return when {
                    latestHere > latest(id) -> CloudCopy.Keep(ShareContent(mine.title, own(mine.rawMarkdown)))
                    // Unsaved, but an older version all the same: an earlier link brought it
                    latestHere >= 0 -> CloudCopy.Keep(ShareContent(cloud.title, own(cloud.rawMarkdown)))
                    mine.cloudBase != null -> null // written here: merged from what it started from
                    else -> ShareSnapshotMerger.mergeWithoutBase(here, cloud, localIsNewer = true).let { CloudCopy.Keep(ShareContent(it.title, own(it.rawMarkdown))) }
                }
            }
            if (res is ShareFetchResult.Ok && synced in versions && ShareVersions.has(versions, id, since = synced)) {
                repoScope.launch { quietly { syncShareNote(noteId) } }
                lookAtCloudAgainSoon()
                return CloudCopy.Wait
            }
            return CloudCopy.Keep(ShareContent(mine.title, own(mine.rawMarkdown)))
        }
        val first = unknownCopies[noteId]?.takeIf { it.first == id }
        if (first == null) unknownCopies[noteId] = id to System.currentTimeMillis()
        if (first == null || System.currentTimeMillis() - first.second < UNKNOWN_COPY_WAIT_MS) {
            lookAtCloudAgainSoon()
            return CloudCopy.Wait
        }
        unknownCopies.remove(noteId)
        val both = ShareSnapshotMerger.mergeWithoutBase(ShareSnapshotMerger.shared(mine.title, mine.rawMarkdown), cloud, localIsNewer = false)
        val next = ShareContent(both.title, own(both.rawMarkdown))
        if (next.title != mine.title || next.rawMarkdown != mine.rawMarkdown) {
            // An editor with the list open takes it over, instead of saving over it
            openListChanges.rewritten(noteId, ShareContent(mine.title, mine.rawMarkdown), next)
            openListChanges.readAgain(noteId)
        }
        return CloudCopy.Keep(next)
    }

    /** Cloud copies the link hasn't heard of (version id), and since when */
    private val unknownCopies = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Long>>()
    private var checkAgainJob: kotlinx.coroutines.Job? = null

    private fun lookAtCloudAgainSoon() {
        if (checkAgainJob?.isActive == true) return
        checkAgainJob = repoScope.launch {
            delay(4_000L)
            triggerBackgroundSyncIfConnected()
        }
    }

    /** The link a list is shared through right now */
    private fun liveRoom(client: ShareLinkClient, noteId: String): String? =
        client.getOwnedLink(noteId)?.roomId ?: client.getJoinedLink(noteId)?.takeIf { !it.revoked }?.roomId

    private suspend fun syncShareNoteLocked(noteId: String): Boolean {
        val client = shareLinkClient ?: return false
        var changedLocally = false
        repeat(MAX_SHARE_SYNC_ATTEMPTS) {
            sharePushQueued.remove(noteId)
            val owned = client.getOwnedLink(noteId)
            val joined = client.getJoinedLink(noteId)?.takeIf { !it.revoked }
            val roomId = owned?.roomId ?: joined?.roomId ?: return changedLocally
            val key = owned?.key ?: joined?.key ?: return changedLocally

            val fetched = client.fetchSnapshot(roomId, key)
            // Stopped, left or replaced by another link while we fetched: whatever this link says no longer counts
            if (liveRoom(client, noteId) != roomId) return@repeat
            val res = when (fetched) {
                is ShareFetchResult.Ok -> fetched
                is ShareFetchResult.Revoked -> {
                    handleShareRevoked(noteId, isOwner = owned != null)
                    return changedLocally
                }
                is ShareFetchResult.Error -> return changedLocally
            }
            // Compare and merge without personal flags (pinned/archived stay per person)
            val remote = ShareSnapshotMerger.shared(res.snapshot.title, res.snapshot.rawMarkdown)
            // A save by a version up to 1.10.0 drops the history: go on from what this device knew
            val history = res.snapshot.versions.ifEmpty { client.getBase(noteId, roomId)?.versions.orEmpty() }
            val versions = ShareVersions.with(history, listOf(ShareVersions.id(remote)))
            client.linkVersions[noteId] = versions
            val known = res.snapshot.checkedBy ?: client.checkedBy.value[noteId].orEmpty()
            val marks = CheckMarks.of(remote.rawMarkdown, remote.rawMarkdown, known, me = null)
            client.setCheckedBy(noteId, marks)
            val local = noteDao.getNoteById(noteId)?.takeIf { !it.isDeletedLocally }
            if (local == null) {
                if (joined != null) {
                    noteDao.upsert(buildJoinedEntity(noteId, res, null))
                    if (liveRoom(client, noteId) != roomId) { // it just went from here: this would leave a copy nobody updates
                        noteDao.deleteById(noteId)
                        return@repeat
                    }
                    client.saveBase(noteId, ShareSyncBase(res.version, remote.title, remote.rawMarkdown, roomId, versions = versions))
                    onNotesChanged()
                    return true
                }
                return changedLocally
            }

            val localContent = ShareSnapshotMerger.shared(local.title, local.rawMarkdown)
            // Only since then: something added and removed again looks like an older version, which says nothing
            client.unanswered[noteId]?.lastOrNull { ShareVersions.has(versions, ShareVersions.id(it.sent), since = it.after) }?.sent?.let {
                // It did arrive: what was in it is no longer new here, or what others remove from it would come back
                val upTo = ShareVersions.upTo(versions, ShareVersions.id(it))
                client.saveBase(noteId, ShareSyncBase(res.version, it.title, it.rawMarkdown, roomId, versions = upTo))
                client.unanswered.remove(noteId)
            }
            val base = client.getBase(noteId, roomId)
            // Another of your devices may find one of these in the cloud, so the link has to know them
            val untold = client.savedToCloud(noteId).filter { !ShareVersions.has(versions, it, since = null) }
            // From before this device knew the link, which has them already. Told again they would be the latest, and a list that
            // just got back to one of them (its last item removed) counts as old: the item came back
            if (base == null) client.forgetSavedToCloud(noteId, client.savedToCloud(noteId) - untold.toSet())
            if (localContent == remote && untold.isEmpty()) {
                client.saveBase(noteId, ShareSyncBase(res.version, remote.title, remote.rawMarkdown, roomId, versions = versions))
                return changedLocally
            }
            val since = base?.versions?.lastOrNull()
            // What both sides have in common: the last version synced here, or what is here if the link has already been
            // there (it came from the cloud, or live from another device)
            val localId = ShareVersions.id(localContent)
            val alreadyThere = ShareVersions.has(versions, localId, since)
            if (alreadyThere) {
                // Remembered at once: what is here must not look added here after the next edit, if this sync fails
                val upTo = ShareVersions.upTo(versions, localId)
                client.saveBase(noteId, ShareSyncBase(base?.version ?: 0, localContent.title, localContent.rawMarkdown, roomId, upTo))
            }
            // A link just heard of, and changes made here before that: they started from a version the link may have had
            val starts = (if (base != null || alreadyThere) emptyList() else client.startsOf(noteId, local.cloudBase))
                // What this device saved itself only counts when the link has had it: no other device may know it
                .filter { ShareVersions.has(versions, ShareVersions.id(it), since = null) || ShareVersions.id(it) !in client.savedToCloud(noteId) }
            val start = starts.lastOrNull { ShareVersions.has(versions, ShareVersions.id(it), since = null) }
            if (start != starts.lastOrNull() && res.snapshot.versions.isNotEmpty()) {
                // The device that made the link tells it what it saved in the cloud with its next change. Going by an older
                // one, what came from there since would look added here
                val firstSeen = client.waitingForStart.getOrPut(roomId) { System.currentTimeMillis() }
                if (System.currentTimeMillis() - firstSeen < UNKNOWN_COPY_WAIT_MS) return changedLocally
            }
            val common = if (alreadyThere) localContent else base?.let { ShareSnapshotMerger.shared(it.title, it.rawMarkdown) } ?: start
            // The first time, also what was removed here before this device knew of the link
            val removedHere = listOf(roomId) + listOfNotNull(ShareLinkClient.inCloud(noteId).takeIf { base == null })
            val theirs = remote.copy(
                rawMarkdown = removedHere.fold(remote.rawMarkdown) { raw, key ->
                    client.goneItems.without(key, raw, common?.rawMarkdown, localContent.rawMarkdown)
                }
            )
            val target: ShareContent
            if (common == null) {
                // No common ancestor (another of your devices made the link): keep what either side has
                target = ShareSnapshotMerger.mergeWithoutBase(localContent, theirs, local.updatedAt > res.updatedAt)
            } else {
                target = when {
                    localContent == common -> theirs
                    theirs == common -> localContent
                    else -> ShareSnapshotMerger.merge(common, localContent, theirs)
                }
            }
            val needsPush = untold.isNotEmpty() || target != remote
            if (!local.canEdit && needsPush) {
                // View-only copy: never push; accept remote
                if (applyShareContent(local, remote, owned != null)) changedLocally = true
                client.saveBase(noteId, ShareSyncBase(res.version, remote.title, remote.rawMarkdown, roomId, versions = versions))
                return changedLocally
            }

            if (target != localContent) {
                // List was edited locally while we fetched: start over with the fresh state
                if (!applyShareContent(local, target, owned != null)) return@repeat
                changedLocally = true
            }
            if (!needsPush) {
                client.saveBase(noteId, ShareSyncBase(res.version, target.title, target.rawMarkdown, roomId, versions = versions))
                return changedLocally
            }
            // From here on the list has what the link said. If this push is refused or lost, the next round has to start from
            // that: with the older base, what someone removes meanwhile would look added here
            client.saveBase(noteId, ShareSyncBase(res.version, remote.title, remote.rawMarkdown, roomId, versions = versions))
            val saved = client.savedToCloud(noteId)
            // Only what others can have seen: a state from between two syncs, say an empty list, made somebody else's same list look old
            val pushedVersions = ShareVersions.with(versions, saved + ShareVersions.id(target))
            val checkedBy = CheckMarks.of(target.rawMarkdown, remote.rawMarkdown, marks, myCheckMark())
            val pushed = client.pushSnapshot(
                roomId = roomId,
                key = key,
                payload = ShareSnapshotPayload(
                    title = target.title,
                    rawMarkdown = target.rawMarkdown,
                    updatedAt = System.currentTimeMillis(),
                    updatedBy = myShareName("Someone"),
                    versions = pushedVersions,
                    checkedBy = checkedBy
                ),
                baseVersion = res.version
            )
            if (liveRoom(client, noteId) != roomId) return@repeat
            when (pushed) {
                is SharePushResult.Ok -> {
                    client.saveBase(noteId, ShareSyncBase(pushed.version, target.title, target.rawMarkdown, roomId, versions = pushedVersions))
                    client.setCheckedBy(noteId, checkedBy)
                    client.unanswered.remove(noteId)
                    client.forgetSavedToCloud(noteId, saved)
                    return changedLocally
                }
                is SharePushResult.Conflict -> return@repeat // someone saved in between: fetch + merge again
                is SharePushResult.Revoked -> {
                    handleShareRevoked(noteId, isOwner = owned != null)
                    return changedLocally
                }
                is SharePushResult.Error -> { // retried on next sync
                    client.unanswered.merge(noteId, listOf(ShareLinkClient.Unanswered(target, versions.lastOrNull()))) { old, new -> (old + new).takeLast(5) }
                    return changedLocally
                }
            }
        }
        return changedLocally
    }

    /** Writes [target] over [local] unless the list changed meanwhile. Returns false on a lost race. */
    private suspend fun applyShareContent(local: NoteEntity, target: ShareContent, isOwner: Boolean): Boolean {
        val fallbackType = runCatching { NoteType.valueOf(local.type) }.getOrDefault(NoteType.TEXT)
        // Shared content + this device's own pinned/archived choice
        val rawMarkdown = ShareSnapshotMerger.withPersonalFlagsFrom(target.rawMarkdown, local.rawMarkdown)
        val parsed = MarkdownNoteParser.parse(rawMarkdown, fallbackType = fallbackType)
        val updated = noteDao.change(local.id) { fresh ->
            if (fresh.rawMarkdown != local.rawMarkdown || fresh.title != local.title) return@change null
            // Together with the save, so an editor save right after it already knows
            openListChanges.rewritten(local.id, ShareContent(fresh.title, fresh.rawMarkdown), ShareContent(target.title, rawMarkdown))
            if (isOwner) shareLinkClient?.noteFromLink(local.id, ShareContent(fresh.title, fresh.rawMarkdown).takeIf { fresh.syncStatus != SyncStatus.SYNCED.name }, ShareContent(target.title, rawMarkdown))
            fresh.copy(
                title = target.title,
                type = parsed.type.name,
                colorKey = parsed.color.key,
                categoryKey = parsed.category.key,
                rawMarkdown = rawMarkdown,
                syncStatus = if (isOwner) statusAfterEdit(fresh) else fresh.syncStatus,
                updatedAt = System.currentTimeMillis()
            )
        } ?: return false
        onRemoteShareUpdate(local, updated)
        openListChanges.readAgain(local.id)
        if (isOwner) triggerBackgroundSyncIfConnected() else onNotesChanged()
        return true
    }

    private suspend fun handleShareRevoked(noteId: String, isOwner: Boolean) {
        val client = shareLinkClient ?: return
        if (!isOwner && collectionLinks?.explainsRevoke(noteId) == true) return
        if (isOwner) client.removeBase(noteId) // else it tells what was not sent yet, should the list be here again
        openListChanges.forget(noteId)
        _shareLinksChanged.tryEmit(Unit)
        if (isOwner) {
            // Room expired (30-day TTL) or was revoked from another device
            client.getOwnedLink(noteId)?.let {
                client.addTombstone(it.roomId)
                client.saveStoppedRoom(noteId, it.roomId)
            }
            client.removeOwnedLink(noteId)
            onNotesChanged()
        } else {
            client.markJoinedRevoked(noteId)
            noteDao.change(noteId) { it.copy(canEdit = false) }
            openListChanges.readAgain(noteId)
            onNotesChanged()
            collectionLinks?.scheduleSync() // a shared collection it is in should not keep listing it
        }
    }

    /**
     * Drops joined copies that shouldn't exist: a room you own, or a revoked room you already
     * revoked/left yourself (cleans up duplicates created before owners were prevented from joining).
     */
    suspend fun pruneJoinedShareLinks() {
        val client = shareLinkClient ?: return
        // Stopped links are read-only copies; repair any whose flag a racing save turned back on
        for (j in client.joinedLinks.value.values) {
            if (j.revoked) noteDao.change(j.noteId) { it.copy(canEdit = false) }
        }
        val ownedRooms = client.ownedLinks.value.values.map { it.roomId }.toSet()
        val tombstones = client.getTombstones()
        val twins = client.joinedLinks.value.values
            .filter { it.roomId in ownedRooms || (it.revoked && it.roomId in tombstones) }
            .map { it.roomId }
            .toSet()
        if (twins.isEmpty()) return
        // Re-stamp tombstones for revoked twins so the cloud records file drops them too
        twins.filter { it !in ownedRooms }.forEach { client.addTombstone(it) }
        removeJoinedTwins(twins)
        onShareLinksChanged()
    }

    private suspend fun removeJoinedTwins(roomIds: Set<String>) {
        val client = shareLinkClient ?: return
        val drop = client.joinedLinks.value.values.filter { it.roomId in roomIds }
        if (drop.isEmpty()) return
        for (j in drop) {
            takeOverUnsent(client, j)
            client.removeJoinedLink(j.noteId)
            client.removeBase(j.noteId)
            openListChanges.forget(j.noteId)
            noteDao.deleteById(j.noteId)
        }
        onNotesChanged()
    }

    suspend fun syncAllShareLinks() {
        val client = shareLinkClient ?: return
        // Shared collections first: they may bring new lists to sync
        collectionLinks?.let { quietly { it.syncAll() } }
        client.flushRevokes()
        pruneJoinedShareLinks()
        revokeOrphanedOwnedLinks()
        val ids = client.ownedLinks.value.keys +
            client.joinedLinks.value.values.filter { !it.revoked }.map { it.noteId }
        // A few at a time: each list has its own lock, so lists don't wait on each other
        val parallel = Semaphore(SHARE_SYNC_PARALLELISM)
        coroutineScope {
            for (id in ids) {
                launch { parallel.withPermit { quietly { syncShareNote(id) } } }
            }
        }
    }

    private val _shareLinksChanged = MutableSharedFlow<Unit>(extraBufferCapacity = 4)

    /** Emits when share-link records were created / revoked / joined / left / revoked remotely. */
    val shareLinksChanged: SharedFlow<Unit> = _shareLinksChanged.asSharedFlow()

    /** The person has this list on their own too, not only through a collection (unless known to be otherwise) */
    internal fun markDirect(noteId: String) {
        val client = shareLinkClient ?: return
        val link = client.getJoinedLink(noteId)?.takeIf { it.direct == null } ?: return
        client.saveJoinedLink(link.copy(direct = true))
        onShareLinksChanged()
    }

    /** You copied or sent this list's own link: from now on it doesn't stop with the collection the list is in */
    fun linkPassedOn(noteId: String) {
        val client = shareLinkClient ?: return
        val link = client.getOwnedLink(noteId)?.takeIf { !it.direct } ?: return
        client.saveOwnedLink(link.copy(direct = true))
        onShareLinksChanged()
    }

    private var shareRecordsJob: kotlinx.coroutines.Job? = null
    private val shareRecordsMutex = Mutex()

    /** Link records changed locally (create / revoke / join / leave): publish to the cloud records file. */
    private fun onShareLinksChanged() {
        _shareLinksChanged.tryEmit(Unit)
        if (!driveSyncGateway.isConnected) return
        shareRecordsJob?.cancel()
        shareRecordsJob = repoScope.launch {
            kotlinx.coroutines.delay(1_500L)
            syncShareLinkRecords()
        }
    }

    /**
     * Merges this device's share-link records with `/Samlist/.samlist-share-links.json` in the connected
     * cloud (read -> merge -> apply locally -> write back if changed), so all of the user's devices know
     * every link they own or joined.
     */
    suspend fun syncShareLinkRecords() = shareRecordsMutex.withLock {
        val client = shareLinkClient ?: return@withLock
        if (!driveSyncGateway.isConnected) return@withLock
        val remoteRaw = driveSyncGateway.readSidecarFile(ShareLinkRecords.FILE_NAME).getOrElse { return@withLock }
        val remote = ShareLinkRecords.parse(remoteRaw)
        val handled = HashSet<String>()
        var isDropped = false
        var merged: ShareLinkRecords.RecordSet
        do {
            val links = client.links()
            val notes = noteDao.getAllNotesSnapshot().filterNot { it.isDeletedLocally }
            val (all, dropped) = ShareLinkRecords.dropDuplicateOwned(ShareLinkRecords.merge(recordsOf(links, notes), remote))
            merged = all
            for (gone in dropped.filter { handled.add(it.roomId) }) {
                isDropped = true
                notes.firstOrNull { it.driveFileId == gone.driveFileId }?.let {
                    client.saveReplacedRoom(it.id, gone.roomId)
                    val taken = runCatching { rescueFromLink(it.id, gone.roomId, gone.key) }.getOrDefault(false)
                    if (!taken) lookAgainAt(it.id, gone.roomId, gone.key, ShareContent("", ""), taken = false)
                }
                client.queueRevoke(gone.roomId, gone.ownerToken)
            }
            // A link made or stopped here meanwhile: once more, with that one
        } while (!applyShareLinkRecords(client, links, merged, notes))
        if (with(ShareLinkRecords) { merged.withTokens() }.normalized() != remote.normalized() && !(remoteRaw == null && merged.isEmpty)) {
            driveSyncGateway.writeSidecarFile(ShareLinkRecords.FILE_NAME, ShareLinkRecords.serialize(merged))
        }
        putUnsentBack()
        if (isDropped) collectionLinks?.scheduleSync()
        collectionLinks?.let { runCatching { it.syncRecords() } }
    }

    private fun recordsOf(links: ShareLinkClient.Links, notes: List<NoteEntity>): ShareLinkRecords.RecordSet {
        val notesById = notes.associateBy { it.id }
        return ShareLinkRecords.RecordSet(
            // Only lists of the connected account (never leak another account's links into this cloud)
            owned = links.owned.values.mapNotNull { l ->
                val note = notesById[l.noteId] ?: return@mapNotNull null
                // The list got a new cloud file (e.g. a delete that was undone): tell the other devices
                val newFileId = note.driveFileId?.takeIf { l.driveFileId != null && it != l.driveFileId }
                ShareLinkRecords.Owned(
                    roomId = l.roomId,
                    key = l.key,
                    ownerToken = l.ownerToken,
                    driveFileId = newFileId ?: l.driveFileId ?: note.driveFileId,
                    noteId = l.noteId,
                    changedAt = if (newFileId != null) System.currentTimeMillis() else l.changedAt.takeIf { it > 0 } ?: l.updatedAt,
                    direct = l.direct
                )
            },
            joined = links.joined.values.map { j ->
                ShareLinkRecords.Joined(j.roomId, j.key, j.revoked, j.changedAt.takeIf { it > 0 } ?: j.updatedAt, j.direct)
            },
            removed = links.tombstones
        )
    }

    /**
     * Your list's link was made by another of your devices, which only got to put it in the shared collection's index:
     * use that one. Its owner token (needed to stop it) comes with that device's records, if it ever gets to send them.
     */
    internal suspend fun adoptLink(note: NoteEntity, entry: app.samlist.data.remote.CollectionLinks.Entry) {
        val client = shareLinkClient ?: return
        client.removeBase(note.id)
        client.saveOwnedLink(
            app.samlist.data.remote.OwnedShareLink(
                noteId = note.id, roomId = entry.roomId, key = entry.key, ownerToken = "", version = 0,
                updatedAt = entry.addedAt, changedAt = entry.addedAt, driveFileId = note.driveFileId
            )
        )
        removeJoinedTwins(setOf(entry.roomId))
        noteDao.change(note.id) { now ->
            now.takeIf { it.shareDirection == ShareDirection.PERSONAL.name }?.copy(shareDirection = ShareDirection.SHARED_BY_ME.name)
        }
        _shareLinksChanged.tryEmit(Unit)
        onNotesChanged()
    }

    /**
     * One list got two links, and this one goes: what people wrote through it is taken along first. False when that
     * couldn't be checked now.
     */
    internal suspend fun rescueFromLink(noteId: String, roomId: String, key: String): Boolean {
        val client = shareLinkClient ?: return false
        val res = when (val fetched = client.fetchSnapshot(roomId, key)) {
            is ShareFetchResult.Ok -> fetched
            is ShareFetchResult.Revoked -> return true
            is ShareFetchResult.Error -> return false
        }
        val note = noteDao.getNoteById(noteId)?.takeIf { !it.isDeletedLocally } ?: return false
        val mine = ShareSnapshotMerger.shared(note.title, note.rawMarkdown)
        val theirs = ShareSnapshotMerger.shared(res.snapshot.title, res.snapshot.rawMarkdown)
        // The link that stays has had just that: nothing was written through this one since, and what is gone stays gone
        val stays = client.getOwnedLink(noteId)?.takeIf { it.roomId != roomId }
        val had = stays?.let { link ->
            client.getBase(noteId, link.roomId)?.versions ?: when (val other = client.fetchSnapshot(link.roomId, link.key)) {
                is ShareFetchResult.Ok -> other.snapshot.versions // this device has only just heard of it
                is ShareFetchResult.Revoked -> null
                is ShareFetchResult.Error -> return false
            }
        }
        if (had != null && ShareVersions.has(had, ShareVersions.id(theirs), since = null)) {
            lookAgainAt(noteId, roomId, key, theirs, taken = true)
            return true
        }
        val synced = client.getBase(noteId, roomId)?.takeIf { it.roomId == roomId }
        // What is here is just an older version of what that link has: nothing in it was added here
        val base = mine.takeIf { ShareVersions.has(res.snapshot.versions, ShareVersions.id(it), since = synced?.versions?.lastOrNull()) }
            ?: synced?.let { ShareSnapshotMerger.shared(it.title, it.rawMarkdown) }
            // or what was changed here started from, if that link has had it
            ?: client.startsOf(noteId, note.cloudBase).lastOrNull { ShareVersions.has(res.snapshot.versions, ShareVersions.id(it), since = null) }
        val both = if (base != null) ShareSnapshotMerger.merge(base, mine, theirs)
        else ShareSnapshotMerger.mergeWithoutBase(mine, theirs, localIsNewer = true)
        return (both == mine || saveMerged(note, both)).also { if (it) lookAgainAt(noteId, roomId, key, theirs, taken = true) } // written after this, it still comes along
    }

    /** Saves what a list became, unless it was changed meanwhile */
    private suspend fun saveMerged(note: NoteEntity, both: ShareContent): Boolean {
        val noteId = note.id
        val next = ShareContent(both.title, ShareSnapshotMerger.withPersonalFlagsFrom(both.rawMarkdown, note.rawMarkdown))
        // An editor with the list open takes it over, instead of saving over it
        openListChanges.rewritten(noteId, ShareContent(note.title, note.rawMarkdown), next)
        val saved = noteDao.change(noteId) { now ->
            now.takeIf { it.rawMarkdown == note.rawMarkdown && it.title == note.title }?.copy(
                title = next.title, rawMarkdown = next.rawMarkdown,
                updatedAt = System.currentTimeMillis(), syncStatus = statusAfterEdit(now)
            )
        } != null
        if (saved) {
            openListChanges.readAgain(noteId)
            triggerBackgroundSyncIfConnected()
        }
        return saved
    }

    /**
     * Your own list came in on this phone as a shared one first (the link was faster than your cloud), and that copy now
     * makes way for the real one: what was written in it and not sent yet goes along.
     */
    private suspend fun takeOverUnsent(client: ShareLinkClient, joined: JoinedShareLink) {
        val copy = noteDao.getNoteById(joined.noteId) ?: return
        val base = client.getBase(joined.noteId, joined.roomId) ?: return
        val synced = ShareSnapshotMerger.shared(base.title, base.rawMarkdown)
        val written = ShareSnapshotMerger.shared(copy.title, copy.rawMarkdown)
        if (written == synced) return
        val own = client.ownedLinks.value.values.firstOrNull { it.roomId == joined.roomId }?.noteId
            ?.let { noteDao.getNoteById(it) }?.takeIf { !it.isDeletedLocally }
        if (own == null) {
            leftUnsent.add(LeftUnsent(joined.roomId, written, synced, System.currentTimeMillis()))
            return
        }
        val mine = ShareSnapshotMerger.shared(own.title, own.rawMarkdown)
        // The link is ahead of your cloud, so an older version of the list says nothing new
        val isOlder = mine == synced || ShareVersions.has(base.versions, ShareVersions.id(mine), since = null)
        val both = if (isOlder) written else ShareSnapshotMerger.mergeWithoutBase(written, mine, localIsNewer = true)
        client.saveBase(own.id, base)
        if (both != mine) saveMerged(own, both)
    }

    /** Written in a shared copy that is gone since its link was stopped or replaced, and not sent by then */
    private data class LeftUnsent(val roomId: String, val copy: ShareContent, val base: ShareContent, val at: Long)

    private val leftUnsent = java.util.concurrent.CopyOnWriteArrayList<LeftUnsent>()

    /** What the shared collections say about their lists' links, also ones stopped since: the cloud file, and the next link */
    private val fileOfRoom = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val nextRoom = java.util.concurrent.ConcurrentHashMap<String, String>()

    internal fun rememberRooms(entries: List<app.samlist.data.remote.CollectionLinks.Entry>) {
        for (e in entries) {
            e.fileId?.let { fileOfRoom[e.roomId] = it }
            e.replaces?.let { nextRoom[it] = e.roomId }
        }
    }

    /** The same list is often here again under another link, or from your own cloud: what was not sent then goes into it */
    internal suspend fun putUnsentBack() {
        val client = shareLinkClient ?: return
        for (left in leftUnsent) {
            if (System.currentTimeMillis() - left.at > KEEP_UNSENT_MS) {
                leftUnsent.remove(left)
                continue
            }
            val file = fileOfRoom[left.roomId]
            val note = noteDao.getAllNotesSnapshot().firstOrNull { n ->
                if (n.isDeletedLocally || !n.canEdit) return@firstOrNull false
                if (file != null && n.driveFileId == file && !ShareLinkClient.isJoinedNoteId(n.id)) return@firstOrNull true
                val room = shareLinkRoomId(n.id) ?: client.getJoinedLink(n.id)?.takeIf { !it.revoked }?.roomId
                room != null && room != left.roomId && (nextRoom[left.roomId] == room || (file != null && fileOfRoom[room] == file))
            } ?: continue
            // Only what was changed in the copy: the list itself may have moved on
            val mine = ShareSnapshotMerger.shared(note.title, note.rawMarkdown)
            val both = ShareSnapshotMerger.merge(left.base, left.copy, mine)
            if (both == mine || saveMerged(note, both)) leftUnsent.remove(left)
        }
    }

    /** False, and nothing done, when the links here are no longer [before] */
    private suspend fun applyShareLinkRecords(
        client: ShareLinkClient,
        before: ShareLinkClient.Links,
        merged: ShareLinkRecords.RecordSet,
        notes: List<NoteEntity>
    ): Boolean {
        val prevOwned = before.owned
        val stopped = ArrayList<Pair<String, app.samlist.data.remote.OwnedShareLink>>()
        val nextOwned = LinkedHashMap<String, app.samlist.data.remote.OwnedShareLink>()
        for (rec in merged.owned) {
            // Resolve by cloud file id first: local note ids differ per device/platform
            val note = rec.driveFileId?.let { fid -> notes.firstOrNull { it.driveFileId == fid } }
                ?: notes.firstOrNull { it.id == rec.noteId }
            if (note == null || ShareLinkClient.isJoinedNoteId(note.id)) continue // stays in the cloud file
            val existing = prevOwned[note.id]
            if (existing != null && existing.roomId == rec.roomId) {
                nextOwned[note.id] = existing.copy(ownerToken = existing.ownerToken.ifEmpty { rec.ownerToken }, driveFileId = rec.driveFileId ?: existing.driveFileId, changedAt = rec.changedAt, direct = rec.direct)
                continue
            }
            val already = nextOwned[note.id]
            if (already != null && already.changedAt >= rec.changedAt) continue
            nextOwned[note.id] = app.samlist.data.remote.OwnedShareLink(
                noteId = note.id,
                roomId = rec.roomId,
                key = rec.key,
                ownerToken = rec.ownerToken,
                version = 0,
                updatedAt = rec.changedAt,
                changedAt = rec.changedAt,
                driveFileId = rec.driveFileId,
                direct = rec.direct
            )
        }
        // Keep local links whose note isn't in this account's notes (unless tombstoned)
        for ((id, l) in prevOwned) {
            if (id in nextOwned || nextOwned.values.any { it.roomId == l.roomId }) continue
            val tomb = merged.removed[l.roomId]
            if (tomb != null && tomb >= (l.changedAt.takeIf { it > 0 } ?: l.updatedAt)) {
                // Stopped by another of your devices, which may not have had what it takes to stop it everywhere
                stopped += id to l
                continue
            }
            if (notes.none { it.id == id }) nextOwned[id] = l
        }

        val prevJoined = before.joined
        val prevJoinedByRoom = prevJoined.values.associateBy { it.roomId }
        // Your own list that is only here as a shared one so far: that copy stays until the real one has come in from your
        // cloud, or what is written in it meanwhile has nowhere to go
        val notHereYet = merged.owned.map { it.roomId }.toSet() - nextOwned.values.map { it.roomId }.toSet()
        val nextJoined = prevJoined.filterValues { it.roomId in notHereYet && !it.revoked } + merged.joined.associate { rec ->
            val existing = prevJoinedByRoom[rec.roomId]
            val noteId = existing?.noteId ?: "${ShareLinkClient.JOINED_NOTE_ID_PREFIX}${rec.roomId}"
            noteId to JoinedShareLink(
                noteId = noteId,
                roomId = rec.roomId,
                key = rec.key,
                version = existing?.version ?: 0,
                updatedAt = existing?.updatedAt ?: rec.changedAt,
                revoked = rec.revoked,
                changedAt = rec.changedAt,
                direct = rec.direct
            )
        }
        if (!client.replaceLinks(before, ShareLinkClient.Links(nextOwned, nextJoined, merged.removed))) return false
        for ((id, l) in stopped) {
            client.queueRevoke(l.roomId, l.ownerToken)
            client.saveStoppedRoom(id, l.roomId)
        }
        if (nextOwned == prevOwned && nextJoined == prevJoined) return true

        val droppedJoined = prevJoined.keys - nextJoined.keys
        for (id in droppedJoined) {
            takeOverUnsent(client, prevJoined.getValue(id))
            client.removeBase(id)
            noteDao.deleteById(id)
        }
        for ((id, l) in prevOwned) {
            if (nextOwned[id]?.roomId == l.roomId) continue
            client.rememberVersions(id)
            client.removeBase(id)
        }
        for ((id, j) in nextJoined) {
            if (j.revoked) noteDao.change(id) { it.copy(canEdit = false) }
        }
        for ((id, _) in nextOwned) {
            noteDao.change(id) { note ->
                note.takeIf { it.shareDirection == ShareDirection.PERSONAL.name }?.copy(shareDirection = ShareDirection.SHARED_BY_ME.name)
            }
        }
        _shareLinksChanged.tryEmit(Unit)
        onNotesChanged()
        return true
    }

    private fun triggerBackgroundSyncIfConnected() {
        onNotesChanged()
        if (driveSyncGateway.isConnected) {
            onLocalChangeTriggerSync()
        }
    }
}

/** Background work that fails unexpectedly (say, a full disk) is noted, never a crash */
internal val logFailures = CoroutineExceptionHandler { _, err -> quietly { Log.w("Samlist", "Background work failed", err) } }

/** Lists turned from Markdown into what screens show, once per change: every save makes the database send all of them again */
private class ParsedNotes {
    private val known = java.util.concurrent.ConcurrentHashMap<String, Pair<NoteEntity, Note>>()

    fun of(entities: List<NoteEntity>): List<Note> = entities.map { entity ->
        known[entity.id]?.takeIf { it.first == entity }?.second ?: entity.toDomain().also { known[entity.id] = entity to it }
    }
}

/** Undo window after deleting a list, before its cloud file is deleted and its link revoked. */
private const val UNDO_DELETE_MS = 15_000L
private const val LAST_CHANGES_MS = 3_000L
/** How long something not sent waits for its list to be here again under another link */
private const val KEEP_UNSENT_MS = 10 * 60_000L
private const val MAX_SHARE_SYNC_ATTEMPTS = 4
/** How long another device gets to tell the link what it saved in the cloud */
private const val UNKNOWN_COPY_WAIT_MS = 20_000L
private const val SHARE_SYNC_PARALLELISM = 4
