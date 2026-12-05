package com.ortho.library.ai.data

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/** Local library metadata: specialties, collections and free-form tags. No remote source. */
@Dao
abstract class LibraryDao {
    @Query("SELECT DISTINCT specialty FROM books WHERE specialty <> '' ORDER BY specialty")
    abstract fun observeSpecialties(): Flow<List<String>>

    @Query("SELECT DISTINCT collection FROM books WHERE collection <> '' ORDER BY collection")
    abstract fun observeCollections(): Flow<List<String>>

    @Query("SELECT DISTINCT name FROM tags ORDER BY name")
    abstract fun observeTags(): Flow<List<String>>

    @Query("SELECT * FROM book_tags")
    abstract fun observeTagLinks(): Flow<List<BookTagEntity>>

    @Query("SELECT tagName FROM book_tags WHERE bookId = :bookId ORDER BY tagName")
    abstract suspend fun tagsFor(bookId: Long): List<String>

    @Query("INSERT OR IGNORE INTO tags(name) VALUES (:name)")
    abstract suspend fun insertTag(name: String)

    @Query("INSERT OR IGNORE INTO book_tags(bookId, tagName) VALUES (:bookId, :tag)")
    abstract suspend fun linkTag(bookId: Long, tag: String)

    @Query("DELETE FROM book_tags WHERE bookId = :bookId")
    abstract suspend fun clearTags(bookId: Long)

    @Transaction
    open suspend fun setTags(bookId: Long, raw: String) {
        clearTags(bookId)
        raw.split(',', '،', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .forEach { tag ->
                insertTag(tag)
                linkTag(bookId, tag)
            }
    }
}
