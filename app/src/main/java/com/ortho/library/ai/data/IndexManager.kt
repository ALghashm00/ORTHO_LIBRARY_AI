package com.ortho.library.ai.data

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.receiveAsFlow

@OptIn(ExperimentalCoroutinesApi::class)
class IndexManager(
    private val context: Context,
    private val bookDao: BookDao,
    private val chunkDao: ChunkDao,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val workManager = WorkManager.getInstance(context)
    private val items = MutableStateFlow<List<IndexProgress>>(emptyList())
    private val localItems = java.util.concurrent.ConcurrentHashMap<Long, IndexProgress>()

    val progress: StateFlow<List<IndexProgress>> = items.asStateFlow()

    init {
        // Observe WorkManager for existing/recent indexing work
        observeWorkManager()
        // Also listen to worker's internal channel for real-time updates
        observeWorkerChannel()
    }

    fun enqueue(bookId: Long) {
        val book = scope.async { bookDao.findById(bookId) }.await()
        if (book == null) return

        val current = localItems[bookId]
        if (current?.phase in setOf(IndexPhase.QUEUED, IndexPhase.EXTRACTING, IndexPhase.SAVING)) return

        val workRequest = IndexWorker.createWorkRequest(bookId, book.title, book.pageCount)
        workManager.enqueueUniqueWork(
            "index_$bookId",
            ExistingWorkPolicy.KEEP,
            workRequest,
        )

        // Optimistic local update for immediate UI feedback
        publish(IndexProgress(bookId, book.title, IndexPhase.QUEUED, 0, book.pageCount))
    }

    fun cancel(bookId: Long) {
        workManager.cancelUniqueWork("index_$bookId")
        localItems.remove(bookId)
        publishRemoved(bookId)
    }

    fun cancelAll() {
        workManager.cancelAllWorkByTag("indexing")
        localItems.clear()
        items.value = emptyList()
    }

    /** Returns true if there's any active indexing work */
    suspend fun hasActiveWork(): Boolean {
        val works = workManager.getWorkInfosByTagLiveData("indexing").value
        return works?.any { it.state.isFinished.not() } ?: false
    }

    private fun observeWorkManager() {
        scope.launch {
            workManager.getWorkInfosByTagLiveData("indexing")
                .observeForever { workInfos ->
                    workInfos?.forEach { info ->
                        val bookId = info.inputData.getLong(IndexWorker.KEY_BOOK_ID, -1)
                        if (bookId == -1) return@forEach

                        val phase = IndexPhase.valueOf(info.outputData.getString(IndexWorker.KEY_PHASE) ?: "QUEUED")
                        val page = info.outputData.getInt(IndexWorker.KEY_PAGE_PROGRESS, 0)
                        val chunks = info.outputData.getInt(IndexWorker.KEY_CHUNKS_COUNT, 0)
                        val error = info.outputData.getString(IndexWorker.KEY_ERROR)
                            ?.takeIf { it.isNotBlank() }

                        val progress = IndexProgress(
                            bookId = bookId,
                            title = info.inputData.getString(IndexWorker.KEY_TITLE) ?: "",
                            phase = phase,
                            page = page,
                            totalPages = info.inputData.getInt(IndexWorker.KEY_TOTAL_PAGES, 0),
                            chunks = chunks,
                            error = error,
                        )

                        if (info.state.isFinished) {
                            localItems.remove(bookId)
                        } else {
                            localItems[bookId] = progress
                        }
                        publishAll()
                    }
                }
        }
    }

    private fun observeWorkerChannel() {
        scope.launch {
            IndexWorker.observeProgress().receiveAsFlow().collect { progress ->
                localItems[progress.bookId] = progress
                publishAll()
            }
        }
    }

    private fun publish(progress: IndexProgress) {
        localItems[progress.bookId] = progress
        publishAll()
    }

    private fun publishRemoved(bookId: Long) {
        localItems.remove(bookId)
        publishAll()
    }

    private fun publishAll() {
        items.value = localItems.values
            .sortedByDescending { it.bookId }
            .toList()
    }
}