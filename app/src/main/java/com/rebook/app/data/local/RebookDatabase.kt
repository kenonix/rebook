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
import com.rebook.app.data.local.entity.AnnotationEntity
import com.rebook.app.data.local.entity.BookEntity
import com.rebook.app.data.local.entity.ChapterEntity
import com.rebook.app.data.local.entity.FolderSettingsEntity
import com.rebook.app.data.local.entity.ReadingSessionEntity

@Database(
    entities = [
        BookEntity::class,
        ChapterEntity::class,
        AnnotationEntity::class,
        ReadingSessionEntity::class,
        FolderSettingsEntity::class
    ],
    version = 5,
    exportSchema = false
)
abstract class RebookDatabase : RoomDatabase() {
    abstract fun bookDao(): BookDao
    abstract fun annotationDao(): AnnotationDao
    abstract fun readingSessionDao(): ReadingSessionDao

    companion object {
        @Volatile
        private var INSTANCE: RebookDatabase? = null

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chapters ADD COLUMN depth INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun getInstance(context: Context): RebookDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    RebookDatabase::class.java,
                    "rebook.db"
                )
                    .addMigrations(MIGRATION_4_5)
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
