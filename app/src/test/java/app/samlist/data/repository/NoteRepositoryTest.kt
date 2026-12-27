package app.samlist.data.repository

import app.samlist.data.local.CollectionDao
import app.samlist.data.local.CollectionEntity
import app.samlist.data.local.NoteDao
import app.samlist.data.local.NoteEntity
import app.samlist.data.model.NoteType
import app.samlist.data.model.ShareDirection
import app.samlist.data.model.SyncStatus
import app.samlist.data.remote.DriveSyncGateway
import app.samlist.data.remote.LocalOnlyDriveSyncGateway
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteRepositoryTest {

    private class FakeNoteDao : NoteDao {
        private val store = MutableStateFlow<Map<String, NoteEntity>>(emptyMap())

        override fun observeAllNotes(): Flow<List<NoteEntity>> =
            store.map { map ->
                map.values
                    .filterNot { it.isDeletedLocally }
                    .sortedWith(compareByDescending<NoteEntity> { n -> n.isPinned }.thenByDescending { n -> n.updatedAt })
            }

        override fun observeNotesInCollection(collectionId: String): Flow<List<NoteEntity>> =
            store.map { map ->
                map.values.filter { !it.isDeletedLocally && it.collectionId == collectionId }
            }

        override fun observeNoteById(id: String): Flow<NoteEntity?> =
            store.map { it[id]?.takeUnless { n -> n.isDeletedLocally } }

        override suspend fun getNoteById(id: String): NoteEntity? = store.value[id]

        override suspend fun getNoteByDriveFileId(driveFileId: String): NoteEntity? =
            store.value.values.firstOrNull { it.driveFileId == driveFileId }

        override suspend fun getAllNotesSnapshot(): List<NoteEntity> = store.value.values.toList()

        override suspend fun getNotesWithUpcomingReminders(nowMs: Long): List<NoteEntity> =
            store.value.values.filter { !it.isDeletedLocally && (it.reminderAt ?: 0L) > nowMs }

        override suspend fun getNotesForLocationAlert(categoryKey: String): List<NoteEntity> =
            store.value.values.filter { !it.isDeletedLocally && it.categoryKey == categoryKey && it.locationAlertEnabled }

        override suspend fun count(): Int = store.value.values.count { !it.isDeletedLocally }

        override suspend fun upsert(note: NoteEntity) {
            store.value = store.value + (note.id to note)
        }

        override suspend fun upsertAll(notes: List<NoteEntity>) {
            store.value = store.value + notes.associateBy { it.id }
        }

        override suspend fun deleteById(id: String) {
            store.value = store.value - id
        }
    }

    private class FakeCollectionDao : CollectionDao {
        private val store = MutableStateFlow<Map<String, CollectionEntity>>(emptyMap())

        override fun observeAll(): Flow<List<CollectionEntity>> =
            store.map { map ->
                map.values
                    .filterNot { it.isDeletedLocally }
                    .sortedWith(compareByDescending<CollectionEntity> { it.isPinned }.thenByDescending { it.updatedAt })
            }

        override fun observeById(id: String): Flow<CollectionEntity?> =
            store.map { it[id]?.takeUnless { c -> c.isDeletedLocally } }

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

    @Test
    fun `per-file collaborator management transitions cleanly between PERSONAL and SHARED_BY_ME`() = runTest {
        val repo = NoteRepository(FakeNoteDao(), LocalOnlyDriveSyncGateway())
        val note = repo.createNote(type = NoteType.CHECKLIST, title = "Trip Packing")

        assertEquals(ShareDirection.PERSONAL, note.shareDirection)
        assertFalse(note.isShared)

        repo.addCollaborator(note.id, "Partner@Example.com ")
        repo.addCollaborator(note.id, "friend@example.com")
        val shared = repo.getNote(note.id)!!

        assertEquals(ShareDirection.SHARED_BY_ME, shared.shareDirection)
        assertTrue(shared.isShared)
        assertEquals(listOf("partner@example.com", "friend@example.com"), shared.sharedWith)

        repo.removeCollaborator(note.id, "partner@example.com")
        val oneLeft = repo.getNote(note.id)!!
        assertEquals(ShareDirection.SHARED_BY_ME, oneLeft.shareDirection)
        assertEquals(listOf("friend@example.com"), oneLeft.sharedWith)

        repo.removeCollaborator(note.id, "friend@example.com")
        val privateAgain = repo.getNote(note.id)!!
        assertEquals(ShareDirection.PERSONAL, privateAgain.shareDirection)
        assertFalse(privateAgain.isShared)
    }

    @Test
    fun `saving corrupted raw markdown flags FORMAT_ERROR without crashing`() = runTest {
        val repo = NoteRepository(FakeNoteDao(), LocalOnlyDriveSyncGateway())
        val note = repo.createNote(type = NoteType.BULLET_LIST, title = "Books")

        repo.saveRawMarkdown(note.id, "Books", "bad\u0000binary")
        val loaded = repo.getNote(note.id)!!

        assertTrue(loaded.parsedContent.isCorrupted)
        assertEquals(SyncStatus.FORMAT_ERROR, loaded.syncStatus)
    }

    @Test
    fun `an edit made while its collection is being deleted is kept`() = runTest {
        val dao = FakeNoteDao()
        val gateway = object : DriveSyncGateway by LocalOnlyDriveSyncGateway() {
            override val isConnected = true
            override suspend fun moveRemoteNoteToCollection(
                driveFileId: String,
                targetCollectionId: String?,
                previousCollectionId: String?
            ): Result<Unit> {
                // The network is slow, and someone writes in the other list meanwhile
                for (id in listOf("a", "b")) if (id != driveFileId) {
                    dao.change(id) { it.copy(rawMarkdown = "- [ ] written meanwhile\n") }
                }
                return Result.success(Unit)
            }
        }
        val collections = FakeCollectionDao()
        collections.upsert(CollectionEntity(id = "col", title = "Trip", createdAt = 0, updatedAt = 0))
        val repo = NoteRepository(dao, gateway, collectionDao = collections)
        val note = repo.createNote(type = NoteType.CHECKLIST, title = "List")
        val row = dao.getNoteById(note.id)!!
        for (id in listOf("a", "b")) dao.upsert(row.copy(id = id, driveFileId = id, collectionId = "col"))

        repo.deleteCollection("col")
        for (id in listOf("a", "b")) {
            assertEquals(null, dao.getNoteById(id)!!.collectionId)
            assertTrue(dao.getNoteById(id)!!.rawMarkdown.contains("written meanwhile"))
        }
    }

    @Test
    fun `only the list that changed is read again when screens are told`() = runTest {
        val repo = NoteRepository(FakeNoteDao(), LocalOnlyDriveSyncGateway())
        val a = repo.createNote(type = NoteType.CHECKLIST, title = "A")
        val b = repo.createNote(type = NoteType.CHECKLIST, title = "B")
        val before = repo.observeAllNotes().first().associateBy { it.id }
        repo.togglePin(b.id)
        val after = repo.observeAllNotes().first().associateBy { it.id }
        assertTrue(before[a.id] === after[a.id])
        assertTrue(after[b.id]!!.isPinned)
    }
}
