package com.rebook.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.rebook.app.data.local.dao.AnnotationDao
import com.rebook.app.data.local.dao.BookDao
import com.rebook.app.data.local.dao.ReadingSessionDao
import com.rebook.app.data.local.dao.SyncBaselineDao
import com.rebook.app.data.local.entity.AnnotationEntity
import com.rebook.app.data.local.entity.BookEntity
import com.rebook.app.data.local.entity.ChapterEntity
import com.rebook.app.data.local.entity.FolderSettingsEntity
import com.rebook.app.data.local.entity.ReadingSessionEntity
import com.rebook.app.data.local.entity.SyncBaselineEntity

@Database(
    entities = [
        BookEntity::class,
        ChapterEntity::class,
        AnnotationEntity::class,
        ReadingSessionEntity::class,
        FolderSettingsEntity::class,
        SyncBaselineEntity::class
    ],
    version = 6,
    exportSchema = false
)
abstract class RebookDatabase : RoomDatabase() {
    abstract fun bookDao(): BookDao
    abstract fun annotationDao(): AnnotationDao
    abstract fun readingSessionDao(): ReadingSessionDao
    abstract fun syncBaselineDao(): SyncBaselineDao

    companion object {
        @Volatile
        private var INSTANCE: RebookDatabase? = null

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chapters ADD COLUMN depth INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE books ADD COLUMN contentHash TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE books ADD COLUMN quickHash TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_books_contentHash ON books(contentHash)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_books_quickHash ON books(quickHash)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS sync_baselines (
                        contentHash TEXT NOT NULL PRIMARY KEY,
                        quickHash TEXT NOT NULL,
                        relPath TEXT NOT NULL,
                        fileName TEXT NOT NULL,
                        fileSizeBytes INTEGER NOT NULL,
                        remoteMtimeSec INTEGER NOT NULL,
                        lastSyncedAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        fun getInstance(context: Context): RebookDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    RebookDatabase::class.java,
                    "rebook.db"
                )
                    .addMigrations(MIGRATION_4_5, MIGRATION_5_6)
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
