package com.rebook.app.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.rebook.app.domain.model.AnnotationType
import com.rebook.app.domain.model.BookAnnotation
import com.rebook.app.domain.model.HighlightTone

@Entity(
    tableName = "annotations",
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
data class AnnotationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val bookTitle: String,
    val chapterIndex: Int,
    val chapterTitle: String,
    val paragraphIndex: Int,
    val type: String,
    val excerpt: String,
    val note: String,
    val tone: String,
    val createdAt: Long
)

fun AnnotationEntity.toDomain(): BookAnnotation = BookAnnotation(
    id = id,
    bookId = bookId,
    bookTitle = bookTitle,
    chapterIndex = chapterIndex,
    chapterTitle = chapterTitle,
    paragraphIndex = paragraphIndex,
    type = runCatching { AnnotationType.valueOf(type) }.getOrDefault(AnnotationType.HIGHLIGHT),
    excerpt = excerpt,
    note = note,
    tone = runCatching { HighlightTone.valueOf(tone) }.getOrDefault(HighlightTone.AMBER),
    createdAt = createdAt
)

fun BookAnnotation.toEntity(): AnnotationEntity = AnnotationEntity(
    id = id,
    bookId = bookId,
    bookTitle = bookTitle,
    chapterIndex = chapterIndex,
    chapterTitle = chapterTitle,
    paragraphIndex = paragraphIndex,
    type = type.name,
    excerpt = excerpt,
    note = note,
    tone = tone.name,
    createdAt = createdAt
)
