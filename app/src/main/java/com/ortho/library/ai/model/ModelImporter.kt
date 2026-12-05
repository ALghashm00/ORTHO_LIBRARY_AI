package com.ortho.library.ai.model

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class ModelImportException(message: String) : Exception(message)

class ModelImporter(
    private val context: Context,
    private val dao: ModelDao,
    filesDir: File = context.filesDir,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val modelsDir = File(filesDir, "models").apply { mkdirs() }
    private val tmpDir = File(filesDir, "tmp").apply { mkdirs() }

    private val jobs = ConcurrentHashMap<Long, Job>()
    private val progress = ConcurrentHashMap<Long, ModelImportProgress>()
    private val nextId = AtomicLong(System.currentTimeMillis())

    private val _imports = MutableStateFlow<List<ModelImportProgress>>(emptyList())
    val imports: StateFlow<List<ModelImportProgress>> = _imports.asStateFlow()

    fun enqueue(uri: Uri, displayName: String): Long {
        val jobId = nextId.getAndIncrement()
        val startedAt = System.currentTimeMillis()
        jobs[jobId] = scope.launch { run(jobId, uri, displayName, startedAt) }
        return jobId
    }

    fun cancel(jobId: Long) {
        jobs[jobId]?.cancel()
        val current = progress[jobId]
        if (current != null && current.phase != ModelPhase.DONE) {
            publish(current.copy(phase = ModelPhase.CANCELLED, error = "أُلغي الاستيراد"))
        }
    }

    private fun publish(item: ModelImportProgress) {
        progress[item.jobId] = item
        _imports.value = progress.values.sortedByDescending { it.startedAt }
    }

    private suspend fun run(jobId: Long, uri: Uri, displayName: String, startedAt: Long) {
        var temp: File? = null
        try {
            publish(ModelImportProgress(jobId, displayName, ModelPhase.HASHING, startedAt = startedAt))

            val totalBytes = querySize(uri)
            temp = File(tmpDir, "model-$jobId-${UUID.randomUUID()}.gguf")
            val sha = copyAndHash(uri, temp!!, totalBytes) { copied ->
                publish(
                    ModelImportProgress(
                        jobId = jobId,
                        displayName = displayName,
                        phase = ModelPhase.HASHING,
                        copiedBytes = copied,
                        totalBytes = totalBytes,
                        startedAt = startedAt,
                    ),
                )
            }

            currentCoroutineContext().ensureActive()
            if (!hasGgufMagic(temp!!)) {
                throw ModelImportException("الملف ليس GGUF صالحاً")
            }
            if (dao.findBySha(sha) != null) {
                throw ModelImportException("النموذج مستورد مسبقاً (SHA-256 مطابق)")
            }

            val destination = File(modelsDir, "$sha.gguf")
            publish(
                ModelImportProgress(
                    jobId = jobId,
                    displayName = displayName,
                    phase = ModelPhase.MOVING,
                    copiedBytes = temp!!.length(),
                    totalBytes = totalBytes,
                    startedAt = startedAt,
                ),
            )

            if (!destination.exists()) {
                Files.move(temp!!.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } else {
                temp!!.delete()
            }
            temp = null

            val first = dao.selected() == null
            dao.insert(
                ModelEntity(
                    sha256 = sha,
                    name = displayName.substringBefore(';').ifBlank { "model.gguf" },
                    path = destination.absolutePath,
                    sizeBytes = destination.length(),
                    isSelected = first,
                ),
            )

            publish(
                ModelImportProgress(
                    jobId = jobId,
                    displayName = displayName,
                    phase = ModelPhase.DONE,
                    copiedBytes = destination.length(),
                    totalBytes = totalBytes,
                    startedAt = startedAt,
                ),
            )
        } catch (e: CancellationException) {
            temp?.delete()
            publish(
                ModelImportProgress(
                    jobId = jobId,
                    displayName = displayName,
                    phase = ModelPhase.CANCELLED,
                    error = "أُلغي الاستيراد",
                    startedAt = startedAt,
                ),
            )
        } catch (e: Exception) {
            temp?.delete()
            publish(
                ModelImportProgress(
                    jobId = jobId,
                    displayName = displayName,
                    phase = ModelPhase.ERROR,
                    error = e.message ?: "فشل استيراد النموذج",
                    startedAt = startedAt,
                ),
            )
        }
    }

    private fun querySize(uri: Uri): Long {
        context.contentResolver
            .query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (index >= 0 && !cursor.isNull(index)) return cursor.getLong(index).coerceAtLeast(0)
                }
            }
        return 0
    }

    private suspend fun copyAndHash(uri: Uri, target: File, totalBytes: Long, onProgress: (Long) -> Unit): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(1024 * 256)
        var copied = 0L
        var sincePublish = 0L

        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(target).use { output ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                    output.write(buffer, 0, read)
                    copied += read
                    sincePublish += read
                    if (sincePublish >= 1024 * 1024 || (totalBytes > 0 && copied == totalBytes)) {
                        onProgress(copied)
                        sincePublish = 0
                    }
                }
            }
        } ?: throw ModelImportException("تعذّر فتح ملف النموذج")

        onProgress(copied)
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun hasGgufMagic(file: File): Boolean {
        if (file.length() < 4) return false
        val bytes = ByteArray(4)
        file.inputStream().use { it.read(bytes) }
        return String(bytes, Charsets.US_ASCII) == "GGUF"
    }
}
