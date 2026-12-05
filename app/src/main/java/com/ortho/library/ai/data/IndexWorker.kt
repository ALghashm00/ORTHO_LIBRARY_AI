package com.ortho.library.ai.data

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.setForegroundAsync
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val CHANNEL_PROGRESS = "index_progress_channel"
private const val CHUNK_BATCH_SIZE = 400
private const val NOTIFICATION_ID = 1001
private const val NOTIFICATION_CHANNEL_ID = "indexing_channel"

/**
 * WorkManager worker for persistent PDF indexing.
 * Survives app kills and device restarts.
 */
class IndexWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    private val bookId = inputData.getLong(KEY_BOOK_ID, -1)
    private val title = inputData.getString(KEY_TITLE) ?: ""
    private val totalPages = inputData.getInt(KEY_TOTAL_PAGES, 0)

    // Late-initialized DAOs (set via Hilt or test setup)
    private lateinit var bookDao: BookDao
    private lateinit var chunkDao: ChunkDao

    companion object {
        const val KEY_BOOK_ID = "book_id"
        const val KEY_TITLE = "title"
        const val KEY_TOTAL_PAGES = "total_pages"
        const val KEY_PAGE_PROGRESS = "page_progress"
        const val KEY_CHUNKS_COUNT = "chunks_count"
        const val KEY_PHASE = "phase"
        const val KEY_ERROR = "error"

        const val UNIQUE_WORK_NAME_PREFIX = "index_"

        private val progressChannel = Channel<IndexProgress>(Channel.UNLIMITED)

        fun observeProgress(): kotlinx.coroutines.flow.ReceiveChannel<IndexProgress> = progressChannel

        fun createWorkRequest(bookId: Long, title: String, totalPages: Int): androidx.work.OneTimeWorkRequest {
            val data = androidx.work.Data.Builder()
                .putLong(KEY_BOOK_ID, bookId)
                .putString(KEY_TITLE, title)
                .putInt(KEY_TOTAL_PAGES, totalPages)
                .build()
            return androidx.work.OneTimeWorkRequestBuilder<IndexWorker>()
                .setInputData(data)
                .addTag("indexing")
                .addTag("index_$bookId")
                .setForegroundAsync { worker ->
                    val ctx = worker.applicationContext
                    val notification = androidx.core.app.NotificationCompat.Builder(ctx, NOTIFICATION_CHANNEL_ID)
                        .setContentTitle("جاري الفهرسة...")
                        .setContentText("كتاب: $title")
                        .setSmallIcon(android.R.drawable.ic_menu_rotate)
                        .setProgress(100, 0, false)
                        .setOngoing(true)
                        .build()
                    ForegroundInfo(NOTIFICATION_ID, notification)
                }
                .build()
        }
    }

    override suspend fun doWork(): Result {
        if (bookId == -1) return Result.failure()

        // Initialize PDFBox
        PDFBoxResourceLoader.init(applicationContext)

        // Get DAOs from the application's database
        val database = OrthoDatabase.get(applicationContext)
        bookDao = database.bookDao()
        chunkDao = database.chunkDao()

        val book = bookDao.findById(bookId) ?: return Result.failure()
        var chunkCount = 0
        var textPages = 0

        try {
            // Report QUEUED -> EXTRACTING
            publishProgress(IndexPhase.EXTRACTING, 0, 0)

            chunkDao.clearBook(bookId)

            PDDocument.load(File(book.path), MemoryUsageSetting.setupTempFileOnly()).use { document ->
                var nextId = chunkDao.maxId() + 1
                var chunks = mutableListOf<ChunkEntity>()
                var fts = mutableListOf<ChunkFtsEntity>()

                for (pageNo in 1..book.pageCount) {
                    currentCoroutineContext().ensureActive()
                    if (isStopped) throw CancellationException()

                    val stripper = PDFTextStripper().apply {
                        startPage = pageNo
                        endPage = pageNo
                    }
                    val rawText = stripper.getText(document)
                    if (rawText.isNotBlank()) {
                        textPages++
                        Chunker.split(rawText).forEachIndexed { index, piece ->
                            val normalized = SearchNormalizer.normalize(piece)
                            val id = nextId++
                            chunks += ChunkEntity(
                                id = id,
                                bookId = bookId,
                                pageNo = pageNo,
                                chunkIndex = index,
                                rawText = piece,
                                searchText = normalized,
                            )
                            fts += ChunkFtsEntity(id, normalized)
                        }
                    }

                    if (chunks.size >= CHUNK_BATCH_SIZE || pageNo == book.pageCount) {
                        publishProgress(IndexPhase.SAVING, pageNo, chunkCount + chunks.size)
                        chunkDao.insertBatch(chunks, fts)
                        chunkCount += chunks.size
                        chunks = mutableListOf()
                        fts = mutableListOf()
                    }

                    publishProgress(IndexPhase.EXTRACTING, pageNo, chunkCount)
                }
            }

            if (textPages == 0) {
                throw IllegalStateException("لا يحتوي PDF على نص قابل للاستخراج (قد يكون ممسوحاً ضوئياً)")
            }

            bookDao.markIndexed(bookId)
            publishProgress(IndexPhase.DONE, book.pageCount, chunkCount)
            return Result.success()

        } catch (e: CancellationException) {
            chunkDao.clearBook(bookId)
            publishProgress(IndexPhase.CANCELLED, 0, 0, "أُلغيت الفهرسة")
            return Result.failure()
        } catch (e: Exception) {
            chunkDao.clearBook(bookId)
            publishProgress(IndexPhase.ERROR, 0, 0, e.message ?: "فشل غير معروف في الفهرسة")
            return Result.failure()
        }
    }

    private suspend fun publishProgress(
        phase: IndexPhase,
        page: Int,
        chunks: Int,
        error: String? = null,
    ) {
        val progress = IndexProgress(
            bookId = bookId,
            title = title,
            phase = phase,
            page = page,
            totalPages = totalPages,
            chunks = chunks,
            error = error,
        )
        // Update WorkManager progress for UI observation
        setProgress(
            androidx.work.Data.Builder()
                .putInt(KEY_PAGE_PROGRESS, page)
                .putInt(KEY_CHUNKS_COUNT, chunks)
                .putString(KEY_PHASE, phase.name)
                .putString(KEY_ERROR, error ?: "")
                .build()
        )
        // Also send to channel for real-time UI updates
        progressChannel.trySend(progress)
    }
}