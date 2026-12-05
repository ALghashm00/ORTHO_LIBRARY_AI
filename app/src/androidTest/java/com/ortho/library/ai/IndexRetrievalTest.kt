package com.ortho.library.ai

import android.content.Context
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.testing.WorkManagerTestInitHelper
import androidx.work.testing.testWorkManager
import com.ortho.library.ai.data.BookEntity
import com.ortho.library.ai.data.BookStatus
import com.ortho.library.ai.data.ChunkDao
import com.ortho.library.ai.data.IndexManager
import com.ortho.library.ai.data.IndexPhase
import com.ortho.library.ai.data.OrthoDatabase
import com.ortho.library.ai.data.Retriever
import com.ortho.library.ai.data.SearchNormalizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class IndexRetrievalTest {
    private lateinit var context: Context
    private lateinit var root: File
    private lateinit var db: OrthoDatabase
    private lateinit var scope: CoroutineScope
    private lateinit var indexer: IndexManager
    private lateinit var retriever: Retriever
    private lateinit var testWorkManager: androidx.work.WorkManager

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        val tag = UUID.randomUUID().toString().take(8)
        root = File(context.filesDir, "ortho-index-test-$tag").apply { mkdirs() }
        db = Room
            .databaseBuilder(context, OrthoDatabase::class.java, "ortho-index-test-$tag.db")
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        // Initialize test WorkManager
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        testWorkManager = androidx.work.WorkManager.getInstance(context)

        indexer = IndexManager(context, db.bookDao(), db.chunkDao(), scope)
        retriever = Retriever(db.chunkDao())
    }

    @After
    fun teardown() {
        scope.cancel()
        db.close()
        root.deleteRecursively()
    }

    @Test
    fun indexedHitsCarryExactPageNumberAndRawEvidence() = runBlocking {
        val pdf = writePdf(
            "pages",
            listOf("General introduction without the target term.", "Patellar tendon rupture is discussed here.", "Final summary."),
        )
        val bookId = insertBook(pdf, "Pages Book", 3)
        indexAndWait(bookId)
        assertEquals(IndexPhase.DONE, phaseOf(bookId))

        val hits = retriever.retrieve("patellar", listOf(bookId), 5)
        assertEquals(1, hits.size)
        assertEquals(2, hits.single().pageNo)
        assertTrue(hits.single().rawText.contains("patellar", ignoreCase = true))
        assertTrue(hits.single().contextText.isNotBlank())
    }

    @Test
    fun retrievalNeverEscapesTheExplicitScope() = runBlocking {
        val pdfA = writePdf("bookA", listOf("uniquealpha ligament findings."))
        val pdfB = writePdf("bookB", listOf("uniquebeta meniscus findings."))
        val a = insertBook(pdfA, "Book A", 1)
        val b = insertBook(pdfB, "Book B", 1)
        indexAndWait(a)
        indexAndWait(b)

        assertTrue(retriever.retrieve("uniquealpha", listOf(a)).all { it.bookId == a })
        assertTrue(retriever.retrieve("uniquebeta", listOf(a)).isEmpty())
        assertTrue(retriever.retrieve("uniquealpha", emptyList()).isEmpty())
        assertTrue(retriever.retrieve("uniquealpha", listOf(a, b)).isNotEmpty())
    }

    @Test
    fun reindexingReplacesOldChunks() = runBlocking {
        val pdf = writePdf("replaceable", listOf("Oldterm evidence appears on this page."))
        val bookId = insertBook(pdf, "Replaceable", 1)
        indexAndWait(bookId)
        assertTrue(retriever.retrieve("oldterm", listOf(bookId)).isNotEmpty())

        writePdf("replaceable", listOf("Newterm evidence appears on this page."), target = pdf)
        indexAndWait(bookId)

        assertTrue(retriever.retrieve("oldterm", listOf(bookId)).isEmpty())
        assertTrue(retriever.retrieve("newterm", listOf(bookId)).isNotEmpty())
    }

    @Test
    fun imageOnlyPdfIsRejectedAsNotTextSearchable() = runBlocking {
        val file = File(root, "scanned.pdf")
        val document = PdfDocument()
        val page = document.startPage(PdfDocument.PageInfo.Builder(200, 300, 1).create())
        page.canvas.drawRect(10f, 10f, 190f, 290f, Paint())
        document.finishPage(page)
        FileOutputStream(file).use { document.writeTo(it) }
        document.close()

        val bookId = insertBook(file, "Scanned", 1)
        indexAndWait(bookId)

        assertEquals(IndexPhase.ERROR, phaseOf(bookId))
        assertTrue(messageOf(bookId).contains("لا يحتوي PDF على نص"))
        assertEquals(0, db.chunkDao().totalCount())
        assertFalse(db.bookDao().findById(bookId)?.indexed ?: true)
    }

    @Test
    fun arabicNormalizerKeepsSearchTokensStable() {
        assertEquals("الرباط", SearchNormalizer.normalize("الرَّبَاط"))
        val match = SearchNormalizer.matchQuery("الرباط الرضفي")
        assertTrue(match!!.contains("الرباط*"))
        assertTrue(match.contains("الرضفي*"))
    }

    private fun insertBook(file: File, title: String, pages: Int): Long = runBlocking {
        db.bookDao().insert(
            BookEntity(
                sha256 = UUID.randomUUID().toString(),
                title = title,
                author = "",
                specialty = "",
                collection = "",
                pageCount = pages,
                sizeBytes = file.length(),
                path = file.absolutePath,
                status = BookStatus.READY,
            ),
        )
    }

    private fun writePdf(tag: String, lines: List<String>, target: File? = null): File {
        val file = target ?: File(root, "$tag-${UUID.randomUUID()}.pdf")
        val document = PdfDocument()
        val paint = Paint()
        lines.forEachIndexed { index, line ->
            val pageInfo = PdfDocument.PageInfo.Builder(300, 400, index + 1).create()
            val page = document.startPage(pageInfo)
            page.canvas.drawText(line, 10f, 30f, paint)
            document.finishPage(page)
        }
        FileOutputStream(file).use { document.writeTo(it) }
        document.close()
        return file
    }

    private suspend fun indexAndWait(bookId: Long, timeoutMs: Long = 60_000) {
        indexer.enqueue(bookId)
        // Use test WorkManager to wait for completion synchronously
        testWorkManager.getWorkInfosByTagLiveData("index_$bookId").observeForever { infos ->
            // This runs on main thread, we'll use the blocking version below
        }
        // For test, use blocking await
        testWorkManager.await()

        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val item = indexer.progress.value.firstOrNull { it.bookId == bookId }
            if (item?.phase in setOf(IndexPhase.DONE, IndexPhase.ERROR, IndexPhase.CANCELLED)) return
            delay(50)
        }
        error("Indexing $bookId did not finish within ${timeoutMs}ms")
    }

    private fun phaseOf(bookId: Long): IndexPhase =
        indexer.progress.value.first { it.bookId == bookId }.phase

    private fun messageOf(bookId: Long): String =
        indexer.progress.value.first { it.bookId == bookId }.error ?: ""
}
