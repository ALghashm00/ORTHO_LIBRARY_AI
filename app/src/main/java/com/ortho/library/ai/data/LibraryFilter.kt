package com.ortho.library.ai.data

enum class FilterKind { ALL, RECENT, SPECIALTY, COLLECTION, TAG }

data class LibraryFilter(
    val kind: FilterKind = FilterKind.ALL,
    val value: String? = null,
)

/** Pure filtering logic shared by the UI and instrumentation tests. */
object LibraryFilters {
    private const val RECENT_WINDOW_MS = 7L * 24 * 60 * 60 * 1000

    fun apply(
        books: List<BookEntity>,
        filter: LibraryFilter,
        tagLinks: List<BookTagEntity> = emptyList(),
        now: Long = System.currentTimeMillis(),
    ): List<BookEntity> = when (filter.kind) {
        FilterKind.ALL -> books
        FilterKind.RECENT -> books.filter { it.addedAt >= now - RECENT_WINDOW_MS }
        FilterKind.SPECIALTY -> books.filter { it.specialty.equals(filter.value, ignoreCase = true) }
        FilterKind.COLLECTION -> books.filter { it.collection.equals(filter.value, ignoreCase = true) }
        FilterKind.TAG -> {
            val ids = tagLinks
                .filter { it.tagName.equals(filter.value, ignoreCase = true) }
                .map { it.bookId }
                .toSet()
            books.filter { it.id in ids }
        }
    }
}
