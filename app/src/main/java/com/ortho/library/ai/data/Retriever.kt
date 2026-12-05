package com.ortho.library.ai.data

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ln
import kotlin.math.max

data class RetrievedChunk(
    val chunkId: Int,
    val bookId: Long,
    val pageNo: Int,
    val chunkIndex: Int,
    val rawText: String,
    val contextText: String,
    val score: Double,
)

/** Scope is enforced in SQL; there is deliberately no global-search fallback. */
class Retriever(private val chunkDao: ChunkDao) {
    suspend fun retrieve(query: String, scopeBookIds: List<Long>, limit: Int = 8): List<RetrievedChunk> {
        if (scopeBookIds.isEmpty()) return emptyList()
        val match = SearchNormalizer.matchQuery(query) ?: return emptyList()

        val totalChunks = max(1, chunkDao.totalCount())
        val candidates = chunkDao.search(match, scopeBookIds, (limit * 4).coerceAtMost(100))

        val ranked = candidates.mapNotNull { hit ->
            val info = hit.matchInfo ?: return@mapNotNull null
            if (info.size < 12) return@mapNotNull null
            val buffer = ByteBuffer.wrap(info).order(ByteOrder.LITTLE_ENDIAN)
            val occurrences = buffer.getInt(0)
            val documentsWithTerm = buffer.getInt(4)
            val idf = ln((max(totalChunks - documentsWithTerm, 0) + 0.5) / (documentsWithTerm + 0.5) + 1.0)
            Scored(hit, occurrences * idf)
        }.sortedByDescending { it.score }.take(limit)

        return ranked.map { (hit, score) ->
            val neighbors = chunkDao.neighbors(hit.bookId, hit.pageNo, hit.chunkIndex - 1, hit.chunkIndex + 1)
            val context = (neighbors.map { it.rawText } + hit.rawText)
                .distinct()
                .joinToString("\n")
            RetrievedChunk(
                chunkId = hit.id,
                bookId = hit.bookId,
                pageNo = hit.pageNo,
                chunkIndex = hit.chunkIndex,
                rawText = hit.rawText,
                contextText = context,
                score = score,
            )
        }
    }

    private data class Scored(val hit: com.ortho.library.ai.data.SearchHitRaw, val score: Double)
}
