package app.samlist.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [NoteEntity::class, SavedPlaceEntity::class, GroceryHistoryEntity::class, CollectionEntity::class],
    version = 6,
    exportSchema = false
)
abstract class SamlistDatabase : RoomDatabase() {
    abstract fun noteDao(): NoteDao
    abstract fun savedPlaceDao(): SavedPlaceDao
    abstract fun groceryHistoryDao(): GroceryHistoryDao
    abstract fun collectionDao(): CollectionDao

    companion object {
        @Volatile
        private var instance: SamlistDatabase? = null

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE notes ADD COLUMN colorKey TEXT NOT NULL DEFAULT 'default'")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE notes ADD COLUMN categoryKey TEXT NOT NULL DEFAULT 'none'")
                db.execSQL("ALTER TABLE notes ADD COLUMN reminderAt INTEGER")
                db.execSQL("ALTER TABLE notes ADD COLUMN locationAlertEnabled INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE notes ADD COLUMN targetPlaceId TEXT")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS saved_places (
                        id TEXT NOT NULL PRIMARY KEY,
                        name TEXT NOT NULL,
                        categoryKey TEXT NOT NULL,
                        latitude REAL NOT NULL,
                        longitude REAL NOT NULL,
                        radiusMeters REAL NOT NULL DEFAULT 150.0,
                        isEnabled INTEGER NOT NULL DEFAULT 1,
                        isExcluded INTEGER NOT NULL DEFAULT 0,
                        lastTriggeredAt INTEGER
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS grocery_history (
                        normalizedName TEXT NOT NULL PRIMARY KEY,
                        displayName TEXT NOT NULL,
                        defaultQuantity TEXT,
                        defaultNote TEXT,
                        aisleKey TEXT,
                        purchaseCount INTEGER NOT NULL DEFAULT 1,
                        lastAddedAt INTEGER NOT NULL,
                        lastCheckedAt INTEGER,
                        isFavorite INTEGER NOT NULL DEFAULT 0,
                        recurrenceDays INTEGER
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE notes ADD COLUMN collectionId TEXT")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS collections (
                        id TEXT NOT NULL PRIMARY KEY,
                        title TEXT NOT NULL,
                        colorKey TEXT NOT NULL DEFAULT 'default',
                        isPinned INTEGER NOT NULL DEFAULT 0,
                        shareDirection TEXT NOT NULL DEFAULT 'PERSONAL',
                        ownerName TEXT,
                        sharedWithCsv TEXT NOT NULL DEFAULT '',
                        driveFolderId TEXT,
                        syncStatus TEXT NOT NULL DEFAULT 'LOCAL_ONLY',
                        isDeletedLocally INTEGER NOT NULL DEFAULT 0,
                        createdAt INTEGER NOT NULL,
                        updatedAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        fun getInstance(context: Context): SamlistDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    SamlistDatabase::class.java,
                    "samlist.db"
                )
                    .addMigrations(MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { instance = it }
            }
        }
    }
}
