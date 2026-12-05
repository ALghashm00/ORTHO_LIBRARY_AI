package com.ortho.library.ai.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class BookStatus { RESERVED, READY, FAILED }

@Entity(
    tableName = "books",
    indices = [Index(value = ["sha256"], unique = true)],
)
data class BookEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sha256: String,
    val title: String,
    val author: String,
    val specialty: String,
    val collection: String,
    val pageCount: Int,
    val sizeBytes: Long,
    val path: String,
    val status: BookStatus = BookStatus.READY,
    val indexed: Boolean = false,
    val addedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "import_jobs")
data class ImportJobEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val displayName: String,
    val state: String,
    val startedAt: Long = System.currentTimeMillis(),
    val finishedAt: Long? = null,
    val error: String? = null,
)

@Entity(tableName = "collections")
data class CollectionEntity(@PrimaryKey val name: String)

@Entity(tableName = "tags")
data class TagEntity(@PrimaryKey val name: String)

@Entity(tableName = "book_tags", primaryKeys = ["bookId", "tagName"])
data class BookTagEntity(val bookId: Long, val tagName: String)
