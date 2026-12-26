package com.rebook.app.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.rebook.app.domain.model.Book
import com.rebook.app.domain.model.BookFormat
import com.rebook.app.domain.model.PageTurnDirection

@Entity(
    tableName = "books",
    indices = [
        Index(value = ["contentHash"], name = "index_books_contentHash"),
        Index(value = ["quickHash"], name = "index_books_quickHash")
    ]
)
data class BookEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val author: String,
    val format: String,
    val collection: String,
    val folderPath: String = "",
    val coverPath: String? = null,
    val accentHex: Long,
    val totalChapters: Int,
    val totalWords: Int,
    val fileSizeBytes: Long,
    val currentChapterIndex: Int,
    val currentParagraphIndex: Int,
    val progress: Float,
    val isFavorite: Boolean,
    val isCompleted: Boolean,
    val isContentParsed: Boolean = true,
    val pageTurnDirectionOverride: String? = null,
    val addedAt: Long,
    val lastReadAt: Long,
    val sourceUri: String?,
    val contentHash: String = "",
    val quickHash: String = ""
)

fun BookEntity.toDomain(): Book = Book(
    id = id,
    title = title,
    author = author,
    format = runCatching { BookFormat.valueOf(format) }.getOrDefault(BookFormat.TXT),
    collection = collection,
    folderPath = folderPath,
    coverPath = coverPath,
    accentHex = accentHex,
    totalChapters = totalChapters,
    totalWords = totalWords,
    fileSizeBytes = fileSizeBytes,
    currentChapterIndex = currentChapterIndex,
    currentParagraphIndex = currentParagraphIndex,
    progress = progress,
    isFavorite = isFavorite,
    isCompleted = isCompleted,
    isContentParsed = isContentParsed,
    pageTurnDirectionOverride = pageTurnDirectionOverride?.let { runCatching { PageTurnDirection.valueOf(it) }.getOrNull() },
    addedAt = addedAt,
    lastReadAt = lastReadAt,
    sourceUri = sourceUri,
    contentHash = contentHash,
    quickHash = quickHash
)

fun Book.toEntity(): BookEntity = BookEntity(
    id = id,
    title = title,
    author = author,
    format = format.name,
    collection = collection,
    folderPath = folderPath,
    coverPath = coverPath,
    accentHex = accentHex,
    totalChapters = totalChapters,
    totalWords = totalWords,
    fileSizeBytes = fileSizeBytes,
    currentChapterIndex = currentChapterIndex,
    currentParagraphIndex = currentParagraphIndex,
    progress = progress,
    isFavorite = isFavorite,
    isCompleted = isCompleted,
    isContentParsed = isContentParsed,
    pageTurnDirectionOverride = pageTurnDirectionOverride?.name,
    addedAt = addedAt,
    lastReadAt = lastReadAt,
    sourceUri = sourceUri,
    contentHash = contentHash,
    quickHash = quickHash
)
