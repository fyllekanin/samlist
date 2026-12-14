package app.samlist.data.repository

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
import app.samlist.data.sync.NoteConflictMerger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

class NoteRepository(
    private val noteDao: NoteDao,
    private val driveSyncGateway: DriveSyncGateway,
    private val savedPlaceDao: SavedPlaceDao? = null,
    private val groceryHistoryDao: GroceryHistoryDao? = null,
    private val collectionDao: CollectionDao? = null,
    private val reminderScheduler: ReminderScheduler = NoOpReminderScheduler,
    private val geofenceController: GeofenceSyncController = NoOpGeofenceSyncController,
    private val onLocalChangeTriggerSync: () -> Unit = {},
    private val onNotesChanged: () -> Unit = {}
) {
    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val widgetToggleMutex = Mutex()
    private val deletedCollectionChildren = mutableMapOf<String, List<String>>()

    fun launchNonCancellable(block: suspend () -> Unit) {
        repoScope.launch {
            runCatching { block() }
        }
    }

    suspend fun clearDriveMetadataOnDisconnect() {
        driveSyncGateway.clearCachedAccountState()
        for (note in noteDao.getAllNotesSnapshot()) {
            if (!note.driveFileId.isNullOrBlank()) {
                noteDao.upsert(
                    note.copy(
                        driveFileId = null,
                        driveModifiedTime = null,
                        driveMd5Checksum = null,
                        syncStatus = SyncStatus.LOCAL_ONLY.name
                    )
                )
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
            entities.map { it.toDomain() }
        }
    }

    fun observeNotesInCollection(collectionId: String): Flow<List<Note>> {
        return noteDao.observeNotesInCollection(collectionId).map { entities ->
            entities.map { it.toDomain() }
        }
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
        val dao = collectionDao ?: return
        val existing = dao.getById(collectionId) ?: return
        val cleaned = newTitle.trim()
        if (cleaned.isEmpty()) return
        dao.upsert(
            existing.copy(
                title = cleaned,
                syncStatus = if (driveSyncGateway.isConnected) SyncStatus.PENDING_UPLOAD.name else SyncStatus.LOCAL_ONLY.name,
                updatedAt = System.currentTimeMillis()
            )
        )
        triggerBackgroundSyncIfConnected()
    }

    suspend fun updateCollectionColor(collectionId: String, color: NoteColor) {
        val dao = collectionDao ?: return
        val existing = dao.getById(collectionId) ?: return
        dao.upsert(
            existing.copy(
                colorKey = color.key,
                syncStatus = if (driveSyncGateway.isConnected) SyncStatus.PENDING_UPLOAD.name else SyncStatus.LOCAL_ONLY.name,
                updatedAt = System.currentTimeMillis()
            )
        )
        triggerBackgroundSyncIfConnected()
    }

    suspend fun toggleCollectionPin(collectionId: String) {
        val dao = collectionDao ?: return
        val existing = dao.getById(collectionId) ?: return
        dao.upsert(
            existing.copy(
                isPinned = !existing.isPinned,
                updatedAt = System.currentTimeMillis()
            )
        )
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

        // Detach child notes to standalone AND move them out of the Drive folder BEFORE trashing
        // so Google Drive does not trash every list inside the collection
        val childNotes = noteDao.getAllNotesSnapshot().filter { it.collectionId == collectionId }
        deletedCollectionChildren[collectionId] = childNotes.map { it.id }
        var allChildMovesSucceeded = true
        for (child in childNotes) {
            noteDao.upsert(
                child.copy(
                    collectionId = null,
                    syncStatus = if (driveSyncGateway.isConnected) SyncStatus.PENDING_UPLOAD.name else SyncStatus.LOCAL_ONLY.name
                )
            )
            if (!child.driveFileId.isNullOrBlank() && driveSyncGateway.isConnected) {
                val moveResult = driveSyncGateway.moveRemoteNoteToCollection(
                    driveFileId = child.driveFileId,
                    targetCollectionId = null,
                    previousCollectionId = collectionId
                )
                if (moveResult.isFailure) {
                    allChildMovesSucceeded = false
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
        val entity = CollectionEntity.fromDomain(collection).copy(
            driveFolderId = null,
            syncStatus = if (driveSyncGateway.isConnected) SyncStatus.PENDING_UPLOAD.name else SyncStatus.LOCAL_ONLY.name,
            updatedAt = System.currentTimeMillis()
        )
        collectionDao?.upsert(entity)
        val childIds = deletedCollectionChildren.remove(collection.id).orEmpty()
        for (childId in childIds) {
            val child = noteDao.getNoteById(childId) ?: continue
            if (!child.isDeletedLocally) {
                noteDao.upsert(
                    child.copy(
                        collectionId = collection.id,
                        syncStatus = if (driveSyncGateway.isConnected) SyncStatus.PENDING_UPLOAD.name else SyncStatus.LOCAL_ONLY.name
                    )
                )
            }
        }
        triggerBackgroundSyncIfConnected()
    }

    suspend fun moveNoteToCollection(noteId: String, targetCollectionId: String?) {
        val existing = noteDao.getNoteById(noteId) ?: return
        val previousCollectionId = existing.collectionId
        if (previousCollectionId == targetCollectionId) return

        noteDao.upsert(
            existing.copy(
                collectionId = targetCollectionId,
                syncStatus = if (driveSyncGateway.isConnected) SyncStatus.PENDING_UPLOAD.name else SyncStatus.LOCAL_ONLY.name,
                updatedAt = System.currentTimeMillis()
            )
        )
        if (!existing.driveFileId.isNullOrBlank() && driveSyncGateway.isConnected) {
            driveSyncGateway.moveRemoteNoteToCollection(
                driveFileId = existing.driveFileId,
                targetCollectionId = targetCollectionId,
                previousCollectionId = previousCollectionId
            )
        }
        triggerBackgroundSyncIfConnected()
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

    suspend fun syncNow(explicitAccessToken: String? = null): Result<Unit> {
        return driveSyncGateway.syncAll(explicitAccessToken).onSuccess {
            onNotesChanged()
        }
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
        noteDao.upsert(
            existing.copy(
                title = title,
                type = type.name,
                colorKey = color.key,
                categoryKey = category.key,
                rawMarkdown = rawMarkdown,
                updatedAt = System.currentTimeMillis()
            )
        )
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
        val direction = when {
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
            ownerName = parentCollection?.ownerName ?: "You",
            sharedWithCsv = effectiveSharedWith.joinToString(","),
            syncStatus = if (driveSyncGateway.isConnected) SyncStatus.PENDING_UPLOAD.name else SyncStatus.LOCAL_ONLY.name,
            createdAt = now,
            updatedAt = now
        )
        noteDao.upsert(entity)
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
        isArchived: Boolean? = null
    ) {
        val existing = noteDao.getNoteById(noteId) ?: return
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
        val updated = existing.copy(
            title = title,
            type = type.name,
            colorKey = color.key,
            categoryKey = category.key,
            rawMarkdown = rawMarkdown,
            syncStatus = if (driveSyncGateway.isConnected) SyncStatus.PENDING_UPLOAD.name else SyncStatus.LOCAL_ONLY.name,
            updatedAt = System.currentTimeMillis()
        )
        noteDao.upsert(updated)
        triggerBackgroundSyncIfConnected()
    }

    suspend fun saveRawMarkdown(
        noteId: String,
        title: String,
        rawMarkdown: String
    ) {
        val existing = noteDao.getNoteById(noteId) ?: return
        val fallbackType = runCatching { NoteType.valueOf(existing.type) }.getOrDefault(NoteType.TEXT)
        val fallbackColor = NoteColor.fromKey(existing.colorKey)
        val fallbackCategory = NoteCategory.fromKey(existing.categoryKey)
        val parsed = MarkdownNoteParser.parse(
            rawMarkdown = rawMarkdown,
            fallbackType = fallbackType,
            fallbackColor = fallbackColor,
            fallbackCategory = fallbackCategory
        )
        val updated = existing.copy(
            title = title,
            type = parsed.type.name,
            colorKey = parsed.color.key,
            categoryKey = parsed.category.key,
            rawMarkdown = rawMarkdown,
            syncStatus = when {
                parsed.isCorrupted -> SyncStatus.FORMAT_ERROR.name
                driveSyncGateway.isConnected -> SyncStatus.PENDING_UPLOAD.name
                else -> SyncStatus.LOCAL_ONLY.name
            },
            updatedAt = System.currentTimeMillis()
        )
        noteDao.upsert(updated)
        if (!parsed.isCorrupted) {
            triggerBackgroundSyncIfConnected()
        }
    }

    suspend fun updateReminder(noteId: String, reminderAtMs: Long?) {
        val existing = noteDao.getNoteById(noteId) ?: return
        noteDao.upsert(existing.copy(reminderAt = reminderAtMs))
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
        noteDao.upsert(
            existing.copy(
                categoryKey = category.key,
                locationAlertEnabled = effectiveLocationEnabled,
                targetPlaceId = effectiveTargetPlaceId,
                rawMarkdown = rawMarkdown,
                syncStatus = if (driveSyncGateway.isConnected) SyncStatus.PENDING_UPLOAD.name else SyncStatus.LOCAL_ONLY.name,
                updatedAt = System.currentTimeMillis()
            )
        )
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
        noteDao.upsert(
            existing.copy(
                syncStatus = SyncStatus.PENDING_UPLOAD.name,
                conflictRemoteMarkdown = null,
                updatedAt = System.currentTimeMillis()
            )
        )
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
        noteDao.upsert(
            existing.copy(
                type = parsed.type.name,
                colorKey = parsed.color.key,
                categoryKey = parsed.category.key,
                rawMarkdown = remoteMd,
                syncStatus = if (parsed.isCorrupted) SyncStatus.FORMAT_ERROR.name else SyncStatus.SYNCED.name,
                conflictRemoteMarkdown = null,
                updatedAt = System.currentTimeMillis()
            )
        )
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
        noteDao.upsert(
            existing.copy(
                rawMarkdown = mergedMd,
                colorKey = mergedParsed.color.key,
                categoryKey = mergedParsed.category.key,
                syncStatus = if (driveSyncGateway.isConnected) SyncStatus.PENDING_UPLOAD.name else SyncStatus.LOCAL_ONLY.name,
                conflictRemoteMarkdown = null,
                updatedAt = System.currentTimeMillis()
            )
        )
        onNotesChanged()
        return if (driveSyncGateway.isConnected) {
            driveSyncGateway.pushSingleNote(noteId, forceOverwrite = true)
        } else {
            Result.success(Unit)
        }
    }

    suspend fun togglePin(noteId: String) {
        val existing = noteDao.getNoteById(noteId) ?: return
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
            SyncStatus.PENDING_UPLOAD.name
        } else {
            existing.syncStatus
        }
        noteDao.upsert(
            existing.copy(
                isPinned = nextPinned,
                rawMarkdown = raw,
                syncStatus = nextSyncStatus
            )
        )
        if (domain.canEdit) {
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
        noteDao.upsert(
            existing.copy(
                shareDirection = newDirection,
                sharedWithCsv = current.joinToString(","),
                updatedAt = System.currentTimeMillis()
            )
        )
        return if (driveSyncGateway.isConnected) {
            val result = driveSyncGateway.shareNoteWithEmail(noteId, cleanEmail, role)
            if (result.isFailure) {
                val latest = noteDao.getNoteById(noteId) ?: existing
                noteDao.upsert(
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
        noteDao.upsert(
            existing.copy(
                shareDirection = newDirection,
                sharedWithCsv = remaining.joinToString(","),
                updatedAt = System.currentTimeMillis()
            )
        )
        return if (driveSyncGateway.isConnected) {
            val result = driveSyncGateway.revokeShare(noteId, email)
            if (result.isFailure) {
                val latest = noteDao.getNoteById(noteId) ?: existing
                noteDao.upsert(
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

    suspend fun deleteNote(noteId: String): Note? {
        val existing = noteDao.getNoteById(noteId) ?: return null
        val snapshot = existing.toDomain()
        reminderScheduler.cancel(noteId)
        if (!existing.driveFileId.isNullOrBlank() &&
            driveSyncGateway.isConnected &&
            existing.shareDirection != ShareDirection.SHARED_WITH_ME.name
        ) {
            noteDao.upsert(existing.copy(isDeletedLocally = true))
            val result = driveSyncGateway.deleteRemoteNote(existing.driveFileId)
            if (result.isSuccess) {
                noteDao.deleteById(noteId)
            } else {
                triggerBackgroundSyncIfConnected()
            }
        } else if (!existing.driveFileId.isNullOrBlank() &&
            driveSyncGateway.isConnected &&
            existing.shareDirection == ShareDirection.SHARED_WITH_ME.name
        ) {
            noteDao.upsert(existing.copy(isDeletedLocally = true))
            triggerBackgroundSyncIfConnected()
        } else {
            noteDao.deleteById(noteId)
        }
        onNotesChanged()
        return snapshot
    }

    suspend fun restoreNote(note: Note) {
        val entity = NoteEntity.fromDomain(note).copy(
            driveFileId = null,
            syncStatus = if (driveSyncGateway.isConnected) SyncStatus.PENDING_UPLOAD.name else SyncStatus.LOCAL_ONLY.name,
            updatedAt = System.currentTimeMillis()
        )
        noteDao.upsert(entity)
        note.reminderAt?.takeIf { it > System.currentTimeMillis() }?.let {
            reminderScheduler.schedule(note.id, it)
        }
        triggerBackgroundSyncIfConnected()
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
                isArchived = domain.isArchived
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
        for (line in formattedLines) {
            val norm = normKey(line)
            val checkedIdx = currentItems.indexOfFirst { it.isChecked && normKey(it.text) == norm }
            val alreadyActive = currentItems.any { !it.isChecked && normKey(it.text) == norm }
            when {
                checkedIdx >= 0 -> {
                    currentItems[checkedIdx] = currentItems[checkedIdx].copy(text = line, isChecked = false)
                    addedForHistory += line
                    reUncheckedName = line
                }
                !alreadyActive -> {
                    currentItems += ListItem(text = line, isChecked = false)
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
                isArchived = domain.isArchived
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
        noteDao.upsert(
            existing.copy(
                rawMarkdown = raw,
                isPinned = if (nextArchived) false else existing.isPinned,
                reminderAt = if (nextArchived) null else existing.reminderAt,
                syncStatus = if (driveSyncGateway.isConnected) SyncStatus.PENDING_UPLOAD.name else SyncStatus.LOCAL_ONLY.name,
                updatedAt = System.currentTimeMillis()
            )
        )
        triggerBackgroundSyncIfConnected()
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
            val uncheckedIndices = items.indices.filter { !items[it].isChecked }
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
            isArchived = domain.isArchived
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

    private fun triggerBackgroundSyncIfConnected() {
        onNotesChanged()
        if (driveSyncGateway.isConnected) {
            onLocalChangeTriggerSync()
        }
    }

    suspend fun seedStarterNotesIfEmpty() {
        if (noteDao.count() > 0 || driveSyncGateway.isConnected) return
        val now = System.currentTimeMillis()
        val starters = listOf(
            NoteEntity(
                id = UUID.randomUUID().toString(),
                title = "Weekend Groceries",
                type = NoteType.CHECKLIST.name,
                colorKey = NoteColor.SAGE.key,
                categoryKey = NoteCategory.GROCERY.key,
                locationAlertEnabled = true,
                rawMarkdown = MarkdownNoteParser.serialize(
                    type = NoteType.CHECKLIST,
                    color = NoteColor.SAGE,
                    category = NoteCategory.GROCERY,
                    items = listOf(
                        ListItem(text = "Oat milk", isChecked = false),
                        ListItem(text = "Sourdough bread", isChecked = false),
                        ListItem(text = "Eggs", isChecked = true),
                        ListItem(text = "Coffee beans", isChecked = false)
                    )
                ),
                isPinned = true,
                shareDirection = ShareDirection.PERSONAL.name,
                ownerName = "You",
                sharedWithCsv = "",
                syncStatus = SyncStatus.LOCAL_ONLY.name,
                createdAt = now - 3600_000L,
                updatedAt = now - 600_000L
            ),
            NoteEntity(
                id = UUID.randomUUID().toString(),
                title = "Movies to Watch",
                type = NoteType.BULLET_LIST.name,
                colorKey = NoteColor.LAVENDER.key,
                rawMarkdown = MarkdownNoteParser.serialize(
                    type = NoteType.BULLET_LIST,
                    color = NoteColor.LAVENDER,
                    items = listOf(
                        ListItem(text = "Dune: Part Two"),
                        ListItem(text = "Past Lives"),
                        ListItem(text = "The Holdovers")
                    )
                ),
                isPinned = false,
                shareDirection = ShareDirection.PERSONAL.name,
                ownerName = "You",
                sharedWithCsv = "",
                syncStatus = SyncStatus.LOCAL_ONLY.name,
                createdAt = now - 7200_000L,
                updatedAt = now - 1800_000L
            ),
            NoteEntity(
                id = UUID.randomUUID().toString(),
                title = "Personal Scratchpad",
                type = NoteType.TEXT.name,
                colorKey = NoteColor.SAND.key,
                rawMarkdown = MarkdownNoteParser.serialize(
                    type = NoteType.TEXT,
                    color = NoteColor.SAND,
                    plainText = "Welcome to Samlist!\n\nEvery note is stored as clean Markdown (.md).\nSwipe cards to pin or delete, tint notes with colors, or set time & grocery store GPS alerts."
                ),
                isPinned = false,
                shareDirection = ShareDirection.PERSONAL.name,
                ownerName = "You",
                sharedWithCsv = "",
                syncStatus = SyncStatus.LOCAL_ONLY.name,
                createdAt = now - 10_800_000L,
                updatedAt = now - 3600_000L
            )
        )
        noteDao.upsertAll(starters)
    }
}
