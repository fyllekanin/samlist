package app.samlist.data.repository

import app.samlist.data.local.NoteDao
import app.samlist.data.local.NoteEntity
import app.samlist.data.model.NoteType
import app.samlist.data.model.ShareDirection
import app.samlist.data.model.SyncStatus
import app.samlist.data.remote.LocalOnlyDriveSyncGateway
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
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
}
