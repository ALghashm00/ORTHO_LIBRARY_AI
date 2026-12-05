package com.ortho.library.ai.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction

data class SearchHitRaw(
    val id: Int,
    val bookId: Long,
    val pageNo: Int,
    val chunkIndex: Int,
    val rawText: String,
    @ColumnInfo(name = "mi") val matchInfo: ByteArray?,
)

@Dao
interface ChunkDao {
    @Insert
    suspend fun insertChunks(chunks: List<ChunkEntity>)

    @Insert
    suspend fun insertFts(entries: List<ChunkFtsEntity>)

    @Query("SELECT COALESCE(MAX(id), 0) FROM chunks")
    suspend fun maxId(): Int

    @Query("SELECT COUNT(*) FROM chunks")
    suspend fun totalCount(): Int

    @Query("DELETE FROM chunks_fts WHERE rowid IN (SELECT id FROM chunks WHERE bookId = :bookId)")
    suspend fun deleteFtsForBook(bookId: Long)

    @Query("DELETE FROM chunks WHERE bookId = :bookId")
    suspend fun deleteChunksForBook(bookId: Long)

    @Transaction
    suspend fun clearBook(bookId: Long) {
        deleteFtsForBook(bookId)
        deleteChunksForBook(bookId)
    }

    @Transaction
    suspend fun insertBatch(chunks: List<ChunkEntity>, fts: List<ChunkFtsEntity>) {
        insertChunks(chunks)
        insertFts(fts)
    }

    @Query(
        """
        SELECT chunks.id AS id,
               chunks.bookId AS bookId,
               chunks.pageNo AS pageNo,
               chunks.chunkIndex AS chunkIndex,
               chunks.rawText AS rawText,
               matchinfo(chunks_fts, 'pcx') AS mi
        FROM chunks_fts
        JOIN chunks ON chunks.id = chunks_fts.rowid
        WHERE chunks_fts MATCH :query
          AND chunks.bookId IN (:scope)
        LIMIT :limit
        """,
    )
    suspend fun search(query: String, scope: List<Long>, limit: Int): List<SearchHitRaw>

    @Query(
        "SELECT * FROM chunks WHERE bookId = :bookId AND pageNo = :pageNo " +
            "AND chunkIndex BETWEEN :from AND :to ORDER BY chunkIndex",
    )
    suspend fun neighbors(bookId: Long, pageNo: Int, from: Int, to: Int): List<ChunkEntity>
}
