package com.rebook.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.rebook.app.data.local.entity.BookEntity
import com.rebook.app.data.local.entity.ChapterEntity
import com.rebook.app.data.local.entity.FolderSettingsEntity
import kotlinx.coroutines.flow.Flow

data class BookHashBatchItem(
    val bookId: Long,
    val contentHash: String,
    val quickHash: String,
    val fileSizeBytes: Long
)

data class BookFolderBatchItem(
    val bookId: Long,
    val folderPath: String,
    val collection: String
)

data class BookPathSyncItem(
    val bookId: Long,
    val sourceUri: String,
    val folderPath: String,
    val collection: String
)

@Dao
interface BookDao {
    @Query("SELECT * FROM books ORDER BY lastReadAt DESC, addedAt DESC")
    fun observeAllBooks(): Flow<List<BookEntity>>

    @Query("SELECT * FROM books")
    suspend fun getAllBooks(): List<BookEntity>

    @Query("SELECT * FROM books WHERE id = :bookId")
    fun observeBook(bookId: Long): Flow<BookEntity?>

    @Query("SELECT * FROM books WHERE id = :bookId")
    suspend fun getBookById(bookId: Long): BookEntity?

    @Query("SELECT COUNT(*) FROM books")
    suspend fun getBookCount(): Int

