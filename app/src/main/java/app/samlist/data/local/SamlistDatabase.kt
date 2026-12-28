package app.samlist.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [NoteEntity::class, SavedPlaceEntity::class, GroceryHistoryEntity::class, CollectionEntity::class],
    version = 9,
    exportSchema = true // to app/schemas, which SamlistDatabaseTest compares the migrations with
)
abstract class SamlistDatabase : RoomDatabase() {
    abstract fun noteDao(): NoteDao
    abstract fun savedPlaceDao(): SavedPlaceDao
    abstract fun groceryHistoryDao(): GroceryHistoryDao
    abstract fun collectionDao(): CollectionDao

    companion object {
        @Volatile
        private var instance: SamlistDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Schema-compatible transition from initial v1 baseline
            }
        }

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

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE notes ADD COLUMN canEdit INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE collections ADD COLUMN canEdit INTEGER NOT NULL DEFAULT 1")
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE notes ADD COLUMN isMovePending INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE notes ADD COLUMN savedHereAt INTEGER")
                // Until now a move waiting for the cloud looked like any other unsent change
                db.execSQL("UPDATE notes SET isMovePending = 1 WHERE syncStatus = 'PENDING_UPLOAD' AND driveFileId IS NOT NULL")
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE notes ADD COLUMN cloudBaseTitle TEXT")
                db.execSQL("ALTER TABLE notes ADD COLUMN cloudBaseMarkdown TEXT")
            }
        }

        val MIGRATIONS = arrayOf(
            MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9
        )

        fun getInstance(context: Context): SamlistDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    SamlistDatabase::class.java,
                    "samlist.db"
                )
                    .addMigrations(*MIGRATIONS)
                    // No destructive fallback: a forgotten migration must fail in testing, not erase people's lists
                    .build()
                    .also { instance = it }
            }
        }
    }
}
