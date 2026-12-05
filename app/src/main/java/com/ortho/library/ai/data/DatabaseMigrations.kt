package com.ortho.library.ai.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Migrations for OrthoDatabase.
 *
 * Version history:
 * v1: Initial schema (books, import_jobs, collections, tags, book_tags)
 * v2: Added chunks and chunks_fts tables for full-text search
 * v3: Added models table for local GGUF models
 */
object DatabaseMigrations {
    val MIGRATION_1_2 = object : Migration(1, 2) {
        override fun migrate(database: SupportSQLiteDatabase) {
            // v2: Add chunks table for text search
            database.execSQL("""
                CREATE TABLE IF NOT EXISTS chunks (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    bookId INTEGER NOT NULL,
                    pageNo INTEGER NOT NULL,
                    chunkIndex INTEGER NOT NULL,
                    rawText TEXT NOT NULL,
                    searchText TEXT NOT NULL
                )
            """.trimIndent())

            database.execSQL("""
                CREATE INDEX IF NOT EXISTS index_chunks_bookId_pageNo_chunkIndex
                ON chunks (bookId, pageNo, chunkIndex)
            """)

            // FTS4 virtual table for full-text search
            database.execSQL("""
                CREATE VIRTUAL TABLE IF NOT EXISTS chunks_fts
                USING fts4(searchText, tokenize=unicode61)
            """)
        }
    }

    val MIGRATION_2_3 = object : Migration(2, 3) {
        override fun migrate(database: SupportSQLiteDatabase) {
            // v3: Add models table for local GGUF models
            database.execSQL("""
                CREATE TABLE IF NOT EXISTS models (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    sha256 TEXT NOT NULL,
                    name TEXT NOT NULL,
                    path TEXT NOT NULL,
                    sizeBytes INTEGER NOT NULL,
                    addedAt INTEGER NOT NULL,
                    isSelected INTEGER NOT NULL DEFAULT 0
                )
            """.trimIndent())

            // Ensure only one selected model at a time (enforced in DAO, but index helps)
            database.execSQL("""
                CREATE UNIQUE INDEX IF NOT EXISTS index_models_selected
                ON models (isSelected) WHERE isSelected = 1
            """)
        }
    }

    val ALL_MIGRATIONS = listOf(MIGRATION_1_2, MIGRATION_2_3)
}