    @Query("SELECT sourceUri FROM books WHERE sourceUri IS NOT NULL")
    suspend fun getAllSourceUris(): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBook(book: BookEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertBooks(books: List<BookEntity>): List<Long>

    @Update
    suspend fun updateBook(book: BookEntity)

    @Query(
        """
        UPDATE books
        SET totalChapters = :totalChapters,
            totalWords = :totalWords,
            isContentParsed = 1
        WHERE id = :bookId
        """
    )
    suspend fun markContentParsed(bookId: Long, totalChapters: Int, totalWords: Int)

    @Transaction
    suspend fun hydrateBookChapters(bookId: Long, chapters: List<ChapterEntity>, totalWords: Int) {
        insertChapters(chapters.map { it.copy(bookId = bookId) })
        markContentParsed(bookId, chapters.size, totalWords)
    }

    @Query("DELETE FROM books WHERE id = :bookId")
    suspend fun deleteBook(bookId: Long)

    @Query("DELETE FROM books WHERE id IN (:bookIds)")
    suspend fun deleteBooks(bookIds: List<Long>)

    @Query("UPDATE books SET folderPath = :folderPath, collection = :collection WHERE id IN (:bookIds)")
    suspend fun moveBooksToFolder(bookIds: List<Long>, folderPath: String, collection: String)

    @Query("UPDATE books SET folderPath = :folderPath, collection = :collection WHERE id = :bookId")
    suspend fun updateBookFolderPath(bookId: Long, folderPath: String, collection: String)

    @Query("UPDATE books SET sourceUri = :sourceUri, folderPath = :folderPath, collection = :collection WHERE id = :bookId")
    suspend fun updateBookSourceAndFolder(bookId: Long, sourceUri: String, folderPath: String, collection: String)

    @Transaction
    suspend fun syncBookPathsBatch(items: List<BookPathSyncItem>) {
        for (item in items) {
            updateBookSourceAndFolder(item.bookId, item.sourceUri, item.folderPath, item.collection)
        }
    }

    @Transaction
    suspend fun updateBookFolderPathsBatch(items: List<BookFolderBatchItem>) {
        for (item in items) {
            updateBookFolderPath(item.bookId, item.folderPath, item.collection)
        }
    }

    @Query(
        """
        UPDATE books
        SET currentChapterIndex = :chapterIndex,
            currentParagraphIndex = :paragraphIndex,
            progress = :progress,
            isCompleted = :isCompleted,
            lastReadAt = :lastReadAt
        WHERE id = :bookId
        """
    )
    suspend fun updateProgress(
        bookId: Long,
        chapterIndex: Int,
        paragraphIndex: Int,
        progress: Float,
        isCompleted: Boolean,
        lastReadAt: Long
    )

    @Query("UPDATE books SET coverPath = :coverPath WHERE id = :bookId")
    suspend fun updateCoverPath(bookId: Long, coverPath: String?)

    @Query("UPDATE books SET isFavorite = :isFavorite WHERE id = :bookId")
    suspend fun updateFavorite(bookId: Long, isFavorite: Boolean)

    @Query("UPDATE books SET collection = :collection WHERE id = :bookId")
    suspend fun updateCollection(bookId: Long, collection: String)

    @Query("UPDATE books SET pageTurnDirectionOverride = :direction WHERE id = :bookId")
    suspend fun updateBookPageTurnDirection(bookId: Long, direction: String?)

    @Query(
        """
        UPDATE books
        SET contentHash = :contentHash,
            quickHash = :quickHash,
            fileSizeBytes = CASE WHEN :fileSizeBytes > 0 THEN :fileSizeBytes ELSE fileSizeBytes END
        WHERE id = :bookId
        """
    )
    suspend fun updateBookHashes(bookId: Long, contentHash: String, quickHash: String, fileSizeBytes: Long)

    @Transaction
    suspend fun updateBookHashesBatch(items: List<BookHashBatchItem>) {
        for (item in items) {
            updateBookHashes(item.bookId, item.contentHash, item.quickHash, item.fileSizeBytes)
        }
    }

    @Query(
        """
        UPDATE books
        SET sourceUri = :sourceUri,
            folderPath = :folderPath,
            collection = :collection,
            fileSizeBytes = CASE WHEN :fileSizeBytes > 0 THEN :fileSizeBytes ELSE fileSizeBytes END,
            contentHash = CASE WHEN :contentHash != '' THEN :contentHash ELSE contentHash END,
            quickHash = CASE WHEN :quickHash != '' THEN :quickHash ELSE quickHash END
        WHERE id = :bookId
        """
    )
    suspend fun relinkMovedBook(
        bookId: Long,
        sourceUri: String,
        folderPath: String,
        collection: String,
        fileSizeBytes: Long,
        contentHash: String,
        quickHash: String
    )

    @Query("SELECT * FROM books WHERE contentHash = :contentHash AND contentHash != ''")
    suspend fun findByContentHash(contentHash: String): List<BookEntity>

    @Query("SELECT * FROM books WHERE quickHash = :quickHash AND quickHash != ''")
    suspend fun findByQuickHash(quickHash: String): List<BookEntity>

    @Query("SELECT * FROM folder_settings")
    fun observeAllFolderSettings(): Flow<List<FolderSettingsEntity>>

    @Query("SELECT * FROM folder_settings")
    suspend fun getAllFolderSettingsSnapshot(): List<FolderSettingsEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFolderSettings(settings: FolderSettingsEntity)

    @Query("DELETE FROM folder_settings WHERE folderPath = :folderPath")
    suspend fun deleteFolderSettings(folderPath: String)

    @Query("DELETE FROM chapters WHERE bookId = :bookId")
    suspend fun deleteChaptersForBook(bookId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChapters(chapters: List<ChapterEntity>)

    @Query("SELECT * FROM chapters WHERE bookId = :bookId ORDER BY chapterIndex ASC")
    suspend fun getChaptersForBook(bookId: Long): List<ChapterEntity>

    @Query("SELECT * FROM chapters WHERE bookId = :bookId ORDER BY chapterIndex ASC")
    fun observeChaptersForBook(bookId: Long): Flow<List<ChapterEntity>>

    @Transaction
    suspend fun insertBookWithChapters(book: BookEntity, chapters: List<ChapterEntity>): Long {
        val bookId = insertBook(book)
        val boundChapters = chapters.map { it.copy(bookId = bookId) }
        insertChapters(boundChapters)
        return bookId
    }
}
