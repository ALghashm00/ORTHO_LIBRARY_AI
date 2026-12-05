package com.ortho.library.ai.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "chunks",
    indices = [Index(value = ["bookId", "pageNo", "chunkIndex"])],
)
data class ChunkEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val bookId: Long,
    val pageNo: Int,
    val chunkIndex: Int,
    val rawText: String,
    val searchText: String,
)

/** FTS4 is guaranteed on Android's platform SQLite; BM25-like ranking is computed from matchinfo. */
@Fts4(tokenizer = FtsOptions.TOKENIZER_UNICODE61)
@Entity(tableName = "chunks_fts")
data class ChunkFtsEntity(
    @PrimaryKey
    @ColumnInfo(name = "rowid")
    val rowid: Int,
    val searchText: String,
)
