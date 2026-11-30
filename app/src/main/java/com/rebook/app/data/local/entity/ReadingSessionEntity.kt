package com.rebook.app.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.rebook.app.domain.model.ReadingSession

@Entity(tableName = "reading_sessions")
data class ReadingSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val bookTitle: String,
    val startedAt: Long,
    val durationSeconds: Int,
    val pagesTurned: Int
)

fun ReadingSessionEntity.toDomain(): ReadingSession = ReadingSession(
    id = id,
    bookId = bookId,
    bookTitle = bookTitle,
    startedAt = startedAt,
    durationSeconds = durationSeconds,
    pagesTurned = pagesTurned
)

fun ReadingSession.toEntity(): ReadingSessionEntity = ReadingSessionEntity(
    id = id,
    bookId = bookId,
    bookTitle = bookTitle,
    startedAt = startedAt,
    durationSeconds = durationSeconds,
    pagesTurned = pagesTurned
)
