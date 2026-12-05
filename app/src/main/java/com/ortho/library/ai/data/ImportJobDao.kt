package com.ortho.library.ai.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ImportJobDao {
    @Query("SELECT * FROM import_jobs ORDER BY startedAt DESC")
    fun observeAll(): Flow<List<ImportJobEntity>>

    @Insert
    suspend fun insert(job: ImportJobEntity): Long

    @Update
    suspend fun update(job: ImportJobEntity)

    @Query("SELECT * FROM import_jobs WHERE state NOT IN ('DONE','ERROR','CANCELLED')")
    suspend fun unfinished(): List<ImportJobEntity>

    @Query("DELETE FROM import_jobs WHERE id = :id")
    suspend fun delete(id: Long)
}
