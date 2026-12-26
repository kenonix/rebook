package com.rebook.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.rebook.app.data.local.entity.AnnotationEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AnnotationDao {
    @Query("SELECT * FROM annotations ORDER BY createdAt DESC")
    fun observeAllAnnotations(): Flow<List<AnnotationEntity>>

    @Query("SELECT * FROM annotations ORDER BY createdAt DESC")
    suspend fun getAllAnnotations(): List<AnnotationEntity>

    @Query("SELECT * FROM annotations WHERE bookId = :bookId ORDER BY chapterIndex ASC, paragraphIndex ASC, createdAt DESC")
    fun observeAnnotationsForBook(bookId: Long): Flow<List<AnnotationEntity>>

    @Query("SELECT * FROM annotations WHERE bookId = :bookId ORDER BY chapterIndex ASC, paragraphIndex ASC, createdAt DESC")
    suspend fun getAnnotationsForBook(bookId: Long): List<AnnotationEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAnnotation(annotation: AnnotationEntity): Long

    @Query("DELETE FROM annotations WHERE id = :annotationId")
    suspend fun deleteAnnotation(annotationId: Long)

    @Query(
        """
        DELETE FROM annotations
        WHERE bookId = :bookId AND chapterIndex = :chapterIndex AND paragraphIndex = :paragraphIndex AND type = 'BOOKMARK'
        """
    )
    suspend fun deleteBookmarkAt(bookId: Long, chapterIndex: Int, paragraphIndex: Int)

    @Query("UPDATE annotations SET bookId = :newBookId WHERE bookId = :oldBookId")
    suspend fun reassignBookId(oldBookId: Long, newBookId: Long)
}
