package com.ortho.library.ai

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ortho.library.ai.data.FilterKind
import com.ortho.library.ai.data.LibraryFilter
import com.ortho.library.ai.data.LibraryFilters
import com.ortho.library.ai.data.LibraryRepository
import com.ortho.library.ai.data.ModelSettings
import io.reactivex.rxjava3.core.Flowable
import io.reactivex.rxjava3.core.BackpressureStrategy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.tasks.await

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val repository: LibraryRepository = (application as OrthoApplication).repository
    private val modelSettings = repository.modelSettings

    val books = repository.books
    val imports = repository.imports
    val indexing = repository.indexing
    val models = repository.models
    val modelImports = repository.modelImports
    val specialties = repository.specialties
    val collections = repository.collections
    val tags = repository.tags

    // Model settings flows
    val modelNContext: StateFlow<Int> = modelSettings.nCtx
        .map { it.toInt() }
        .toFlowable(BackpressureStrategy.LATEST)
        .asStateFlow(initialValue = ModelSettings.DEFAULT_N_CTX.toInt())

    val modelTemperature: StateFlow<Float> = modelSettings.temperature
        .toFlowable(BackpressureStrategy.LATEST)
        .asStateFlow(initialValue = ModelSettings.DEFAULT_TEMPERATURE)

    val modelTopP: StateFlow<Float> = modelSettings.topP
        .toFlowable(BackpressureStrategy.LATEST)
        .asStateFlow(initialValue = ModelSettings.DEFAULT_TOP_P)

    val modelTopK: StateFlow<Int> = modelSettings.topK
        .map { it.toInt() }
        .toFlowable(BackpressureStrategy.LATEST)
        .asStateFlow(initialValue = ModelSettings.DEFAULT_TOP_K.toInt())

    private val _filter = MutableStateFlow(LibraryFilter())
    val filter: StateFlow<LibraryFilter> = _filter.asStateFlow()

    val visibleBooks: StateFlow<List<com.ortho.library.ai.data.BookEntity>> =
        combine(books, filter, repository.tagLinks) { all, activeFilter, links ->
            LibraryFilters.apply(all, activeFilter, links)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _showUnsupported = MutableStateFlow(false)
    val showUnsupported: StateFlow<Boolean> = _showUnsupported.asStateFlow()

    fun setFilter(kind: FilterKind, value: String? = null) {
        _filter.value = LibraryFilter(kind, value)
    }

    fun toggleUnsupported() {
        _showUnsupported.value = !_showUnsupported.value
    }

    suspend fun setModelNContext(value: Int) = modelSettings.setNContext(value)

    suspend fun setModelTemperature(value: Float) = modelSettings.setTemperature(value)

    suspend fun setModelTopP(value: Float) = modelSettings.setTopP(value)

    suspend fun setModelTopK(value: Int) = modelSettings.setTopK(value)

    fun import(uris: List<Uri>) {
        uris.forEach { uri -> repository.enqueue(uri, displayName(uri)) }
    }

    fun cancelImport(jobId: Long) = repository.cancelImport(jobId)

    fun cancelIndex(bookId: Long) = repository.cancelIndex(bookId)

    fun importModel(uris: List<Uri>) {
        uris.forEach { uri -> repository.importModel(uri, displayName(uri)) }
    }

    fun cancelModelImport(jobId: Long) = repository.cancelModelImport(jobId)

    suspend fun selectModel(id: Long) = repository.selectModel(id)

    suspend fun deleteModel(id: Long) = repository.deleteModel(id)

    suspend fun search(query: String, scopeBookIds: List<Long>) = repository.search(query, scopeBookIds)

    suspend fun answer(query: String, scopeBookIds: List<Long>) = repository.answer(query, scopeBookIds)

    suspend fun updateMetadata(
        id: Long,
        title: String,
        author: String,
        specialty: String,
        collection: String,
    ) = repository.updateMetadata(id, title, author, specialty, collection)

    suspend fun setTags(bookId: Long, raw: String) = repository.setTags(bookId, raw)

    suspend fun tagsFor(bookId: Long): List<String> = repository.tagsFor(bookId)

    private fun displayName(uri: Uri): String {
        var name = "document.pdf"
        getApplication<Application>().contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) name = cursor.getString(index)
                }
            }
        return name
    }
}
