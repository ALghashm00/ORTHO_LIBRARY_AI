package com.ortho.library.ai.data

object SearchNormalizer {
    /** Normalizes for FTS only. rawText is never altered. */
    fun normalize(text: String): String =
        text
            .lowercase()
            .replace(Regex("[\u064B-\u065F\u0670]"), "")
            .replace('\u0640', ' ')
            .replace('أ', 'ا')
            .replace('إ', 'ا')
            .replace('آ', 'ا')
            .replace('ة', 'ه')
            .replace('ى', 'ي')
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")

    /** FTS4 MATCH expression: AND of prefix terms. Returns null when no usable token exists. */
    fun matchQuery(query: String): String? {
        val tokens = normalize(query)
            .split(' ')
            .filter { it.length >= 2 }
            .take(8)
        return tokens.joinToString(" ") { "$it*" }.ifBlank { null }
    }
}
