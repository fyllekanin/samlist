package app.samlist.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import app.samlist.data.model.NoteCategory
import app.samlist.data.model.SavedPlace
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "saved_places")
data class SavedPlaceEntity(
    @PrimaryKey val id: String,
    val name: String,
    val categoryKey: String,
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Float = 150f,
    val isEnabled: Boolean = true,
    val isExcluded: Boolean = false,
    val lastTriggeredAt: Long? = null
) {
    fun toDomain(): SavedPlace = SavedPlace(
        id = id,
        name = name,
        category = NoteCategory.fromKey(categoryKey),
        latitude = latitude,
        longitude = longitude,
        radiusMeters = radiusMeters,
        isEnabled = isEnabled,
        isExcluded = isExcluded,
        lastTriggeredAt = lastTriggeredAt
    )

    companion object {
        fun fromDomain(place: SavedPlace): SavedPlaceEntity = SavedPlaceEntity(
            id = place.id,
            name = place.name,
            categoryKey = place.category.key,
            latitude = place.latitude,
            longitude = place.longitude,
            radiusMeters = place.radiusMeters,
            isEnabled = place.isEnabled,
            isExcluded = place.isExcluded,
            lastTriggeredAt = place.lastTriggeredAt
        )
    }
}

@Dao
interface SavedPlaceDao {

    @Query("SELECT * FROM saved_places ORDER BY isExcluded ASC, name ASC")
    fun observeAll(): Flow<List<SavedPlaceEntity>>

    @Query("SELECT * FROM saved_places WHERE isEnabled = 1 AND isExcluded = 0")
    suspend fun getAllEnabled(): List<SavedPlaceEntity>

    @Query("SELECT * FROM saved_places")
    suspend fun getAllSnapshot(): List<SavedPlaceEntity>

    @Query("SELECT * FROM saved_places WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): SavedPlaceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(place: SavedPlaceEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(places: List<SavedPlaceEntity>)

    @Query("UPDATE saved_places SET lastTriggeredAt = :timestampMs WHERE id = :id")
    suspend fun markTriggered(id: String, timestampMs: Long)

    @Query("DELETE FROM saved_places WHERE id = :id")
    suspend fun deleteById(id: String)
}
