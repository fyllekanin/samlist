package app.samlist.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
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

    /**
     * Changes a list as it is right now, with nothing able to save in between: the editor, the cloud sync and share links
     * all write to the same row, and a copy read a moment ago would undo what another just saved. [edit] returns null to
     * leave it alone. Null when the list is gone or was left alone. Nothing is written when nothing changed: every write
     * makes all open screens read their lists again.
     */
    @Transaction
    suspend fun change(id: String, edit: (NoteEntity) -> NoteEntity?): NoteEntity? =
        getNoteById(id)?.let { now -> edit(now)?.rememberingCloudVersion(now)?.also { if (it != now) upsert(it) } }
}
