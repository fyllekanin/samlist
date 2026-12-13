package app.samlist.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface NoteDao {

    @Query("SELECT * FROM notes WHERE isDeletedLocally = 0 ORDER BY isPinned DESC, updatedAt DESC")
    fun observeAllNotes(): Flow<List<NoteEntity>>

    @Query("SELECT * FROM notes WHERE isDeletedLocally = 0 AND collectionId = :collectionId ORDER BY isPinned DESC, updatedAt DESC")
    fun observeNotesInCollection(collectionId: String): Flow<List<NoteEntity>>

    @Query("SELECT * FROM notes WHERE id = :id AND isDeletedLocally = 0 LIMIT 1")
    fun observeNoteById(id: String): Flow<NoteEntity?>

    @Query("SELECT * FROM notes WHERE id = :id LIMIT 1")
    suspend fun getNoteById(id: String): NoteEntity?

    @Query("SELECT * FROM notes WHERE driveFileId = :driveFileId LIMIT 1")
    suspend fun getNoteByDriveFileId(driveFileId: String): NoteEntity?

    @Query("SELECT * FROM notes")
    suspend fun getAllNotesSnapshot(): List<NoteEntity>

    @Query("SELECT * FROM notes WHERE isDeletedLocally = 0 AND reminderAt IS NOT NULL AND reminderAt > :nowMs")
    suspend fun getNotesWithUpcomingReminders(nowMs: Long): List<NoteEntity>

    @Query("SELECT * FROM notes WHERE isDeletedLocally = 0 AND categoryKey = :categoryKey AND locationAlertEnabled = 1")
    suspend fun getNotesForLocationAlert(categoryKey: String): List<NoteEntity>

    @Query("SELECT COUNT(*) FROM notes WHERE isDeletedLocally = 0")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(note: NoteEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(notes: List<NoteEntity>)

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun deleteById(id: String)
}
