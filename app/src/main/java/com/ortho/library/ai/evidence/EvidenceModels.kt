package com.ortho.library.ai.evidence

enum class EvidenceStatus { GROUNDED, INSUFFICIENT, CONFLICT }

/** A verbatim quote plus its private provenance. Only label + quote are ever exposed to a model. */
data class EvidenceItem(
    val label: String,
    val quote: String,
    val chunkId: Int,
    val chunkIndex: Int,
    val bookId: Long,
    val bookTitle: String,
    val pageNo: Int,
)

data class ConflictReading(
    val label: String,
    val value: String,
    val bookId: Long,
    val pageNo: Int,
)

data class EvidenceConflict(
    val key: String,
    val readings: List<ConflictReading>,
)

data class ModelEvidence(val label: String, val quote: String)

data class EvidencePack(
    val question: String,
    val scope: List<Long>,
    val items: List<EvidenceItem>,
    val conflicts: List<EvidenceConflict>,
    val status: EvidenceStatus,
    val reason: String? = null,
) {
    /** Deliberately excludes book titles, book ids and page numbers. */
    fun forModel(): List<ModelEvidence> = items.map { ModelEvidence(it.label, it.quote) }
}

data class AnswerResult(
    val status: EvidenceStatus,
    val visibleText: String,
    val unsupported: List<String> = emptyList(),
    val items: List<EvidenceItem> = emptyList(),
    val conflicts: List<EvidenceConflict> = emptyList(),
    val citations: List<EvidenceItem> = emptyList(),
) {
    /** Unsupported sentences are retained but never shown in the default answer. */
    fun fullTextForDebug(): String =
        listOf(visibleText, unsupported.joinToString("\n")).filter { it.isNotBlank() }.joinToString("\n\n")
}
