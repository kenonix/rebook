package com.rebook.app.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.rebook.app.domain.model.Chapter

@Entity(
    tableName = "chapters",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("bookId")]
)
data class ChapterEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val chapterIndex: Int,
    val title: String,
    val content: String,
    val wordCount: Int,
    val depth: Int = 0
)

fun ChapterEntity.toDomain(): Chapter = Chapter(
    id = id,
    bookId = bookId,
    index = chapterIndex,
    title = title,
    content = content,
    wordCount = wordCount,
    depth = depth
)

fun Chapter.toEntity(bookIdOverride: Long = bookId): ChapterEntity = ChapterEntity(
    id = id,
    bookId = bookIdOverride,
    chapterIndex = index,
    title = title,
    content = content,
    wordCount = wordCount,
    depth = depth
)
