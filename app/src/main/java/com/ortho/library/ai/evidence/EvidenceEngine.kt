package com.ortho.library.ai.evidence

import com.ortho.library.ai.data.BookDao
import com.ortho.library.ai.data.Retriever

/** Evidence-only answer layer. Runs before any model exists and uses no prior knowledge. */
class EvidenceEngine(
    private val bookDao: BookDao,
    private val retriever: Retriever,
) {
    suspend fun build(question: String, scope: List<Long>, limit: Int = 5): EvidencePack {
        if (scope.isEmpty()) {
            return EvidencePack(
                question = question,
                scope = emptyList(),
                items = emptyList(),
                conflicts = emptyList(),
                status = EvidenceStatus.INSUFFICIENT,
                reason = "لم يُحدد أي كتاب ضمن النطاق",
            )
        }

        val hits = retriever.retrieve(question, scope, (limit * 4).coerceAtMost(20))
        if (hits.isEmpty()) {
            return EvidencePack(
                question = question,
                scope = scope,
                items = emptyList(),
                conflicts = emptyList(),
                status = EvidenceStatus.INSUFFICIENT,
                reason = "الأدلة غير كافية في مكتبتك",
            )
        }

        val titles = scope.mapNotNull { bookDao.findById(it) }.associate { it.id to it.title }
        val items = hits.take(limit).mapIndexed { index, hit ->
            EvidenceItem(
                label = "E${index + 1}",
                quote = hit.rawText,
                chunkId = hit.chunkId,
                chunkIndex = hit.chunkIndex,
                bookId = hit.bookId,
                bookTitle = titles[hit.bookId] ?: "كتاب",
                pageNo = hit.pageNo,
            )
        }
        val conflicts = ConflictDetector.detect(items)
        val status = if (conflicts.isEmpty()) EvidenceStatus.GROUNDED else EvidenceStatus.CONFLICT
        return EvidencePack(question, scope, items, conflicts, status)
    }

    suspend fun answer(
        question: String,
        scope: List<Long>,
        limit: Int = 5,
        unsupported: List<String> = emptyList(),
    ): AnswerResult = render(build(question, scope, limit), unsupported)

    /** Builds the user-visible answer. Page numbers are appended here from the pack only. */
    fun render(pack: EvidencePack, unsupported: List<String> = emptyList()): AnswerResult {
        val visible = when (pack.status) {
            EvidenceStatus.INSUFFICIENT -> pack.reason ?: "الأدلة غير كافية في مكتبتك"
            EvidenceStatus.CONFLICT -> renderConflict(pack)
            EvidenceStatus.GROUNDED -> renderGrounded(pack)
        }
        return AnswerResult(
            status = pack.status,
            visibleText = visible,
            unsupported = unsupported,
            items = pack.items,
            conflicts = pack.conflicts,
            citations = pack.items,
        )
    }

    private fun renderGrounded(pack: EvidencePack): String =
        (listOf("من النص:") + pack.items.map { " [${it.label}] ${it.quote} — صفحة ${it.pageNo}" })
            .joinToString("\n")

    private fun renderConflict(pack: EvidencePack): String {
        val warnings = pack.conflicts.map { conflict ->
            "• ${conflict.key}: " + conflict.readings.joinToString(" مقابل ") {
                "${it.value} [${it.label}]"
            }
        }
        val quotes = pack.items.map { " [${it.label}] ${it.quote} — صفحة ${it.pageNo}" }
        return listOf("تنبيه تعارض بين المصادر — لا يُختار رقم واحدة:", *warnings.toTypedArray(), *quotes.toTypedArray())
            .joinToString("\n")
    }
}
