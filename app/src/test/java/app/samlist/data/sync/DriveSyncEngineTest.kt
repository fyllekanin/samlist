package app.samlist.data.sync

import app.samlist.data.local.CollectionDao
import app.samlist.data.local.CollectionEntity
import app.samlist.data.local.NoteDao
import app.samlist.data.local.NoteEntity
import app.samlist.data.model.DriveAccountState
import app.samlist.data.model.ListItem
import app.samlist.data.model.NoteCategory
import app.samlist.data.model.NoteColor
import app.samlist.data.model.NoteType
import app.samlist.data.model.ShareDirection
import app.samlist.data.model.SyncStatus
import app.samlist.data.remote.DriveApiException
import app.samlist.data.remote.DriveFileDto
import app.samlist.data.remote.DrivePermissionDto
import app.samlist.data.remote.DriveRemoteClient
import app.samlist.data.remote.DriveRestClient
import app.samlist.data.remote.DriveTokenProvider
import app.samlist.data.remote.DriveUserDto
import app.samlist.data.reminder.ReminderScheduler
import app.samlist.data.reminder.rescheduleAll
import app.samlist.data.repository.NoteRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DriveSyncEngineTest {

    private class InMemoryNoteDao : NoteDao {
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

        override suspend fun upsert(note: NoteEntity) {
            writes++
            store.value = store.value + (note.id to note)
        }

        override suspend fun upsertAll(notes: List<NoteEntity>) {
            store.value = store.value + notes.associateBy { it.id }
        }

        override suspend fun deleteById(id: String) {
            store.value = store.value - id
        }
    }

    private class InMemoryCollectionDao : CollectionDao {
        private val store = MutableStateFlow<Map<String, CollectionEntity>>(emptyMap())

        override fun observeAll(): Flow<List<CollectionEntity>> =
            store.map { it.values.filterNot { c -> c.isDeletedLocally } }

        override fun observeById(id: String): Flow<CollectionEntity?> = store.map { it[id] }
        override suspend fun getById(id: String): CollectionEntity? = store.value[id]
        override suspend fun getByDriveFolderId(driveFolderId: String): CollectionEntity? =
            store.value.values.firstOrNull { it.driveFolderId == driveFolderId }
        override suspend fun getAllSnapshot(): List<CollectionEntity> = store.value.values.toList()
        override suspend fun upsert(collection: CollectionEntity) {
            store.value = store.value + (collection.id to collection)
        }
        override suspend fun deleteById(id: String) {
            store.value = store.value - id
        }
    }

    private class FakeTokenProvider : DriveTokenProvider {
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

    private class FakeDriveRemoteClient : DriveRemoteClient {
        val files = linkedMapOf<String, Pair<DriveFileDto, String>>()
        val folders = linkedMapOf<String, DriveFileDto>()
        val sharedCalls = mutableListOf<Pair<String, String>>()
        val trashedIds = mutableListOf<String>()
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
            val id = "folder-${nextId++}"
            val dto = DriveFileDto(
                id = id,
                name = title,
                mimeType = DriveRestClient.FOLDER_MIME_TYPE,
                modifiedTime = "2026-12-13T09:00:00Z",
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
            files[fileId] = dto.copy(parents = listOfNotNull(addParentId)) to body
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
            val id = "drive-${nextId++}"
            val props = buildMap {
                put(DriveRestClient.PROP_APP_KEY, DriveRestClient.PROP_APP_VALUE)
                put(DriveRestClient.PROP_NOTE_ID_KEY, noteId)
                if (collectionId != null) put(DriveRestClient.PROP_COLLECTION_ID_KEY, collectionId)
            }
            val dto = DriveFileDto(
                id = id,
                name = DriveRestClient.toMarkdownFilename(title),
                modifiedTime = "2026-12-12T16:00:00Z",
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
                modifiedTime = "2026-12-12T16:05:00Z",
                md5Checksum = "md5-${rawMarkdown.hashCode()}"
            )
            files[fileId] = updated to rawMarkdown
            return updated
        }

        override suspend fun shareFileWithEmail(accessToken: String, fileId: String, email: String) {
            sharedCalls += fileId to email
        }

        override suspend fun revokeEmailAccess(accessToken: String, fileId: String, email: String) = Unit

        override suspend fun trashFile(accessToken: String, fileId: String) {
            trashError?.let { throw it }
            trashedIds += fileId
            files[fileId]?.let { (dto, body) ->
                files[fileId] = dto.copy(trashed = true) to body
            }
        }
    }

    @Test
    fun `pull sync imports file shared by partner as SHARED_WITH_ME`() = runTest {
        val dao = InMemoryNoteDao()
        val remote = FakeDriveRemoteClient()
        val partnerFile = DriveFileDto(
            id = "drive-partner-1",
            name = "Groceries.md",
            modifiedTime = "2026-12-12T15:00:00Z",
            md5Checksum = "md5-partner",
            ownedByMe = false,
            shared = true,
            owners = listOf(DriveUserDto(displayName = "Partner", emailAddress = "partner@gmail.com")),
            permissions = listOf(
                DrivePermissionDto(id = "p1", type = "user", role = "owner", emailAddress = "partner@gmail.com"),
                DrivePermissionDto(id = "p2", type = "user", role = "writer", emailAddress = "me@gmail.com")
            ),
            properties = mapOf(DriveRestClient.PROP_APP_KEY to DriveRestClient.PROP_APP_VALUE)
        )
        remote.files[partnerFile.id] = partnerFile to "<!-- samlist:type=checklist -->\n- [ ] Milk\n- [x] Bread\n"

        val engine = DriveSyncEngine(dao, remote, FakeTokenProvider())
        val result = engine.syncAll()

        assertTrue(result.isSuccess)
        val local = dao.getNoteByDriveFileId("drive-partner-1")
        assertNotNull(local)
        val domain = local!!.toDomain()
        assertEquals("Groceries", domain.title)
        assertEquals(ShareDirection.SHARED_WITH_ME, domain.shareDirection)
        assertEquals("Partner", domain.ownerName)
        assertEquals(NoteType.CHECKLIST, domain.type)
        assertEquals(2, domain.parsedContent.items.size)
        assertEquals(SyncStatus.SYNCED, domain.syncStatus)
    }

    @Test
    fun `push sync uploads new local note and shares with pending collaborators`() = runTest {
        val dao = InMemoryNoteDao()
        val remote = FakeDriveRemoteClient()
        dao.upsert(
            NoteEntity(
                id = "note-local-1",
                title = "Holiday Packing",
                type = NoteType.BULLET_LIST.name,
                rawMarkdown = "<!-- samlist:type=bullet -->\n- Passport\n- Charger\n",
                shareDirection = ShareDirection.SHARED_BY_ME.name,
                sharedWithCsv = "partner@gmail.com",
                syncStatus = SyncStatus.LOCAL_ONLY.name,
                createdAt = 1000L,
                updatedAt = 1000L
            )
        )

        val engine = DriveSyncEngine(dao, remote, FakeTokenProvider())
        val result = engine.syncAll()

        assertTrue(result.isSuccess)
        val synced = dao.getNoteById("note-local-1")!!
        assertNotNull(synced.driveFileId)
        assertEquals(SyncStatus.SYNCED.name, synced.syncStatus)
        assertEquals(listOf(synced.driveFileId!! to "partner@gmail.com"), remote.sharedCalls)
    }

    @Test
    fun `simultaneous local and remote edit triggers CONFLICT preserving both versions`() = runTest {
        val dao = InMemoryNoteDao()
        val remote = FakeDriveRemoteClient()
        val fileId = "drive-shared-1"
        val remoteMd = "<!-- samlist:type=checklist -->\n- [ ] Milk\n- [ ] Coffee\n"
        val localMd = "<!-- samlist:type=checklist -->\n- [x] Milk\n- [ ] Apples\n"

        remote.files[fileId] = DriveFileDto(
            id = fileId,
            name = "Groceries.md",
            modifiedTime = "2026-12-12T16:10:00Z",
            md5Checksum = "md5-new-remote",
            ownedByMe = true,
            properties = mapOf(
                DriveRestClient.PROP_APP_KEY to DriveRestClient.PROP_APP_VALUE,
                DriveRestClient.PROP_NOTE_ID_KEY to "note-1"
            )
        ) to remoteMd

        dao.upsert(
            NoteEntity(
                id = "note-1",
                title = "Groceries",
                type = NoteType.CHECKLIST.name,
                rawMarkdown = localMd,
                driveFileId = fileId,
                driveMd5Checksum = "md5-old-base",
                syncStatus = SyncStatus.PENDING_UPLOAD.name,
                createdAt = 1000L,
                updatedAt = 2000L
            )
        )

        val engine = DriveSyncEngine(dao, remote, FakeTokenProvider())
        val result = engine.syncAll()

        assertTrue(result.isSuccess)
        val after = dao.getNoteById("note-1")!!
        assertEquals(SyncStatus.CONFLICT.name, after.syncStatus)
        assertEquals(localMd, after.rawMarkdown)
        assertEquals(remoteMd, after.conflictRemoteMarkdown)
    }

    @Test
    fun `push sync skips placeholder example dot com emails so Drive never sends bounced invites`() = runTest {
        val dao = InMemoryNoteDao()
        val remote = FakeDriveRemoteClient()
        dao.upsert(
            NoteEntity(
                id = "note-demo-1",
                title = "Demo",
                type = NoteType.TEXT.name,
                rawMarkdown = "<!-- samlist:type=text -->\nHello\n",
                shareDirection = ShareDirection.SHARED_BY_ME.name,
                sharedWithCsv = "partner@example.com,real.friend@gmail.com",
                syncStatus = SyncStatus.LOCAL_ONLY.name,
                createdAt = 1000L,
                updatedAt = 1000L
            )
        )

        val engine = DriveSyncEngine(dao, remote, FakeTokenProvider())
        val result = engine.syncAll()

        assertTrue(result.isSuccess)
        val synced = dao.getNoteById("note-demo-1")!!
        assertEquals(listOf(synced.driveFileId!! to "real.friend@gmail.com"), remote.sharedCalls)
    }

    @Test
    fun `collection sync creates Drive folder first, shares folder, and places child notes inside folder`() = runTest {
        val noteDao = InMemoryNoteDao()
        val colDao = InMemoryCollectionDao()
        val remote = FakeDriveRemoteClient()

        colDao.upsert(
            CollectionEntity(
                id = "col-ski-2026",
                title = "Skiing 2026",
                shareDirection = ShareDirection.SHARED_BY_ME.name,
                sharedWithCsv = "friend1@gmail.com,friend2@gmail.com",
                syncStatus = SyncStatus.LOCAL_ONLY.name,
                createdAt = 1000L,
                updatedAt = 1000L
            )
        )
        noteDao.upsert(
            NoteEntity(
                id = "note-ski-gear",
                title = "Gemensam packning",
                type = NoteType.CHECKLIST.name,
                collectionId = "col-ski-2026",
                rawMarkdown = "<!-- samlist:type=checklist -->\n- [ ] Skidor\n",
                syncStatus = SyncStatus.LOCAL_ONLY.name,
                createdAt = 1001L,
                updatedAt = 1001L
            )
        )

        val engine = DriveSyncEngine(noteDao, remote, FakeTokenProvider(), colDao)
        val result = engine.syncAll()

        assertTrue(result.isSuccess)
        val syncedCol = colDao.getById("col-ski-2026")!!
        val folderId = syncedCol.driveFolderId!!
        val syncedNote = noteDao.getNoteById("note-ski-gear")!!
        val remoteFile = remote.files[syncedNote.driveFileId!!]!!.first

        // Child file uploaded directly into the collection's Drive folder
        assertEquals(listOf(folderId), remoteFile.parents)
        // Folder itself was shared once with each collaborator
        assertEquals(
            listOf(folderId to "friend1@gmail.com", folderId to "friend2@gmail.com"),
            remote.sharedCalls
        )
    }

    private fun syncedNote(id: String, fileId: String, raw: String, md5: String) = NoteEntity(
        id = id,
        title = "Groceries",
        type = NoteType.CHECKLIST.name,
        rawMarkdown = raw,
        driveFileId = fileId,
        driveMd5Checksum = md5,
        syncStatus = SyncStatus.SYNCED.name,
        createdAt = 1000L,
        updatedAt = 1000L
    )

    private fun remoteFile(fileId: String, noteId: String, md5: String) = DriveFileDto(
        id = fileId,
        name = "Groceries.md",
        modifiedTime = "2026-12-12T16:10:00Z",
        md5Checksum = md5,
        ownedByMe = true,
        properties = mapOf(
            DriveRestClient.PROP_APP_KEY to DriveRestClient.PROP_APP_VALUE,
            DriveRestClient.PROP_NOTE_ID_KEY to noteId
        )
    )

    @Test
    fun `after a restart upcoming reminders are set again and missed ones are shown`() = runTest {
        val dao = InMemoryNoteDao()
        val raw = "<!-- samlist:type=checklist -->\n- [ ] Milk\n"
        dao.upsert(syncedNote("missed", "f1", raw, "m").copy(reminderAt = 1_000L))
        dao.upsert(syncedNote("later", "f2", raw, "m").copy(reminderAt = 900_000L))
        dao.upsert(syncedNote("none", "f3", raw, "m"))
        val set = mutableMapOf<String, Long>()
        object : ReminderScheduler {
            override fun schedule(noteId: String, triggerAtMs: Long) { set[noteId] = triggerAtMs }
            override fun cancel(noteId: String) = Unit
        }.rescheduleAll(dao, nowMs = 100_000L)
        assertEquals(mapOf("missed" to 103_000L, "later" to 900_000L), set)
    }

    @Test
    fun `too many requests or a full Drive never makes a list read-only or forgets its edit`() = runTest {
        for (reason in listOf("userRateLimitExceeded", "storageQuotaExceeded")) {
            val dao = InMemoryNoteDao()
            val remote = FakeDriveRemoteClient()
            val raw = "<!-- samlist:type=checklist -->\n- [ ] Milk\n"
            remote.files["f1"] = remoteFile("f1", "note-1", "md5-a") to raw
            val edited = raw + "- [ ] Bread\n"
            dao.upsert(syncedNote("note-1", "f1", raw, "md5-a").copy(rawMarkdown = edited, syncStatus = SyncStatus.PENDING_UPLOAD.name))
            val engine = DriveSyncEngine(dao, remote, FakeTokenProvider())

            remote.updateError = DriveApiException(403, "Google Drive HTTP 403: $reason")
            engine.syncAll()
            assertTrue(dao.getNoteById("note-1")!!.canEdit)
            assertEquals(SyncStatus.PENDING_UPLOAD.name, dao.getNoteById("note-1")!!.syncStatus)

            remote.updateError = null
            engine.syncAll()
            assertEquals(edited, remote.files["f1"]!!.second)
        }
    }

    @Test
    fun `a deleted list whose cloud delete fails stays deleted and is retried`() = runTest {
        val dao = InMemoryNoteDao()
        val remote = FakeDriveRemoteClient()
        val raw = "<!-- samlist:type=checklist -->\n- [ ] Milk\n"
        remote.files["f1"] = remoteFile("f1", "note-1", "md5-a") to raw
        dao.upsert(syncedNote("note-1", "f1", raw, "md5-a").copy(isDeletedLocally = true))
        val engine = DriveSyncEngine(dao, remote, FakeTokenProvider())

        remote.trashError = DriveApiException(503, "unavailable")
        engine.syncAll()
        assertTrue(dao.getAllNotesSnapshot().none { !it.isDeletedLocally })

        remote.trashError = null
        engine.syncAll()
        assertEquals(listOf("f1"), remote.trashedIds)
        assertTrue(dao.getAllNotesSnapshot().isEmpty())
    }

    @Test
    fun `a deleted collection whose cloud delete fails stays deleted and is retried`() = runTest {
        val colDao = InMemoryCollectionDao()
        val remote = FakeDriveRemoteClient()
        val folder = remote.createCollectionFolder("t", "col-1", "Trip", "default")
        colDao.upsert(
            CollectionEntity(
                id = "col-1",
                title = "Trip",
                driveFolderId = folder.id,
                syncStatus = SyncStatus.SYNCED.name,
                isDeletedLocally = true,
                createdAt = 1L,
                updatedAt = 1L
            )
        )
        val engine = DriveSyncEngine(InMemoryNoteDao(), remote, FakeTokenProvider(), colDao)

        remote.trashError = DriveApiException(503, "unavailable")
        engine.syncAll()
        assertTrue(colDao.getAllSnapshot().none { !it.isDeletedLocally })

        remote.trashError = null
        engine.syncAll()
        assertEquals(listOf(folder.id), remote.trashedIds)
    }

    private suspend fun NoteRepository.saveItems(vararg items: ListItem, fromEditor: Boolean = false) = saveStructuredNote(
        noteId = "note-1", title = "Groceries", type = NoteType.CHECKLIST, color = NoteColor.DEFAULT,
        category = NoteCategory.NONE, plainText = "", items = items.toList(), fromEditor = fromEditor
    )

    @Test
    fun `changed here and on another device at the same time gives one list with both changes`() = runTest {
        val dao = InMemoryNoteDao()
        val remote = FakeDriveRemoteClient()
        val header = "<!-- samlist:type=checklist -->\n"
        remote.files["f1"] = remoteFile("f1", "note-1", "md5-1") to "$header- [ ] Milk\n- [ ] Ham\n"
        val engine = DriveSyncEngine(dao, remote, FakeTokenProvider())
        val repo = NoteRepository(dao, engine)
        engine.syncAll()
        repo.saveItems(ListItem(text = "Milk"), ListItem(text = "Ham"), ListItem(text = "Tea"))
        repo.saveItems(ListItem(text = "Milk"), ListItem(text = "Tea"))
        remote.files["f1"] = remoteFile("f1", "note-1", "md5-2") to "$header- [x] Milk\n- [ ] Ham\n- [ ] Rice\n"
        engine.syncAll()
        val after = dao.getNoteById("note-1")!!
        assertNull(after.conflictRemoteMarkdown)
        assertEquals(setOf("- [x] Milk", "- [ ] Tea", "- [ ] Rice"), after.rawMarkdown.lines().filter { it.startsWith("- [") }.toSet())
        assertEquals(after.rawMarkdown.trim(), remote.files["f1"]!!.second.trim())
        assertNull(after.cloudBaseMarkdown)
    }

    @Test
    fun `a list open in the editor never saves over what a sync brought meanwhile`() = runTest {
        val dao = InMemoryNoteDao()
        val remote = FakeDriveRemoteClient()
        val header = "<!-- samlist:type=checklist -->\n"
        remote.files["f1"] = remoteFile("f1", "note-1", "md5-1") to "$header- [ ] Milk\n"
        val changes = OpenListChanges()
        val engine = DriveSyncEngine(dao, remote, FakeTokenProvider(), openListChanges = changes)
        val repo = NoteRepository(dao, engine, openListChanges = changes)
        engine.syncAll()
        repo.shownInEditor(repo.getNote("note-1")!!)
        remote.files["f1"] = remoteFile("f1", "note-1", "md5-2") to "$header- [ ] Milk\n- [ ] Rice\n"
        engine.syncAll()
        // The editor still shows the list without Rice
        repo.saveItems(ListItem(text = "Milk", isChecked = true), fromEditor = true)
        assertEquals("$header- [x] Milk\n- [ ] Rice", dao.getNoteById("note-1")!!.rawMarkdown.trim())
    }

    @Test
    fun `editing a list with an unresolved conflict never overwrites the other version`() = runTest {
        val dao = InMemoryNoteDao()
        val remote = FakeDriveRemoteClient()
        val theirs = "<!-- samlist:type=checklist -->\n- [ ] Milk\n- [ ] Coffee\n"
        remote.files["f1"] = remoteFile("f1", "note-1", "md5-theirs") to theirs
        dao.upsert(
            syncedNote("note-1", "f1", "<!-- samlist:type=checklist -->\n- [ ] Apples\n", "md5-base")
                .copy(syncStatus = SyncStatus.PENDING_UPLOAD.name)
        )
        val engine = DriveSyncEngine(dao, remote, FakeTokenProvider())
        val repo = NoteRepository(dao, engine)
        engine.syncAll()
        assertEquals(SyncStatus.CONFLICT.name, dao.getNoteById("note-1")!!.syncStatus)

        // The conflict banner is showing, but the user just keeps typing / pins / archives
        repo.saveStructuredNote(
            noteId = "note-1", title = "Groceries", type = NoteType.CHECKLIST, color = NoteColor.DEFAULT,
            category = NoteCategory.NONE, plainText = "", items = listOf(ListItem(text = "Apples"), ListItem(text = "Pears"))
        )
        repo.togglePin("note-1")
        repo.toggleArchive("note-1")
        engine.pushSingleNote("note-1")
        engine.syncAll()

        assertEquals(theirs, remote.files["f1"]!!.second)
        val after = dao.getNoteById("note-1")!!
        assertEquals(SyncStatus.CONFLICT.name, after.syncStatus)
        assertEquals(theirs, after.conflictRemoteMarkdown)
        assertTrue(after.rawMarkdown.contains("Pears"))
    }

    @Test
    fun `a list moved to another collection while offline stays there`() = runTest {
        val noteDao = InMemoryNoteDao()
        val colDao = InMemoryCollectionDao()
        val remote = FakeDriveRemoteClient()
        val from = remote.createCollectionFolder("t", "col-a", "A", "default")
        val to = remote.createCollectionFolder("t", "col-b", "B", "default")
        val raw = "<!-- samlist:type=checklist -->\n- [ ] Milk\n"
        remote.files["f1"] = remoteFile("f1", "note-1", "md5-a").copy(parents = listOf(from.id)) to raw
        val engine = DriveSyncEngine(noteDao, remote, FakeTokenProvider(), colDao)
        engine.syncAll()
        assertEquals("col-a", noteDao.getNoteById("note-1")!!.collectionId)

        // What moveNoteToCollection leaves behind when the cloud can't be reached
        noteDao.upsert(noteDao.getNoteById("note-1")!!.copy(collectionId = "col-b", isMovePending = true, syncStatus = SyncStatus.PENDING_UPLOAD.name))
        engine.syncAll()
        assertEquals(listOf(to.id), remote.files["f1"]!!.first.parents)
        engine.syncAll()
        assertEquals("col-b", noteDao.getNoteById("note-1")!!.collectionId)
    }

    @Test
    fun `an edit here does not undo a move made on another device`() = runTest {
        val noteDao = InMemoryNoteDao()
        val colDao = InMemoryCollectionDao()
        val remote = FakeDriveRemoteClient()
        val from = remote.createCollectionFolder("t", "col-a", "A", "default")
        val to = remote.createCollectionFolder("t", "col-b", "B", "default")
        remote.files["f1"] = remoteFile("f1", "note-1", "md5-a").copy(parents = listOf(from.id)) to "- [ ] Milk\n"
        val engine = DriveSyncEngine(noteDao, remote, FakeTokenProvider(), colDao)
        engine.syncAll()

        noteDao.upsert(noteDao.getNoteById("note-1")!!.copy(rawMarkdown = "- [ ] Milk\n- [ ] Tea\n", syncStatus = SyncStatus.PENDING_UPLOAD.name))
        remote.files["f1"] = remote.files["f1"]!!.let { it.first.copy(parents = listOf(to.id)) to it.second }
        engine.syncAll()

        assertEquals("col-b", noteDao.getNoteById("note-1")!!.collectionId)
        assertEquals(listOf(to.id), remote.files["f1"]!!.first.parents)
        assertTrue(remote.files["f1"]!!.second.contains("Tea"))
    }

    @Test
    fun `a list missing from a listing stays until its file is known to be gone`() = runTest {
        val dao = InMemoryNoteDao()
        val remote = FakeDriveRemoteClient()
        remote.files["f1"] = remoteFile("f1", "note-1", "md5-a") to "- [ ] Milk\n"
        dao.upsert(syncedNote("note-1", "f1", "- [ ] Milk\n", "md5-a"))
        val engine = DriveSyncEngine(dao, remote, FakeTokenProvider())

        remote.unlisted += "f1"
        engine.syncAll()
        assertTrue("listing lags behind", dao.getNoteById("note-1") != null)
        remote.metadataError = DriveApiException(503, "busy")
        engine.syncAll()
        assertTrue("cannot tell", dao.getNoteById("note-1") != null)

        remote.metadataError = null
        remote.files["f1"] = remote.files["f1"]!!.first.copy(trashed = true) to ""
        engine.syncAll()
        assertTrue("really deleted", dao.getNoteById("note-1") == null)
    }

    @Test
    fun `an edit made while the cloud's version is on its way is kept`() = runTest {
        val dao = InMemoryNoteDao()
        val remote = FakeDriveRemoteClient()
        remote.files["f1"] = remoteFile("f1", "note-1", "md5-b") to "- [ ] Milk\n- [ ] Rice\n"
        dao.upsert(syncedNote("note-1", "f1", "- [ ] Milk\n", "md5-a"))
        remote.duringDownload = {
            dao.change("note-1") { it.copy(rawMarkdown = "- [ ] Milk\n- [ ] Tea\n", syncStatus = SyncStatus.PENDING_UPLOAD.name) }
        }
        DriveSyncEngine(dao, remote, FakeTokenProvider()).syncAll()
        assertTrue(dao.getNoteById("note-1")!!.rawMarkdown.contains("Tea"))
        assertTrue(remote.files["f1"]!!.second.contains("Rice"))
    }

    @Test
    fun `a sync where nothing changed writes nothing`() = runTest {
        val dao = InMemoryNoteDao()
        val remote = FakeDriveRemoteClient()
        remote.files["f1"] = remoteFile("f1", "note-1", "md5-a") to "- [ ] Milk\n"
        dao.upsert(syncedNote("note-1", "f1", "- [ ] Milk\n", "md5-a"))
        val engine = DriveSyncEngine(dao, remote, FakeTokenProvider())
        engine.syncAll()
        val writes = dao.writes
        engine.syncAll()
        assertEquals(writes, dao.writes)
    }

    @Test
    fun `an edit another device saved over at the same moment is put back`() = runTest {
        for (id in listOf("f1", "id:f1")) savedOverAtOnce(id) // Google Drive, Dropbox
    }

    private suspend fun savedOverAtOnce(fileId: String) {
        val dao = InMemoryNoteDao()
        val remote = FakeDriveRemoteClient()
        remote.files[fileId] = remoteFile(fileId, "note-1", "md5-a") to "- [ ] Milk\n"
        dao.upsert(syncedNote("note-1", fileId, "- [ ] Milk\n", "md5-a").copy(rawMarkdown = "- [ ] Milk\n- [ ] Tea\n", syncStatus = SyncStatus.PENDING_UPLOAD.name))
        val engine = DriveSyncEngine(dao, remote, FakeTokenProvider())
        engine.syncAll() // saved here at 16:05:00

        fun savedElsewhere(at: String) {
            remote.files[fileId] = remote.files[fileId]!!.first.copy(modifiedTime = at, md5Checksum = "md5-b") to "- [ ] Milk\n- [ ] Rice\n"
        }
        savedElsewhere("2026-12-12T16:05:01Z")
        engine.syncAll()
        val both = remote.files[fileId]!!.second
        assertTrue(both, both.contains("Tea") && both.contains("Rice"))
        assertEquals(both, dao.getNoteById("note-1")!!.rawMarkdown)

        // Later than that, the other device had seen it: leaving Tea out was meant
        savedElsewhere("2026-12-12T16:06:00Z")
        engine.syncAll()
        assertTrue(!dao.getNoteById("note-1")!!.rawMarkdown.contains("Tea"))
    }

    @Test
    fun `for a list with a link the cloud's copy never removes anything or asks which one to keep`() = runTest {
        val mine = "- [ ] Milk\n- [ ] Tea from a friend\n"
        for (status in listOf(SyncStatus.SYNCED, SyncStatus.PENDING_UPLOAD)) {
            val dao = InMemoryNoteDao()
            val remote = FakeDriveRemoteClient()
            remote.files["f1"] = remoteFile("f1", "note-1", "md5-old") to "- [ ] Milk\n- [ ] Removed by a friend\n"
            dao.upsert(syncedNote("note-1", "f1", mine, "md5-a").copy(syncStatus = status.name))
            var answer: CloudCopy = CloudCopy.Wait
            val engine = DriveSyncEngine(dao, remote, FakeTokenProvider(), withCloudCopy = { _, _, _ -> answer })

            // The link hasn't heard of the cloud's copy yet: neither side is touched
            engine.syncAll()
            assertEquals(mine, dao.getNoteById("note-1")!!.rawMarkdown)
            assertTrue(remote.files["f1"]!!.second.contains("Removed by a friend"))
            assertEquals(status.name, dao.getNoteById("note-1")!!.syncStatus)

            // An old copy: this device's version is saved over it
            answer = CloudCopy.Keep(ShareContent("Groceries", mine))
            engine.syncAll()
            assertEquals(mine, remote.files["f1"]!!.second)
            assertEquals(mine, dao.getNoteById("note-1")!!.rawMarkdown)
            assertEquals(SyncStatus.SYNCED.name, dao.getNoteById("note-1")!!.syncStatus)
        }
    }

    @Test
    fun `a list shared by link still shows as shared after a cloud sync`() = runTest {
        val dao = InMemoryNoteDao()
        val remote = FakeDriveRemoteClient()
        for (id in listOf("1", "2")) {
            remote.files["f$id"] = remoteFile("f$id", "note-$id", "md5-a") to "- [ ] Milk\n"
            dao.upsert(syncedNote("note-$id", "f$id", "- [ ] Milk\n", "md5-a").copy(shareDirection = ShareDirection.SHARED_BY_ME.name))
        }
        DriveSyncEngine(dao, remote, FakeTokenProvider(), isSharedByLink = { it == "note-1" }).syncAll()
        assertEquals(ShareDirection.SHARED_BY_ME.name, dao.getNoteById("note-1")!!.shareDirection)
        assertEquals(ShareDirection.PERSONAL.name, dao.getNoteById("note-2")!!.shareDirection)
    }

    @Test
    fun `deleting a collection never trashes lists still in its folder`() = runTest {
        val colDao = InMemoryCollectionDao()
        val remote = FakeDriveRemoteClient()
        val folder = remote.createCollectionFolder("t", "col-1", "Trip", "default")
        // Added by another device since the last sync: unknown here
        remote.files["f9"] = remoteFile("f9", "note-9", "md5-a").copy(parents = listOf(folder.id)) to "- [ ] Tent\n"
        val engine = DriveSyncEngine(InMemoryNoteDao(), remote, FakeTokenProvider(), colDao)

        assertTrue(engine.deleteRemoteCollection(folder.id).isSuccess)
        assertEquals(listOf(folder.id), remote.trashedIds)
        assertEquals(listOf("root"), remote.files["f9"]!!.first.parents)
    }

    @Test
    fun `undoing a delete keeps the cloud file, also when a sync runs in between`() = runTest {
        val dao = InMemoryNoteDao()
        val remote = FakeDriveRemoteClient()
        val raw = "<!-- samlist:type=checklist -->\n- [ ] Milk\n"
        remote.files["f1"] = remoteFile("f1", "note-1", "md5-a") to raw
        dao.upsert(syncedNote("note-1", "f1", raw, "md5-a"))
        lateinit var repo: NoteRepository
        val engine = DriveSyncEngine(dao, remote, FakeTokenProvider(), canUndoDelete = { repo.isDeletePending(it) })
        repo = NoteRepository(dao, engine)

        val deleted = repo.deleteNote("note-1")!!
        engine.syncAll()
        assertTrue(remote.trashedIds.isEmpty())
        repo.restoreNote(deleted)
        engine.syncAll()
        assertEquals(setOf("f1"), remote.files.keys.toSet())
        assertEquals("f1", dao.getNoteById("note-1")!!.driveFileId)

        repo.deleteNote("note-1")
        repo.finishDelete("note-1") // what happens once the undo window is over
        assertEquals(listOf("f1"), remote.trashedIds)
        assertEquals(null, dao.getNoteById("note-1"))
    }

    @Test
    fun `undoing an offline delete keeps the cloud file of the list`() = runTest {
        val dao = InMemoryNoteDao()
        val remote = FakeDriveRemoteClient()
        val raw = "<!-- samlist:type=checklist -->\n- [ ] Milk\n"
        remote.files["f1"] = remoteFile("f1", "note-1", "md5-a") to raw
        dao.upsert(syncedNote("note-1", "f1", raw, "md5-a"))
        val engine = DriveSyncEngine(dao, remote, FakeTokenProvider())
        val repo = NoteRepository(dao, engine)

        remote.trashError = DriveApiException(503, "unavailable")
        val deleted = repo.deleteNote("note-1")!!
        repo.restoreNote(deleted)
        assertEquals("f1", dao.getNoteById("note-1")!!.driveFileId)
        remote.trashError = null
        engine.syncAll()
        assertEquals(setOf("f1"), remote.files.keys.toSet())
        assertTrue(remote.trashedIds.isEmpty())
    }

    @Test
    fun `typing on or leaving while a new list uploads never makes a second file`() = runTest {
        val dao = InMemoryNoteDao()
        val remote = FakeDriveRemoteClient()
        dao.upsert(syncedNote("note-1", "f1", "- [ ] Milk\n", "md5-a").copy(driveFileId = null, syncStatus = SyncStatus.PENDING_UPLOAD.name))
        val engine = DriveSyncEngine(dao, remote, FakeTokenProvider())
        remote.afterCreate = { delay(1_000L) }

        val first = launch { engine.pushSingleNote("note-1") }
        delay(300L)
        first.cancel() // the next thing typed, or the app going to the background
        dao.change("note-1") { it.copy(rawMarkdown = "- [ ] Milk\n- [ ] Bread\n", syncStatus = SyncStatus.PENDING_UPLOAD.name) }
        engine.pushSingleNote("note-1")
        engine.syncAll()

        assertEquals(1, remote.files.size)
        assertEquals(remote.files.keys.single(), dao.getNoteById("note-1")!!.driveFileId)
        assertTrue(remote.files.values.single().second.contains("Bread"))
    }

    @Test
    fun `only a file or folder that really is deleted counts as gone`() = runTest {
        val remote = FakeDriveRemoteClient()
        remote.files["f1"] = remoteFile("f1", "note-1", "md5-a") to ""
        remote.files["f2"] = remoteFile("f2", "note-2", "md5-a").copy(trashed = true) to ""
        val engine = DriveSyncEngine(InMemoryNoteDao(), remote, FakeTokenProvider())
        assertEquals(false, engine.isGoneFromCloud("f1"))
        assertEquals(true, engine.isGoneFromCloud("f2"))
        assertEquals(true, engine.isGoneFromCloud("never-there"))
        remote.metadataError = DriveApiException(503, "unavailable")
        assertEquals(false, engine.isGoneFromCloud("f2"))
    }

    @Test
    fun `an upload that got no answer is taken over, on Drive and on Dropbox`() = runTest {
        for (isDropbox in listOf(false, true)) for (wholeSync in listOf(false, true)) {
            val dao = InMemoryNoteDao()
            val remote = FakeDriveRemoteClient()
            dao.upsert(syncedNote("note-1", "f1", "- [ ] Milk\n", "md5-a").copy(driveFileId = null, title = "Food", syncStatus = SyncStatus.PENDING_UPLOAD.name))
            val started = StartedUploads() // kept on the device, also when the app is closed
            remote.afterCreate = { throw java.io.IOException("connection lost") }
            assertTrue(DriveSyncEngine(dao, remote, FakeTokenProvider(), startedUploads = started).pushSingleNote("note-1").isFailure)
            remote.afterCreate = {}
            assertEquals(1, remote.files.size)
            if (isDropbox) { // no ids of ours, its own checksum, and a number since the name was taken
                val (id, file) = remote.files.entries.single()
                remote.files[id] = file.first.copy(
                    name = "food (1).md", properties = emptyMap(), md5Checksum = StartedUploads.dropboxContentHash(file.second)
                ) to file.second
            }
            dao.change("note-1") { it.copy(rawMarkdown = "- [ ] Milk\n- [ ] Bread\n") }

            val engine = DriveSyncEngine(dao, remote, FakeTokenProvider(), startedUploads = started)
            if (wholeSync) engine.syncAll() else engine.pushSingleNote("note-1")
            val label = "dropbox=$isDropbox wholeSync=$wholeSync"
            assertEquals(label, 1, remote.files.size)
            assertEquals(label, listOf("note-1"), dao.getAllNotesSnapshot().map { it.id })
            assertTrue(label, remote.files.values.single().second.contains("Bread"))
            assertEquals(label, SyncStatus.SYNCED.name, dao.getNoteById("note-1")!!.syncStatus)
        }
    }

    @Test
    fun `Dropbox content hash is the same as on the web`() {
        assertEquals("4f8b42c22dd3729b519ba6f68d2da7cc5b2d606d05daed5ad5128cc03e6c6358", StartedUploads.dropboxContentHash("abc"))
    }

    @Test
    fun `of two files for one list only the newest counts, at every sync`() = runTest {
        val dao = InMemoryNoteDao()
        val remote = FakeDriveRemoteClient()
        remote.files["new"] = remoteFile("new", "note-1", "md5-new").copy(modifiedTime = "2026-12-27T22:20:30Z") to "- [ ] Egg\n"
        remote.files["old"] = remoteFile("old", "note-1", "md5-old").copy(modifiedTime = "2026-12-27T22:20:25Z") to ""
        val engine = DriveSyncEngine(dao, remote, FakeTokenProvider())
        engine.syncAll()
        val first = dao.getNoteById("note-1")!!
        assertEquals("new", first.driveFileId)
        assertEquals("- [ ] Egg\n", first.rawMarkdown)
        val writes = dao.writes
        repeat(2) { engine.syncAll() }
        assertEquals(writes, dao.writes)
        assertEquals(first, dao.getNoteById("note-1"))
    }
}
