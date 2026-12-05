package com.ortho.library.ai.model

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "models")
data class ModelEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val sha256: String,
    val name: String,
    val path: String,
    val sizeBytes: Long,
    val addedAt: Long = System.currentTimeMillis(),
    val isSelected: Boolean = false,
)

@Dao
interface ModelDao {
    @Query("SELECT * FROM models ORDER BY addedAt DESC")
    fun observeAll(): Flow<List<ModelEntity>>

    @Query("SELECT * FROM models WHERE isSelected = 1 LIMIT 1")
    suspend fun selected(): ModelEntity?

    @Query("SELECT * FROM models WHERE sha256 = :sha LIMIT 1")
    suspend fun findBySha(sha: String): ModelEntity?

    @Query("SELECT * FROM models WHERE id = :id LIMIT 1")
    suspend fun findById(id: Long): ModelEntity?

    @Insert
    suspend fun insert(model: ModelEntity): Long

    @Query("UPDATE models SET isSelected = 0")
    suspend fun clearSelection()

    @Query("UPDATE models SET isSelected = 1 WHERE id = :id")
    suspend fun select(id: Long)

    @Query("DELETE FROM models WHERE id = :id")
    suspend fun delete(id: Long)
}

enum class ModelPhase { HASHING, MOVING, DONE, ERROR, CANCELLED }

data class ModelImportProgress(
    val jobId: Long,
    val displayName: String,
    val phase: ModelPhase,
    val copiedBytes: Long = 0,
    val totalBytes: Long = 0,
    val error: String? = null,
    val startedAt: Long = System.currentTimeMillis(),
)
