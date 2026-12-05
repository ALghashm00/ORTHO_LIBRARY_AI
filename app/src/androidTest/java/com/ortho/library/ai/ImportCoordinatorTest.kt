package com.ortho.library.ai

import android.content.Context
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ortho.library.ai.data.BookEntity
import com.ortho.library.ai.data.BookStatus
import com.ortho.library.ai.data.ImportCoordinator
import com.ortho.library.ai.data.ImportPhase
import com.ortho.library.ai.data.OrthoDatabase
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ImportCoordinatorTest {
    private lateinit var context: Context
    private lateinit var root: File
    private lateinit var db: OrthoDatabase
    private lateinit var coordinator: ImportCoordinator

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        val tag = UUID.randomUUID().toString().take(8)
        root = File(context.filesDir, "ortho-test-$tag").apply { mkdirs() }
        db = Room
            .databaseBuilder(context, OrthoDatabase::class.java, "ortho-test-$tag.db")
            .allowMainThreadQueries()
            .build()
        coordinator = ImportCoordinator(context, db.bookDao(), db.importJobDao(), filesDir = root, maxBooks = 10)
    }

    @After
    fun teardown() {
        db.close()
        root.deleteRecursively()
    }

    @Test
    fun duplicateImportIsRejectedBySha256() = runBlocking {
        val pdf = makePdf(4)
        val first = importAndWait(pdf)
        assertEquals(ImportPhase.DONE, phaseOf(first))

        val second = importAndWait(pdf)
        assertEquals(ImportPhase.ERROR, phaseOf(second))
        assertTrue(messageOf(second).contains("مستورد مسبقاً"))
        assertEquals(1, db.bookDao().countActive())
    }

    @Test
    fun elevenConcurrentImportsAllowOnlyTen() = runBlocking {
        val ids = (1..11).map { index ->
            coordinator.enqueue(Uri.fromFile(makePdf(2, "book$index")), "book$index.pdf")
        }
        ids.forEach { waitFor(it) }

        assertEquals(10, ids.count { phaseOf(it) == ImportPhase.DONE })
        assertEquals(1, ids.count { phaseOf(it) == ImportPhase.ERROR })
        assertEquals(10, db.bookDao().countActive())
    }

    @Test
    fun raceAtNineAllowsOnlyOneOfTwoConcurrentImports() = runBlocking {
        repeat(9) { importAndWait(makePdf(2, "seed$it")) }
        assertEquals(9, db.bookDao().countActive())

        val first = coordinator.enqueue(Uri.fromFile(makePdf(2, "raceA")), "raceA.pdf")
        val second = coordinator.enqueue(Uri.fromFile(makePdf(2, "raceB")), "raceB.pdf")
        waitFor(first)
        waitFor(second)

        assertEquals(1, listOf(first, second).count { phaseOf(it) == ImportPhase.DONE })
        assertEquals(1, listOf(first, second).count { phaseOf(it) == ImportPhase.ERROR })
        assertEquals(10, db.bookDao().countActive())
    }

    @Test
    fun corruptPdfFailsCleanly() = runBlocking {
        val bad = File(root, "corrupt.pdf").apply { writeText("this is not a pdf") }
        val id = importAndWait(bad)

        assertEquals(ImportPhase.ERROR, phaseOf(id))
        assertEquals(0, db.bookDao().countActive())
    }

    @Test
    fun cancellationLeavesNoBookRow() = runBlocking {
        val pdf = makePdf(20, "cancel-me")
        val id = coordinator.enqueue(Uri.fromFile(pdf), "cancel-me.pdf")
        coordinator.cancel(id)
        waitFor(id)

        assertEquals(ImportPhase.CANCELLED, phaseOf(id))
        assertEquals(0, db.bookDao().countActive())
    }

    @Test
    fun booksAndMetadataPersistAndReconcileCleansOrphans() = runBlocking {
        val pdf = makePdf(3, "persistent")
        importAndWait(pdf)
        val book = db.bookDao().observeAll().first().single()

        db.bookDao().updateMetadata(book.id, "New Title", "Doctor", "orthopedics", "favorites")
        val updated = db.bookDao().observeAll().first().single()
        assertEquals("New Title", updated.title)
        assertEquals("Doctor", updated.author)
        assertEquals("orthopedics", updated.specialty)

        db.bookDao().insert(
            BookEntity(
                sha256 = "__pending_orphan",
                title = "orphan",
                author = "",
                specialty = "",
                collection = "",
                pageCount = 0,
                sizeBytes = 0,
                path = "",
                status = BookStatus.RESERVED,
            ),
        )
        coordinator.reconcile()
        assertEquals(1, db.bookDao().countActive())
    }

    private fun makePdf(pages: Int, tag: String = "sample"): File {
        val file = File(root, "$tag-${UUID.randomUUID()}.pdf")
        val document = PdfDocument()
        val paint = Paint()
        repeat(pages) { index ->
            val pageInfo = PdfDocument.PageInfo.Builder(200, 300, index + 1).create()
            val page = document.startPage(pageInfo)
            page.canvas.drawText("$tag Page ${index + 1}", 10f, 24f, paint)
            document.finishPage(page)
        }
        FileOutputStream(file).use { document.writeTo(it) }
        document.close()
        return file
    }

    private suspend fun importAndWait(file: File): Long {
        val id = coordinator.enqueue(Uri.fromFile(file), file.name)
        waitFor(id)
        return id
    }

    private suspend fun waitFor(jobId: Long, timeoutMs: Long = 30_000) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val item = coordinator.imports.value.firstOrNull { it.jobId == jobId }
            if (item?.phase in setOf(ImportPhase.DONE, ImportPhase.ERROR, ImportPhase.CANCELLED)) return
            delay(25)
        }
        error("Import $jobId did not finish within ${timeoutMs}ms")
    }

    private fun phaseOf(jobId: Long): ImportPhase =
        runBlocking { coordinator.imports.value.first { it.jobId == jobId }.phase }

    private fun messageOf(jobId: Long): String =
        runBlocking { coordinator.imports.value.first { it.jobId == jobId }.error ?: "" }
}
