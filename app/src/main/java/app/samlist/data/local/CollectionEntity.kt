package app.samlist.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import app.samlist.data.model.NoteCollection
import app.samlist.data.model.NoteColor
import app.samlist.data.model.ShareDirection
import app.samlist.data.model.SyncStatus
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "collections")
data class CollectionEntity(
    @PrimaryKey val id: String,
    val title: String,
    val colorKey: String = NoteColor.DEFAULT.key,
    val isPinned: Boolean = false,
    val canEdit: Boolean = true,
    val shareDirection: String = ShareDirection.PERSONAL.name,
    val ownerName: String? = null,
    val sharedWithCsv: String = "",
    val driveFolderId: String? = null,
    val syncStatus: String = SyncStatus.LOCAL_ONLY.name,
    val isDeletedLocally: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long
) {
    fun toDomain(): NoteCollection {
        val direction = runCatching { ShareDirection.valueOf(shareDirection) }
            .getOrDefault(ShareDirection.PERSONAL)
        val status = runCatching { SyncStatus.valueOf(syncStatus) }
            .getOrDefault(SyncStatus.LOCAL_ONLY)
        val collaborators = sharedWithCsv
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        return NoteCollection(
            id = id,
            title = title,
            color = NoteColor.fromKey(colorKey),
            isPinned = isPinned,
            canEdit = canEdit,
            shareDirection = direction,
            ownerName = ownerName,
            sharedWith = collaborators,
            driveFolderId = driveFolderId,
            syncStatus = status,
            createdAt = createdAt,
            updatedAt = updatedAt
        )
    }

    companion object {
        fun fromDomain(collection: NoteCollection): CollectionEntity = CollectionEntity(
            id = collection.id,
            title = collection.title,
            colorKey = collection.color.key,
            isPinned = collection.isPinned,
            canEdit = collection.canEdit,
            shareDirection = collection.shareDirection.name,
            ownerName = collection.ownerName,
            sharedWithCsv = collection.sharedWith.joinToString(","),
            driveFolderId = collection.driveFolderId,
            syncStatus = collection.syncStatus.name,
            isDeletedLocally = false,
            createdAt = collection.createdAt,
            updatedAt = collection.updatedAt
        )
    }
}

@Dao
interface CollectionDao {

    @Query("SELECT * FROM collections WHERE isDeletedLocally = 0 ORDER BY isPinned DESC, updatedAt DESC")
    fun observeAll(): Flow<List<CollectionEntity>>

    @Query("SELECT * FROM collections WHERE id = :id AND isDeletedLocally = 0 LIMIT 1")
    fun observeById(id: String): Flow<CollectionEntity?>

    @Query("SELECT * FROM collections WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): CollectionEntity?

    @Query("SELECT * FROM collections WHERE driveFolderId = :driveFolderId LIMIT 1")
    suspend fun getByDriveFolderId(driveFolderId: String): CollectionEntity?

    @Query("SELECT * FROM collections")
    suspend fun getAllSnapshot(): List<CollectionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(collection: CollectionEntity)

    /** Changes a collection as it is right now (as [NoteDao.change]): a copy read a moment ago would undo a new name */
    @Transaction
    suspend fun change(id: String, edit: (CollectionEntity) -> CollectionEntity?): CollectionEntity? =
        getById(id)?.let { now -> edit(now)?.also { if (it != now) upsert(it) } }

    @Query("DELETE FROM collections WHERE id = :id")
    suspend fun deleteById(id: String)
}
