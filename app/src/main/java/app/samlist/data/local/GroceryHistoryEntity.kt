package app.samlist.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import app.samlist.data.grocery.GroceryAisle
import app.samlist.data.grocery.GroceryAisleClassifier
import kotlinx.coroutines.flow.Flow
import java.util.concurrent.TimeUnit

data class GroceryHistoryItem(
    val normalizedName: String,
    val displayName: String,
    val defaultQuantity: String? = null,
    val defaultNote: String? = null,
    val customAisle: GroceryAisle? = null,
    val purchaseCount: Int = 1,
    val lastAddedAt: Long = 0L,
    val lastCheckedAt: Long? = null,
    val isFavorite: Boolean = false,
    val recurrenceDays: Int? = null
) {
    val resolvedAisle: GroceryAisle
        get() = GroceryAisleClassifier.classify(displayName, customAisle)

    fun isDueForRestock(nowMs: Long = System.currentTimeMillis()): Boolean {
        val days = recurrenceDays ?: return false
        if (days <= 0) return false
        val anchor = lastCheckedAt ?: lastAddedAt
        if (anchor <= 0L) return false
        return (nowMs - anchor) >= TimeUnit.DAYS.toMillis(days.toLong())
    }

    fun isAutoSuggestedRunningLow(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (recurrenceDays != null) return false
        val checkedAt = lastCheckedAt ?: return false
        return purchaseCount >= 3 && (nowMs - checkedAt) >= TimeUnit.DAYS.toMillis(7L)
    }
}

@Entity(tableName = "grocery_history")
data class GroceryHistoryEntity(
    @PrimaryKey val normalizedName: String,
    val displayName: String,
    val defaultQuantity: String? = null,
    val defaultNote: String? = null,
    val aisleKey: String? = null,
    val purchaseCount: Int = 1,
    val lastAddedAt: Long,
    val lastCheckedAt: Long? = null,
    val isFavorite: Boolean = false,
    val recurrenceDays: Int? = null
) {
    fun toDomain(): GroceryHistoryItem = GroceryHistoryItem(
        normalizedName = normalizedName,
        displayName = displayName,
        defaultQuantity = defaultQuantity,
        defaultNote = defaultNote,
        customAisle = GroceryAisle.fromKey(aisleKey),
        purchaseCount = purchaseCount,
        lastAddedAt = lastAddedAt,
        lastCheckedAt = lastCheckedAt,
        isFavorite = isFavorite,
        recurrenceDays = recurrenceDays
    )
}

@Dao
interface GroceryHistoryDao {

    @Query("SELECT * FROM grocery_history ORDER BY isFavorite DESC, purchaseCount DESC, lastAddedAt DESC")
    fun observeAll(): Flow<List<GroceryHistoryEntity>>

    @Query("SELECT * FROM grocery_history WHERE normalizedName = :normalizedName LIMIT 1")
    suspend fun getByNormalizedName(normalizedName: String): GroceryHistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: GroceryHistoryEntity)
}
