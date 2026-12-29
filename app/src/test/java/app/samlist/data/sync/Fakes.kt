package app.samlist.data.sync

import app.samlist.data.local.CollectionDao
import app.samlist.data.local.CollectionEntity
import app.samlist.data.local.NoteDao
import app.samlist.data.local.NoteEntity
import app.samlist.data.model.DriveAccountState
import app.samlist.data.remote.DriveFileDto
import app.samlist.data.remote.DriveRemoteClient
import app.samlist.data.remote.DriveRestClient
import app.samlist.data.remote.DriveTokenProvider
import app.samlist.data.remote.DriveUserDto
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map

internal class InMemoryNoteDao : NoteDao {
    private val store = MutableStateFlow<Map<String, NoteEntity>>(emptyMap())

    override fun observeAllNotes(): Flow<List<NoteEntity>> =
        store.map { it.values.filterNot { n -> n.isDeletedLocally } }

    override fun observeNotesInCollection(collectionId: String): Flow<List<NoteEntity>> =
        store.map { it.values.filter { n -> !n.isDeletedLocally && n.collectionId == collectionId } }

    override fun observeNoteById(id: String): Flow<NoteEntity?> =
        store.map { it[id] }

    override suspend fun getNoteById(id: String): NoteEntity? = store.value[id]

    override suspend fun getNoteByDriveFileId(driveFileId: String): NoteEntity? =
        store.value.values.firstOrNull { it.driveFileId == driveFileId }

    override suspend fun getAllNotesSnapshot(): List<NoteEntity> = store.value.values.toList()

    override suspend fun getNotesWithUpcomingReminders(nowMs: Long): List<NoteEntity> =
        store.value.values.filter { !it.isDeletedLocally && (it.reminderAt ?: 0L) > nowMs }

    override suspend fun getNotesForLocationAlert(categoryKey: String): List<NoteEntity> =
        store.value.values.filter { !it.isDeletedLocally && it.categoryKey == categoryKey && it.locationAlertEnabled }

    override suspend fun count(): Int = store.value.values.count { !it.isDeletedLocally }

    var writes = 0

    override suspend fun upsert(note: NoteEntity) = put(note)

    @Synchronized
    private fun put(note: NoteEntity) {
        writes++
        store.value = store.value + (note.id to note)
    }

    /** As in the database: nothing can save in between */
    override suspend fun change(id: String, edit: (NoteEntity) -> NoteEntity?): NoteEntity? = synchronized(this) {
        store.value[id]?.let { now -> edit(now)?.rememberingCloudVersion(now)?.also { if (it != now) put(it) } }
    }

    override suspend fun upsertAll(notes: List<NoteEntity>) {
        store.value = store.value + notes.associateBy { it.id }
    }

    override suspend fun deleteById(id: String) = synchronized(this) {
        store.value = store.value - id
    }
}

internal class InMemoryCollectionDao : CollectionDao {
    private val store = MutableStateFlow<Map<String, CollectionEntity>>(emptyMap())

    override fun observeAll(): Flow<List<CollectionEntity>> =
        store.map { it.values.filterNot { c -> c.isDeletedLocally } }

    override fun observeById(id: String): Flow<CollectionEntity?> = store.map { it[id] }
    override suspend fun getById(id: String): CollectionEntity? = store.value[id]
    override suspend fun getByDriveFolderId(driveFolderId: String): CollectionEntity? =
        store.value.values.firstOrNull { it.driveFolderId == driveFolderId }
    override suspend fun getAllSnapshot(): List<CollectionEntity> = store.value.values.toList()
    override suspend fun change(id: String, edit: (CollectionEntity) -> CollectionEntity?): CollectionEntity? = synchronized(this) {
        store.value[id]?.let { now -> edit(now)?.also { store.value = store.value + (id to it) } }
    }
    override suspend fun upsert(collection: CollectionEntity) = synchronized(this) {
        store.value = store.value + (collection.id to collection)
    }
    override suspend fun deleteById(id: String) = synchronized(this) {
        store.value = store.value - id
    }
}

internal class FakeTokenProvider : DriveTokenProvider {
    private val state = MutableStateFlow(DriveAccountState(isConnected = true, email = "me@gmail.com"))
    override val accountState: StateFlow<DriveAccountState> = state
    override suspend fun getSilentAccessToken(): String = "fake-token"
    override fun updateAccountIdentity(email: String?, displayName: String?) {
        state.value = state.value.copy(email = email, displayName = displayName)
    }
    override fun markSyncStarted() {
        state.value = state.value.copy(isSyncing = true, lastError = null)
    }
    override fun markSyncSucceeded(timestampMs: Long) {
        state.value = state.value.copy(isSyncing = false, lastSyncedAt = timestampMs, lastError = null)
    }
    override fun markSyncFailed(errorMessage: String) {
        state.value = state.value.copy(isSyncing = false, lastError = errorMessage)
    }
}

