package com.ortho.library.ai.data

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.nio.file.Files
import java.nio.file.StandardCopyOption

enum class ImportPhase { RESERVING, HASHING, VALIDATING, MOVING, DONE, ERROR, CANCELLED }

data class ImportProgress(
    val jobId: Long,
    val displayName: String,
    val phase: ImportPhase,
    val bookId: Long? = null,
    val copiedBytes: Long = 0,
    val totalBytes: Long = 0,
    val page: Int = 0,
    val totalPages: Int = 0,
    val error: String? = null,
    val startedAt: Long = System.currentTimeMillis(),
)

class ImportException(message: String) : Exception(message)

class ImportCoordinator(
    private val context: Context,
    private val bookDao: BookDao,
    private val jobDao: ImportJobDao,
    filesDir: File = context.filesDir,
    private val maxBooks: Int = 10,
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val onBookReady: (Long) -> Unit = {},
) {
    private val booksDir = File(filesDir, "books").apply { mkdirs() }
    private val tmpDir = File(filesDir, "tmp").apply { mkdirs() }

    private val gate = Mutex()
    private val jobs = ConcurrentHashMap<Long, kotlinx.coroutines.Job>()
    private val jobRecords = ConcurrentHashMap<Long, ImportJobEntity>()
    private val progress = ConcurrentHashMap<Long, ImportProgress>()
    private val nextId = AtomicLong(System.currentTimeMillis())

    private val _imports = MutableStateFlow<List<ImportProgress>>(emptyList())
    val imports: StateFlow<List<ImportProgress>> = _imports.asStateFlow()

    fun enqueue(uri: Uri, displayName: String): Long {
        val jobId = nextId.getAndIncrement()
        val record = ImportJobEntity(
            id = jobId,
            displayName = displayName,
            state = "RESERVING",
            startedAt = System.currentTimeMillis(),
        )
        jobRecords[jobId] = record
        jobs[jobId] = scope.launch { runImport(jobId, uri, displayName, record) }
        return jobId
    }

    fun cancel(jobId: Long) {
        val job = jobs[jobId] ?: return
        job.cancel()
        if (!progress.containsKey(jobId)) {
            scope.launch {
                val record = jobRecords[jobId] ?: ImportJobEntity(id = jobId, displayName = "document.pdf", state = "CANCELLED")
                val cancelled = record.copy(
                    state = "CANCELLED",
                    finishedAt = System.currentTimeMillis(),
                    error = "أُلغي الاستيراد",
                )
                jobRecords[jobId] = cancelled
                jobDao.update(cancelled)
                publish(
                    ImportProgress(
                        jobId = jobId,
                        displayName = cancelled.displayName,
                        phase = ImportPhase.CANCELLED,
                        error = "أُلغي الاستيراد",
                        startedAt = cancelled.startedAt,
                    ),
                )
            }
        }
    }

    suspend fun reconcile() {
        tmpDir.listFiles()?.forEach { runCatching { it.delete() } }
        jobDao.unfinished().forEach { job ->
            jobDao.update(
                job.copy(
                    state = "CANCELLED",
                    finishedAt = System.currentTimeMillis(),
                    error = "Interrupted by application restart",
                ),
            )
        }
        bookDao.deleteReserved()
    }

    private fun publish(item: ImportProgress) {
        progress[item.jobId] = item
        _imports.value = progress.values.sortedByDescending { it.startedAt }
    }

    private suspend fun updateJob(jobId: Long, state: String, error: String? = null) {
        val record = jobRecords[jobId] ?: return
        val updated = record.copy(
            state = state,
            finishedAt = if (state in setOf("DONE", "ERROR", "CANCELLED")) System.currentTimeMillis() else null,
            error = error,
        )
        jobRecords[jobId] = updated
        jobDao.update(updated)
    }

    private suspend fun runImport(jobId: Long, uri: Uri, displayName: String, record: ImportJobEntity) {
        val startedAt = record.startedAt
        var reservedBookId: Long? = null
        var tempFile: File? = null
        var finalFile: File? = null

        jobDao.insert(record)
        publish(ImportProgress(jobId, displayName, ImportPhase.RESERVING, startedAt = startedAt))

        try {
            gate.withLock {
                if (bookDao.countActive() >= maxBooks) {
                    throw ImportException(" الحد الأقصى $maxBooks كتب تم بلوغه")
                }
                reservedBookId = bookDao.insert(
                    BookEntity(
                        sha256 = "__pending_$jobId",
                        title = cleanTitle(displayName),
                        author = "",
                        specialty = "",
                        collection = "",
                        pageCount = 0,
                        sizeBytes = 0,
                        path = "",
                        status = BookStatus.RESERVED,
                        indexed = false,
                        addedAt = startedAt,
                    ),
                )
            }

            val totalBytes = querySize(uri)
            tempFile = File(tmpDir, "import-$jobId-${UUID.randomUUID()}.pdf")
            val sha = copyAndHash(uri, tempFile!!, totalBytes) { copied ->
                publish(
                    ImportProgress(
                        jobId = jobId,
                        displayName = displayName,
                        phase = ImportPhase.HASHING,
                        copiedBytes = copied,
                        totalBytes = totalBytes,
                        startedAt = startedAt,
                    ),
                )
            }

            publish(ImportProgress(jobId, displayName, ImportPhase.VALIDATING, startedAt = startedAt))
            val pageCount = PdfValidator.pageCount(tempFile!!)

            if (bookDao.findBySha(sha) != null) {
                throw ImportException("الكتاب مستورد مسبقاً (SHA-256 مطابق)")
            }

            val destination = File(booksDir, "$sha.pdf")
            if (destination.exists()) {
                throw ImportException("الكتاب مستورد مسبقاً (ملف موجود)")
            }
            finalFile = destination

            publish(
                ImportProgress(
                    jobId,
                    displayName,
                    ImportPhase.MOVING,
                    page = pageCount,
                    totalPages = pageCount,
                    startedAt = startedAt,
                ),
            )
            Files.move(tempFile!!.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            tempFile = null

            val reserved = bookDao.findBySha("__pending_$jobId")
                ?: error("Reserved book row disappeared")
            bookDao.update(
                reserved.copy(
                    sha256 = sha,
                    title = cleanTitle(displayName),
                    pageCount = pageCount,
                    sizeBytes = destination.length(),
                    path = destination.absolutePath,
                    status = BookStatus.READY,
                    indexed = false,
                ),
            )

            onBookReady(reserved.id)
            updateJob(jobId, "DONE")
            publish(
                ImportProgress(
                    jobId,
                    displayName,
                    ImportPhase.DONE,
                    bookId = reserved.id,
                    page = pageCount,
                    totalPages = pageCount,
                    copiedBytes = destination.length(),
                    totalBytes = totalBytes,
                    startedAt = startedAt,
                ),
            )
        } catch (e: CancellationException) {
            cleanup(reservedBookId, tempFile, finalFile)
            updateJob(jobId, "CANCELLED")
            publish(ImportProgress(jobId, displayName, ImportPhase.CANCELLED, error = "أُلغي الاستيراد", startedAt = startedAt))
            throw e
        } catch (e: Exception) {
            cleanup(reservedBookId, tempFile, finalFile)
            val message = e.message ?: "فشل غير معروف"
            updateJob(jobId, "ERROR", message)
            publish(ImportProgress(jobId, displayName, ImportPhase.ERROR, error = message, startedAt = startedAt))
        } finally {
            jobs.remove(jobId)
        }
    }

    private suspend fun cleanup(reservedBookId: Long?, tempFile: File?, finalFile: File?) {
        tempFile?.delete()
        finalFile?.delete()
        reservedBookId?.let { runCatching { bookDao.delete(it) } }
    }

    private fun querySize(uri: Uri): Long =
        context.contentResolver
            .query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (index >= 0) cursor.getLong(index) else -1L
                } else {
                    -1L
                }
            } ?: -1L

    private suspend fun copyAndHash(uri: Uri, target: File, totalBytes: Long, onProgress: (Long) -> Unit): String {
        val digest = MessageDigest.getInstance("SHA-256")
        var lastReported = 0L
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(target).use { output ->
                val buffer = ByteArray(64 * 1024)
                var copied = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                    output.write(buffer, 0, read)
                    copied += read
                    if (copied - lastReported >= 1024 * 1024) {
                        lastReported = copied
                        onProgress(copied)
                    }
                }
            }
        } ?: throw ImportException("تعذر فتح الملف")
        if (totalBytes > 0) onProgress(totalBytes)
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private fun cleanTitle(name: String): String =
            name
                .substringBeforeLast('.', name)
                .replace('_', ' ')
                .trim()
                .ifBlank { "Imported PDF" }
    }
}
