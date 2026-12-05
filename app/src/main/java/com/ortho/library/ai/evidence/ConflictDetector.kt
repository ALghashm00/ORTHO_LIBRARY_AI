package com.ortho.library.ai.evidence

import com.ortho.library.ai.data.SearchNormalizer

/**
 * Deterministic v1 conflict detection: the same normalized key with different numeric readings
 * in two different books is reported as a conflict. It never picks a winner.
 */
object ConflictDetector {
    private val MEASUREMENT = Regex(
        """(?i)(?<key>[\p{L}][\p{L}\p{N} _-]{0,40}?)\s*[:=]?\s*(?<value>\d+(?:[.,]\d+)?)\s*(?<unit>mg|mcg|µg|ml|mm|cm|kg|iu|%|ملغ|مل)""",
    )

    fun detect(items: List<EvidenceItem>): List<EvidenceConflict> {
        val readings = items.flatMap { item ->
            MEASUREMENT.findAll(item.quote).map { match ->
                val keyText = match.groups["key"]?.value.orEmpty()
                val rawValue = match.groups["value"]?.value.orEmpty()
                val unit = match.groups["unit"]?.value.orEmpty()
                Reading(
                    key = SearchNormalizer.normalize(keyText).ifBlank { unit.lowercase() },
                    value = "$rawValue $unit",
                    numeric = rawValue.replace(',', '.').toDoubleOrNull(),
                    label = item.label,
                    bookId = item.bookId,
                    pageNo = item.pageNo,
                )
            }.toList()
        }

        return readings
            .groupBy { it.key }
            .mapNotNull { (key, group) ->
                val distinct = group.distinctBy { it.bookId to it.value }
                val books = distinct.map { it.bookId }.distinct()
                val values = distinct.mapNotNull { it.numeric }.distinct()
                if (books.size < 2 || values.size < 2) return@mapNotNull null
                EvidenceConflict(
                    key = key,
                    readings = distinct.map {
                        ConflictReading(it.label, it.value, it.bookId, it.pageNo)
                    },
                )
            }
            .sortedBy { it.key }
    }

    private data class Reading(
        val key: String,
        val value: String,
        val numeric: Double?,
        val label: String,
        val bookId: Long,
        val pageNo: Int,
    )
}