/** [account]: goes into every id, since two accounts never have the same one */
internal class FakeDriveRemoteClient(
    private val account: String = "",
    private val time: (String) -> String = { it }
) : DriveRemoteClient {
    val files = linkedMapOf<String, Pair<DriveFileDto, String>>()
    val folders = linkedMapOf<String, DriveFileDto>()
    val sharedCalls = mutableListOf<Pair<String, String>>()
    val trashedIds = mutableListOf<String>()
    private val sidecars = mutableMapOf<String, String>()
    var trashError: Exception? = null
    var updateError: Exception? = null
    var metadataError: Exception? = null
    /** Files the listing doesn't have yet, as Google's can lag behind */
    val unlisted = mutableSetOf<String>()
    /** Something else that happens while a file is being downloaded */
    var duringDownload: suspend () -> Unit = {}
    /** The file or folder exists, but its answer is still on its way */
    var afterCreate: suspend () -> Unit = {}
    private var nextId = 1

    override suspend fun getAboutUser(accessToken: String): DriveUserDto =
        DriveUserDto(displayName = "Eric", emailAddress = "me@gmail.com")

    override suspend fun listSamlistFiles(accessToken: String): List<DriveFileDto> =
        files.values.map { it.first }.filterNot { it.trashed || it.id in unlisted }

    override suspend fun listSamlistCollections(accessToken: String): List<DriveFileDto> =
        folders.values.filterNot { it.trashed }

    override suspend fun createCollectionFolder(
        accessToken: String,
        collectionId: String,
        title: String,
        colorKey: String
    ): DriveFileDto {
        val id = "${account}folder-${nextId++}"
        val dto = DriveFileDto(
            id = id,
            name = title,
            mimeType = DriveRestClient.FOLDER_MIME_TYPE,
            modifiedTime = time("2026-12-13T09:00:00Z"),
            ownedByMe = true,
            properties = mapOf(
                DriveRestClient.PROP_COLLECTION_KEY to DriveRestClient.PROP_APP_VALUE,
                DriveRestClient.PROP_COLLECTION_ID_KEY to collectionId,
                DriveRestClient.PROP_COLOR_KEY to colorKey
            )
        )
        folders[id] = dto
        return dto
    }

    override suspend fun updateCollectionFolder(
        accessToken: String,
        folderId: String,
        title: String,
        colorKey: String
    ): DriveFileDto {
        val existing = folders[folderId] ?: error("Missing folder $folderId")
        val updated = existing.copy(name = title)
        folders[folderId] = updated
        return updated
    }

    override suspend fun getOrCreateSamlistRootFolder(accessToken: String): String = "root"

    override suspend fun moveFileParents(
        accessToken: String,
        fileId: String,
        addParentId: String?,
        removeParentId: String?,
        targetCollectionId: String?
    ) {
        val (dto, body) = files.getValue(fileId)
        val key = DriveRestClient.PROP_COLLECTION_ID_KEY
        val properties = if (targetCollectionId == null) dto.properties - key else dto.properties + (key to targetCollectionId)
        files[fileId] = dto.copy(parents = listOfNotNull(addParentId), properties = properties) to body
    }

    override suspend fun getFileMetadata(accessToken: String, fileId: String): DriveFileDto? {
        metadataError?.let { throw it }
        return files[fileId]?.first ?: folders[fileId]
    }

    override suspend fun downloadFileContent(accessToken: String, fileId: String): String {
        val content = files[fileId]?.second ?: error("Missing file $fileId")
        duringDownload()
        return content
    }

    override suspend fun createMarkdownFile(
        accessToken: String,
        noteId: String,
        title: String,
        rawMarkdown: String,
        parentFolderId: String?,
        collectionId: String?
    ): DriveFileDto {
        val id = "${account}drive-${nextId++}"
        val props = buildMap {
            put(DriveRestClient.PROP_APP_KEY, DriveRestClient.PROP_APP_VALUE)
            put(DriveRestClient.PROP_NOTE_ID_KEY, noteId)
            if (collectionId != null) put(DriveRestClient.PROP_COLLECTION_ID_KEY, collectionId)
        }
        val dto = DriveFileDto(
            id = id,
            name = DriveRestClient.toMarkdownFilename(title),
            modifiedTime = time("2026-12-12T16:00:00Z"),
            md5Checksum = "md5-${rawMarkdown.hashCode()}",
            ownedByMe = true,
            parents = listOfNotNull(parentFolderId),
            properties = props
        )
        files[id] = dto to rawMarkdown
        afterCreate()
        return dto
    }

    override suspend fun updateMarkdownFile(
        accessToken: String,
        fileId: String,
        title: String,
        rawMarkdown: String,
        expectedChecksum: String?
    ): DriveFileDto {
        updateError?.let { throw it }
        val existing = files[fileId]?.first ?: error("Not found $fileId")
        val updated = existing.copy(
            name = DriveRestClient.toMarkdownFilename(title),
            modifiedTime = time("2026-12-12T16:05:00Z"),
            md5Checksum = "md5-${rawMarkdown.hashCode()}"
        )
        files[fileId] = updated to rawMarkdown
        return updated
    }

    override suspend fun shareFileWithEmail(accessToken: String, fileId: String, email: String) {
        sharedCalls += fileId to email
    }

    override suspend fun revokeEmailAccess(accessToken: String, fileId: String, email: String) = Unit

    override suspend fun readSidecarFile(accessToken: String, name: String): String? = sidecars[name]

    override suspend fun writeSidecarFile(accessToken: String, name: String, content: String) {
        sidecars[name] = content
    }

    override suspend fun trashFile(accessToken: String, fileId: String) {
        trashError?.let { throw it }
        trashedIds += fileId
        files[fileId]?.let { (dto, body) ->
            files[fileId] = dto.copy(trashed = true) to body
        }
        folders[fileId]?.let { folders[fileId] = it.copy(trashed = true) }
    }
}
