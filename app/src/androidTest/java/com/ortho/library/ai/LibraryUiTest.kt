package com.ortho.library.ai

import android.content.Context
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ortho.library.ai.data.BookEntity
import com.ortho.library.ai.data.BookStatus
import com.ortho.library.ai.data.BookTagEntity
import com.ortho.library.ai.data.FilterKind
import com.ortho.library.ai.data.LibraryFilter
import com.ortho.library.ai.data.LibraryFilters
import com.ortho.library.ai.data.OrthoDatabase
import com.ortho.library.ai.data.PdfPageSource
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibraryUiTest {
    private lateinit var context: Context
    private lateinit var root: File
    private lateinit var dbName: String
    private lateinit var db: OrthoDatabase

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        dbName = "ortho-library-ui-${UUID.randomUUID().toString().take(8)}"
        root = File(context.filesDir, "$dbName-files").apply { mkdirs() }
        db = open(dbName)
    }

    @After
    fun teardown() {
        db.close()
        root.deleteRecursively()
    }

    private fun open(name: String): OrthoDatabase = Room
        .databaseBuilder(context, OrthoDatabase::class.java, name)
        .fallbackToDestructiveMigration(dropAllTables = true)
        .build()

    @Test
    fun filtersCoverAllRecentSpecialtyCollectionAndTags() {
        val now = System.currentTimeMillis()
        val day = 24L * 60 * 60 * 1000
        val old = book(1, "old", addedAt = now - 30 * day)
        val recent = book(2, "recent", specialty = "orthopedics", collection = "favorites", addedAt = now)
        val other = book(3, "other", specialty = "cardiology", collection = "favorites", addedAt = now)
        val all = listOf(old, recent, other)
        val links = listOf(
            BookTagEntity(1, "hip"),
            BookTagEntity(2, "knee"),
            BookTagEntity(3, "knee"),
        )

        assertEquals(3, LibraryFilters.apply(all, LibraryFilter(FilterKind.ALL), links).size)
        assertEquals(
            listOf(2L, 3L),
            LibraryFilters.apply(all, LibraryFilter(FilterKind.RECENT), links, now).map { it.id },
        )
        assertEquals(
            listOf(2L),
            LibraryFilters.apply(all, LibraryFilter(FilterKind.SPECIALTY, "ORTHOPEDICS"), links).map { it.id },
        )
        assertEquals(
            listOf(2L, 3L),
            LibraryFilters.apply(all, LibraryFilter(FilterKind.COLLECTION, "favorites"), links).map { it.id },
        )
        assertEquals(
            listOf(2L, 3L),
            LibraryFilters.apply(all, LibraryFilter(FilterKind.TAG, "knee"), links).map { it.id },
        )
        assertEquals(
            emptyList<Long>(),
            LibraryFilters.apply(all, LibraryFilter(FilterKind.RECENT), links, now + 40 * day).map { it.id },
        )
    }

    @Test
    fun metadataAndTagsSurviveReopen() = runBlocking {
        val first = db.bookDao().insert(book(0, "first", specialty = "orthopedics", collection = "favorites"))
        val second = db.bookDao().insert(book(0, "second", specialty = "orthopedics"))

        db.libraryDao().setTags(first, "ركبة, إصابات, ركبة")
        db.libraryDao().setTags(second, "إصابات")
        db.bookDao().updateMetadata(first, "عنوان جديد", "طبيب", "جراحة", "مجموعة جديدة")

        assertEquals(setOf("ركبة", "إصابات"), db.libraryDao().tagsFor(first).toSet())
        assertEquals(setOf("ركبة", "إصابات"), db.libraryDao().observeTags().first().toSet())
        assertEquals(setOf("جراحة", "orthopedics"), db.libraryDao().observeSpecialties().first().toSet())
        assertEquals(listOf("مجموعة جديدة"), db.libraryDao().observeCollections().first())

        db.close()
        db = open(dbName)

        assertEquals("عنوان جديد", db.bookDao().findById(first)?.title)
        assertEquals("طبيب", db.bookDao().findById(first)?.author)
        assertEquals(setOf("ركبة", "إصابات"), db.libraryDao().tagsFor(first).toSet())
        val linked = db.libraryDao().observeTagLinks().first()
        assertEquals(listOf(first, second), linked.filter { it.tagName == "إصابات" }.map { it.bookId }.sorted())
    }

    @Test
    fun pdfViewerRendersRequestedPageFromLocalFile() {
        val file = File(root, "viewer.pdf")
        val document = PdfDocument()
        listOf("صفحة أولى", "صفحة ثانية").forEachIndexed { index, text ->
            val page = document.startPage(PdfDocument.PageInfo.Builder(300, 400, index + 1).create())
            page.canvas.drawText(text, 10f, 30f, Paint())
            document.finishPage(page)
        }
        FileOutputStream(file).use { document.writeTo(it) }
        document.close()

        assertEquals(0, PdfPageSource.initialIndex(1))
        assertEquals(2, PdfPageSource.initialIndex(3))
        assertEquals(0, PdfPageSource.initialIndex(0))

        PdfPageSource(file).use { source ->
            assertEquals(2, source.pageCount)
            val secondPage = source.render(PdfPageSource.initialIndex(2), targetWidth = 600)
            assertEquals(600, secondPage.width)
            assertTrue(secondPage.height > 0)
            secondPage.recycle()
        }
    }

    private fun book(
        id: Long,
        title: String,
        specialty: String = "",
        collection: String = "",
        addedAt: Long = System.currentTimeMillis(),
    ) = BookEntity(
        id = id,
        sha256 = UUID.randomUUID().toString(),
        title = title,
        author = "",
        specialty = specialty,
        collection = collection,
        pageCount = 1,
        sizeBytes = 1,
        path = File(root, "$title.pdf").absolutePath,
        status = BookStatus.READY,
        addedAt = addedAt,
    )
}
