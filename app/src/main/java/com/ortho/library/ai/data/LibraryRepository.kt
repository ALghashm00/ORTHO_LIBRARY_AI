package com.ortho.library.ai.data

import android.content.Context
import android.net.Uri
import com.ortho.library.ai.evidence.AnswerResult
import com.ortho.library.ai.evidence.EvidenceEngine
import com.ortho.library.ai.model.AnswerComposer
import com.ortho.library.ai.model.LlamaEngine
import com.ortho.library.ai.model.ModelImporter
import com.ortho.library.ai.model.SamplingParams
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class LibraryRepository(context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val database = OrthoDatabase.get(context)

    val bookDao = database.bookDao()
    val jobDao = database.importJobDao()
    val chunkDao = database.chunkDao()
    val modelDao = database.modelDao()
    val libraryDao = database.libraryDao()

    val modelSettings = ModelSettings.get(context.applicationContext)

    val indexManager = IndexManager(context.applicationContext, bookDao, chunkDao, scope)

    val coordinator = ImportCoordinator(
        context = context.applicationContext,
        bookDao = bookDao,
        jobDao = jobDao,
        scope = scope,
        onBookReady = { bookId -> indexManager.enqueue(bookId) },
    )

    val retriever = Retriever(chunkDao)
    val evidenceEngine = EvidenceEngine(bookDao, retriever)
    val modelImporter = ModelImporter(context.applicationContext, modelDao)

    private val engineGate = Mutex()
    @Volatile private var activeEngine: LlamaEngine? = null
    @Volatile private var activePath: String? = null

    val books = bookDao
        .observeAll()
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    val imports = coordinator.imports
    val indexing = indexManager.progress
    val modelImports = modelImporter.imports
    val models = modelDao
        .observeAll()
        .stateIn(scope, SharingStarted.Eagerly, emptyList())
    val specialties = libraryDao
        .observeSpecialties()
        .stateIn(scope, SharingStarted.Eagerly, emptyList())
    val collections = libraryDao
        .observeCollections()
        .stateIn(scope, SharingStarted.Eagerly, emptyList())
    val tags = libraryDao
        .observeTags()
        .stateIn(scope, SharingStarted.Eagerly, emptyList())
    val tagLinks = libraryDao
        .observeTagLinks()
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    suspend fun reconcile() = coordinator.reconcile()

    fun enqueue(uri: Uri, displayName: String): Long = coordinator.enqueue(uri, displayName)

    fun cancelImport(jobId: Long) = coordinator.cancel(jobId)

    fun cancelIndex(bookId: Long) = indexManager.cancel(bookId)

    suspend fun updateMetadata(
        id: Long,
        title: String,
        author: String,
        specialty: String,
        collection: String,
    ) = bookDao.updateMetadata(id, title, author, specialty, collection)

    suspend fun setTags(bookId: Long, raw: String) = libraryDao.setTags(bookId, raw)

    suspend fun tagsFor(bookId: Long): List<String> = libraryDao.tagsFor(bookId)

    suspend fun search(query: String, scopeBookIds: List<Long>) =
        retriever.retrieve(query, scopeBookIds)

    suspend fun answer(query: String, scopeBookIds: List<Long>): AnswerResult {
        val model = modelDao.selected()
        if (model == null || !File(model.path).isFile) {
            return evidenceEngine.answer(query, scopeBookIds)
        }
        return withContext(Dispatchers.IO) {
            engineGate.withLock {
                try {
                    var engine = activeEngine
                    if (engine == null || activePath != model.path) {
                        engine?.close()
                        val settings = modelSettings.getAll()
                        engine = LlamaEngine.load(
                            context.applicationContext,
                            model.path,
                            settings.nCtx,
                        )
                        activeEngine = engine
                        activePath = model.path
                    }
                    val settings = modelSettings.getAll()
                    val samplingParams = SamplingParams(
                        temperature = settings.temperature,
                        topP = settings.topP,
                        topK = settings.topK,
                    )
                    AnswerComposer(engine, evidenceEngine, samplingParams).answer(query, scopeBookIds)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: OutOfMemoryError) {
                    releaseEngine()
                    evidenceEngine.answer(query, scopeBookIds).copy(
                        visibleText = "ذاكرة غير كافية للنموذج؛ إليك الأدلة من مكتبتك:\n${evidenceEngine.answer(query, scopeBookIds).visibleText}"
                    )
                } catch (e: Throwable) {
                    releaseEngine()
                    evidenceEngine.answer(query, scopeBookIds)
                }
            }
        }
    }

    fun importModel(uri: Uri, displayName: String): Long = modelImporter.enqueue(uri, displayName)

    fun cancelModelImport(jobId: Long) = modelImporter.cancel(jobId)

    suspend fun selectModel(id: Long) {
        engineGate.withLock {
            releaseEngine()
            modelDao.clearSelection()
            modelDao.select(id)
        }
    }

    suspend fun deleteModel(id: Long) {
        engineGate.withLock {
            val model = modelDao.findById(id) ?: return@withLock
            releaseEngine()
            modelDao.delete(id)
            runCatching { File(model.path).delete() }
        }
    }

    private fun releaseEngine() {
        activeEngine?.close()
        activeEngine = null
        activePath = null
    }
}
