package com.ortho.library.ai.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface BookDao {
    @Query("SELECT * FROM books ORDER BY addedAt DESC")
    fun observeAll(): Flow<List<BookEntity>>

    @Query("SELECT COUNT(*) FROM books WHERE status IN ('RESERVED','READY')")
    suspend fun countActive(): Int

    @Query("SELECT * FROM books WHERE sha256 = :sha LIMIT 1")
    suspend fun findBySha(sha: String): BookEntity?

    @Query("SELECT * FROM books WHERE id = :id LIMIT 1")
    suspend fun findById(id: Long): BookEntity?

    @Query("UPDATE books SET indexed = 1 WHERE id = :id")
    suspend fun markIndexed(id: Long)

    @Insert
    suspend fun insert(book: BookEntity): Long

    @Update
    suspend fun update(book: BookEntity)

    @Query("DELETE FROM books WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM books WHERE status = 'RESERVED'")
    suspend fun deleteReserved()

    @Query(
        "UPDATE books SET title = :title, author = :author, " +
            "specialty = :specialty, collection = :collection WHERE id = :id",
    )
    suspend fun updateMetadata(
        id: Long,
        title: String,
        author: String,
        specialty: String,
        collection: String,
    )
}
